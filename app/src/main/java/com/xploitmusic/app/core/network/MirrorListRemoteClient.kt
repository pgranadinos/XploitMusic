package com.xploitmusic.app.core.network

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class MirrorListRemoteClient(
    private val client: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    suspend fun fetch(url: String): String? = withContext(ioDispatcher) {
        if (!url.startsWith("https://")) return@withContext null

        val request = try {
            Request.Builder().url(url).build()
        } catch (_: Exception) {
            return@withContext null
        }

        val remoteClient = client.newBuilder()
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        try {
            remoteClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body ?: return@withContext null
                if (body.contentLength() > MAX_BODY_BYTES) return@withContext null

                val source = body.source()
                if (source.request(MAX_BODY_BYTES + 1)) return@withContext null

                body.string()
            }
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 5L
        const val MAX_BODY_BYTES = 64L * 1024L
    }
}
