package com.xploitmusic.app.presentation.player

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
class NetworkErrorClassifierHttp403Test {

    private fun badHttpWith(responseCode: Int): PlaybackException {
        val cause = HttpDataSource.InvalidResponseCodeException(
            responseCode,
            "HTTP $responseCode",
            null,
            emptyMap(),
            DataSpec.Builder().setUri(android.net.Uri.parse("https://example.com/audio")).build(),
            ByteArray(0)
        )
        return PlaybackException(
            "Source error",
            cause,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        )
    }

    @Test
    fun `2004 con causa 403 no es error de red`() {
        assertThat(NetworkErrorClassifier.isNetworkError(badHttpWith(403))).isFalse()
    }

    @Test
    fun `2004 con causa 404 sigue siendo error de red`() {
        assertThat(NetworkErrorClassifier.isNetworkError(badHttpWith(404))).isTrue()
    }

    @Test
    fun `IOException sin respuesta HTTP sigue siendo error de red`() {
        assertThat(
            NetworkErrorClassifier.isNetworkError(IOException("Broken pipe"))
        ).isTrue()
    }
}
