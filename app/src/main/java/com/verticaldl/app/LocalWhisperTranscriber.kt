package com.verticaldl.app

import android.content.Context
import com.whispercpp.whisper.WhisperContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.min

internal data class LocalTranscriptSegment(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

internal object LocalWhisperTranscriber {
    private const val SAMPLE_RATE = 16_000L
    private const val SAMPLES_PER_WHISPER_WINDOW = 30 * SAMPLE_RATE

    suspend fun transcribe(
        context: Context,
        videoFile: File,
        videoDurationMs: Long,
        onProgress: (stage: String, percent: Int) -> Unit,
    ): List<LocalTranscriptSegment> = withContext(Dispatchers.IO) {
        val model = WhisperModelStore.modelFile(context)
        check(WhisperModelStore.hasModel(context)) { "Baixe o modelo Whisper local antes de analisar." }
        val tempDir = File(context.cacheDir, "whisper-${System.currentTimeMillis()}").apply { mkdirs() }
        val wavFile = File(tempDir, "audio-16khz-mono.wav")
        val coroutineContext = currentCoroutineContext()
        try {
            FFmpegRunner.resetCancellation()
            coroutineContext.ensureActive()
            onProgress("Preparando áudio para análise local…", 0)
            runInterruptible {
                FFmpegRunner.run(
                    context,
                    listOf(
                        "-i", videoFile.absolutePath,
                        "-vn", "-ac", "1", "-ar", SAMPLE_RATE.toString(),
                        "-c:a", "pcm_s16le", "-f", "wav", wavFile.absolutePath,
                    ),
                    videoDurationMs,
                ) { percent -> onProgress("Preparando áudio para análise local…", (percent * 0.12f).toInt()) }
            }
            coroutineContext.ensureActive()

            val wav = PcmWave.open(wavFile)
            val contextWhisper = WhisperContext.createContextFromFile(model.absolutePath)
            try {
                val output = ArrayList<LocalTranscriptSegment>()
                val totalWindows = ((wav.sampleCount + SAMPLES_PER_WHISPER_WINDOW - 1) / SAMPLES_PER_WHISPER_WINDOW).coerceAtLeast(1L)
                var sampleOffset = 0L
                var windowIndex = 0L
                RandomAccessFile(wavFile, "r").use { input ->
                    while (sampleOffset < wav.sampleCount) {
                        coroutineContext.ensureActive()
                        val count = min(SAMPLES_PER_WHISPER_WINDOW, wav.sampleCount - sampleOffset).toInt()
                        val bytes = ByteArray(count * 2)
                        input.seek(wav.dataOffset + sampleOffset * 2)
                        input.readFully(bytes)
                        val audio = FloatArray(count) { index ->
                            val low = bytes[index * 2].toInt() and 0xff
                            val high = bytes[index * 2 + 1].toInt()
                            (((high shl 8) or low).toShort().toInt() / 32768f).coerceIn(-1f, 1f)
                        }
                        val windowSegments = contextWhisper.transcribeSegments(audio)
                        val baseMs = sampleOffset * 1000L / SAMPLE_RATE
                        windowSegments.forEach { segment ->
                            val start = baseMs + segment.startCentiseconds * 10L
                            val end = baseMs + segment.endCentiseconds * 10L
                            if (end > start && start < videoDurationMs) {
                                output += LocalTranscriptSegment(start, min(end, videoDurationMs), segment.text)
                            }
                        }
                        sampleOffset += count
                        windowIndex++
                        val percent = 12 + (windowIndex * 88L / totalWindows).toInt()
                        onProgress("Transcrevendo áudio no celular… bloco $windowIndex de $totalWindows", percent.coerceIn(12, 100))
                    }
                }
                output.sortedBy { it.startMs }
            } finally {
                withContext(NonCancellable) { contextWhisper.release() }
            }
        } catch (cancelled: CancellationException) {
            FFmpegRunner.cancelCurrent()
            throw cancelled
        } finally {
            FFmpegRunner.resetCancellation()
            tempDir.deleteRecursively()
        }
    }

    private data class PcmWave(val dataOffset: Long, val sampleCount: Long) {
        companion object {
            fun open(file: File): PcmWave = RandomAccessFile(file, "r").use { input ->
                require(input.length() >= 44L) { "O áudio preparado ficou vazio." }
                require(readFourCc(input) == "RIFF") { "Arquivo temporário WAV inválido." }
                input.skipBytes(4)
                require(readFourCc(input) == "WAVE") { "Arquivo temporário WAV inválido." }

                var sampleRate = 0L
                var channels = 0
                var bitsPerSample = 0
                var format = 0
                var dataOffset = -1L
                var dataBytes = 0L
                while (input.filePointer + 8 <= input.length()) {
                    val id = readFourCc(input)
                    val size = readUInt32LE(input)
                    val contentStart = input.filePointer
                    when (id) {
                        "fmt " -> {
                            format = readUInt16LE(input)
                            channels = readUInt16LE(input)
                            sampleRate = readUInt32LE(input)
                            input.skipBytes(6) // byteRate and blockAlign
                            bitsPerSample = readUInt16LE(input)
                        }
                        "data" -> {
                            dataOffset = contentStart
                            dataBytes = size.coerceAtMost(input.length() - contentStart)
                        }
                    }
                    val next = contentStart + size + (size and 1L)
                    if (next < contentStart || next > input.length()) break
                    input.seek(next)
                    if (next == input.length()) break
                }
                require(format == 1 && channels == 1 && sampleRate == SAMPLE_RATE && bitsPerSample == 16) {
                    "O áudio local não está em PCM mono 16 kHz como esperado."
                }
                require(dataOffset >= 0L && dataBytes >= 2L) { "Não encontrei fala/áudio no vídeo." }
                PcmWave(dataOffset, dataBytes / 2L)
            }

            private fun readFourCc(input: RandomAccessFile): String = ByteArray(4).also(input::readFully).toString(Charsets.US_ASCII)

            private fun readUInt16LE(input: RandomAccessFile): Int {
                val lo = input.read()
                val hi = input.read()
                require(lo >= 0 && hi >= 0)
                return lo or (hi shl 8)
            }

            private fun readUInt32LE(input: RandomAccessFile): Long {
                val b0 = input.read().toLong()
                val b1 = input.read().toLong()
                val b2 = input.read().toLong()
                val b3 = input.read().toLong()
                require(b0 >= 0 && b1 >= 0 && b2 >= 0 && b3 >= 0)
                return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
            }
        }
    }
}
