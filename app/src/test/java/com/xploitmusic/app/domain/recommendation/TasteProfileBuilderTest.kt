package com.xploitmusic.app.domain.recommendation

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.local.entity.TasteSignalEntity
import org.junit.Test

class TasteProfileBuilderTest {

    private companion object {
        const val DAY_MS = 24L * 60L * 60L * 1000L
        const val NOW = 1_700_000_000_000L
    }

    private fun signal(
        songId: String?,
        type: String,
        occurredAt: Long,
        genre: String? = null
    ) = TasteSignalEntity(
        songId = songId,
        type = type,
        occurredAt = occurredAt,
        genre = genre,
        originalTag = genre
    )

    @Test
    fun `suma los pesos por cancion y por genero`() {
        val profile = TasteProfileBuilder.build(
            listOf(
                signal("song_1", "COMPLETE_PLAY", NOW - DAY_MS, "Pop"),
                signal("song_1", "FAVORITE", NOW - 2 * DAY_MS, "Pop"),
                signal("song_1", "EARLY_SKIP", NOW - 3 * DAY_MS, "Rock"),
                signal("song_2", "SEARCH_CLICK", NOW - 4 * DAY_MS, "Pop")
            ),
            now = NOW
        )

        // 2.5 (completa) + 5.0 (favorito) - 2.0 (salto) = 5.5
        assertThat(profile.songWeights["song_1"]).isWithin(1e-9).of(5.5)
        assertThat(profile.songWeights["song_2"]).isWithin(1e-9).of(1.0)
        // Pop: 2.5 + 5.0 + (1.0 x2 por búsqueda) = 9.5; Rock: -2.0
        assertThat(profile.genreWeights[TasteGenre.POP]).isWithin(1e-9).of(9.5)
        assertThat(profile.genreWeights[TasteGenre.ROCK]).isWithin(1e-9).of(-2.0)
    }

    @Test
    fun `el genero de una busqueda pesa el doble`() {
        val profile = TasteProfileBuilder.build(
            listOf(
                signal("song_1", "SEARCH_CLICK", NOW - DAY_MS, "Pop"),
                signal("song_1", "FAVORITE", NOW - 2 * DAY_MS, "Pop")
            ),
            now = NOW
        )

        // Canción: 1.0 + 5.0 = 6.0
        assertThat(profile.songWeights["song_1"]).isWithin(1e-9).of(6.0)
        // Género: (1.0 x2) + 5.0 = 7.0
        assertThat(profile.genreWeights[TasteGenre.POP]).isWithin(1e-9).of(7.0)
    }

    @Test
    fun `tres saltos en catorce dias producen LOW_AFFINITY`() {
        val profile = TasteProfileBuilder.build(
            listOf(
                signal("song_3", "EARLY_SKIP", NOW - 1 * DAY_MS, "Pop"),
                signal("song_3", "EARLY_SKIP", NOW - 2 * DAY_MS, "Pop"),
                signal("song_3", "EARLY_SKIP", NOW - 3 * DAY_MS, "Pop"),
                signal("song_4", "EARLY_SKIP", NOW - 1 * DAY_MS, "Rock"),
                signal("song_4", "EARLY_SKIP", NOW - 2 * DAY_MS, "Rock"),
                signal("song_5", "EARLY_SKIP", NOW - 20 * DAY_MS, "Salsa")
            ),
            now = NOW
        )

        assertThat(profile.discardStates["song_3"]).isEqualTo(DiscardState.LOW_AFFINITY)
        assertThat(profile.discardStates["song_4"]).isEqualTo(DiscardState.COOLDOWN)
        assertThat(profile.discardStates["song_5"]).isEqualTo(DiscardState.NONE)
    }

    @Test
    fun `busqueda completa playlist y favorito devuelven el tema al ranking`() {
        val profile = TasteProfileBuilder.build(
            listOf(
                signal("s_search", "EARLY_SKIP", NOW - 3 * DAY_MS, "Pop"),
                signal("s_search", "EARLY_SKIP", NOW - 2 * DAY_MS, "Pop"),
                signal("s_search", "EARLY_SKIP", NOW - 1 * DAY_MS, "Pop"),
                signal("s_search", "SEARCH_CLICK", NOW - 60_000L, "Pop"),

                signal("s_complete", "EARLY_SKIP", NOW - 3 * DAY_MS, "Pop"),
                signal("s_complete", "EARLY_SKIP", NOW - 2 * DAY_MS, "Pop"),
                signal("s_complete", "EARLY_SKIP", NOW - 1 * DAY_MS, "Pop"),
                signal("s_complete", "COMPLETE_PLAY", NOW - 60_000L, "Pop"),

                signal("s_playlist", "EARLY_SKIP", NOW - 3 * DAY_MS, "Pop"),
                signal("s_playlist", "EARLY_SKIP", NOW - 2 * DAY_MS, "Pop"),
                signal("s_playlist", "EARLY_SKIP", NOW - 1 * DAY_MS, "Pop"),
                signal("s_playlist", "PLAYLIST_ADD", NOW - 60_000L, "Pop"),

                signal("s_favorite", "EARLY_SKIP", NOW - 3 * DAY_MS, "Pop"),
                signal("s_favorite", "EARLY_SKIP", NOW - 2 * DAY_MS, "Pop"),
                signal("s_favorite", "EARLY_SKIP", NOW - 1 * DAY_MS, "Pop"),
                signal("s_favorite", "FAVORITE", NOW - 60_000L, "Pop"),

                // La descarga no devuelve al ranking (TasteSignalPolicy.clearsDiscard = false).
                signal("s_download", "EARLY_SKIP", NOW - 3 * DAY_MS, "Pop"),
                signal("s_download", "EARLY_SKIP", NOW - 2 * DAY_MS, "Pop"),
                signal("s_download", "EARLY_SKIP", NOW - 1 * DAY_MS, "Pop"),
                signal("s_download", "DOWNLOAD", NOW - 60_000L, "Pop")
            ),
            now = NOW
        )

        assertThat(profile.discardStates["s_search"]).isEqualTo(DiscardState.NONE)
        assertThat(profile.discardStates["s_complete"]).isEqualTo(DiscardState.NONE)
        assertThat(profile.discardStates["s_playlist"]).isEqualTo(DiscardState.NONE)
        assertThat(profile.discardStates["s_favorite"]).isEqualTo(DiscardState.NONE)
        assertThat(profile.discardStates["s_download"]).isEqualTo(DiscardState.LOW_AFFINITY)
    }

    @Test
    fun `los eventos de mas de 365 dias se ignoran`() {
        val profile = TasteProfileBuilder.build(
            listOf(
                signal("old", "COMPLETE_PLAY", NOW - 400 * DAY_MS, "Pop"),
                signal("old", "EARLY_SKIP", NOW - 401 * DAY_MS, "Pop"),
                signal("old", "EARLY_SKIP", NOW - 402 * DAY_MS, "Pop"),
                signal("old", "EARLY_SKIP", NOW - 403 * DAY_MS, "Pop"),
                signal("fresh", "COMPLETE_PLAY", NOW - 10 * DAY_MS, "Rock")
            ),
            now = NOW
        )

        assertThat(profile.songWeights).doesNotContainKey("old")
        assertThat(profile.genreWeights).doesNotContainKey(TasteGenre.POP)
        // Sin saltos recientes no se registra estado de descarte para la canción.
        assertThat(profile.discardStates["old"]).isNull()
        assertThat(profile.isExcluded("old")).isFalse()
        assertThat(profile.songWeights["fresh"]).isWithin(1e-9).of(2.5)
        assertThat(profile.genreWeights[TasteGenre.ROCK]).isWithin(1e-9).of(2.5)
    }
}
