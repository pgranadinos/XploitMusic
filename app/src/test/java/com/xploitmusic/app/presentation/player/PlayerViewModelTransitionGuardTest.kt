package com.xploitmusic.app.presentation.player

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
import com.xploitmusic.app.domain.repository.StreamRepository
import com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase
import com.xploitmusic.app.domain.usecase.GetLyricsUseCase
import com.xploitmusic.app.domain.usecase.ToggleFavoriteUseCase
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * R1: una pista pedida sin red no debe dejar el guard de transiciones activo.
 * R2: una generación obsoleta no debe tocar el estado ni el guard de la actual.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelTransitionGuardTest {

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
    private val networkTypeFlow = MutableStateFlow("Wi-Fi")
    private val networkEventsFlow = MutableSharedFlow<String>(extraBufferCapacity = 16)
    private val playerErrorFlow = MutableSharedFlow<PlayerError>(extraBufferCapacity = 16)
    private val mediaTransitions = MutableSharedFlow<String?>(extraBufferCapacity = 16)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        mockPlayerRepo = mockk(relaxed = true) {
            every { isPlaying } returns flowOf(true)
            every { currentPosition } returns MutableStateFlow(5000L)
            every { duration } returns flowOf(100000L)
            every { trackEnded } returns flowOf(Unit)
            every { mediaItemTransition } returns mediaTransitions
            every { playerError } returns playerErrorFlow
            coEvery { hasNextMediaItem() } returns false
        }

        mockGetStream = mockk(relaxed = true) {
            coEvery { this@mockk(any()) } returns Resource.Success("http://audio/fresh")
        }
        mockGetLyrics = mockk(relaxed = true)
        mockToggleFav = mockk(relaxed = true)
        mockFavRepo = mockk(relaxed = true)
        mockStreamRepo = mockk(relaxed = true) {
            coEvery { getStreamInfo(any()) } returns Resource.Success("http://audio/fresh")
        }
        mockSkipHandler = mockk(relaxed = true)
        val mockPlaylistRepo: com.xploitmusic.app.domain.repository.PlaylistRepository = mockk(relaxed = true)
        queueManager = QueueManagerImpl()

        mockOfflineManager = mockk(relaxed = true)
        coEvery { mockOfflineManager.getOfflineFilePath(any()) } returns null

        mockPlaybackLogManager = mockk(relaxed = true) {
            coEvery { currentNetworkType } returns networkTypeFlow
            coEvery { networkEvents } returns networkEventsFlow
        }

        val mockAnalyticsLogger: com.xploitmusic.app.core.analytics.XploitAnalyticsLogger = mockk(relaxed = true)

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
            playbackLogManager = mockPlaybackLogManager
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `R1 - tras una pista sin red las transiciones reales siguen actualizando la UI`() = runTest(testDispatcher) {
        val songA = Song("song_a", "A", "Artist", "", 100L, "http://audio/a")
        val songB = Song("song_b", "B", "Artist", "", 100L, "http://audio/b")
        val songC = Song("song_c", "C", "Artist", "", 100L, "http://audio/c")

        // Dos pistas reproducidas con red: quedan registradas como conocidas.
        viewModel.playSingleSong(songA)
        runCurrent()
        viewModel.playSingleSong(songB)
        runCurrent()
        assertThat(viewModel.currentSong.value?.id).isEqualTo("song_b")

        // Pista pedida sin conexión: queda en Error.
        networkTypeFlow.value = "Sin red"
        viewModel.playSingleSong(songC)
        runCurrent()
        assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Error::class.java)
        assertThat(viewModel.errorMessage.value).isEqualTo(PlayerViewModel.MSG_NO_INTERNET)

        // Transición real del reproductor hacia una pista conocida.
        mediaTransitions.emit("song_b")
        runCurrent()

        // La UI debe reflejar la transición: el guard no puede seguir descartándola.
        assertThat(viewModel.currentSong.value?.id).isEqualTo("song_b")
    }

    @Test
    fun `R2 - una generacion obsoleta no cambia el estado Buffering de la generacion actual`() =
        runTest(testDispatcher) {
            val songA = Song("song_a", "A", "Artist", "", 100L, "http://audio/a")
            val songB = Song("song_b", "B", "Artist", "", 100L, "http://audio/b")

            var releaseA: ((Resource<String>) -> Unit)? = null
            var releaseB: ((Resource<String>) -> Unit)? = null
            coEvery { mockGetStream("song_a") } coAnswers {
                suspendCoroutine<Resource<String>> { continuation ->
                    releaseA = { value -> continuation.resume(value) }
                }
            }
            coEvery { mockGetStream("song_b") } coAnswers {
                suspendCoroutine<Resource<String>> { continuation ->
                    releaseB = { value -> continuation.resume(value) }
                }
            }

            // Generación 1: A queda esperando el stream.
            viewModel.playSingleSong(songA)
            runCurrent()
            assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Buffering::class.java)
            assertThat((viewModel.playbackState.value as PlaybackState.Buffering).currentSong.id)
                .isEqualTo("song_a")

            // Generación 2: B reemplaza a A y queda en Buffering.
            viewModel.playSingleSong(songB)
            runCurrent()
            assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Buffering::class.java)
            assertThat((viewModel.playbackState.value as PlaybackState.Buffering).currentSong.id)
                .isEqualTo("song_b")

            // La generación obsoleta (A) termina tarde, con B aún en Buffering.
            releaseA!!.invoke(Resource.Success("http://audio/a"))
            runCurrent()

            // La generación actual conserva su estado; la obsoleta no lo pisa.
            assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Buffering::class.java)
            assertThat((viewModel.playbackState.value as PlaybackState.Buffering).currentSong.id)
                .isEqualTo("song_b")

            // La generación actual sigue siendo dueña del guard y completa normalmente.
            releaseB!!.invoke(Resource.Success("http://audio/b"))
            runCurrent()
            assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Playing::class.java)
            assertThat((viewModel.playbackState.value as PlaybackState.Playing).currentSong.id)
                .isEqualTo("song_b")
        }
}
