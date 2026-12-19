package com.xploitmusic.app.presentation.player

import androidx.media3.common.PlaybackException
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
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelNetworkPauseTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var viewModel: PlayerViewModel
    private lateinit var mockPlayerRepo: PlayerRepository
    private lateinit var mockStreamRepo: StreamRepository
    private lateinit var mockPlaybackLogManager: PlaybackLogManager

    private val networkTypeFlow = MutableStateFlow("Wi-Fi")
    private val networkEventsFlow = MutableSharedFlow<String>(extraBufferCapacity = 16)
    private val playerErrorFlow = MutableSharedFlow<PlayerError>()
    private val isPlayingFlow = MutableStateFlow(true)
    private val currentPositionFlow = MutableStateFlow(5000L)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        mockPlayerRepo = mockk(relaxed = true) {
            every { isPlaying } returns isPlayingFlow
            every { currentPosition } returns currentPositionFlow
            every { duration } returns flowOf(100_000L)
            every { trackEnded } returns MutableSharedFlow<Unit>()
            every { mediaItemTransition } returns flowOf(null)
            every { playerError } returns playerErrorFlow
            coEvery { hasNextMediaItem() } returns false
            coEvery { currentMediaId() } returns "song_net"
        }

        mockStreamRepo = mockk(relaxed = true) {
            coEvery { getStreamInfo(any()) } returns Resource.Success("http://audio/fresh")
        }

        mockPlaybackLogManager = mockk(relaxed = true) {
            coEvery { currentNetworkType } returns networkTypeFlow
            coEvery { networkEvents } returns networkEventsFlow
        }

        viewModel = createViewModel()
    }

    private fun createViewModel(): PlayerViewModel = PlayerViewModel(
        playerRepository = mockPlayerRepo,
        getAudioStreamUseCase = GetAudioStreamUseCase(mockStreamRepo),
        getLyricsUseCase = mockk<GetLyricsUseCase>(relaxed = true),
        toggleFavoriteUseCase = mockk<ToggleFavoriteUseCase>(relaxed = true),
        favoritesRepository = mockk<FavoritesRepository>(relaxed = true),
        streamRepository = mockStreamRepo,
        skipHandler = mockk<SkipHandler>(relaxed = true),
        playlistRepository = mockk(relaxed = true),
        queueManager = QueueManagerImpl(),
        offlineManager = mockk<OfflineManager>(relaxed = true).also {
            coEvery { it.getOfflineFilePath(any()) } returns null
        },
        analyticsLogger = mockk(relaxed = true),
        playbackLogManager = mockPlaybackLogManager
    )

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun networkError() = PlayerError(
        code = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        codeName = "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED",
        message = "Sin conexión"
    )

    private fun kotlinx.coroutines.test.TestScope.prepareSongPlaying(): Song {
        val song = Song("song_net", "Song Net", "Artist", "", 100L, "http://audio/net")
        viewModel.playSingleSong(song)
        advanceTimeBy(1_000L)
        runCurrent()
        return song
    }

    @Test
    fun `network error pauses the real player and records the audio route`() = runTest(testDispatcher) {
        prepareSongPlaying()
        clearMocks(mockPlayerRepo, answers = false)
        coEvery { mockPlayerRepo.currentMediaId() } returns "song_net"

        networkTypeFlow.value = "Sin red"
        playerErrorFlow.emit(networkError())
        runCurrent()

        coVerify(exactly = 1) { mockPlayerRepo.pause() }
        verify(exactly = 1) { mockPlaybackLogManager.onNetworkPause() }
        assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Error::class.java)
    }

    @Test
    fun `network recovery does not resume when user paused from notification`() = runTest(testDispatcher) {
        prepareSongPlaying()

        networkTypeFlow.value = "Sin red"
        networkEventsFlow.emit("Sin red")
        advanceTimeBy(2_600L); runCurrent()
        playerErrorFlow.emit(networkError())
        runCurrent()

        clearMocks(mockStreamRepo, answers = false)
        every { mockPlaybackLogManager.isAutoResumeBlocked } returns true
        every { mockPlaybackLogManager.isRouteChangedSinceNetworkPause() } returns false

        networkTypeFlow.value = "Wi-Fi"
        networkEventsFlow.emit("Wi-Fi")
        advanceTimeBy(2_600L); runCurrent()

        coVerify(exactly = 0) { mockStreamRepo.getStreamInfo(any()) }
        assertThat(viewModel.playbackState.value)
            .isEqualTo(PlaybackState.Error(PlayerViewModel.MSG_RESUME_REQUIRED))
    }

    @Test
    fun `network recovery does not resume when external audio output was lost`() = runTest(testDispatcher) {
        prepareSongPlaying()

        networkTypeFlow.value = "Sin red"
        networkEventsFlow.emit("Sin red")
        advanceTimeBy(2_600L); runCurrent()
        playerErrorFlow.emit(networkError())
        runCurrent()

        clearMocks(mockStreamRepo, answers = false)
        every { mockPlaybackLogManager.isAutoResumeBlocked } returns false
        every { mockPlaybackLogManager.isRouteChangedSinceNetworkPause() } returns true

        networkTypeFlow.value = "Wi-Fi"
        networkEventsFlow.emit("Wi-Fi")
        advanceTimeBy(2_600L); runCurrent()

        coVerify(exactly = 0) { mockStreamRepo.getStreamInfo(any()) }
        assertThat(viewModel.playbackState.value)
            .isEqualTo(PlaybackState.Error(PlayerViewModel.MSG_AUDIO_ROUTE_LOST))
    }

    @Test
    fun `player confirmed playback clears the network error and pending resume`() = runTest(testDispatcher) {
        prepareSongPlaying()

        networkTypeFlow.value = "Sin red"
        playerErrorFlow.emit(networkError())
        runCurrent()
        assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Error::class.java)

        isPlayingFlow.value = false
        runCurrent()
        isPlayingFlow.value = true
        runCurrent()

        assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Playing::class.java)
        assertThat(viewModel.errorMessage.value).isNull()
    }

    @Test
    fun `restored session stays paused when the real player is paused`() {
        val song = Song("song_net", "Song Net", "Artist", "", 100L)

        assertThat(restoredPlaybackStateFor(song, isPlaying = false))
            .isEqualTo(PlaybackState.Paused(song, 0L))
    }

    @Test
    fun `restored session is playing when the real player is playing`() {
        val song = Song("song_net", "Song Net", "Artist", "", 100L)

        assertThat(restoredPlaybackStateFor(song, isPlaying = true))
            .isEqualTo(PlaybackState.Playing(song, 0L))
    }

    @Test
    fun `paused restored state is promoted when the real player starts playing`() = runTest(testDispatcher) {
        val song = Song("song_restore", "Restored", "Artist", "", 100L)
        val currentSongFlow = MutableStateFlow<Song?>(null)
        every { mockPlayerRepo.currentSong } returns currentSongFlow
        isPlayingFlow.value = false
        val restoredViewModel = createViewModel()

        currentSongFlow.value = song
        advanceTimeBy(1_000L)
        runCurrent()

        assertThat(restoredViewModel.playbackState.value)
            .isEqualTo(PlaybackState.Paused(song, 0L))

        isPlayingFlow.value = true
        advanceTimeBy(1_000L)
        runCurrent()

        assertThat(restoredViewModel.playbackState.value)
            .isEqualTo(PlaybackState.Playing(song, 0L))
    }

    @Test
    fun `scheduled stream retry does not resume after an external pause`() = runTest(testDispatcher) {
        prepareSongPlaying()
        var streamCalls = 0
        coEvery { mockStreamRepo.getStreamInfo(any()) } answers {
            streamCalls++
            Resource.Success("http://audio/fresh")
        }
        every { mockPlaybackLogManager.isAutoResumeBlocked } returns true
        every { mockPlaybackLogManager.isRouteChangedSinceNetworkPause() } returns false

        playerErrorFlow.emit(
            PlayerError(
                code = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                codeName = "ERROR_CODE_IO_BAD_HTTP_STATUS",
                message = "HTTP 500"
            )
        )
        runCurrent()

        advanceTimeBy(2_500L)
        runCurrent()

        assertThat(streamCalls).isEqualTo(0)
    }
}
