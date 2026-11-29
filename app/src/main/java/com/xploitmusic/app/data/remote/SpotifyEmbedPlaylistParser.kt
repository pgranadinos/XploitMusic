package com.xploitmusic.app.data.remote

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Playlist leída de la página pública de Spotify (sin cuenta ni OAuth).
 *
 * [truncated] indica que Spotify devolvió justo el tope de [SpotifyEmbedPlaylistParser.TRACK_LIMIT]
 * canciones, así que la playlist real puede tener más.
 */
data class EmbeddedSpotifyPlaylist(
    val playlist: SpotifyPlaylistDto,
    val tracks: List<SpotifyTrackDto>,
    val truncated: Boolean
)

/**
 * Lee la playlist que Spotify sirve en `open.spotify.com/embed/playlist/<id>`.
 *
 * Esa página se renderiza en el servidor e incluye un bloque `__NEXT_DATA__` con el nombre, la
 * portada y hasta 100 canciones, sin pedir token ni cuenta Premium. Es el método que usan las
 * herramientas que importan playlists públicas sin credenciales.
 *
 * Sin dependencias de Android a propósito: se puede probar con JUnit.
 */
object SpotifyEmbedPlaylistParser {

    /** Tope de canciones que devuelve el embed público de Spotify. */
    const val TRACK_LIMIT = 100

    private val NEXT_DATA = Regex(
        """<script[^>]*id="__NEXT_DATA__"[^>]*>(.*?)</script>""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )

    fun parse(html: String, playlistId: String): EmbeddedSpotifyPlaylist? {
        val json = NEXT_DATA.find(html)?.groupValues?.get(1) ?: return null
        val entity = runCatching {
            JsonParser().parse(json).asObject
                ?.obj("props")?.obj("pageProps")?.obj("state")?.obj("data")?.obj("entity")
        }.getOrNull() ?: return null

        val name = entity.str("name") ?: entity.str("title") ?: return null
        val images = entity.obj("coverArt").items("sources").mapNotNull { source ->
            val url = source.asObject?.str("url") ?: return@mapNotNull null
            SpotifyImageDto(
                url = url,
                width = source.asObject?.number("width")?.toInt(),
                height = source.asObject?.number("height")?.toInt()
            )
        }

        val items = entity.items("trackList")
        val tracks = items.mapNotNull { it.toTrack() }

        val playlist = SpotifyPlaylistDto(
            id = playlistId,
            name = name,
            description = null,
            images = images.ifEmpty { null },
            itemsSummary = SpotifyTracksSummaryDto(total = tracks.size)
        )
        return EmbeddedSpotifyPlaylist(
            playlist = playlist,
            tracks = tracks,
            truncated = items.size >= TRACK_LIMIT
        )
    }

    /**
     * `title` es el nombre, `subtitle` los artistas separados por coma y espacio duro (\u00A0),
     * `uri` el `spotify:track:<id>` y `duration` la duración en milisegundos.
     *
     * `isPlayable` se deja en null: describe la disponibilidad en Spotify, no en XploitMusic,
     * y filtrarlo descartaría canciones que sí existen en YouTube.
     */
    private fun JsonElement.toTrack(): SpotifyTrackDto? {
        val track = asObject ?: return null
        val type = track.str("entityType")
        if (type != null && type != "track") return null
        val uri = track.str("uri") ?: return null
        val id = uri.substringAfterLast(':').takeIf { it.isNotBlank() } ?: return null
        val title = track.str("title")?.takeIf { it.isNotBlank() } ?: return null
        val artists = track.str("subtitle").orEmpty()
            .split(',')
            .map { it.replace('\u00A0', ' ').trim() }
            .filter { it.isNotEmpty() }
            .map { SpotifyArtistDto(id = null, name = it) }
            .ifEmpty { listOf(SpotifyArtistDto(id = null, name = "Desconocido")) }

        return SpotifyTrackDto(
            id = id,
            type = "track",
            isPlayable = null,
            name = title,
            durationMs = track.number("duration") ?: 0L,
            artists = artists,
            album = SpotifyAlbumDto(name = "", images = null),
            isLocal = false
        )
    }

    // ─── Navegación segura sobre el JSON ─────────────────────────────────────

    private val JsonElement.asObject: JsonObject? get() = takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject?.obj(name: String): JsonObject? = this?.get(name)?.asObject

    private fun JsonObject?.str(name: String): String? =
        this?.get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonObject?.number(name: String): Long? =
        this?.get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong

    private fun JsonObject?.items(name: String): List<JsonElement> =
        this?.get(name)?.takeIf { it.isJsonArray }?.asJsonArray?.toList() ?: emptyList()
}
