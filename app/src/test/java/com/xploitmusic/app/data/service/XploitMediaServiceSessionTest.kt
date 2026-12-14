package com.xploitmusic.app.data.service

import androidx.media3.common.Player
import com.google.common.truth.Truth.assertThat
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
    fun `e) IDLE sin error con cola cargada es ongoing`() {
        val result = shouldBeOngoing(mediaItemCount = 1, sessionClosed = false)
        assertThat(result).isTrue()
    }

    @Test
    fun `K1 - error de red con reproduccion detenida no es ongoing`() {
        val result = shouldBeOngoing(
            mediaItemCount = 1,
            sessionClosed = false,
            playbackState = Player.STATE_IDLE,
            playWhenReady = false,
            playerError = true
        )
        assertThat(result).isFalse()
    }

    @Test
    fun `K1b - error IDLE con playWhenReady true no es ongoing`() {
        val result = shouldBeOngoing(
            mediaItemCount = 2,
            sessionClosed = false,
            playbackState = Player.STATE_IDLE,
            playWhenReady = true,
            playerError = true
        )
        assertThat(result).isFalse()
    }

    @Test
    fun `K2 - BUFFERING tras play con error limpio es ongoing`() {
        val result = shouldBeOngoing(
            mediaItemCount = 2,
            sessionClosed = false,
            playbackState = Player.STATE_BUFFERING,
            playWhenReady = true,
            playerError = false
        )
        assertThat(result).isTrue()
    }

    @Test
    fun `K2 - tras play con error limpio vuelve a ser ongoing`() {
        val result = shouldBeOngoing(
            mediaItemCount = 1,
            sessionClosed = false,
            playbackState = Player.STATE_IDLE,
            playWhenReady = true,
            playerError = false
        )
        assertThat(result).isTrue()
    }

    @Test
    fun `K3 - pausa normal no cambia`() {
        val result = shouldBeOngoing(
            mediaItemCount = 1,
            sessionClosed = false,
            playbackState = Player.STATE_READY,
            playWhenReady = false,
            playerError = false
        )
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
    fun `shouldKeepForeground - sin ongoing, sin startInForeground y sin keepFlag → false`() {
        val result = shouldKeepForeground(
            isOngoing = false,
            startInForegroundRequired = false,
            keepFlag = false
        )
        assertThat(result).isFalse()
    }

    @Test
    fun `shouldKeepForeground - keepFlag=true → true`() {
        val result = shouldKeepForeground(
            isOngoing = false,
            startInForegroundRequired = false,
            keepFlag = true
        )
        assertThat(result).isTrue()
    }
}
