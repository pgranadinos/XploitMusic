package com.xploitmusic.app.data.remote

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lee playlists públicas de Spotify sin cuenta ni OAuth.
 *
 * Pide la página que Spotify usa para incrustar la playlist en webs externas y extrae el bloque
 * `__NEXT_DATA__` con [SpotifyEmbedPlaylistParser]. No consume la Web API, así que no hay tokens,
 * cuotas de desarrollo ni necesidad de cuenta Premium.
 */
@Singleton
class SpotifyEmbedClient @Inject constructor(
    private val okHttpClient: OkHttpClient
) {

    suspend fun fetchPlaylist(playlistId: String): Result<EmbeddedSpotifyPlaylist> =
        withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url("$EMBED_BASE$playlistId")
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml")
                    .header("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
                    .build()

                okHttpClient.newCall(request).execute().use { response ->
                    when {
                        response.code == 404 ->
                            throw IllegalStateException("La playlist no existe o no es pública")

                        !response.isSuccessful ->
                            throw IllegalStateException("Spotify respondió ${response.code}")

                        else -> {
                            val html = response.body?.string().orEmpty()
                            val embedded = SpotifyEmbedPlaylistParser.parse(html, playlistId)
                                ?: throw IllegalStateException(
                                    "No se pudieron leer las canciones de la playlist"
                                )
                            Log.d(
                                TAG,
                                "embed id=$playlistId tracks=${embedded.tracks.size} " +
                                    "truncated=${embedded.truncated}"
                            )
                            embedded
                        }
                    }
                }
            }.onFailure { Log.e(TAG, "embed failed id=$playlistId", it) }
        }

    private companion object {
        const val TAG = "SpotifyEmbedClient"
        const val EMBED_BASE = "https://open.spotify.com/embed/playlist/"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
