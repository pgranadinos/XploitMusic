package com.xploitmusic.app.data.local.backup

/**
 * Borra la sesión de Spotify (cookie web, sesión OAuth y tokens) después de
 * importar una copia, para que una restauración nunca deje al usuario
 * autenticado como la cuenta anterior.
 */
interface SpotifySessionCleaner {
    suspend fun clear()
}
