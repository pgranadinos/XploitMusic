package com.xploitmusic.app.presentation.player

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.core.playback.PlaybackCacheIndex
import com.xploitmusic.app.core.util.PlaybackLogManager
import com.xploitmusic.app.core.util.Resource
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerViewModelHttp403RetryTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var viewModel: PlayerViewModel
    private lateinit var mockPlayerRepo: PlayerRepository
    private lateinit var mockGetStream: GetAudioStreamUseCase
    private lateinit var mockStreamRepo: StreamRepository
    private lateinit var queueManager: QueueManagerImpl
    private lateinit var playbackCacheIndex: PlaybackCacheIndex
    private lateinit var mockPlaybackLogManager: PlaybackLogManager
    private val networkTypeFlow = MutableStateFlow("Wi-Fi")
    private val networkEventsFlow = MutableSharedFlow<String>(extraBufferCapacity = 16)
    private val playerErrorFlow = MutableSharedFlow<PlayerError>()
    private val isPlayingFlow = MutableStateFlow(true)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        mockPlayerRepo = mockk(relaxed = true) {
            every { isPlaying } returns isPlayingFlow
            every { currentPosition } returns MutableStateFlow(5000L)
            every { duration } returns flowOf(100000L)
            every { trackEnded } returns flowOf(Unit)
            every { mediaItemTransition } returns flowOf(null)
            every { playerError } returns playerErrorFlow
            coEvery { hasNextMediaItem() } returns false
        }
        mockGetStream = mockk(relaxed = true)
        mockStreamRepo = mockk(relaxed = true)
        queueManager = QueueManagerImpl()
        playbackCacheIndex = PlaybackCacheIndex()
        mockPlaybackLogManager = mockk(relaxed = true) {
            every { currentNetworkType } returns networkTypeFlow
            every { networkEvents } returns networkEventsFlow
        }
        val offlineManager = mockk<com.xploitmusic.app.data.repository.OfflineManager>(relaxed = true)
        coEvery { offlineManager.getOfflineFilePath(any()) } returns null

        viewModel = PlayerViewModel(
            playerRepository = mockPlayerRepo,
            getAudioStreamUseCase = mockGetStream,
            getLyricsUseCase = mockk<GetLyricsUseCase>(relaxed = true),
            toggleFavoriteUseCase = mockk<ToggleFavoriteUseCase>(relaxed = true),
            favoritesRepository = mockk<FavoritesRepository>(relaxed = true),
            streamRepository = mockStreamRepo,
            skipHandler = mockk<SkipHandler>(relaxed = true),
            playlistRepository = mockk(relaxed = true),
            queueManager = queueManager,
            offlineManager = offlineManager,
            analyticsLogger = mockk(relaxed = true),
            playbackLogManager = mockPlaybackLogManager,
            playbackCacheIndex = playbackCacheIndex
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `A 403 primer intento y reintento OK reproduce sin error ni salto`() =
        runTest(testDispatcher) {
            val song = song("s1", "Una")
            val next = song("s2", "Dos")
            playbackCacheIndex.record("s1", "https://old.example/audio")
            var calls = 0
            coEvery { mockGetStream(any()) } answers {
                calls++
                if (calls == 1) throw badHttp403() else Resource.Success("https://fresh.example/audio")
            }

            viewModel.playSong(song, listOf(song, next))
            runCurrent()
            runCurrent()

            assertThat(viewModel.playbackState.value)
                .isNotInstanceOf(PlaybackState.Error::class.java)
            assertThat(viewModel.skippedTrackNotice.value).isNull()
            assertThat(playbackCacheIndex.urlFor("s1")).isNull()
            coVerify(exactly = 2) { mockGetStream("s1") }
        }

    @Test
    fun `B 403 dos veces con siguiente emite notice y salta una vez`() =
        runTest(testDispatcher) {
            val song = song("s1", "Una")
            val next = song("s2", "Dos")
            coEvery { mockGetStream(any()) } throws badHttp403()

            viewModel.playSong(song, listOf(song, next))
            runCurrent()
            advanceTimeBy(1500L)
            runCurrent()

            assertThat(viewModel.skippedTrackNotice.value).isEqualTo("Una")
            assertThat(queueManager.currentTrack.value?.id).isEqualTo("s2")
            coVerify(exactly = 2) { mockGetStream("s1") }
        }

    @Test
    fun `C 403 dos veces sin siguiente estado Error sin notice`() =
        runTest(testDispatcher) {
            val song = song("s1", "Una")
            coEvery { mockGetStream(any()) } throws badHttp403()

            viewModel.playSingleSong(song)
            runCurrent()

            assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Error::class.java)
            assertThat(viewModel.skippedTrackNotice.value).isNull()
            coVerify(exactly = 2) { mockGetStream("s1") }
        }

    @Test
    fun `D generacion cambiada no emite aviso del 403 anterior`() =
        runTest(testDispatcher) {
            val song = song("s1", "Una")
            val next = song("s2", "Dos")
            val other = song("s3", "Otra")
            var calls = 0
            coEvery { mockGetStream("s1") } answers {
                calls++
                if (calls == 1) throw badHttp403()
                viewModel.playSingleSong(other)
                throw badHttp403()
            }
            coEvery { mockGetStream("s3") } returns Resource.Success("https://fresh.example/otra")

            viewModel.playSong(song, listOf(song, next))
            runCurrent()

            assertThat(viewModel.skippedTrackNotice.value).isNull()
        }

    @Test
    fun `E IOException sigue la rama de red`() = runTest(testDispatcher) {
        val song = song("s1", "Una")
        val next = song("s2", "Dos")
        coEvery { mockGetStream(any()) } throws IOException("boom")

        viewModel.playSong(song, listOf(song, next))
        runCurrent()

        assertThat(mockPlaybackLogManager.currentNetworkType.value).isEqualTo("Wi-Fi")
        assertThat(viewModel.errorMessage.value).isNotNull()
        assertThat(viewModel.skippedTrackNotice.value).isNull()
        coVerify(exactly = 1) { mockGetStream("s1") }
    }

    @Test
    fun `F tras un exito, otro 403 de la misma generacion vuelve a reintentar`() =
        runTest(testDispatcher) {
            val song = song("s1", "Una")
            val next = song("s2", "Dos")
            var calls = 0
            coEvery { mockGetStream("s1") } answers {
                calls++
                if (calls == 1 || calls == 3) {
                    throw badHttp403()
                } else {
                    Resource.Success("https://fresh.example/audio")
                }
            }

            viewModel.playSong(song, listOf(song, next))
            runCurrent()
            assertThat(viewModel.playbackState.value)
                .isNotInstanceOf(PlaybackState.Error::class.java)

            playerErrorFlow.emit(
                PlayerError(
                    code = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                    codeName = "ERROR_CODE_IO_BAD_HTTP_STATUS (2004)",
                    message = "Error del servidor de audio (HTTP Source error)"
                )
            )
            advanceTimeBy(1000L)
            runCurrent()

            assertThat(viewModel.skippedTrackNotice.value).isNull()
            assertThat(queueManager.currentTrack.value?.id).isEqualTo("s1")
        }

    @Test
    fun `G el reset de keepForeground espera a READY tras el reintento`() =
        runTest(testDispatcher) {
            isPlayingFlow.value = false
            val song = song("s1", "Una")
            val next = song("s2", "Dos")
            var calls = 0
            coEvery { mockGetStream("s1") } answers {
                calls++
                if (calls == 1) {
                    throw badHttp403()
                } else {
                    Resource.Success("https://fresh.example/audio")
                }
            }

            viewModel.playSong(song, listOf(song, next))
            runCurrent()

            verify(exactly = 0) {
                mockPlaybackLogManager.setKeepForegroundForPendingResume(
                    false,
                    "ready-exito-stream"
                )
            }

            isPlayingFlow.value = true
            runCurrent()

            verify(exactly = 1) {
                mockPlaybackLogManager.setKeepForegroundForPendingResume(
                    false,
                    "ready-exito-stream"
                )
            }
        }

    @Test
    fun `reintento por error de player activa keepForeground y lo libera al volver a reproducir`() =
        runTest(testDispatcher) {
            isPlayingFlow.value = false
            val song = song("s1", "Una")
            val next = song("s2", "Dos")
            coEvery { mockGetStream("s1") } returns Resource.Success("https://fresh.example/audio")
            viewModel.playSong(song, listOf(song, next))
            runCurrent()

            playerErrorFlow.emit(
                PlayerError(
                    code = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                    codeName = "ERROR_CODE_IO_BAD_HTTP_STATUS (2004)",
                    message = "Error del servidor de audio (HTTP Source error)"
                )
            )
            runCurrent()

            verify(exactly = 1) {
                mockPlaybackLogManager.setKeepForegroundForPendingResume(true, "reintento-stream")
            }
            verify(exactly = 0) {
                mockPlaybackLogManager.setKeepForegroundForPendingResume(false, "ready-exito-stream")
            }

            isPlayingFlow.value = true
            runCurrent()

            verify(exactly = 1) {
                mockPlaybackLogManager.setKeepForegroundForPendingResume(false, "ready-exito-stream")
            }

            advanceTimeBy(1000L)
            runCurrent()
        }

    private fun badHttp403(): PlaybackException {
        val cause = HttpDataSource.InvalidResponseCodeException(
            403,
            "HTTP 403",
            null,
            emptyMap(),
            DataSpec.Builder().setUri(Uri.parse("https://example.com/audio")).build(),
            ByteArray(0)
        )
        return PlaybackException(
            "Source error",
            cause,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        )
    }

    private fun song(id: String, title: String) = Song(
        id = id,
        title = title,
        artist = "Artista",
        thumbnailUrl = "",
        durationSeconds = 100,
        streamUrl = "https://audio/$id"
    )
}
