package com.xploitmusic.app.data.service

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackgroundPlaybackNavigatorRoutingTest {

    private fun badHttpWith(responseCode: Int): PlaybackException {
        val cause = HttpDataSource.InvalidResponseCodeException(
            responseCode,
            "HTTP $responseCode",
            null,
            emptyMap(),
            DataSpec.Builder().setUri(Uri.parse("https://example.com/audio")).build(),
            ByteArray(0)
        )
        return PlaybackException(
            "Source error",
            cause,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        )
    }

    @Test
    fun `403 se enruta como NetworkError con origen 403`() {
        val error = badHttpWith(403)

        val result = failureToResolveResult(error, "Source error")

        assertThat(result).isInstanceOf(ResolveResult.NetworkError::class.java)
        assertThat(networkFailureOrigin(error)).isEqualTo("origen=fallo-stream-403")
    }

    @Test
    fun `error de red se enruta como NetworkError con origen red`() {
        val error = IOException("Broken pipe")

        val result = failureToResolveResult(error, error.message)

        assertThat(result).isInstanceOf(ResolveResult.NetworkError::class.java)
        assertThat(networkFailureOrigin(error)).isEqualTo("origen=fallo-red-resolver")
    }

    @Test
    fun `error no relacionado se enruta como Unplayable`() {
        val error = IllegalStateException("otra cosa")

        val result = failureToResolveResult(error, error.message)

        assertThat(result).isInstanceOf(ResolveResult.Unplayable::class.java)
    }
}
