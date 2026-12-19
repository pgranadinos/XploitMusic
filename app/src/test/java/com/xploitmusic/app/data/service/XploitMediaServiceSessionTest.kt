package com.xploitmusic.app.data.service

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.domain.model.Song
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class XploitMediaServiceSessionTest {

    @Test
    fun `a) STATE_ENDED returns 0L even if positionMs is high`() {
        val result = posicionAGuardar(Player.STATE_ENDED, 150000L, 180000L)
        assertThat(result).isEqualTo(0L)
    }

    @Test
    fun `b) positionMs near end returns 0L`() {
        val result = posicionAGuardar(Player.STATE_READY, 179500L, 180000L)
        assertThat(result).isEqualTo(0L)
    }

    @Test
    fun `c) positionMs in middle returns positionMs`() {
        val result = posicionAGuardar(Player.STATE_READY, 60000L, 180000L)
        assertThat(result).isEqualTo(60000L)
    }

    @Test
    fun `d) durationMs equals 0 returns positionMs without changes`() {
        val result = posicionAGuardar(Player.STATE_READY, 60000L, 0L)
        assertThat(result).isEqualTo(60000L)
    }

    @Test
    fun `e) IDLE tras error de red con cancion cargada es ongoing`() {
        val result = shouldBeOngoing(mediaItemCount = 1, sessionClosed = false)
        assertThat(result).isTrue()
    }

    @Test
    fun `f) sesion cerrada no es ongoing`() {
        val result = shouldBeOngoing(mediaItemCount = 1, sessionClosed = true)
        assertThat(result).isFalse()
    }

    @Test
    fun `g) cola terminada no es ongoing`() {
        val result = shouldBeOngoing(mediaItemCount = 0, sessionClosed = false)
        assertThat(result).isFalse()
    }

    @Test
    fun `h) play tras error prefiere la sesion guardada que coincide`() {
        val saved = SavedPlaybackSession(
            songs = listOf(Song("song_1", "One", "Artist", "", 180L)),
            index = 0,
            positionMs = 45_000L
        )
        val current = MediaItem.Builder().setMediaId("song_1").build()

        val result = stalePlaybackSessionFor(saved, current, 0L)

        assertThat(result).isSameInstanceAs(saved)
    }

    @Test
    fun `i) play tras error acepta la sesion guardada si el player quedo vacio`() {
        val saved = SavedPlaybackSession(
            songs = listOf(Song("song_1", "One", "Artist", "", 180L)),
            index = 0,
            positionMs = 45_000L
        )

        assertThat(stalePlaybackSessionFor(saved, null, 0L)).isSameInstanceAs(saved)
    }

    @Test
    fun `j) play tras error descarta la sesion guardada de otra cancion`() {
        val saved = SavedPlaybackSession(
            songs = listOf(Song("song_1", "One", "Artist", "", 180L)),
            index = 0,
            positionMs = 45_000L
        )
        val current = MediaItem.Builder().setMediaId("song_2").build()

        val result = stalePlaybackSessionFor(saved, current, 12_000L)

        assertThat(result?.songs?.first()?.id).isEqualTo("song_2")
        assertThat(result?.positionMs).isEqualTo(12_000L)
    }

    @Test
    fun `k) play tras error sin sesion ni item no tiene nada que reanudar`() {
        assertThat(stalePlaybackSessionFor(null, null, 0L)).isNull()
    }

    @Test
    fun `l) el servicio reanuda en segundo plano sin ViewModel cuando hay espera valida`() {
        assertThat(
            shouldServiceResumePendingPlayback(
                networkType = "Wi-Fi",
                appInForeground = false,
                hasPendingNetworkResume = true,
                autoResumeBlocked = false,
                routeLost = false
            )
        ).isTrue()
    }

    @Test
    fun `m) el servicio no reanuda si la app tiene UI en primer plano`() {
        assertThat(
            shouldServiceResumePendingPlayback(
                networkType = "Wi-Fi",
                appInForeground = true,
                hasPendingNetworkResume = true,
                autoResumeBlocked = false,
                routeLost = false
            )
        ).isFalse()
    }

    @Test
    fun `n) el servicio no reanuda si sigue sin red`() {
        assertThat(
            shouldServiceResumePendingPlayback(
                networkType = "Sin red",
                appInForeground = false,
                hasPendingNetworkResume = true,
                autoResumeBlocked = false,
                routeLost = false
            )
        ).isFalse()
    }

    @Test
    fun `o) el servicio no reanuda si el usuario bloqueo o se perdio la salida`() {
        assertThat(
            shouldServiceResumePendingPlayback(
                networkType = "Wi-Fi",
                appInForeground = false,
                hasPendingNetworkResume = true,
                autoResumeBlocked = true,
                routeLost = false
            )
        ).isFalse()
        assertThat(
            shouldServiceResumePendingPlayback(
                networkType = "Wi-Fi",
                appInForeground = false,
                hasPendingNetworkResume = true,
                autoResumeBlocked = false,
                routeLost = true
            )
        ).isFalse()
    }

}
