package com.xploitmusic.app.presentation.player

import com.xploitmusic.app.core.playback.PLAYBACK_CACHE_UNAVAILABLE_MESSAGE
import com.xploitmusic.app.core.playback.PlaybackCacheIndex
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
import com.xploitmusic.app.domain.repository.StreamRepository
import com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase
import com.xploitmusic.app.domain.usecase.GetLyricsUseCase
import com.xploitmusic.app.domain.usecase.ToggleFavoriteUseCase
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import java.io.IOException
import io.mockk.coVerify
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

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelOfflineCacheTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var viewModel: PlayerViewModel
    private lateinit var playerRepository: PlayerRepository
    private lateinit var getAudioStream: GetAudioStreamUseCase
    private lateinit var trackCacheWriter: TrackCacheWriter
    private lateinit var cacheIndex: PlaybackCacheIndex

    private val networkType = MutableStateFlow("Sin red")

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        playerRepository = mockk(relaxed = true) {
            every { isPlaying } returns flowOf(false)
            every { currentPosition } returns MutableStateFlow(0L)
            every { duration } returns flowOf(100_000L)
            every { trackEnded } returns MutableSharedFlow<Unit>()
            every { mediaItemTransition } returns flowOf(null)
            every { playerError } returns MutableSharedFlow<PlayerError>()
            coEvery { hasNextMediaItem() } returns false
        }
        getAudioStream = mockk(relaxed = true) {
            coEvery { this@mockk(any()) } returns Resource.Success("https://audio/fresh")
        }
        trackCacheWriter = mockk(relaxed = true)
        cacheIndex = PlaybackCacheIndex()

        viewModel = PlayerViewModel(
            playerRepository = playerRepository,
            getAudioStreamUseCase = getAudioStream,
            getLyricsUseCase = mockk<GetLyricsUseCase>(relaxed = true),
            toggleFavoriteUseCase = mockk<ToggleFavoriteUseCase>(relaxed = true),
            favoritesRepository = mockk<FavoritesRepository>(relaxed = true),
            streamRepository = mockk<StreamRepository>(relaxed = true),
            skipHandler = mockk<SkipHandler>(relaxed = true),
            playlistRepository = mockk(relaxed = true),
            queueManager = QueueManagerImpl(),
            offlineManager = mockk<OfflineManager>(relaxed = true).also {
                coEvery { it.getOfflineFilePath(any()) } returns null
            },
            analyticsLogger = mockk(relaxed = true),
            playbackLogManager = mockk<PlaybackLogManager>(relaxed = true).also {
                coEvery { it.currentNetworkType } returns networkType
                coEvery { it.networkEvents } returns MutableSharedFlow()
            },
            trackCacheWriter = trackCacheWriter,
            playbackCacheIndex = cacheIndex
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun song(id: String) = Song(id, "Song $id", "Artist", "", 180L)

    @Test
    fun `pista cacheada sin red y seleccion manual reproduce desde cache`() = runTest(testDispatcher) {
        val song = song("cached")
        every { trackCacheWriter.isFullyCached("cached") } returns true
        cacheIndex.record("cached", "https://stream.example/audio?id=viejo")

        viewModel.playSingleSong(song)
        runCurrent()

        coVerify(exactly = 0) { getAudioStream("cached") }
        coVerify(exactly = 1) { playerRepository.prepare("https://stream.example/audio?id=viejo", song) }
        coVerify(exactly = 1) { playerRepository.play() }
        assertThat(viewModel.playbackState.value).isInstanceOf(PlaybackState.Playing::class.java)
    }

    @Test
    fun `pista no cacheada sin red mantiene la pausa actual`() = runTest(testDispatcher) {
        val song = song("not-cached")
        every { trackCacheWriter.isFullyCached("not-cached") } returns false

        viewModel.playSingleSong(song)
        runCurrent()

        coVerify(exactly = 0) { getAudioStream("not-cached") }
        coVerify(exactly = 0) { playerRepository.prepare(any(), any()) }
        coVerify(exactly = 0) { playerRepository.play() }
        val state = viewModel.playbackState.value
        assertThat(state).isInstanceOf(PlaybackState.Error::class.java)
        assertThat((state as PlaybackState.Error).message).contains("Sin conexión a internet")
    }

    @Test
    fun `pista cacheada sin red que falla al abrirse reporta no disponible y no resuelve url`() =
        runTest(testDispatcher) {
            val song = song("corrupt-cache")
            every { trackCacheWriter.isFullyCached("corrupt-cache") } returns true
            // La pista figura como completamente cacheada, pero el acceso a la
            // caché falla al abrirla (archivo inválido / DataSource con IOException).
            coEvery { playerRepository.prepare(any(), song) } throws IOException("cache file invalid")

            viewModel.playSingleSong(song)
            runCurrent()

            // (c) No debe intentar resolver la URL remota.
            coVerify(exactly = 0) { getAudioStream(any()) }
            // Se intentó la URI sintética cache-only, no una URL de red.
            coVerify(exactly = 1) { playerRepository.prepare("xploit-cache://corrupt-cache", song) }
            coVerify(exactly = 0) { playerRepository.play() }

            // (a) Mensaje cache-only y (b) sin excepción propagada.
            val state = viewModel.playbackState.value
            assertThat(state).isInstanceOf(PlaybackState.Error::class.java)
            assertThat((state as PlaybackState.Error).message)
                .isEqualTo(PLAYBACK_CACHE_UNAVAILABLE_MESSAGE)
            assertThat(viewModel.errorMessage.value).isEqualTo(PLAYBACK_CACHE_UNAVAILABLE_MESSAGE)
        }
}
