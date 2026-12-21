package com.xploitmusic.app.presentation.player

import androidx.media3.common.PlaybackException
import com.xploitmusic.app.core.util.PlaybackLogManager
import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.data.repository.QueueManagerImpl
import com.xploitmusic.app.data.service.SkipHandler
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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelSkipNoticeTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var viewModel: PlayerViewModel
    private lateinit var mockPlayerRepo: PlayerRepository
    private lateinit var mockGetStream: GetAudioStreamUseCase
    private lateinit var queueManager: QueueManagerImpl
    private lateinit var mockPlaybackLogManager: PlaybackLogManager
    private val networkTypeFlow = MutableStateFlow("Wi-Fi")
    private val networkEventsFlow = MutableSharedFlow<String>(extraBufferCapacity = 16)
    private val playerErrorFlow = MutableSharedFlow<PlayerError>()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        mockPlayerRepo = mockk(relaxed = true) {
            every { isPlaying } returns flowOf(true)
            every { currentPosition } returns MutableStateFlow(5000L)
            every { duration } returns flowOf(100000L)
            every { trackEnded } returns flowOf(Unit)
            every { mediaItemTransition } returns flowOf(null)
            every { playerError } returns playerErrorFlow
            coEvery { hasNextMediaItem() } returns false
        }
        mockGetStream = mockk(relaxed = true) {
            coEvery { this@mockk(any()) } returns Resource.Success("http://audio/fresh")
        }
        queueManager = QueueManagerImpl()
        mockPlaybackLogManager = mockk(relaxed = true) {
            coEvery { currentNetworkType } returns networkTypeFlow
            coEvery { networkEvents } returns networkEventsFlow
        }

        viewModel = PlayerViewModel(
            playerRepository = mockPlayerRepo,
            getAudioStreamUseCase = mockGetStream,
            getLyricsUseCase = mockk<GetLyricsUseCase>(relaxed = true),
            toggleFavoriteUseCase = mockk<ToggleFavoriteUseCase>(relaxed = true),
            favoritesRepository = mockk<FavoritesRepository>(relaxed = true),
            streamRepository = mockk<StreamRepository>(relaxed = true),
            skipHandler = mockk<SkipHandler>(relaxed = true),
            playlistRepository = mockk(relaxed = true),
            queueManager = queueManager,
            offlineManager = mockk(relaxed = true),
            analyticsLogger = mockk(relaxed = true),
            playbackLogManager = mockPlaybackLogManager
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `aviso al agotar 3 reintentos con HTTP 2004`() = runTest(testDispatcher) {
        val skipped = song("skipped-2004", "Si Tú Me Vieras")
        val next = song("next-2004", "Siguiente")
        viewModel.playSong(skipped, listOf(skipped, next))
        runCurrent()

        emitThreeErrors(
            PlayerError(
                code = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                codeName = "ERROR_CODE_IO_BAD_HTTP_STATUS (2004)",
                message = "Error del servidor de audio (HTTP Source error)"
            )
        )

        assertThat(viewModel.skippedTrackNotice.value).isEqualTo("Si Tú Me Vieras")
    }

    @Test
    fun `aviso al agotar 3 reintentos con un codigo no 2004`() = runTest(testDispatcher) {
        val skipped = song("skipped-2001", "Otra Canción")
        val next = song("next-2001", "Después")
        viewModel.playSong(skipped, listOf(skipped, next))
        runCurrent()

        emitThreeErrors(
            PlayerError(
                code = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                codeName = "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED (2001)",
                message = "Error de red: verifica tu conexión a internet"
            )
        )

        assertThat(viewModel.skippedTrackNotice.value).isEqualTo("Otra Canción")
    }

    @Test
    fun `sin aviso en error no reintentable`() = runTest(testDispatcher) {
        val current = song("current-nr", "Actual")
        val next = song("next-nr", "Siguiente")
        viewModel.playSong(current, listOf(current, next))
        runCurrent()

        playerErrorFlow.emit(
            PlayerError(
                code = PlaybackException.ERROR_CODE_DECODING_FAILED,
                codeName = "ERROR_CODE_DECODING_FAILED (3003)",
                message = "Error al decodificar el audio"
            )
        )
        runCurrent()

        assertThat(viewModel.skippedTrackNotice.value).isNull()

        advanceTimeBy(1500L)
        runCurrent()

        assertThat(viewModel.skippedTrackNotice.value).isNull()
    }

    private suspend fun TestScope.emitThreeErrors(error: PlayerError) {
        playerErrorFlow.emit(error)
        advanceTimeBy(1000L)
        runCurrent()

        playerErrorFlow.emit(error)
        advanceTimeBy(2000L)
        runCurrent()

        playerErrorFlow.emit(error)
        runCurrent()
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
