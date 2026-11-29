package com.xploitmusic.app.data.repository

import android.net.Uri
import android.util.Log
import android.webkit.CookieManager
import com.xploitmusic.app.core.network.SpotifyOAuthLoopbackServer
import com.xploitmusic.app.data.local.DataStoreSpotifyTokenStore
import com.xploitmusic.app.data.local.SpotifyConfigurationStore
import com.xploitmusic.app.data.local.SpotifyOAuthSessionStore
import com.xploitmusic.app.data.local.SpotifyWebSessionStore
import com.xploitmusic.app.data.local.entity.SpotifyTokenEntity
import com.xploitmusic.app.data.remote.SpotifyApi
import com.xploitmusic.app.data.remote.SpotifyAuthApi
import com.xploitmusic.app.data.remote.SpotifyPlaylistDto
import com.xploitmusic.app.data.remote.SpotifyTrackDto
import com.xploitmusic.app.data.remote.SpotifyUserProfileDto
import com.xploitmusic.app.data.remote.SpotifyWebSessionExpired
import com.xploitmusic.app.data.remote.SpotifyWebTokenClient
import com.xploitmusic.app.domain.repository.SpotifyRepository
import com.xploitmusic.app.domain.model.SpotifyOAuthCallback
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpotifyRepositoryImpl @Inject constructor(
    private val api: SpotifyApi,
    private val authApi: SpotifyAuthApi,
    private val tokenStore: DataStoreSpotifyTokenStore,
    private val oauthSessionStore: SpotifyOAuthSessionStore,
    private val configurationStore: SpotifyConfigurationStore,
    private val loopbackServer: SpotifyOAuthLoopbackServer,
    private val webSessionStore: SpotifyWebSessionStore,
    private val webTokenClient: SpotifyWebTokenClient
) : SpotifyRepository {

    private val refreshMutex = Mutex()

    companion object {
        private const val TAG = "SpotifyRepo"
        private const val SCOPES = "playlist-read-private playlist-read-collaborative"
        /** Renovar si faltan menos de 60 segundos */
        private const val REFRESH_THRESHOLD_MS = 60_000L

        /**
         * Marca en `refresh_token` para las sesiones abiertas con la cookie del WebView:
         * en ese caso el token se renueva pidiéndolo otra vez con la cookie, no con OAuth.
         */
        private const val WEB_SESSION_REFRESH = "WEB_SESSION"

        fun generateCodeVerifier(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        fun generateCodeChallenge(verifier: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }

        fun generateState(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
    }

    // ─── Auth ────────────────────────────────────────────────────────────────

    override fun isAuthenticated(): Flow<Boolean> =
        tokenStore.tokenFlow.map { token ->
            token != null && token.accessToken.isNotBlank() && token.refreshToken.isNotBlank()
        }

    override fun observeUserProfile(): Flow<SpotifyTokenEntity?> =
        tokenStore.tokenFlow

    override suspend fun buildAuthUrl(): Result<String> = runCatching {
        val clientId = configurationStore.requireClientId()
        val redirectUri = loopbackServer.start().getOrThrow()
        val verifier = generateCodeVerifier()
        val challenge = generateCodeChallenge(verifier)
        val state = generateState()
        oauthSessionStore.save(verifier, state, redirectUri)

        Uri.Builder()
            .scheme("https")
            .authority("accounts.spotify.com")
            .path("/authorize")
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirectUri)
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
            .build()
            .toString()
    }

    override fun observeOAuthCallbacks(): Flow<SpotifyOAuthCallback> = loopbackServer.callbacks

    override suspend fun exchangeCode(code: String, state: String): Result<Unit> {
        return try {
            val session = oauthSessionStore.consume(state)
                ?: throw SecurityException("El callback OAuth no coincide con la sesión iniciada")
            val clientId = configurationStore.requireClientId()
            val response = authApi.exchangeCode(
                code         = code,
                redirectUri  = session.redirectUri,
                clientId     = clientId,
                codeVerifier = session.verifier
            )
            val refreshToken = response.refreshToken
                ?: throw IllegalStateException("Spotify no devolvió refresh_token")
            val expiresAt = System.currentTimeMillis() + (response.expiresIn * 1000L)
            tokenStore.saveToken(
                SpotifyTokenEntity(
                    accessToken  = response.accessToken,
                    refreshToken = refreshToken,
                    expiresAt    = expiresAt
                )
            )
            Log.d(TAG, "exchangeCode OK — expires in ${response.expiresIn}s")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "exchangeCode failed", e)
            Result.failure(e)
        }
    }

    override suspend fun loginWithWebSession(
        spDc: String?,
        accessToken: String,
        expiresAt: Long
    ): Result<Unit> = runCatching {
        if (spDc != null) webSessionStore.saveCookie(spDc)
        tokenStore.saveToken(
            SpotifyTokenEntity(
                accessToken = accessToken,
                refreshToken = WEB_SESSION_REFRESH,
                expiresAt = expiresAt
            )
        )
        Log.d(TAG, "Web session login OK")
        Unit
    }.onFailure { Log.e(TAG, "Web session login failed", it) }

    override suspend fun refreshTokenIfNeeded(): Result<Unit> = refreshToken(force = false)

    private suspend fun refreshToken(force: Boolean): Result<Unit> = refreshMutex.withLock {
        val token = tokenStore.getToken()
            ?: return@withLock Result.failure(IllegalStateException("No hay sesión de Spotify"))
        if (!force && System.currentTimeMillis() < token.expiresAt - REFRESH_THRESHOLD_MS) {
            return@withLock Result.success(Unit)
        }
        if (token.refreshToken.isBlank()) {
            return@withLock Result.failure(IllegalStateException("La sesión no tiene refresh_token"))
        }
        if (token.refreshToken == WEB_SESSION_REFRESH) {
            return@withLock refreshWebSession(token)
        }
        try {
            val response = authApi.refreshToken(
                refreshToken = token.refreshToken,
                clientId = configurationStore.requireClientId()
            )
            tokenStore.saveToken(
                token.copy(
                    accessToken = response.accessToken,
                    refreshToken = response.refreshToken ?: token.refreshToken,
                    expiresAt = System.currentTimeMillis() + (response.expiresIn * 1000L)
                )
            )
            Log.d(TAG, "Token refreshed — next expiry in ${response.expiresIn}s")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Token refresh failed", e)
            Result.failure(e)
        }
    }

    /** Renueva el token de una sesión abierta en el WebView usando la cookie guardada. */
    private suspend fun refreshWebSession(token: SpotifyTokenEntity): Result<Unit> {
        val cookie = webSessionStore.cookie()
            ?: return Result.failure(SpotifyWebSessionExpired())
        val webToken = webTokenClient.fetchToken(cookie).getOrElse {
            return Result.failure(SpotifyWebSessionExpired())
        }
        tokenStore.saveToken(
            token.copy(accessToken = webToken.accessToken, expiresAt = webToken.expiresAt)
        )
        Log.d(TAG, "Web session token refreshed")
        return Result.success(Unit)
    }

    private suspend fun <T> authenticatedCall(block: suspend () -> T): T {
        refreshToken(force = false).getOrThrow()
        var retriedUnauthorized = false
        var retriedRateLimit = false

        while (true) {
            try {
                return block()
            } catch (error: HttpException) {
                when {
                    error.code() == 401 && !retriedUnauthorized -> {
                        retriedUnauthorized = true
                        refreshToken(force = true).getOrThrow()
                    }
                    error.code() == 429 && !retriedRateLimit -> {
                        retriedRateLimit = true
                        val retrySeconds = error.response()
                            ?.headers()
                            ?.get("Retry-After")
                            ?.toLongOrNull()
                            ?.coerceIn(1L, 30L)
                            ?: 1L
                        delay(retrySeconds * 1000L)
                    }
                    else -> throw error
                }
            }
        }
    }

    override suspend fun fetchAndStoreProfile(): Result<SpotifyUserProfileDto> {
        return try {
            val profile = authenticatedCall { api.getProfile() }
            val token = tokenStore.getToken()
            if (token != null) {
                tokenStore.saveToken(
                    token.copy(
                        spotifyUserId = profile.id,
                        displayName   = profile.displayName ?: "",
                        avatarUrl     = profile.images?.firstOrNull()?.url ?: ""
                    )
                )
            }
            Result.success(profile)
        } catch (e: Exception) {
            Log.e(TAG, "fetchProfile failed", e)
            Result.failure(SpotifyErrors.toUserError(e))
        }
    }

    // ─── Playlists ───────────────────────────────────────────────────────────

    override suspend fun getAllPlaylists(): Result<List<SpotifyPlaylistDto>> {
        return try {
            val all = mutableListOf<SpotifyPlaylistDto>()
            var offset = 0
            while (true) {
                val page = authenticatedCall { api.getPlaylists(limit = 50, offset = offset) }
                all.addAll(page.items)
                if (page.next == null) break
                offset += 50
            }
            Log.d(TAG, "Fetched ${all.size} playlists")
            Result.success(all)
        } catch (e: Exception) {
            Log.e(TAG, "getAllPlaylists failed", e)
            Result.failure(SpotifyErrors.toUserError(e))
        }
    }

    // ─── Tracks ──────────────────────────────────────────────────────────────

    override suspend fun getAllPlaylistTracks(playlistId: String): Result<List<SpotifyTrackDto>> {
        return try {
            val all = mutableListOf<SpotifyTrackDto>()
            var offset = 0
            while (true) {
                val page = authenticatedCall {
                    api.getPlaylistItems(playlistId = playlistId, offset = offset)
                }
                page.items
                    .filterNot { it.isLocal }
                    .mapNotNull { it.resolvedItem }
                    .filter {
                        !it.isLocal &&
                            it.id != null &&
                            it.isPlayable != false &&
                            (it.type == null || it.type == "track")
                    }
                    .forEach { all.add(it) }
                if (page.next == null) break
                offset += 50
            }
            Log.d(TAG, "Fetched ${all.size} tracks for playlist $playlistId")
            Result.success(all)
        } catch (e: Exception) {
            Log.e(TAG, "getAllPlaylistTracks failed", e)
            Result.failure(SpotifyErrors.toUserError(e))
        }
    }

    override suspend fun logout() {
        loopbackServer.stop()
        oauthSessionStore.clear()
        tokenStore.deleteToken()
        webSessionStore.clear()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        Log.d(TAG, "Logged out")
    }
}
