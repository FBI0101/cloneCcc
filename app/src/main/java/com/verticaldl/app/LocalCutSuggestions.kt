package com.verticaldl.app

import java.text.Normalizer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal data class SuggestedCut(
    val startMs: Long,
    val endMs: Long,
    val score: Float,
    val excerpt: String,
)

/**
 * Ranking local explicável (não é um LLM): combina densidade de fala, início/fim de frase,
 * perguntas/exclamações e palavras de destaque sobre a transcrição do Whisper.
 */
internal object LocalCutSuggestions {
    private val emphasis = setOf(
        "absurdo", "atencao", "chocante", "crise", "erro", "inacreditavel", "importante",
        "incrivel", "medo", "melhor", "nunca", "perigo", "polêmica",
        "problema", "segredo", "surpreendente", "verdade", "viral", "urgente", "cuidado",
    ).mapTo(HashSet()) { normalize(it) }

    private val phrases = listOf(
        "nao acredito", "o que aconteceu", "a verdade", "presta atencao", "voce precisa",
        "ninguém te conta", "ninguém fala", "eu descobri", "olha isso", "por essa voce nao esperava",
    ).map(::normalize)

    fun suggest(
        durationMs: Long,
        requestedClipMs: Long,
        transcript: List<LocalTranscriptSegment>,
    ): List<SuggestedCut> {
        if (durationMs <= 0L || requestedClipMs <= 0L || transcript.isEmpty()) return emptyList()
        val clipMs = min(durationMs, requestedClipMs)
        val count = (durationMs / requestedClipMs).toInt().coerceAtLeast(1).coerceAtMost(60)
        val maxStart = max(0L, durationMs - clipMs)
        val stepMs = max(1_000L, min(5_000L, clipMs / 8L))
        val starts = sortedSetOf<Long>()
        var grid = 0L
        while (grid <= maxStart) {
            starts += grid
            grid += stepMs
        }
        starts += maxStart
        transcript.forEach { segment ->
            for (candidate in listOf(segment.startMs - 1_500L, segment.startMs, segment.startMs + 1_500L)) {
                starts += candidate.coerceIn(0L, maxStart)
            }
        }

        val candidates = starts.mapNotNull { start ->
            val end = min(durationMs, start + clipMs)
            val relevant = transcript.filter { it.endMs > start && it.startMs < end }
            val text = relevant.joinToString(" ") { it.text }.trim()
            if (text.isBlank()) return@mapNotNull null
            val overlapMs = relevant.sumOf { segment ->
                (min(end, segment.endMs) - max(start, segment.startMs)).coerceAtLeast(0L)
            }.coerceAtMost(end - start)
            val normalized = normalize(text)
            val words = normalized.split(Regex("\\s+")).filter(String::isNotBlank)
            val keywordCount = words.count { it in emphasis }
            val phraseCount = phrases.count { normalized.contains(it) }
            val questions = text.count { it == '?' || it == '¿' }
            val exclamations = text.count { it == '!' || it == '¡' }
            val boundaryBonus = if (relevant.any { kotlin.math.abs(it.startMs - start) <= 1_000L }) 0.35f else 0f
            val endBonus = if (relevant.any { kotlin.math.abs(it.endMs - end) <= 1_000L }) 0.20f else 0f
            val speechRatio = overlapMs.toFloat() / (end - start).coerceAtLeast(1L)
            val score = speechRatio * 2.3f + min(words.size, 120) * 0.035f +
                keywordCount * 0.75f + phraseCount * 1.0f + questions * 0.7f +
                exclamations * 0.55f + boundaryBonus + endBonus
            SuggestedCut(start, end, score, text.replace(Regex("\\s+"), " ").take(160))
        }.sortedByDescending { it.score }

        val selected = ArrayList<SuggestedCut>(count)
        for (candidate in candidates) {
            if (selected.size >= count) break
            val hasOverlap = selected.any { it.startMs < candidate.endMs && candidate.startMs < it.endMs }
            if (!hasOverlap) selected += candidate
        }
        if (selected.size < count) {
            val fallbackCount = ceil(durationMs.toDouble() / requestedClipMs).toInt().coerceAtMost(60)
            var index = 0
            while (selected.size < min(count, fallbackCount)) {
                val start = (index * requestedClipMs).coerceAtMost(maxStart)
                val end = min(durationMs, start + clipMs)
                if (selected.none { it.startMs < end && start < it.endMs }) {
                    selected += SuggestedCut(start, end, 0f, "Trecho selecionado por duração como alternativa")
                }
                index++
                if (index > 62) break
            }
        }
        return selected.sortedBy { it.startMs }
    }

    private fun normalize(value: String): String = Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^a-z0-9?!=]+"), " ")
        .trim()
}
