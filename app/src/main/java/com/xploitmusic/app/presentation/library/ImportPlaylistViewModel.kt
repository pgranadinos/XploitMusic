package com.xploitmusic.app.presentation.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xploitmusic.app.data.local.entity.SpotifyTokenEntity
import com.xploitmusic.app.data.local.SpotifyConfigurationStore
import com.xploitmusic.app.data.remote.SpotifyEmbedClient
import com.xploitmusic.app.data.remote.SpotifyEmbedPlaylistParser
import com.xploitmusic.app.data.remote.SpotifyPlaylistDto
import com.xploitmusic.app.data.remote.SpotifyPlaylistLink
import com.xploitmusic.app.data.remote.SpotifyWebSessionExpired
import com.xploitmusic.app.data.repository.SpotifyErrors
import com.xploitmusic.app.domain.repository.SpotifyRepository
import com.xploitmusic.app.domain.usecase.ImportPlaylistUseCase
import com.xploitmusic.app.domain.usecase.ImportProgress
import com.xploitmusic.app.domain.model.SpotifyOAuthCallback
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed class SpotifyImportState {
    object CheckingAuth : SpotifyImportState()
    object Unauthenticated : SpotifyImportState()
    object FetchingPlaylist : SpotifyImportState()
    object LoadingPlaylists : SpotifyImportState()
    data class PlaylistsLoaded(val playlists: List<SpotifyPlaylistDto>) : SpotifyImportState()
    data class Importing(val progress: ImportProgress) : SpotifyImportState()
    data class Error(val message: String) : SpotifyImportState()
}

@HiltViewModel
class ImportPlaylistViewModel @Inject constructor(
    private val spotifyRepository: SpotifyRepository,
    private val importUseCase: ImportPlaylistUseCase,
    private val configurationStore: SpotifyConfigurationStore,
    private val embedClient: SpotifyEmbedClient
) : ViewModel() {

    private enum class RetryAction { AUTH, PLAYLISTS, LINK }

    private val _uiState = MutableStateFlow<SpotifyImportState>(SpotifyImportState.Unauthenticated)
    val uiState: StateFlow<SpotifyImportState> = _uiState

    val userProfile: StateFlow<SpotifyTokenEntity?> = spotifyRepository.observeUserProfile()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val spotifyClientId: StateFlow<String> = configurationStore.clientId

    private val _authUrlEvents = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val authUrlEvents: SharedFlow<String> = _authUrlEvents.asSharedFlow()

    /** Avisos puntuales (por ejemplo, playlist recortada a 100 canciones). */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var retryAction = RetryAction.PLAYLISTS
    private var playlistLoadJob: Job? = null
    private var importJob: Job? = null
    private var loginJob: Job? = null
    private var lastLink = ""

    init {
        observeOAuthCallbacks()
    }

    private fun observeOAuthCallbacks() {
        viewModelScope.launch {
            spotifyRepository.observeOAuthCallbacks().collect { callback ->
                handleOAuthCallback(callback)
            }
        }
    }

    fun startOAuth(clientId: String) {
        configurationStore.saveClientId(clientId).onFailure { error ->
            showAuthError(error.message ?: "Client ID inválido")
            return
        }
        _uiState.value = SpotifyImportState.CheckingAuth
        viewModelScope.launch {
            spotifyRepository.buildAuthUrl()
                .onSuccess { _authUrlEvents.emit(it) }
                .onFailure { error ->
                    showAuthError(error.message ?: "No se pudo iniciar Spotify")
                }
        }
    }

    private fun handleOAuthCallback(callback: SpotifyOAuthCallback) {
        val error = callback.error
        if (error != null) {
            showAuthError("Spotify rechazó la autorización: $error")
            return
        }

        val code = callback.code
        val state = callback.state
        if (code.isNullOrBlank() || state.isNullOrBlank()) {
            showAuthError("La respuesta de Spotify está incompleta")
            return
        }

        viewModelScope.launch {
            _uiState.value = SpotifyImportState.CheckingAuth
            val result = spotifyRepository.exchangeCode(code, state)
            if (result.isSuccess) {
                spotifyRepository.fetchAndStoreProfile()
            } else {
                showAuthError(
                    "Error de autenticación: ${result.exceptionOrNull()?.message ?: "respuesta inválida"}"
                )
            }
        }
    }

    private fun showAuthError(message: String) {
        retryAction = RetryAction.AUTH
        _uiState.value = SpotifyImportState.Error(message)
    }

    // ─── Login con la página de Spotify (cualquier cuenta) ────────────────────

    /**
     * Recibe el token que el reproductor web de Spotify dejó en [SpotifyWebLoginActivity].
     */
    fun completeWebLogin(spDc: String?, accessToken: String, expiresAt: Long) {
        if (loginJob?.isActive == true) return
        loginJob = viewModelScope.launch {
            val result = spotifyRepository.loginWithWebSession(spDc, accessToken, expiresAt)
            if (result.isSuccess) {
                spotifyRepository.fetchAndStoreProfile()
                loadPlaylists()
            } else {
                _uiState.value = SpotifyImportState.Unauthenticated
                _messages.emit(
                    result.exceptionOrNull()?.message ?: "No se pudo iniciar sesión en Spotify"
                )
            }
        }
    }

    fun loadPlaylists() {
        if (playlistLoadJob?.isActive == true) return
        retryAction = RetryAction.PLAYLISTS
        _uiState.value = SpotifyImportState.LoadingPlaylists
        playlistLoadJob = viewModelScope.launch {
            val result = spotifyRepository.getAllPlaylists()
            if (result.isSuccess) {
                _uiState.value = SpotifyImportState.PlaylistsLoaded(result.getOrDefault(emptyList()))
            } else {
                val error = result.exceptionOrNull()
                if (error is SpotifyWebSessionExpired) {
                    // El token del reproductor web dura ~1 h. Se vuelve a la pantalla de inicio:
                    // al pulsar "Iniciar sesión" la cookie sigue viva y no hay que teclear nada.
                    _uiState.value = SpotifyImportState.Unauthenticated
                    _messages.emit(error.message ?: "Tu sesión de Spotify caducó")
                } else if (SpotifyErrors.isForbidden(error)) {
                    // Spotify sí deja entrar, pero no autoriza a esta cuenta (modo desarrollo).
                    // Volvemos a la pantalla del enlace, que funciona sin cuenta.
                    _uiState.value = SpotifyImportState.Unauthenticated
                    _messages.emit(error?.message ?: "Spotify no autoriza esta cuenta")
                } else {
                    _uiState.value = SpotifyImportState.Error(
                        "Error al cargar playlists: ${error?.message}"
                    )
                }
            }
        }
    }

    fun startImport(playlist: SpotifyPlaylistDto) {
        if (importJob?.isActive == true) return
        importJob = viewModelScope.launch {
            importUseCase.execute(playlist).collectLatest { progress ->
                val error = progress.errorMessage
                if (error != null) {
                    retryAction = RetryAction.PLAYLISTS
                    _uiState.value = SpotifyImportState.Error(error)
                } else {
                    _uiState.value = SpotifyImportState.Importing(progress)
                }
            }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
        importJob = null
        _uiState.value = SpotifyImportState.Unauthenticated
    }

    /**
     * Importa una playlist pública desde el enlace que pega el usuario, sin cuenta de Spotify.
     * Solo necesita que la playlist sea pública.
     */
    fun importFromLink(link: String) {
        if (importJob?.isActive == true) return
        lastLink = link
        retryAction = RetryAction.LINK
        val playlistId = SpotifyPlaylistLink.parse(link)
        if (playlistId == null) {
            _uiState.value = SpotifyImportState.Error(
                "Pega un enlace de playlist de Spotify (open.spotify.com/playlist/...)"
            )
            return
        }
        _uiState.value = SpotifyImportState.FetchingPlaylist
        importJob = viewModelScope.launch {
            val embedded = embedClient.fetchPlaylist(playlistId).getOrElse { error ->
                _uiState.value = SpotifyImportState.Error(
                    error.message ?: "No se pudo leer la playlist"
                )
                return@launch
            }
            if (embedded.truncated) {
                _messages.emit(
                    "Spotify solo publica las primeras ${SpotifyEmbedPlaylistParser.TRACK_LIMIT} " +
                        "canciones de una playlist; se importarán esas."
                )
            }
            importUseCase.execute(embedded.playlist, embedded.tracks).collectLatest { progress ->
                val error = progress.errorMessage
                if (error != null) {
                    _uiState.value = SpotifyImportState.Error(error)
                } else {
                    _uiState.value = SpotifyImportState.Importing(progress)
                }
            }
        }
    }

    fun retry() {
        when (retryAction) {
            RetryAction.AUTH -> _uiState.value = SpotifyImportState.Unauthenticated
            RetryAction.PLAYLISTS -> loadPlaylists()
            RetryAction.LINK -> importFromLink(lastLink)
        }
    }

    fun logout() {
        viewModelScope.launch {
            spotifyRepository.logout()
            _uiState.value = SpotifyImportState.Unauthenticated
        }
    }
}
