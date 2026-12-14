package com.xploitmusic.app.domain.recommendation

import com.xploitmusic.app.data.local.entity.TasteSignalEntity

/**
 * Perfil agregado de gusto listo para el ranking de radio.
 *
 * Los pesos se calculan al leer (nunca se persisten): [songWeights] y
 * [genreWeights] salen de las señales crudas aplicando [TasteSignalPolicy] y
 * [TasteGenreNormalizer].
 */
data class TasteProfile(
    val songWeights: Map<String, Double> = emptyMap(),
    val genreWeights: Map<TasteGenre, Double> = emptyMap(),
    val discardStates: Map<String, DiscardState> = emptyMap()
) {
    /** Los descartes altos quedan fuera del pool de radio. */
    fun isExcluded(songId: String): Boolean = when (discardStates[songId]) {
        DiscardState.LOW_AFFINITY, DiscardState.COOLDOWN -> true
        DiscardState.MILD_PENALTY, DiscardState.NONE, null -> false
    }

    companion object {
        val EMPTY = TasteProfile()
    }
}

/**
 * Construye el perfil de gusto a partir de los eventos crudos de `taste_signals`.
 */
object TasteProfileBuilder {

    /** Retención de los eventos del perfil. */
    const val RETENTION_MS = 365L * 24L * 60L * 60L * 1000L

    fun build(signals: List<TasteSignalEntity>, now: Long): TasteProfile {
        val cutoff = now - RETENTION_MS
        val recent = signals
            .filter { it.occurredAt in cutoff..now }
            .sortedBy { it.occurredAt }

        val songWeights = mutableMapOf<String, Double>()
        val genreWeights = mutableMapOf<TasteGenre, Double>()
        val skipsBySong = mutableMapOf<String, MutableList<Long>>()

        recent.forEach { signal ->
            val type = parseType(signal.type) ?: return@forEach
            val weight = TasteSignalPolicy.weightFor(type)

            signal.songId?.let { songId ->
                songWeights[songId] = (songWeights[songId] ?: 0.0) + weight
            }

            val genre = TasteGenreNormalizer.normalize(signal.genre).first
            if (genre != null) {
                val contribution = TasteGenreNormalizer.contributionWeight(
                    baseWeight = weight,
                    fromSearch = type == TasteSignalType.SEARCH_CLICK
                )
                genreWeights[genre] = (genreWeights[genre] ?: 0.0) + contribution
            }

            signal.songId?.let { songId ->
                when {
                    type == TasteSignalType.EARLY_SKIP ->
                        skipsBySong.getOrPut(songId) { mutableListOf() }.add(signal.occurredAt)

                    TasteSignalPolicy.clearsDiscard(type) ->
                        skipsBySong[songId]?.clear()
                }
            }
        }

        val discardStates = skipsBySong.mapValues { (_, timestamps) ->
            TasteSignalPolicy.discardState(timestamps, now)
        }

        return TasteProfile(
            songWeights = songWeights,
            genreWeights = genreWeights,
            discardStates = discardStates
        )
    }

    private fun parseType(raw: String): TasteSignalType? =
        TasteSignalType.values().firstOrNull { it.name == raw }
}
