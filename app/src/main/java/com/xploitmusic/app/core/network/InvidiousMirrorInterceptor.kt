package com.xploitmusic.app.core.network

import okhttp3.Interceptor
import okhttp3.Response

class InvidiousMirrorInterceptor internal constructor(
    private val mirrors: () -> List<String>,
    private val initialHost: String = "",
    private val health: MirrorHealth = MirrorHealth()
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val configured = mirrors()
        val active = configured
            .filter { health.isHealthy(it) }
            .ifEmpty { listOf(DEFAULT_HOST) }
        val mirror = active.first()

        val currentHost = original.url.host
        val shouldRewrite = (initialHost.isNotBlank() && currentHost == initialHost) ||
            active.contains(currentHost)
        if (!shouldRewrite) return chain.proceed(original)

        val rewritten = original.newBuilder()
            .url(original.url.newBuilder().host(mirror).build())
            .build()

        return try {
            val response = chain.proceed(rewritten)
            if (response.isSuccessful && isJsonBody(response)) {
                health.markHealthy(mirror)
            } else {
                health.markUnhealthy(mirror)
            }
            response
        } catch (error: Exception) {
            health.markUnhealthy(mirror)
            throw error
        }
    }

    private fun isJsonBody(response: Response): Boolean {
        val contentType = response.header("Content-Type").orEmpty().lowercase()
        if (contentType.contains("json")) return true
        return try {
            val head = response.peekBody(64).string().trimStart()
            head.startsWith("{") || head.startsWith("[")
        } catch (_: Exception) {
            false
        }
    }

    private companion object {
        const val DEFAULT_HOST = "invidious.projectsegfau.lt"
    }
}
