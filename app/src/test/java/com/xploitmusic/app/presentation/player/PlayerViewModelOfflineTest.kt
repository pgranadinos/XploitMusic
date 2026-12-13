package com.xploitmusic.app.presentation.player

import androidx.media3.common.PlaybackException
import com.xploitmusic.app.core.playback.TrackCacheWriter
import com.xploitmusic.app.core.util.PlaybackLogManager
import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.data.repository.QueueManagerImpl
import com.xploitmusic.app.data.service.SkipHandler
import com.xploitmusic.app.domain.model.PlaybackState
import com.xploitmusic.app.domain.model.PlayerError
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.repository.FavoritesRepository
import com.xploitmusic.app.domain.repository.PlayerRepository
import com.xploitmusic.app.domain.repository.PlaylistRepository
import com.xploitmusic.app.domain.repository.StreamRepository
import com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase
import com.xploitmusic.app.domain.usecase.GetLyricsUseCase
import com.xploitmusic.app.domain.usecase.ToggleFavoriteUseCase
import com.google.common.truth.Truth.assertThat
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * Fase 1 (sin red) — tests de criterios aprobados.
 *
 * A1: sin red las canciones cacheadas siguen sonando y al volver la red no hay
 *     reanudación automática.
 * A2: sin red una pista no cacheada detiene la cola con el mensaje permanente
 *     "sin conexión", sin reintentos ni espera, y sin flujo de reanudación
 *     pendiente (pendingResumePositionSongId / keepForegroundForPendingResume).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelOfflineTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var viewModel: PlayerViewModel
    private lateinit var mockPlayerRepo: PlayerRepository
    private lateinit var mockGetStream: GetAudioStreamUseCase
    private lateinit var mockGetLyrics: GetLyricsUseCase
    private lateinit var mockToggleFav: ToggleFavoriteUseCase
    private lateinit var mockFavRepo: FavoritesRepository
    private lateinit var mockStreamRepo: StreamRepository
    private lateinit var mockSkipHandler: SkipHandler
    private lateinit var mockOfflineManager: OfflineManager
    private lateinit var queueManager: QueueManagerImpl
    private lateinit var mockPlaybackLogManager: PlaybackLogManager

    private val networkTypeFlow = MutableStateFlow("Sin red")
    private val networkEventsFlow = MutableSharedFlow<String>(extraBufferCapacity = 16)
    private val playerErrorFlow = MutableSharedFlow<PlayerError>(extraBufferCapacity = 16)
    private val isPlayingFlow = MutableStateFlow(false)
    private val currentPositionFlow = MutableStateFlow(5_000L)

    /** Simula la caché de reproducción sin tocar ExoPlayer/Room. */
    private val cachedIds = mutableSetOf<String>()
    private val fakeCacheWriter = object : TrackCacheWriter {
        override suspend fun cache(songId: String, url: String): Boolean = false
        override fun isFullyCached(songId: String): Boolean = songId in cachedIds
    }

    private val songA = Song("song_a", "Cached Song", "Artist", "", 200L, "http://audio/a")
    private val songB = Song("song_b", "Online Song", "Artist", "", 200L, "http://audio/b")

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        mockPlayerRepo = mockk(relaxed = true) {
            every { isPlaying } returns isPlayingFlow
            every { currentPosition } returns currentPositionFlow
            every { duration } returns flowOf(200_000L)
            every { trackEnded } returns MutableSharedFlow<Unit>()
            every { mediaItemTransition } returns flowOf(null)
            every { playerError } returns playerErrorFlow
            coEvery { hasNextMediaItem() } returns false
            coEvery { currentMediaId() } returns "song_a"
        }

        mockStreamRepo = mockk(relaxed = true) {
            coEvery { getStreamInfo(any()) } returns Resource.Success("http://audio/fresh")
        }
        mockGetStream = GetAudioStreamUseCase(mockStreamRepo)
        mockGetLyrics = mockk(relaxed = true)
        mockToggleFav = mockk(relaxed = true)
        mockFavRepo = mockk(relaxed = true)
        mockSkipHandler = mockk(relaxed = true)
        val mockPlaylistRepo: PlaylistRepository = mockk(relaxed = true)
        queueManager = QueueManagerImpl()

        mockOfflineManager = mockk(relaxed = true)
        coEvery { mockOfflineManager.getOfflineFilePath(any()) } returns null

        mockPlaybackLogManager = mockk(relaxed = true) {
            coEvery { currentNetworkType } returns networkTypeFlow
            coEvery { networkEvents } returns networkEventsFlow
        }

        val mockAnalyticsLogger: com.xploitmusic.app.core.analytics.XploitAnalyticsLogger =
            mockk(relaxed = true)

        viewModel = PlayerViewModel(
            playerRepository = mockPlayerRepo,
            getAudioStreamUseCase = mockGetStream,
            getLyricsUseCase = mockGetLyrics,
            toggleFavoriteUseCase = mockToggleFav,
            favoritesRepository = mockFavRepo,
            streamRepository = mockStreamRepo,
            skipHandler = mockSkipHandler,
            playlistRepository = mockPlaylistRepo,
            queueManager = queueManager,
            offlineManager = mockOfflineManager,
            analyticsLogger = mockAnalyticsLogger,
            playbackLogManager = mockPlaybackLogManager,
            trackCacheWriter = fakeCacheWriter
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun TestScope.goOffline() {
        networkTypeFlow.value = "Sin red"
        networkEventsFlow.emit("Sin red")
        advanceTimeBy(2_500L); runCurrent()
    }

    private suspend fun TestScope.goOnline(type: String = "Wi-Fi") {
        networkTypeFlow.value = type
        networkEventsFlow.emit(type)
        advanceTimeBy(2_500L); runCurrent()
    }

    @Test
    fun `A1a - sin red una cancion cacheada sigue sonando`() = runTest(testDispatcher) {
        cachedIds += "song_a"
        goOffline()

        viewModel.playSong(songA, listOf(songA))
        advanceTimeBy(1_000L); runCurrent()

        coVerify(exactly = 1) { mockPlayerRepo.prepare("xploit-cache://song_a", songA) }
        coVerify(exactly = 1) { mockPlayerRepo.play() }
        assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Playing::class.java)
        assertThat(viewModel.currentSong.value?.id).isEqualTo("song_a")
        assertThat(viewModel.errorMessage.value).isNull()

        // Sin red no debe activarse el flujo de reanudación pendiente.
        verify(exactly = 0) {
            mockPlaybackLogManager.setKeepForegroundForPendingResume(true, any())
        }
    }

    @Test
    fun `A1b - al volver la red la cancion cacheada no se reinicia ni reanuda sola`() = runTest(testDispatcher) {
        cachedIds += "song_a"
        goOffline()

        viewModel.playSong(songA, listOf(songA))
        advanceTimeBy(1_000L); runCurrent()
        assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Playing::class.java)

        clearMocks(mockPlayerRepo, answers = false)
        every { mockPlayerRepo.isPlaying } returns isPlayingFlow
        every { mockPlayerRepo.currentPosition } returns currentPositionFlow
        coEvery { mockPlayerRepo.currentMediaId() } returns "song_a"

        isPlayingFlow.value = true
        goOnline()
        advanceTimeBy(1_000L); runCurrent()

        coVerify(exactly = 0) { mockPlayerRepo.prepare(any(), any()) }
        coVerify(exactly = 0) { mockPlayerRepo.play() }
        coVerify(exactly = 0) { mockPlayerRepo.seekTo(any()) }
        coVerify(exactly = 0) { mockStreamRepo.getStreamInfo(any()) }
        verify(exactly = 0) { mockStreamRepo.invalidateStream(any()) }
        assertThat(viewModel.currentSong.value?.id).isEqualTo("song_a")
        assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Playing::class.java)
    }

    /** Lee el campo privado para comprobar que no quedó armado el flujo pendiente. */
    private fun pendingResumeSongId(): String? {
        val field = PlayerViewModel::class.java
            .getDeclaredField("pendingResumePositionSongId")
        field.isAccessible = true
        return field.get(viewModel) as String?
    }

    @Test
    fun `A2a - sin red una cancion no cacheada no deja el flujo de reanudacion pendiente`() = runTest(testDispatcher) {
        cachedIds += "song_a"
        goOffline()

        // "Siguiente" pista de la cola: B no está cacheada.
        viewModel.playSong(songB, listOf(songA, songB))
        advanceTimeBy(1_000L); runCurrent()

        // A2a: ni flag de primer plano ni canción pendiente para reanudar.
        verify(exactly = 0) {
            mockPlaybackLogManager.setKeepForegroundForPendingResume(true, any())
        }
        assertThat(pendingResumeSongId()).isNull()
    }

    @Test
    fun `A2b - sin red no hay reintentos ni peticiones mientras no haya red`() = runTest(testDispatcher) {
        cachedIds += "song_a"
        goOffline()

        viewModel.playSong(songB, listOf(songA, songB))
        advanceTimeBy(1_000L); runCurrent()

        // Avanza 5 minutos sin red: nada de fetch, prepare ni reintentos.
        advanceTimeBy(300_000L); runCurrent()

        coVerify(exactly = 0) { mockStreamRepo.getStreamInfo(any()) }
        coVerify(exactly = 0) { mockPlayerRepo.prepare(any(), any()) }
        coVerify(exactly = 0) { mockPlayerRepo.seekTo(any()) }
        coVerify(exactly = 0) { mockPlayerRepo.play() }
        verify(exactly = 0) { mockPlaybackLogManager.log("REINTENTO_RED", any(), any()) }
    }

    @Test
    fun `A2c - sin red se muestra el mensaje permanente en estado y sigue tras avanzar tiempo`() = runTest(testDispatcher) {
        cachedIds += "song_a"
        goOffline()

        viewModel.playSong(songB, listOf(songA, songB))
        advanceTimeBy(1_000L); runCurrent()

        assertThat(viewModel.errorMessage.value).isEqualTo(PlayerViewModel.MSG_NO_INTERNET)
        assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Error::class.java)

        advanceTimeBy(300_000L); runCurrent()

        assertThat(viewModel.errorMessage.value).isEqualTo(PlayerViewModel.MSG_NO_INTERNET)
        assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Error::class.java)
    }

    @Test
    fun `A3a - al recuperar la red no se reanuda hasta que el usuario pulse play`() = runTest(testDispatcher) {
        cachedIds += "song_a"
        goOffline()

        viewModel.playSong(songB, listOf(songA, songB))
        advanceTimeBy(1_000L); runCurrent()

        clearMocks(mockPlayerRepo, answers = false)
        every { mockPlayerRepo.isPlaying } returns isPlayingFlow
        every { mockPlayerRepo.currentPosition } returns currentPositionFlow
        coEvery { mockPlayerRepo.currentMediaId() } returns "song_b"
        isPlayingFlow.value = false

        goOnline()
        advanceTimeBy(1_000L); runCurrent()

        // Sin pulsar play: no se prepara, no se busca stream y no se reproduce.
        coVerify(exactly = 0) { mockPlayerRepo.prepare(any(), any()) }
        coVerify(exactly = 0) { mockPlayerRepo.play() }
        coVerify(exactly = 0) { mockStreamRepo.getStreamInfo(any()) }
        coVerify(exactly = 0) { mockPlayerRepo.seekTo(any()) }
    }

    @Test
    fun `A3b - al recuperar la red el mensaje sin conexion sigue visible hasta pulsar play`() = runTest(testDispatcher) {
        cachedIds += "song_a"
        goOffline()

        viewModel.playSong(songB, listOf(songA, songB))
        advanceTimeBy(1_000L); runCurrent()
        assertThat(viewModel.errorMessage.value).isEqualTo(PlayerViewModel.MSG_NO_INTERNET)

        clearMocks(mockPlayerRepo, answers = false)
        every { mockPlayerRepo.isPlaying } returns isPlayingFlow
        every { mockPlayerRepo.currentPosition } returns currentPositionFlow
        coEvery { mockPlayerRepo.currentMediaId() } returns "song_b"
        isPlayingFlow.value = false

        goOnline()
        advanceTimeBy(1_000L); runCurrent()

        assertThat(viewModel.errorMessage.value).isEqualTo(PlayerViewModel.MSG_NO_INTERNET)
        assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Error::class.java)
    }

    @Test
    fun `A4 - error de red con reproduccion activa no activa el primer plano`() = runTest(testDispatcher) {
        // Reproducción activa (p. ej. desde caché) y la red se cae: el player
        // emite ERROR_CODE_IO_NETWORK_CONNECTION_FAILED.
        isPlayingFlow.value = true
        networkTypeFlow.value = "Sin red"
        advanceTimeBy(100L); runCurrent()

        playerErrorFlow.emit(
            PlayerError(
                code = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                codeName = "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED",
                message = "Source error"
            )
        )
        runCurrent()

        // A1: sin reanudación automática no debe quedar el primer plano armado.
        verify(exactly = 0) {
            mockPlaybackLogManager.setKeepForegroundForPendingResume(true, "vm-sin-red")
        }
        assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Error::class.java)
        assertThat(viewModel.errorMessage.value).isEqualTo(PlayerViewModel.MSG_NO_INTERNET)
    }
}
