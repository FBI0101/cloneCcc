package com.verticaldl.app

import android.content.Context
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Roda e monitora o FFmpeg nativo incluído no app, com cancelamento explícito. */
object FFmpegRunner {

    private const val END_OF_OUTPUT = "\u0000FFMPEG_END_OF_OUTPUT"

    @Volatile private var currentProcess: Process? = null
    @Volatile private var cancelRequested = false

    fun resetCancellation() {
        cancelRequested = false
    }

    fun cancelCurrent() {
        cancelRequested = true
        currentProcess?.let { process ->
            runCatching { process.destroy() }
            if (process.isAlive) runCatching { process.destroyForcibly() }
        }
    }

    fun run(ctx: Context, args: List<String>, durationMs: Long, onProgress: (Float) -> Unit) {
        if (cancelRequested) throw CancellationException("Exportação cancelada")
        val bin = File(ctx.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        if (!bin.exists()) error("FFmpeg não encontrado no app.")

        // Bibliotecas que o ffmpeg precisa ficam em .../packages/<pacote>/usr/lib
        val packages = File(ctx.noBackupFilesDir, "youtubedl-android/packages")
        val libDirs = packages.walkTopDown()
            .filter { it.isDirectory && it.name == "lib" && it.parentFile?.name == "usr" }
            .joinToString(":") { it.absolutePath }

        val cmd = listOf(
            bin.absolutePath, "-y", "-nostdin", "-hide_banner", "-nostats",
            "-loglevel", "error", "-progress", "pipe:1",
        ) + args
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        pb.environment()["LD_LIBRARY_PATH"] = libDirs

        val process = pb.start()
        currentProcess = process
        val output = LinkedBlockingQueue<String>()
        val reader = Thread {
            try {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { output.put(it) }
                }
            } catch (_: Exception) {
                // O pipe pode fechar quando o processo é interrompido.
            } finally {
                output.offer(END_OF_OUTPUT)
            }
        }.apply {
            name = "ffmpeg-output-reader"
            isDaemon = true
            start()
        }

        val tail = ArrayDeque<String>()
        try {
            var readerFinished = false
            while (process.isAlive || !readerFinished || output.isNotEmpty()) {
                if (cancelRequested) {
                    runCatching { process.destroyForcibly() }
                    throw CancellationException("Exportação cancelada")
                }
                val line = output.poll(100, TimeUnit.MILLISECONDS)
                if (line == null) {
                    if (!reader.isAlive) readerFinished = true
                    continue
                }
                if (line == END_OF_OUTPUT) {
                    readerFinished = true
                    continue
                }
                // -progress manda "out_time_us=123456" (microssegundos)
                if (line.startsWith("out_time_us=") || line.startsWith("out_time_ms=")) {
                    val us = line.substringAfter('=').toLongOrNull()
                    if (us != null && durationMs > 0) {
                        onProgress((us / 1000f / durationMs * 100f).coerceIn(0f, 100f))
                    }
                } else if (!line.contains('=')) {
                    tail.addLast(line)
                    if (tail.size > 15) tail.removeFirst()
                }
            }
            val code = process.waitFor()
            if (cancelRequested) throw CancellationException("Exportação cancelada")
            if (code != 0) error("FFmpeg falhou ($code): ${tail.joinToString("\n")}")
            onProgress(100f)
        } finally {
            if (process.isAlive) runCatching { process.destroyForcibly() }
            runCatching { reader.join(500) }
            if (currentProcess === process) currentProcess = null
        }
    }
}
