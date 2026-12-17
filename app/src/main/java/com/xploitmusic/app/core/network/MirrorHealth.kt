package com.xploitmusic.app.core.network

import java.util.concurrent.ConcurrentHashMap

/**
 * Registro en memoria de mirrors temporalmente no saludables.
 *
 * Evita que cada reproducción vuelva a pagar el tiempo de espera de hosts que
 * ya sabemos que están caídos (timeouts de hasta 3 s cada uno). El estado es de
 * proceso: se reinicia al abrir la app.
 */
internal class MirrorHealth(
    private val unhealthyDurationMs: Long = DEFAULT_UNHEALTHY_DURATION_MS,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val blockedUntilMs = ConcurrentHashMap<String, Long>()

    fun isHealthy(host: String): Boolean =
        (blockedUntilMs[host] ?: 0L) <= now()

    fun markUnhealthy(host: String) {
        blockedUntilMs[host] = now() + unhealthyDurationMs
    }

    fun markHealthy(host: String) {
        blockedUntilMs.remove(host)
    }

    fun clear() {
        blockedUntilMs.clear()
    }

    companion object {
        const val DEFAULT_UNHEALTHY_DURATION_MS = 10 * 60 * 1000L
    }
}
