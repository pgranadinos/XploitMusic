package com.xploitmusic.app.presentation.player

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
class NetworkErrorClassifierSeamTest {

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
    fun `403 se clasifica como HTTP_403`() {
        assertThat(
            NetworkErrorClassifier.classifyStreamFailure(badHttpWith(403), "Source error")
        ).isEqualTo(StreamFailureKind.HTTP_403)
    }

    @Test
    fun `404 con 2004 se clasifica como NETWORK`() {
        assertThat(
            NetworkErrorClassifier.classifyStreamFailure(badHttpWith(404), "Source error")
        ).isEqualTo(StreamFailureKind.NETWORK)
    }

    @Test
    fun `IOException se clasifica como NETWORK`() {
        assertThat(
            NetworkErrorClassifier.classifyStreamFailure(IOException("Broken pipe"), null)
        ).isEqualTo(StreamFailureKind.NETWORK)
    }

    @Test
    fun `error no relacionado se clasifica como OTHER`() {
        assertThat(
            NetworkErrorClassifier.classifyStreamFailure(
                IllegalStateException("otra cosa"),
                "otra cosa"
            )
        ).isEqualTo(StreamFailureKind.OTHER)
    }
}
