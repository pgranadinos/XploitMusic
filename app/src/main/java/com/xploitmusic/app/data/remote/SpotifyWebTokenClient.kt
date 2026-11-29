package com.xploitmusic.app.data.remote

import android.util.Log
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

/** Token de usuario obtenido de la sesión web de Spotify. */
data class SpotifyWebToken(
    val accessToken: String,
    val expiresAt: Long
)

/** La cookie existe pero todavía corresponde a un visitante anónimo: falta iniciar sesión. */
class SpotifyWebSessionNotReady(message: String) : IllegalStateException(message)

/** El token de la sesión web caducó y hay que volver a abrir el reproductor para renovarlo. */
class SpotifyWebSessionExpired :
    IllegalStateException("Tu sesión de Spotify caducó. Entra otra vez para renovarla.")

/**
 * Lee la respuesta de `open.spotify.com/get_access_token`.
 *
 * Sin dependencias de Android a propósito: se puede probar con JUnit.
 */
object SpotifyWebTokenParser {

    /** Si Spotify no manda caducidad, se asume el margen habitual del reproductor web. */
    private const val DEFAULT_TTL_MS = 50 * 60 * 1000L

    /**
     * Respuesta típica:
     * `{"clientId":"…","accessToken":"BQ…","accessTokenExpirationTimestampMs":1764…,"isAnonymous":false}`
     *
     * Devuelve null si el token es anónimo (aún no hay sesión iniciada) o si falta el token.
     */
    fun parse(json: String): SpotifyWebToken? {
        val root = runCatching {
            JsonParser().parse(json).takeIf { it.isJsonObject }?.asJsonObject
        }.getOrNull() ?: return null

        if (root.get("isAnonymous").asBooleanOrNull() == true) return null

        val accessToken = root.get("accessToken").asStringOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val expiresAt = root.get("accessTokenExpirationTimestampMs").asLongOrNull()
            ?.takeIf { it > 0 }
            ?: (System.currentTimeMillis() + DEFAULT_TTL_MS)

        return SpotifyWebToken(accessToken = accessToken, expiresAt = expiresAt)
    }

    private fun JsonElement?.asStringOrNull(): String? =
        this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonElement?.asLongOrNull(): Long? =
        this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong

    private fun JsonElement?.asBooleanOrNull(): Boolean? =
        this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean
}

/**
 * Convierte la cookie `sp_dc` (la que deja el login de Spotify en el WebView) en un token de
 * usuario válido para `api.spotify.com`.
 *
 * Es el mismo token que usa el reproductor web de Spotify: sirve para leer las playlists del
 * usuario, incluidas las privadas, sin depender del modo desarrollo de la Web API.
 */
@Singleton
class SpotifyWebTokenClient @Inject constructor(
    private val okHttpClient: OkHttpClient
) {

    suspend fun fetchToken(
        spDc: String,
        totp: String? = null
    ): Result<SpotifyWebToken> = withContext(Dispatchers.IO) {
        runCatching {
            val url = if (totp.isNullOrBlank()) TOKEN_URL else "$TOKEN_URL&totp=$totp"
            val request = Request.Builder()
                .url(url)
                .header("Cookie", "sp_dc=$spDc")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("App-Platform", "WebPlayer")
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException(
                        when (response.code) {
                            401, 403 ->
                                "Spotify todavía no reconoce la sesión. Inicia sesión y espera " +
                                    "a que cargue la página."
                            429 ->
                                "Spotify ha limitado las peticiones. Espera un momento y reinténtalo."
                            else -> "Spotify respondió ${response.code}"
                        }
                    )
                }
                val body = response.body?.string().orEmpty()
                SpotifyWebTokenParser.parse(body) ?: throw SpotifyWebSessionNotReady(
                    "Inicia sesión con tu cuenta de Spotify para continuar."
                )
            }
        }.onFailure { Log.e(TAG, "fetchToken failed", it) }
    }

    private companion object {
        const val TAG = "SpotifyWebToken"
        const val TOKEN_URL =
            "https://open.spotify.com/get_access_token?reason=transport&productType=web_player"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
