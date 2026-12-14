package com.xploitmusic.app.domain.recommendation

import com.xploitmusic.app.domain.model.Song
import java.util.Locale
import java.util.Random

/**
 * Selección ponderada sin reemplazo sobre el pool de radio.
 *
 * - El score de cada candidato actúa como peso (roulette wheel).
 * - Un candidato con score <= 0 solo entra si no quedan positivos.
 * - Nunca duplica ids ni repite artista de forma consecutiva si hay alternativa.
 * - Si el pool se agota, devuelve lo disponible sin inventar canciones.
 */
object WeightedPoolSelector {

    /** Tamaño máximo del pool por llamada de radio. */
    const val POOL_SIZE = 60

    data class Candidate(val song: Song, val score: Double)

    fun select(
        candidates: List<Candidate>,
        random: Random,
        limit: Int = POOL_SIZE,
        excludedIds: Set<String> = emptySet(),
        lastArtist: String? = null
    ): List<Song> {
        if (limit <= 0 || candidates.isEmpty()) return emptyList()

        val pool = candidates
            .asSequence()
            .filter { it.song.id.isNotBlank() && it.song.id.trim() !in excludedIds }
            .distinctBy { it.song.id }
            .toList()
        if (pool.isEmpty()) return emptyList()

        val positives = pool.filter { it.score > 0.0 }.toMutableList()
        val zeroes = pool.filter { it.score <= 0.0 }.toMutableList()

        val chosen = mutableListOf<Song>()
        while (chosen.size < limit) {
            val source = if (positives.isNotEmpty()) positives else zeroes
            if (source.isEmpty()) break
            chosen.add(pickWeighted(source, random).song)
        }

        return arrangeForDiversity(chosen, lastArtist, random)
    }

    private fun pickWeighted(source: MutableList<Candidate>, random: Random): Candidate {
        val total = source.sumOf { it.score.coerceAtLeast(0.0) }
        val pick = if (total <= 0.0) {
            source[random.nextInt(source.size)]
        } else {
            var roll = random.nextDouble() * total
            var selected = source.last()
            for (candidate in source) {
                roll -= candidate.score.coerceAtLeast(0.0)
                if (roll <= 0.0) {
                    selected = candidate
                    break
                }
            }
            selected
        }
        source.remove(pick)
        return pick
    }

    /**
     * Reordena la selección para que no haya dos artistas iguales seguidos
     * cuando existe una alternativa. Empieza respetando [lastArtist] (la pista
     * que ya está sonando).
     */
    private fun arrangeForDiversity(
        songs: List<Song>,
        lastArtist: String?,
        random: Random
    ): List<Song> {
        val remaining = songs.toMutableList()
        val ordered = mutableListOf<Song>()
        var previous = lastArtist?.let(::normalizeArtist)

        while (remaining.isNotEmpty()) {
            val byArtist = remaining.groupBy { normalizeArtist(it.artist) }
            val preferred = byArtist
                .filterKeys { it != previous }
                .maxByOrNull { it.value.size }
                ?.value
                ?: remaining

            val chosen = if (preferred.size == 1) {
                preferred.first()
            } else {
                preferred[random.nextInt(preferred.size)]
            }
            remaining.remove(chosen)
            ordered.add(chosen)
            previous = normalizeArtist(chosen.artist)
        }

        return ordered
    }

    private fun normalizeArtist(value: String): String =
        value.trim().lowercase(Locale.ROOT)
}
