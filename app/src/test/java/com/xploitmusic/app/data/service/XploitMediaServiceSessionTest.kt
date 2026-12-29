package com.xploitmusic.app.data.service

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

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

    @Test
    fun `shouldForceForegroundOnIdle - no ongoing con keepFlag en IDLE → true`() {
        assertThat(
            shouldForceForegroundOnIdle(
                isOngoing = false,
                keepFlag = true,
                playbackState = Player.STATE_IDLE
            )
        ).isTrue()
    }

    @Test
    fun `shouldForceForegroundOnIdle - no ongoing sin keepFlag en IDLE → false`() {
        assertThat(
            shouldForceForegroundOnIdle(
                isOngoing = false,
                keepFlag = false,
                playbackState = Player.STATE_IDLE
            )
        ).isFalse()
    }

    @Test
    fun `shouldForceForegroundOnIdle - ongoing en IDLE → true`() {
        assertThat(
            shouldForceForegroundOnIdle(
                isOngoing = true,
                keepFlag = false,
                playbackState = Player.STATE_IDLE
            )
        ).isTrue()
    }

    @Test
    fun `shouldForceForegroundOnIdle - keepFlag en READY → false`() {
        assertThat(
            shouldForceForegroundOnIdle(
                isOngoing = false,
                keepFlag = true,
                playbackState = Player.STATE_READY
            )
        ).isFalse()
    }

    @Test
    fun `retry 403 tras onTaskRemoved`() {
        assertThat(shouldRetryCurrentSongOn403(true, badHttp403())).isTrue()
    }

    @Test
    fun `no retry 403 sin onTaskRemoved`() {
        assertThat(shouldRetryCurrentSongOn403(false, badHttp403())).isFalse()
    }

    @Test
    fun `no retry no-403 tras onTaskRemoved`() {
        assertThat(shouldRetryCurrentSongOn403(true, IOException("sin respuesta HTTP"))).isFalse()
    }

    @Test
    fun `al volver a foreground se desactiva el reintento 403 de background`() {
        val error = badHttp403()
        var taskRemoved = true

        assertThat(shouldRetryCurrentSongOn403(taskRemoved, error)).isTrue()

        if (shouldResetTaskRemovedOnForeground(taskRemoved)) {
            taskRemoved = false
        }

        assertThat(taskRemoved).isFalse()
        assertThat(shouldRetryCurrentSongOn403(taskRemoved, error)).isFalse()
    }

    @Test
    fun `IDLE con error de red y pista en cola mantiene ongoing`() {
        val result = shouldStayOngoingOnNetworkPause(
            mediaItemCount = 1,
            sessionClosed = false,
            playbackState = Player.STATE_IDLE,
            playerErrorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        )
        assertThat(result).isTrue()
    }

    @Test
    fun `IDLE con error de red con timeout mantiene ongoing`() {
        val result = shouldStayOngoingOnNetworkPause(
            mediaItemCount = 1,
            sessionClosed = false,
            playbackState = Player.STATE_IDLE,
            playerErrorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        )
        assertThat(result).isTrue()
    }

    @Test
    fun `IDLE sin error no cambia la decisión`() {
        val result = shouldStayOngoingOnNetworkPause(
            mediaItemCount = 1,
            sessionClosed = false,
            playbackState = Player.STATE_IDLE,
            playerErrorCode = null
        )
        assertThat(result).isFalse()
    }

    @Test
    fun `IDLE con error no de red no mantiene ongoing`() {
        val result = shouldStayOngoingOnNetworkPause(
            mediaItemCount = 1,
            sessionClosed = false,
            playbackState = Player.STATE_IDLE,
            playerErrorCode = 1001 // código no-red
        )
        assertThat(result).isFalse()
    }

    @Test
    fun `sesion cerrada o sin pistas no mantiene ongoing`() {
        val result = shouldStayOngoingOnNetworkPause(
            mediaItemCount = 0,
            sessionClosed = true,
            playbackState = Player.STATE_IDLE,
            playerErrorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        )
        assertThat(result).isFalse()
    }

    @Test
    fun `READY con error de red no se trata aquí`() {
        val result = shouldStayOngoingOnNetworkPause(
            mediaItemCount = 1,
            sessionClosed = false,
            playbackState = Player.STATE_READY,
            playerErrorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        )
        assertThat(result).isFalse()
    }

    @Test
    fun `notif play a) red 2001 con playWhenReady true reanuda`() {
        val result = shouldResumeFromNotificationPlayPause(
            isNotificationController = true,
            isKeyDownPlayPause = true,
            playbackState = Player.STATE_IDLE,
            mediaItemCount = 1,
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            playWhenReady = true
        )
        assertThat(result).isTrue()
    }

    @Test
    fun `notif play b) timeout 2002 con playWhenReady true reanuda`() {
        val result = shouldResumeFromNotificationPlayPause(
            isNotificationController = true,
            isKeyDownPlayPause = true,
            playbackState = Player.STATE_IDLE,
            mediaItemCount = 1,
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            playWhenReady = true
        )
        assertThat(result).isTrue()
    }

    @Test
    fun `notif play c) guarda no es controlador de notificacion`() {
        val result = shouldResumeFromNotificationPlayPause(
            isNotificationController = false,
            isKeyDownPlayPause = true,
            playbackState = Player.STATE_IDLE,
            mediaItemCount = 1,
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            playWhenReady = true
        )
        assertThat(result).isFalse()
    }

    @Test
    fun `notif play d) guarda error 1001 no es de red`() {
        val result = shouldResumeFromNotificationPlayPause(
            isNotificationController = true,
            isKeyDownPlayPause = true,
            playbackState = Player.STATE_IDLE,
            mediaItemCount = 1,
            errorCode = 1001,
            playWhenReady = true
        )
        assertThat(result).isFalse()
    }

    @Test
    fun `notif play e) guarda READY no es IDLE`() {
        val result = shouldResumeFromNotificationPlayPause(
            isNotificationController = true,
            isKeyDownPlayPause = true,
            playbackState = Player.STATE_READY,
            mediaItemCount = 1,
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            playWhenReady = true
        )
        assertThat(result).isFalse()
    }

    @Test
    fun `notif play f) guarda sin pistas en cola`() {
        val result = shouldResumeFromNotificationPlayPause(
            isNotificationController = true,
            isKeyDownPlayPause = true,
            playbackState = Player.STATE_IDLE,
            mediaItemCount = 0,
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            playWhenReady = true
        )
        assertThat(result).isFalse()
    }

    @Test
    fun `notif play g) guarda KEYCODE_MEDIA_PAUSE no intercepta`() {
        val result = shouldResumeFromNotificationPlayPause(
            isNotificationController = true,
            isKeyDownPlayPause = false,
            playbackState = Player.STATE_IDLE,
            mediaItemCount = 1,
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            playWhenReady = true
        )
        assertThat(result).isFalse()
    }

    @Test
    fun `notif play h) guarda playWhenReady false no intercepta`() {
        val result = shouldResumeFromNotificationPlayPause(
            isNotificationController = true,
            isKeyDownPlayPause = true,
            playbackState = Player.STATE_IDLE,
            mediaItemCount = 1,
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            playWhenReady = false
        )
        assertThat(result).isFalse()
    }

    private fun badHttp403(): PlaybackException {
        val cause = HttpDataSource.InvalidResponseCodeException(
            403,
            "HTTP 403",
            null,
            emptyMap(),
            DataSpec.Builder()
                .setUri(android.net.Uri.parse("https://example.com/audio"))
                .build(),
            ByteArray(0)
        )
        return PlaybackException(
            "Source error",
            cause,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        )
    }
}
