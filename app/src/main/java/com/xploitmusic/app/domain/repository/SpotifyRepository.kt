package com.xploitmusic.app.domain.repository

import com.xploitmusic.app.data.local.entity.SpotifyTokenEntity
import com.xploitmusic.app.data.remote.SpotifyPlaylistDto
import com.xploitmusic.app.data.remote.SpotifyTrackDto
import com.xploitmusic.app.data.remote.SpotifyUserProfileDto
import com.xploitmusic.app.domain.model.SpotifyOAuthCallback
import kotlinx.coroutines.flow.Flow

interface SpotifyRepository {

    /** Emite true mientras haya un token válido en Room */
    fun isAuthenticated(): Flow<Boolean>

    /** Perfil del usuario (display name, avatar) para mostrar en la UI */
    fun observeUserProfile(): Flow<SpotifyTokenEntity?>

    /**
     * Genera la URL OAuth PKCE que debe abrirse en Custom Tabs.
     * Persiste temporalmente code_verifier y state para validar el callback.
     */
    suspend fun buildAuthUrl(): Result<String>

    /** Respuesta recibida por el servidor loopback local del teléfono. */
    fun observeOAuthCallbacks(): Flow<SpotifyOAuthCallback>

    /**
     * Intercambia el authorization code por access_token + refresh_token.
     * Persiste los tokens en Room.
     */
    suspend fun exchangeCode(code: String, state: String): Result<Unit>

    /**
     * Inicia sesión con el token que el reproductor web de Spotify genera tras el login.
     *
     * No depende del modo desarrollo de la Web API: vale para cualquier cuenta y da acceso a
     * sus playlists privadas. La cookie `sp_dc` se guarda para poder renovar la sesión.
     */
    suspend fun loginWithWebSession(spDc: String?, accessToken: String, expiresAt: Long): Result<Unit>

    /** Refresca el access_token si está a <60s de expirar */
    suspend fun refreshTokenIfNeeded(): Result<Unit>

    /** Recupera el perfil del usuario de Spotify y actualiza Room */
    suspend fun fetchAndStoreProfile(): Result<SpotifyUserProfileDto>

    /**
     * Obtiene TODAS las playlists del usuario, paginando automáticamente.
     * Spotify devuelve máx 50 por página.
     */
    suspend fun getAllPlaylists(): Result<List<SpotifyPlaylistDto>>

    /**
     * Obtiene TODOS los tracks de una playlist, paginando automáticamente.
     * Filtra tracks locales (is_local=true) y nulos.
     */
    suspend fun getAllPlaylistTracks(playlistId: String): Result<List<SpotifyTrackDto>>

    /** Elimina el token de Room (logout completo) */
    suspend fun logout()
}
