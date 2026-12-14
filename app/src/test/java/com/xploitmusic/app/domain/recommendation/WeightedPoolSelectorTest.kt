package com.xploitmusic.app.domain.recommendation

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.domain.model.Song
import java.util.Random
import org.junit.Test

class WeightedPoolSelectorTest {

    private fun song(id: String, artist: String = "Artist $id") =
        Song(id, "Song $id", artist, "", 180)

    private fun candidate(id: String, score: Double, artist: String = "Artist $id") =
        WeightedPoolSelector.Candidate(song(id, artist), score)

    @Test
    fun `un candidato con score cero nunca se elige mientras haya positivos`() {
        val candidates = listOf(
            candidate("positive_a", 3.0),
            candidate("positive_b", 1.0),
            candidate("zero", 0.0)
        )

        repeat(200) { seed ->
            val selected = WeightedPoolSelector.select(
                candidates = candidates,
                random = Random(seed.toLong()),
                limit = 1
            )
            assertThat(selected.map { it.id }).doesNotContain("zero")
        }
    }

    @Test
    fun `la probabilidad es proporcional al score con semilla fija`() {
        val candidates = listOf(
            candidate("high", 3.0),
            candidate("low", 1.0)
        )

        var high = 0
        var low = 0
        val random = Random(42L)
        repeat(2000) {
            val selected = WeightedPoolSelector.select(
                candidates = candidates,
                random = random,
                limit = 1
            ).single()
            when (selected.id) {
                "high" -> high++
                "low" -> low++
            }
        }

        // Esperado 75 % / 25 %: el candidato con triple score debe salir bastante más.
        assertThat(high).isGreaterThan(low)
        assertThat(high).isGreaterThan(1300)
        assertThat(high).isLessThan(1700)
    }

    @Test
    fun `sin duplicados aunque se pida mas que el pool disponible`() {
        val candidates = (1..5).map { candidate("song_$it", it.toDouble()) }

        val selected = WeightedPoolSelector.select(
            candidates = candidates,
            random = Random(7L),
            limit = 10
        )

        assertThat(selected).hasSize(5)
        assertThat(selected.map { it.id }.toSet()).hasSize(5)
    }

    @Test
    fun `no repite artista de forma consecutiva si hay alternativa`() {
        val candidates = listOf(
            candidate("a1", 3.0, artist = "Artist X"),
            candidate("a2", 2.0, artist = "Artist X"),
            candidate("b1", 1.0, artist = "Artist Y")
        )

        repeat(20) { seed ->
            val selected = WeightedPoolSelector.select(
                candidates = candidates,
                random = Random(seed.toLong()),
                limit = 3
            )
            val artists = selected.map { it.artist }
            artists.zipWithNext().forEach { (first, second) ->
                assertThat(first).isNotEqualTo(second)
            }
        }
    }

    @Test
    fun `pool agotado devuelve lo disponible sin inventar`() {
        val candidates = listOf(
            candidate("only_a", 2.0),
            candidate("only_b", 1.0)
        )

        val selected = WeightedPoolSelector.select(
            candidates = candidates,
            random = Random(11L),
            limit = 60
        )

        assertThat(selected.map { it.id }).containsExactly("only_a", "only_b")
    }

    @Test
    fun `respeta excluidos y usa los ceros solo cuando no hay positivos`() {
        val candidates = listOf(
            candidate("wanted", 5.0),
            candidate("queued", 4.0),
            candidate("zero_a", 0.0),
            candidate("zero_b", 0.0)
        )

        val withoutPositive = WeightedPoolSelector.select(
            candidates = candidates,
            random = Random(3L),
            limit = 10,
            excludedIds = setOf("wanted", "queued")
        )

        // Sin positivos disponibles, devuelve los ceros disponibles (no inventa).
        assertThat(withoutPositive.map { it.id }).containsExactly("zero_a", "zero_b")

        val withPositive = WeightedPoolSelector.select(
            candidates = candidates,
            random = Random(3L),
            limit = 1,
            excludedIds = setOf("queued")
        )

        assertThat(withPositive.map { it.id }).containsExactly("wanted")
    }
}
