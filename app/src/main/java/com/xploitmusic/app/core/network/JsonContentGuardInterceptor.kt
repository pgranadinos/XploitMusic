package com.xploitmusic.app.core.network

import android.util.Log
import com.google.gson.stream.MalformedJsonException
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Rechaza respuestas 2xx cuyo cuerpo no es JSON.
 *
 * Varias instancias públicas (Invidious, BFF) responden 200 con texto plano
 * tipo "Invidious has shutdown". Sin este guard, Gson intenta parsear ese
 * texto y el usuario ve:
 * `Use JsonReader.setLenient(true) to accept malformed JSON at line 1 column 1 path $`.
 *
 * Se lanza [MalformedJsonException] a propósito: `mapToProviderError` la
 * clasifica como FatalError (saltar canción) en vez de NetworkIssue (pausar
 * esperando conexión).
 */
class JsonContentGuardInterceptor(
    private val label: String
) : Interceptor {

    companion object {
        private const val TAG = "JsonContentGuard"
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())

        if (!response.isSuccessful) return response
        if (isJsonBody(response)) return response

        val contentType = response.header("Content-Type").orEmpty()
        Log.w(TAG, "Respuesta no-JSON de $label (Content-Type: $contentType). Se descarta.")
        response.close()
        throw MalformedJsonException(
            "Non-JSON response from $label (Content-Type: ${contentType.ifBlank { "desconocido" }})"
        )
    }

    private fun isJsonBody(response: Response): Boolean {
        val contentType = response.header("Content-Type").orEmpty().lowercase()
        if (contentType.contains("json")) return true
        if (response.body == null) return false
        return try {
            val head = response.peekBody(64).string().trimStart()
            head.startsWith("{") || head.startsWith("[")
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo inspeccionar el cuerpo de $label: ${e.message}")
            false
        }
    }
}
