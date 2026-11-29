package com.xploitmusic.app.data.remote

/**
 * Extrae el id de una playlist de Spotify de lo que pega el usuario.
 *
 * Acepta el enlace web (`https://open.spotify.com/playlist/<id>?si=...`), el enlace con
 * prefijo de idioma (`/intl-es/playlist/<id>`), la URI (`spotify:playlist:<id>`) y el id suelto.
 */
object SpotifyPlaylistLink {

    private const val ID_LENGTH = 22

    /** Los ids de Spotify son base62 de 22 caracteres. */
    private val PLAYLIST_IN_TEXT = Regex("""playlist[/:]([A-Za-z0-9]{$ID_LENGTH})(?![A-Za-z0-9])""")
    private val BARE_ID = Regex("""^[A-Za-z0-9]{$ID_LENGTH}$""")

    fun parse(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        if (BARE_ID.matches(trimmed)) return trimmed
        return PLAYLIST_IN_TEXT.find(trimmed)?.groupValues?.get(1)
    }
}
