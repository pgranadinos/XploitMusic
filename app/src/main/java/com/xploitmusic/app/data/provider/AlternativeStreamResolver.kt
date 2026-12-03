package com.xploitmusic.app.data.provider

import com.xploitmusic.app.data.provider.local.NewPipeExtractorClient
import com.xploitmusic.app.domain.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Busca una subida alternativa del mismo tema cuando la pista oficial está
 * restringida por edad.
 *
 * Contexto: YouTube Music devuelve el audio oficial (`MUSIC_VIDEO_TYPE_ATV`)
 * de "The Bitter End", que está age-restricted y ningún cliente anónimo puede
 * extraer. El mismo tema existe como vídeo oficial (OMV) o subida de usuario
 * (UGC) y sí se reproduce. Este resolver localiza esa alternativa.
 *
 * Usa el extractor local (cliente VISIONOS de NewPipeExtractor), que es el que
 * funciona sin cuenta; Piped está caído para audio.
 */
@Singleton
class AlternativeStreamResolver @Inject constructor(
    private val extractor: NewPipeExtractorClient
) {

    companion object {
        private const val MAX_ATTEMPTS = 3
        private const val DURATION_TOLERANCE_SECONDS = 5L
        private const val TOTAL_BUDGET_MS = 30_000L
        private const val SEARCH_TIMEOUT_MS = 15_000L
        private const val STREAM_TIMEOUT_MS = 12_000L
        private val DIACRITICS = Regex("\\p{M}+")
        private val NON_ALNUM = Regex("[^a-z0-9]+")
    }

    /** Devuelve una URL de audio reproducible o `null` si no hay alternativa. */
    suspend fun resolve(song: Song): String? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(TOTAL_BUDGET_MS) {
            val query = buildQuery(song)
            if (query.isBlank()) return@withTimeoutOrNull null

            val candidates = withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                safeCall { extractor.search(query) }
            }.orEmpty()
                .asSequence()
                .filter { it.id.isNotBlank() && it.id != song.id }
                .filter { durationMatches(song.durationSeconds, it.durationSeconds) }
                .filter { titleMatches(song.title, it.title) }
                .distinctBy { it.id }
                .take(MAX_ATTEMPTS)
                .toList()

            for (candidate in candidates) {
                val url = withTimeoutOrNull(STREAM_TIMEOUT_MS) {
                    safeCall { extractor.getStream(candidate.id) }
                }
                if (!url.isNullOrBlank()) return@withTimeoutOrNull url
            }
            null
        }
    }

    private fun buildQuery(song: Song): String {
        val artist = song.artist.trim()
            .takeIf { it.isNotBlank() && !it.equals("YouTube", ignoreCase = true) }
        val title = song.title.trim().takeIf { it.isNotBlank() }
        return listOfNotNull(artist, title).joinToString(" ").trim()
    }

    private fun durationMatches(originalSeconds: Long, candidateSeconds: Long): Boolean {
        if (originalSeconds <= 0L || candidateSeconds <= 0L) return true
        return abs(originalSeconds - candidateSeconds) <= DURATION_TOLERANCE_SECONDS
    }

    private fun titleMatches(originalTitle: String, candidateTitle: String): Boolean {
        val expected = significantTokens(originalTitle)
        if (expected.isEmpty()) return true
        val actual = significantTokens(candidateTitle)
        if (actual.isEmpty()) return false
        val matches = expected.count { it in actual }
        val required = maxOf(1, ceil(expected.size * 0.6).toInt())
        return matches >= required
    }

    private fun significantTokens(text: String): Set<String> =
        normalize(text)
            .split(NON_ALNUM)
            .asSequence()
            .filter { it.length >= 3 }
            .toSet()

    private fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        return decomposed.replace(DIACRITICS, "").lowercase()
    }

    private suspend fun <T> safeCall(block: suspend () -> T): T? {
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
}
