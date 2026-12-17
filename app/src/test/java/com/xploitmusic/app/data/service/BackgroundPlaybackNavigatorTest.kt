package com.xploitmusic.app.data.service

import com.xploitmusic.app.core.playback.PLAYBACK_CACHE_UNAVAILABLE_MESSAGE
import com.xploitmusic.app.core.playback.PlaybackCacheIndex
import com.xploitmusic.app.core.playback.TrackCacheWriter
import com.xploitmusic.app.core.playback.playbackCacheUriFor
import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.data.repository.QueueManagerImpl
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.provider.ProviderError
import com.xploitmusic.app.domain.repository.FavoritesRepository
import com.xploitmusic.app.domain.repository.PlayerRepository
import com.xploitmusic.app.domain.repository.StreamRepository
import com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import org.junit.Before
import org.junit.Test
import org.junit.After
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.flow.flowOf
import io.mockk.every
import io.mockk.verify
import androidx.media3.common.PlaybackException

@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundPlaybackNavigatorTest {
    private val dispatcher = StandardTestDispatcher()
    @After fun teardown() { Dispatchers.resetMain() }

    private lateinit var playerRepository: PlayerRepository
    private lateinit var getAudioStream: GetAudioStreamUseCase
    private lateinit var favoritesRepository: FavoritesRepository
    private lateinit var streamRepository: StreamRepository
    private lateinit var offlineManager: OfflineManager
    private lateinit var queueManager: QueueManagerImpl
    private lateinit var mockLogManager: com.xploitmusic.app.core.util.PlaybackLogManager
    private lateinit var trackCacheWriter: TrackCacheWriter
    private lateinit var cacheIndex: PlaybackCacheIndex
    private lateinit var navigator: BackgroundPlaybackNavigator

    private fun song(id: String) = Song(id, "Song $id", "Artist", "", 180L)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        playerRepository = mockk(relaxed = true)
        getAudioStream = mockk()
        favoritesRepository = mockk()
        every { favoritesRepository.getFavorites() } returns flowOf(emptyList())
        every { favoritesRepository.getMostPlayed() } returns flowOf(emptyList())
        streamRepository = mockk()
        offlineManager = mockk()
        queueManager = QueueManagerImpl()
        mockLogManager = mockk(relaxed = true)
        trackCacheWriter = mockk(relaxed = true)
        cacheIndex = PlaybackCacheIndex()
        every { trackCacheWriter.isFullyCached(any()) } returns false
        navigator = BackgroundPlaybackNavigator(
            playerRepository,
            queueManager,
            favoritesRepository,
            getAudioStream,
            streamRepository,
            offlineManager,
            mockLogManager,
            trackCacheWriter,
            cacheIndex
        )
        coEvery { offlineManager.getOfflineFilePath(any()) } returns null
    }

    @Test
    fun `next plays from logical queue without a ViewModel`() = runTest {
        val first = song("1")
        val second = song("2")
        queueManager.setQueue(listOf(first, second), 0)
        coEvery { getAudioStream("2") } returns Resource.Success("https://audio/2")

        navigator.navigateNext()

        assertThat(queueManager.currentTrack.value).isEqualTo(second)
        coVerify(exactly = 1) { playerRepository.prepare("https://audio/2", second) }
        coVerify(exactly = 1) { playerRepository.play() }
    }

    @Test
    fun `next replenishes an exhausted logical queue`() = runTest {
        val current = song("1")
        val related = song("2")
        queueManager.setQueue(listOf(current), 0)
        coEvery { streamRepository.getRelatedSongs("1") } returns Resource.Success(listOf(related))
        coEvery { getAudioStream("2") } returns Resource.Success("https://audio/2")

        navigator.navigateNext()

        assertThat(queueManager.currentTrack.value).isEqualTo(related)
        coVerify(exactly = 1) { playerRepository.prepare("https://audio/2", related) }
    }

    @Test
    fun `resolved background prefetch is added to the native player queue`() = runTest {
        val first = song("1")
        val second = song("2")
        queueManager.setQueue(listOf(first, second), 0)
        coEvery { playerRepository.hasNextMediaItem() } returns false

        navigator.enqueuePrefetchedNextTrack(second, "https://audio/2")

        coVerify(exactly = 1) { playerRepository.addNextMediaItem("https://audio/2", second) }
        coVerify(exactly = 0) { playerRepository.prepare(any(), any()) }
    }

    @Test
    fun `background prefetch does not duplicate an existing native next item`() = runTest {
        val first = song("1")
        val second = song("2")
        queueManager.setQueue(listOf(first, second), 0)
        coEvery { playerRepository.hasNextMediaItem() } returns true

        navigator.enqueuePrefetchedNextTrack(second, "https://audio/2")

        coVerify(exactly = 0) { playerRepository.addNextMediaItem(any(), any()) }
    }

    @Test
    fun `background prefetch does not queue a song after logical queue changes`() = runTest {
        val first = song("1")
        val second = song("2")
        val third = song("3")
        queueManager.setQueue(listOf(first, second, third), 0)
        queueManager.skipToNext()
        coEvery { playerRepository.hasNextMediaItem() } returns false

        navigator.enqueuePrefetchedNextTrack(second, "https://audio/2")

        coVerify(exactly = 0) { playerRepository.addNextMediaItem(any(), any()) }
    }

    @Test
    fun `failed previous resolution restores logical position`() = runTest {
        val first = song("1")
        val second = song("2")
        queueManager.setQueue(listOf(first, second), 1)
        coEvery { getAudioStream("1") } returns Resource.Error("unavailable")

        navigator.navigatePrevious()

        assertThat(queueManager.currentTrack.value).isEqualTo(second)
        coVerify(exactly = 0) { playerRepository.prepare(any(), any()) }
    }

    @Test
    fun `automatic next plays queued songs even with recommendations disabled`() = runTest {
        queueManager.setQueue(listOf(song("1"), song("2")), 0)
        queueManager.toggleAutoplay()
        coEvery { getAudioStream("2") } returns Resource.Success("https://audio/2")

        navigator.navigateAutomatically()

        assertThat(queueManager.currentTrack.value?.id).isEqualTo("2")
        coVerify { playerRepository.awaitPlaybackStarted("2") }
    }

    @Test fun `duplicate automatic events do not enqueue extra skips and manual skip replaces pending load`() = runTest {
        queueManager.setQueue(listOf(song("1"), song("2"), song("3")), 0)
        var attempts = 0
        coEvery { getAudioStream("2") } coAnswers {
            if (++attempts == 1) awaitCancellation()
            Resource.Success("https://audio/2")
        }
        navigator.requestAutomaticNext()
        runCurrent()
        navigator.requestAutomaticNext()
        runCurrent()
        assertThat(attempts).isEqualTo(1)
        navigator.requestSkipNext()
        runCurrent()
        assertThat(attempts).isEqualTo(2)
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("2")
        coVerify(exactly = 1) { playerRepository.prepare(any(), any()) }
        coVerify(exactly = 0) { getAudioStream("3") }
    }

    @Test fun `hung load times out without launching queued stale commands`() = runTest {
        queueManager.setQueue(listOf(song("1"), song("2")), 0)
        coEvery { getAudioStream("2") } coAnswers { awaitCancellation() }
        navigator.requestAutomaticNext()
        runCurrent()
        advanceTimeBy(40_001)
        runCurrent()
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("1")
        coVerify { playerRepository.pause() }
        coVerify(exactly = 0) { playerRepository.prepare(any(), any()) }
    }

    @Test fun `buffering is not treated as successful playback`() = runTest {
        queueManager.setQueue(listOf(song("1"), song("2")), 0)
        coEvery { getAudioStream("2") } returns Resource.Success("https://audio/2")
        coEvery { playerRepository.awaitPlaybackStarted("2") } coAnswers { awaitCancellation() }
        navigator.requestAutomaticNext()
        runCurrent()
        advanceTimeBy(40_001)
        runCurrent()
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("2")
        coVerify { playerRepository.pause() }
    }

    @Test
    fun `fallo de red no salta canciones`() = runTest {
        val s1 = song("1")
        val s2 = song("2")
        val s3 = song("3")
        queueManager.setQueue(listOf(s1, s2, s3), 0)

        // getAudioStream for s2 fails with network error
        coEvery { getAudioStream("2") } returns Resource.Error("Sin conexión a internet")

        navigator.navigateNext()
        runCurrent()
        advanceTimeBy(3000L)
        runCurrent()

        // Queue index must remain at s1 (installedIndex), player paused, no skip to s3
        assertThat(queueManager.currentTrack.value).isEqualTo(s1)
        coVerify { playerRepository.pause() }
        coVerify(exactly = 0) { getAudioStream("3") }
    }

    @Test
    fun `La cancion cambio durante la carga no pausa el reproductor`() = runTest {
        val s1 = song("1")
        val s2 = song("2")
        queueManager.setQueue(listOf(s1, s2), 0)
        coEvery { getAudioStream("2") } returns Resource.Success("https://audio/2")
        coEvery { playerRepository.awaitPlaybackStarted("2") } throws IllegalStateException("La canción cambió durante la carga")

        navigator.navigateNext()
        runCurrent()

        coVerify(exactly = 0) { playerRepository.pause() }
    }

    @Test
    fun `Excepcion generica si pausa`() = runTest {
        val s1 = song("1")
        val s2 = song("2")
        queueManager.setQueue(listOf(s1, s2), 0)
        coEvery { getAudioStream("2") } returns Resource.Success("https://audio/2")
        coEvery { playerRepository.awaitPlaybackStarted("2") } throws RuntimeException("x")

        navigator.navigateNext()
        runCurrent()

        coVerify { playerRepository.pause() }
    }

    @Test
    fun `timeout error on same song retries play and does not pause`() = runTest {
        queueManager.setQueue(listOf(song("1"), song("2")), 0)
        coEvery { getAudioStream("2") } returns Resource.Success("https://audio/2")
        coEvery { playerRepository.awaitPlaybackStarted("2") } throws RuntimeException("timeout of 15 s reached")
        coEvery { playerRepository.currentMediaId() } returns "2"

        navigator.requestAutomaticNext()
        runCurrent()

        coVerify(atLeast = 1) { playerRepository.play() }
        coVerify(exactly = 0) { playerRepository.pause() }
    }

    @Test
    fun `prefetch reintenta tras fallo de red y se cancela al cambiar de cancion`() = runTest {
        val s1 = song("1")
        val s2 = song("2")
        val s3 = song("3")
        queueManager.setQueue(listOf(s1, s2, s3), 0)

        coEvery { getAudioStream("2") } returns Resource.Error("No se pudo resolver el servidor")

        navigator.prefetchNextTrack()
        runCurrent()

        // Change next track before prefetch retry finishes
        queueManager.skipToNext()
        runCurrent()

        // Pre-fetch for s2 should be cancelled and not queued
        coVerify(exactly = 0) { playerRepository.addNextMediaItem(any(), s2) }
    }

    @Test
    fun `awaitPlaybackStarted throws PlaybackException network failure pauses and does not advance queue`() = runTest {
        val s1 = song("1")
        val s2 = song("2")
        queueManager.setQueue(listOf(s1, s2), 0)

        coEvery { getAudioStream("2") } returns Resource.Success("https://audio/2")
        val netExc = PlaybackException("Network connection failed", null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        coEvery { playerRepository.awaitPlaybackStarted("2") } throws netExc

        navigator.navigateNext()
        runCurrent()

        coVerify { playerRepository.pause() }
        assertThat(queueManager.currentIndex.value).isEqualTo(1)
        verify { mockLogManager.log("PAUSA", "WARN", "origen=fallo-red-reproducir") }
    }

    @Test
    fun `f) with lock occupied navigator does not fetch radio nor add batch`() = runTest {
        val current = song("1")
        queueManager.setQueue(listOf(current), 0)
        queueManager.tryBeginAutoplayReload()

        navigator.navigateNext()

        coVerify(exactly = 0) { streamRepository.getRelatedSongs(any()) }
    }

    @Test
    fun `g) after fetching and adding lock is released in finally`() = runTest {
        val current = song("1")
        val related = song("2")
        queueManager.setQueue(listOf(current), 0)
        coEvery { streamRepository.getRelatedSongs("1") } returns Resource.Success(listOf(related))
        coEvery { getAudioStream("2") } returns Resource.Success("https://audio/2")

        navigator.navigateNext()

        assertThat(queueManager.tryBeginAutoplayReload()).isTrue()
    }

    @Test
    fun `h) with autoplay disabled navigator does not request radio nor search`() = runTest {
        val current = song("1")
        queueManager.setQueue(listOf(current), 0)
        queueManager.toggleAutoplay() // turns off

        navigator.navigateNext()

        coVerify(exactly = 0) { streamRepository.getRelatedSongs(any()) }
        coVerify(exactly = 0) { streamRepository.searchSongs(any()) }
    }

    @Test
    fun `i) lock released in middle of waiting allows navigator to acquire lock and fetch batch`() = runTest {
        val current = song("1")
        val related = song("2")
        queueManager.setQueue(listOf(current), 0)
        coEvery { streamRepository.getRelatedSongs("1") } returns Resource.Success(listOf(related))
        coEvery { getAudioStream("2") } returns Resource.Success("https://audio/2")

        queueManager.tryBeginAutoplayReload() // occupy lock

        backgroundScope.launch {
            kotlinx.coroutines.delay(300L)
            queueManager.endAutoplayReload()
        }

        navigator.navigateNext()

        coVerify(exactly = 1) { streamRepository.getRelatedSongs("1") }
        assertThat(queueManager.currentTrack.value).isEqualTo(related)
    }

    @Test
    fun `span expulsado sin red no abre url falsa y salta a la siguiente`() = runTest {
        val first = song("1")
        val expired = song("2")
        val next = song("3")
        queueManager.setQueue(listOf(first, expired, next), 0)
        every { trackCacheWriter.isFullyCached("2") } returns true
        coEvery { getAudioStream("2") } returns Resource.Error("Sin conexión a internet")
        coEvery { getAudioStream("3") } returns Resource.Success("https://audio/3")
        coEvery { playerRepository.awaitPlaybackStarted("2") } throws PlaybackException(
            PLAYBACK_CACHE_UNAVAILABLE_MESSAGE,
            null,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        )

        navigator.navigateNext()

        assertThat(queueManager.currentTrack.value).isEqualTo(next)
        coVerify(exactly = 0) { getAudioStream("2") }
        coVerify(exactly = 1) { playerRepository.prepare(playbackCacheUriFor("2"), expired) }
        coVerify(exactly = 1) { playerRepository.prepare("https://audio/3", next) }
        verify { mockLogManager.log("NAVEGACION", "WARN", "$PLAYBACK_CACHE_UNAVAILABLE_MESSAGE: 'Song 2'") }
    }

    @Test
    fun `pista cacheada antes del fix sin url registrada reproduce desde cache`() = runTest {
        val first = song("1")
        val cached = song("2")
        queueManager.setQueue(listOf(first, cached), 0)
        every { trackCacheWriter.isFullyCached("2") } returns true

        navigator.navigateNext()

        assertThat(queueManager.currentTrack.value).isEqualTo(cached)
        coVerify(exactly = 0) { getAudioStream("2") }
        coVerify(exactly = 1) { playerRepository.prepare(playbackCacheUriFor("2"), cached) }
        coVerify(exactly = 1) { playerRepository.play() }
    }

    @Test
    fun `automatic next after jumping to C plays D without A or B`() = runTest {
        val songs = listOf(song("A"), song("B"), song("C"), song("D"), song("E"))
        queueManager.setQueue(songs, 0)
        queueManager.jumpAndReorder(2)
        coEvery { getAudioStream("D") } returns Resource.Success("https://audio/D")

        navigator.navigateAutomatically()

        assertThat(queueManager.currentTrack.value?.id).isEqualTo("D")
        assertThat(queueManager.queue.value.map { it.id })
            .containsExactly("C", "D", "E").inOrder()
        assertThat(queueManager.queue.value.map { it.id }).containsNoneOf("A", "B")
        assertThat(queueManager.upNext.value.map { it.id }).containsExactly("E").inOrder()
        coVerify(exactly = 1) { playerRepository.prepare("https://audio/D", songs[3]) }
        coVerify(atLeast = 1) { playerRepository.play() }
        coVerify(exactly = 1) { playerRepository.awaitPlaybackStarted("D") }
    }

    @Test
    fun `restriccion de edad en segundo plano reproduce la version alternativa`() = runTest {
        val first = song("1")
        val second = song("2")
        queueManager.setQueue(listOf(first, second), 0)
        coEvery { getAudioStream("2") } returns
            Resource.Error(ProviderError.AgeRestricted("LOCAL_YOUTUBE").message.orEmpty())
        coEvery { streamRepository.getAlternativeStream(second) } returns "https://audio/alt"

        navigator.navigateNext()

        assertThat(queueManager.currentTrack.value).isEqualTo(second)
        coVerify(exactly = 1) { streamRepository.getAlternativeStream(second) }
        coVerify(exactly = 1) { playerRepository.prepare("https://audio/alt", second) }
        coVerify(exactly = 0) { playerRepository.prepare("https://audio/2", second) }
    }

    @Test
    fun `restriccion de edad sin alternativa no prepara la cancion original`() = runTest {
        val first = song("1")
        val second = song("2")
        queueManager.setQueue(listOf(first, second), 0)
        coEvery { getAudioStream("2") } returns
            Resource.Error(ProviderError.AgeRestricted("LOCAL_YOUTUBE").message.orEmpty())
        coEvery { streamRepository.getAlternativeStream(second) } returns null

        navigator.navigateNext()

        coVerify(exactly = 1) { streamRepository.getAlternativeStream(second) }
        coVerify(exactly = 0) { playerRepository.prepare(any(), second) }
    }

    @Test
    fun `error de red en segundo plano no busca version alternativa`() = runTest {
        val first = song("1")
        val second = song("2")
        queueManager.setQueue(listOf(first, second), 0)
        coEvery { getAudioStream("2") } returns Resource.Error("Sin conexión a internet")

        navigator.navigateNext()

        coVerify(exactly = 0) { streamRepository.getAlternativeStream(any()) }
        coVerify(exactly = 0) { playerRepository.prepare(any(), second) }
    }
}
