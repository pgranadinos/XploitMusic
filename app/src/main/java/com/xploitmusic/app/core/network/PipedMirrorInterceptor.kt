package com.xploitmusic.app.core.network

import android.util.Log
import com.google.gson.stream.MalformedJsonException
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/**
 * OkHttp Interceptor que proporciona fallback automático entre múltiples
 * instancias públicas de Piped.
 *
 * Reglas:
 * - Un 2xx solo se acepta si el cuerpo es JSON. Varios mirrors "caídos"
 *   responden 200 con texto plano ("Service has been shutdown"); aceptarlos
 *   hacía que Gson fallara con `Use JsonReader.setLenient(true)...`.
 * - Un error JSON (5xx con `{"error": ...}`) es una respuesta legítima de
 *   Piped (contenido restringido, vídeo no disponible): se devuelve tal cual
 *   para que la capa de proveedor la clasifique, en vez de probar otro mirror.
 * - Los mirrors que fallan se marcan no saludables durante [MirrorHealth]
 *   para no repetir timeouts en cada reproducción.
 */
class PipedMirrorInterceptor internal constructor(
    private val health: MirrorHealth = MirrorHealth(),
    private val mirrors: () -> List<String> = { PIPED_MIRRORS },
    private val initialHost: String = ""
) : Interceptor {

    companion object {
        private const val TAG = "PipedMirrorInterceptor"

        // Lista de mirrors públicos de Piped — ordenados de más confiable a menos.
        // Verificados el 2026-12-02: los dos primeros responden JSON; los dos
        // últimos quedan como reserva y el circuit breaker los salta si fallan.
        val PIPED_MIRRORS = listOf(
            "api.piped.private.coffee",       // ✅ Verificado — JSON
            "pipedapi.ducks.party",           // ✅ Verificado — JSON
            "pipedapi.adminforge.de",         // ⚠️ Reserva — 410 al 2026-12-02
            "pipedapi.kavin.rocks"            // ⚠️ Reserva — 403 Cloudflare
        )

        // El host "primario" configurado en NetworkModule
        val PRIMARY_HOST = PIPED_MIRRORS[0]
    }

    private val mirrorHealth: MirrorHealth = health

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()

        // Solo actuar en requests hacia los mirrors de Piped
        if (!isPipedRequest(originalRequest)) {
            return chain.proceed(originalRequest)
        }

        val mirrorsToTry = mirrorsInPriorityOrder()
        var lastException: Exception? = null
        var sawAnyHttpResponse = false

        for ((index, mirror) in mirrorsToTry.withIndex()) {
            val mirrorRequest = originalRequest.newBuilder()
                .url(
                    originalRequest.url.newBuilder()
                        .host(mirror)
                        .build()
                )
                .build()

            try {
                val response = chain.proceed(mirrorRequest)
                sawAnyHttpResponse = true

                if (response.isSuccessful && isJsonBody(response)) {
                    mirrorHealth.markHealthy(mirror)
                    if (index > 0) {
                        Log.d(TAG, "✅ Piped fallback exitoso: $mirror (intento ${index + 1})")
                    }
                    return response
                }

                // Respuesta JSON con error HTTP: es una respuesta real de Piped
                // (contenido restringido, vídeo no disponible...). No es un
                // mirror caído, así que se devuelve para clasificarla arriba.
                if (!response.isSuccessful && isJsonBody(response)) {
                    Log.d(TAG, "Mirror $mirror — HTTP ${response.code} JSON, se devuelve sin fallback.")
                    return response
                }

                // Códigos que indican fallo del mirror (rate limit, bloqueo, error servidor)
                // o cuerpo no-JSON → probar el siguiente mirror
                val shouldFallback = response.code in 400..403   // 400,401,402,403: acceso bloqueado
                    || response.code == 429                      // 429: rate limited
                    || response.code in 500..599                 // 5xx: error de servidor
                    || response.isSuccessful                     // 2xx con cuerpo no-JSON

                if (shouldFallback) {
                    Log.w(
                        TAG,
                        "⚠️ Mirror $mirror devolvió HTTP ${response.code} " +
                            "(Content-Type: ${response.header("Content-Type")}), probando siguiente..."
                    )
                    mirrorHealth.markUnhealthy(mirror)
                    response.close()
                    continue
                }

                // Para otros errores (404, etc.), no tiene sentido cambiar de mirror
                Log.d(TAG, "Mirror $mirror — HTTP ${response.code}, no se hace fallback.")
                return response

            } catch (e: Exception) {
                Log.w(TAG, "⚠️ Mirror $mirror falló con excepción: ${e.message}, probando siguiente...")
                mirrorHealth.markUnhealthy(mirror)
                lastException = e
            }
        }

        val videoId = originalRequest.url.pathSegments.lastOrNull()
        val attempted = mirrorsToTry.joinToString(", ")

        // Hubo respuestas HTTP pero ninguna utilizable: el fallo es del contenido
        // o de los mirrors, no de la red del usuario. Se reporta como JSON roto
        // para que el reproductor salte en vez de pausar esperando conexión.
        if (sawAnyHttpResponse) {
            throw MalformedJsonException(
                "[PipedMirror] Ningún mirror devolvió JSON válido para $videoId. " +
                    "Intentados: $attempted"
            )
        }

        // Ninguna respuesta HTTP: sí es un problema de red real.
        if (lastException != null) {
            throw IOException(
                "[PipedMirror] Todos los mirrors fallaron para $videoId. " +
                    "Causa original: ${lastException!!.message}",
                lastException
            )
        }

        // último recurso: reenviar con el mirror primario (puede resultar en respuesta de error)
        return chain.proceed(originalRequest.newBuilder()
            .url(originalRequest.url.newBuilder().host(PRIMARY_HOST).build())
            .build()
        )
    }

    /**
     * Solo mirrors saludables. Si todos están bloqueados se prueba únicamente
     * el primario: un único intento barato sirve para detectar que el servicio
     * volvió, sin repetir la espera completa en cada reproducción.
     */
    private fun mirrorsInPriorityOrder(): List<String> {
        val configured = mirrors().mapNotNull { MirrorListParser.normalize(it) }
        val healthy = configured.filter { mirrorHealth.isHealthy(it) }
        if (healthy.isNotEmpty()) return healthy
        val fallback = PIPED_MIRRORS.filter { mirrorHealth.isHealthy(it) }
        return fallback.ifEmpty { PIPED_MIRRORS }
    }

    private fun isJsonBody(response: Response): Boolean {
        val contentType = response.header("Content-Type").orEmpty().lowercase()
        if (contentType.contains("json")) return true
        if (response.body == null) return false
        return try {
            val head = response.peekBody(64).string().trimStart()
            head.startsWith("{") || head.startsWith("[")
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo inspeccionar el cuerpo: ${e.message}")
            false
        }
    }

    private fun isPipedRequest(request: Request): Boolean {
        val host = request.url.host
        if (initialHost.isNotBlank() && host == initialHost) return true
        return mirrorsInPriorityOrder().contains(host)
    }
}
