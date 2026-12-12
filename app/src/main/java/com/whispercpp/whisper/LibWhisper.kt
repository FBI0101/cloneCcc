package com.whispercpp.whisper

import android.content.res.AssetManager
import android.os.Build
import android.os.Process
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.concurrent.Executors

private const val LOG_TAG = "LibWhisper"

data class WhisperTranscriptSegment(
    val startCentiseconds: Long,
    val endCentiseconds: Long,
    val text: String,
)

/** Thin Kotlin/JNI wrapper based on ggml-org/whisper.cpp's official Android example. */
class WhisperContext private constructor(private var ptr: Long) {
    private val executor = Executors.newSingleThreadExecutor()
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(dispatcher)

    suspend fun transcribeSegments(data: FloatArray): List<WhisperTranscriptSegment> = withContext(scope.coroutineContext) {
        // A inferência é pesada; preserve tempo de CPU para a interface do Android.
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        check(ptr != 0L) { "Whisper context has been released" }
        WhisperLib.fullTranscribe(ptr, WhisperCpuConfig.preferredThreadCount, data)
        val count = WhisperLib.getTextSegmentCount(ptr)
        buildList(count) {
            for (index in 0 until count) {
                add(
                    WhisperTranscriptSegment(
                        startCentiseconds = WhisperLib.getTextSegmentT0(ptr, index),
                        endCentiseconds = WhisperLib.getTextSegmentT1(ptr, index),
                        text = WhisperLib.getTextSegment(ptr, index).trim(),
                    ),
                )
            }
        }.filter { it.text.isNotBlank() && it.endCentiseconds > it.startCentiseconds }
    }

    suspend fun release() = withContext(scope.coroutineContext) {
        if (ptr != 0L) {
            WhisperLib.freeContext(ptr)
            ptr = 0L
        }
        dispatcher.close()
        executor.shutdown()
    }

    companion object {
        fun createContextFromFile(filePath: String): WhisperContext {
            val contextPtr = WhisperLib.initContext(filePath)
            check(contextPtr != 0L) { "Não foi possível abrir o modelo Whisper." }
            return WhisperContext(contextPtr)
        }

        fun createContextFromInputStream(stream: InputStream): WhisperContext {
            val contextPtr = WhisperLib.initContextFromInputStream(stream)
            check(contextPtr != 0L) { "Não foi possível abrir o modelo Whisper." }
            return WhisperContext(contextPtr)
        }

        fun createContextFromAsset(assetManager: AssetManager, assetPath: String): WhisperContext {
            val contextPtr = WhisperLib.initContextFromAsset(assetManager, assetPath)
            check(contextPtr != 0L) { "Não foi possível abrir o modelo Whisper." }
            return WhisperContext(contextPtr)
        }
    }
}

private class WhisperLib {
    companion object {
        init {
            Log.i(LOG_TAG, "Carregando Whisper CPU; ABI=${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}")
            System.loadLibrary("whisper")
        }

        external fun initContextFromInputStream(inputStream: InputStream): Long
        external fun initContextFromAsset(assetManager: AssetManager, assetPath: String): Long
        external fun initContext(modelPath: String): Long
        external fun freeContext(contextPtr: Long)
        external fun fullTranscribe(contextPtr: Long, numThreads: Int, audioData: FloatArray)
        external fun getTextSegmentCount(contextPtr: Long): Int
        external fun getTextSegment(contextPtr: Long, index: Int): String
        external fun getTextSegmentT0(contextPtr: Long, index: Int): Long
        external fun getTextSegmentT1(contextPtr: Long, index: Int): Long
    }
}
