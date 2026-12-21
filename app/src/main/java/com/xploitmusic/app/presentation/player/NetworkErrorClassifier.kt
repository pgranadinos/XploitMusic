package com.xploitmusic.app.presentation.player

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import com.xploitmusic.app.domain.provider.ProviderError
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

enum class StreamFailureKind { NETWORK, HTTP_403, OTHER }

object NetworkErrorClassifier {
    fun isNetworkError(throwable: Throwable?, textFallback: String? = null): Boolean {
        if (throwable != null) {
            if (throwable is ProviderError.NetworkIssue ||
                throwable is UnknownHostException ||
                throwable is SocketTimeoutException ||
                throwable is IOException) {
                return true
            }
            if (throwable is PlaybackException &&
                throwable.errorCode in setOf(
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                )
            ) {
                if (throwable.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
                    isHttp403(throwable)
                ) {
                    return false
                }
                return true
            }
        }
        if (!textFallback.isNullOrBlank()) {
            val lower = textFallback.lowercase()
            return lower.contains("no se pudo resolver") ||
                   lower.contains("unable to resolve host") ||
                   lower.contains("network or timeout") ||
                   lower.contains("sin conexión")
        }
        return false
    }

    /** True solo si la cadena de causas contiene un HTTP 403 de Media3. */
    fun isHttp403(throwable: Throwable?): Boolean {
        var cause = throwable
        while (cause != null) {
            if (cause is HttpDataSource.InvalidResponseCodeException &&
                cause.responseCode == 403
            ) {
                return true
            }
            cause = cause.cause
        }
        return false
    }

    fun classifyStreamFailure(throwable: Throwable?, message: String?): StreamFailureKind {
        if (throwable is PlaybackException &&
            throwable.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
            isHttp403(throwable)
        ) {
            return StreamFailureKind.HTTP_403
        }
        return if (isNetworkError(throwable, message)) {
            StreamFailureKind.NETWORK
        } else {
            StreamFailureKind.OTHER
        }
    }
}
