package com.whispercpp.whisper

object WhisperCpuConfig {
    // Reserva CPU para o Android e reduz a contenção em aparelhos intermediários.
    const val preferredThreadCount: Int = 2
}
