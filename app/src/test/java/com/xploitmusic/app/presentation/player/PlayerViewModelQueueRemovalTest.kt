package com.xploitmusic.app.presentation.player

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.core.util.PlaybackLogManager
import com.xploitmusic.app.data.repository.QueueManagerImpl
import com.xploitmusic.app.data.service.SkipHandler
import com.xploitmusic.app.domain.model.PlayerError
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.repository.FavoritesRepository
import com.xploitmusic.app.domain.repository.NaturalEnd
import com.xploitmusic.app.domain.repository.PlayerRepository
import com.xploitmusic.app.domain.repository.PlaylistRepository
import com.xploitmusic.app.domain.repository.PositionDiscontinuity
import com.xploitmusic.app.domain.repository.StreamRepository
import com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase
import com.xploitmusic.app.domain.usecase.GetLyricsUseCase
import com.xploitmusic.app.domain.usecase.ToggleFavoriteUseCase
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelQueueRemovalTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var viewModel: PlayerViewModel
    private lateinit var repository: TimelinePlayerRepository
    private lateinit var queueManager: QueueManagerImpl

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        queueManager = QueueManagerImpl().apply {
            if (isAutoplayEnabled.value) toggleAutoplay()
        }
        repository = TimelinePlayerRepository()

        val playbackLogManager = mockk<PlaybackLogManager>(relaxed = true) {
            coEvery { currentNetworkType } returns MutableStateFlow("Wi-Fi")
            coEvery { networkEvents } returns MutableSharedFlow()
        }
        viewModel = PlayerViewModel(
            playerRepository = repository,
            getAudioStreamUseCase = mockk<GetAudioStreamUseCase>(relaxed = true),
            getLyricsUseCase = mockk<GetLyricsUseCase>(relaxed = true),
            toggleFavoriteUseCase = mockk<ToggleFavoriteUseCase>(relaxed = true),
            favoritesRepository = mockk<FavoritesRepository>(relaxed = true),
            streamRepository = mockk<StreamRepository>(relaxed = true),
            skipHandler = mockk<SkipHandler>(relaxed = true),
            playlistRepository = mockk<PlaylistRepository>(relaxed = true),
            queueManager = queueManager,
            offlineManager = mockk(relaxed = true),
            analyticsLogger = mockk(relaxed = true),
            playbackLogManager = playbackLogManager
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `T1 borrar B de upNext deja el timeline sin B y la natural reproduce C`() =
        runTest(testDispatcher) {
            val a = song("A")
            val b = song("B")
            val c = song("C")
            queueManager.setQueue(listOf(a, b, c), 0)
            repository.seed(listOf(a, b, c), 0)

            viewModel.removeSongFromQueue(0)
            runCurrent()

            assertThat(repository.timeline.map { it.id }).containsExactly("A", "C").inOrder()

            repository.advance()
            runCurrent()
            assertThat(repository.currentSong.value?.id).isEqualTo("C")
        }

    @Test
    fun `T3 borrar C no cambia la cancion actual ni la posicion`() =
        runTest(testDispatcher) {
            val a = song("A")
            val b = song("B")
            val c = song("C")
            queueManager.setQueue(listOf(a, b, c), 0)
            repository.seed(listOf(a, b, c), 0)
            repository.seekTo(30_000L)

            viewModel.removeSongFromQueue(1)
            runCurrent()

            assertThat(repository.currentSong.value?.id).isEqualTo("A")
            assertThat(repository.currentPosition.value).isEqualTo(30_000L)
        }

    private fun song(id: String) = Song(
        id = id,
        title = id,
        artist = "Artista",
        thumbnailUrl = "",
        durationSeconds = 100,
        streamUrl = "https://audio/$id"
    )
}

/**
 * Timeline mínima para comprobar qué hace removeSongFromQueue sobre los items
 * que ExoPlayer tiene encolados.
 */
private class TimelinePlayerRepository : PlayerRepository by mockk(relaxed = true) {

    val timeline = mutableListOf<Song>()
    var currentIndex = 0

    private val _currentSong = MutableStateFlow<Song?>(null)
    private val _currentPosition = MutableStateFlow(0L)
    private val _mediaItemTransition = MutableSharedFlow<String?>()

    override val currentSong = _currentSong
    override val isPlaying = MutableStateFlow(false)
    override val currentPosition = _currentPosition
    override val duration = MutableStateFlow(0L)
    override val trackEnded = MutableSharedFlow<Unit>()
    override val mediaItemTransition = _mediaItemTransition
    override val positionDiscontinuity = MutableSharedFlow<PositionDiscontinuity>()
    override val naturalEnd = MutableSharedFlow<NaturalEnd>()
    override val playerError = MutableSharedFlow<PlayerError>()

    fun seed(songs: List<Song>, startIndex: Int) {
        timeline.clear()
        timeline.addAll(songs)
        currentIndex = startIndex
        _currentSong.value = songs[startIndex]
    }

    fun advance() {
        if (currentIndex < timeline.lastIndex) {
            currentIndex++
            _currentSong.value = timeline[currentIndex]
            _mediaItemTransition.tryEmit(timeline[currentIndex].id)
        }
    }

    override suspend fun play() = Unit
    override suspend fun pause() = Unit
    override suspend fun seekTo(position: Long) {
        _currentPosition.value = position
    }
    override suspend fun prepare(url: String, song: Song) {
        timeline.clear()
        timeline.add(song)
        currentIndex = 0
        _currentSong.value = song
    }
    override suspend fun addNextMediaItem(url: String, song: Song) {
        timeline.add(currentIndex + 1, song)
    }
    override suspend fun clearUpcomingMediaItems() {
        if (currentIndex >= 0 && currentIndex + 1 < timeline.size) {
            timeline.subList(currentIndex + 1, timeline.size).clear()
        }
    }
    override suspend fun removeUpcomingMediaItem(index: Int) {
        val target = currentIndex + 1 + index
        if (target > currentIndex && target < timeline.size) {
            timeline.removeAt(target)
        }
    }
    override suspend fun clearQueue() {
        timeline.clear()
        currentIndex = -1
        _currentSong.value = null
    }
    override suspend fun hasNextMediaItem(): Boolean = currentIndex < timeline.lastIndex
    override suspend fun skipToNext() {
        advance()
    }
    override suspend fun awaitPlaybackStarted(songId: String) = Unit
    override fun release() = Unit
    override fun setRepeatMode(repeatMode: Int) = Unit
    override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) = Unit
    override suspend fun currentMediaId(): String? = timeline.getOrNull(currentIndex)?.id
}
