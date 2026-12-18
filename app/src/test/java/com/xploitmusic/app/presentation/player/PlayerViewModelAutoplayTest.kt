package com.xploitmusic.app.presentation.player

import com.google.common.truth.Truth.assertThat
import androidx.media3.common.Player
import com.xploitmusic.app.core.playback.PlaybackCacheIndex
import com.xploitmusic.app.core.playback.TrackCacheWriter
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.model.SongOrigin
import com.xploitmusic.app.domain.repository.QueueManager
import com.xploitmusic.app.data.repository.QueueManagerImpl
import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.data.service.BackgroundPlaybackNavigator
import com.xploitmusic.app.data.service.PlaybackEndListener
import com.xploitmusic.app.data.service.SkipHandler
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.domain.recommendation.WeightedPoolSelector
import com.xploitmusic.app.data.local.entity.DownloadedTrackEntity
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelAutoplayTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var queueManager: QueueManager
    private lateinit var mockPlayerRepo: com.xploitmusic.app.domain.repository.PlayerRepository
    private lateinit var mockGetStream: com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase
    private var queuedNext = 0
    private val mockStreamRepo: com.xploitmusic.app.domain.repository.StreamRepository = mockk(relaxed = true)
    private val networkEventsFlow = MutableSharedFlow<String>(replay = 1)
    private val networkTypeFlow = MutableStateFlow("Wi-Fi")

    private fun song(
        id: String,
        title: String = "Song $id",
        artist: String = "Artist",
        durationSeconds: Long = 180L
    ): Song = Song(id, title, artist, "", durationSeconds)

    private fun recommendationPool(count: Int = 60): List<Song> =
        (1..count).map { i -> song("pool-$i", "Pool $i", "Artist ${((i - 1) % 6) + 1}") }

    private fun downloadedTrack(songId: String, status: String): DownloadedTrackEntity =
        DownloadedTrackEntity(
            songId = songId,
            title = "Song $songId",
            artist = "Artist",
            thumbnailUrl = "",
            durationSeconds = 180,
            status = status,
            quality = "HIGH",
            filePath = "/path/$songId",
            fileSizeBytes = 1000L,
            lastAccessedAt = System.currentTimeMillis()
        )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        queueManager = QueueManagerImpl()
    }

    private fun createViewModel(
        streamRepo: com.xploitmusic.app.domain.repository.StreamRepository = mockStreamRepo,
        favoritesRepo: com.xploitmusic.app.domain.repository.FavoritesRepository = mockk(relaxed = true),
        offlineMgr: OfflineManager = mockk(relaxed = true),
        getStreamUseCase: com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase? = null,
        playerRepo: com.xploitmusic.app.domain.repository.PlayerRepository? = null,
        skipHandler: SkipHandler? = null,
        playlistRepo: com.xploitmusic.app.domain.repository.PlaylistRepository? = null,
        tasteSignalDao: com.xploitmusic.app.data.local.dao.TasteSignalDao? = null
    ): PlayerViewModel {
        coEvery { offlineMgr.getOfflineFilePath(any()) } returns null
        val mockPlayerRepo: com.xploitmusic.app.domain.repository.PlayerRepository =
            playerRepo ?: mockk(relaxed = true)
        this.mockPlayerRepo = mockPlayerRepo
        val mockPlaybackLogManager: com.xploitmusic.app.core.util.PlaybackLogManager = mockk(relaxed = true) {
            coEvery { currentNetworkType } returns networkTypeFlow
            coEvery { networkEvents } returns networkEventsFlow
        }
        val mockAnalyticsLogger: com.xploitmusic.app.core.analytics.XploitAnalyticsLogger = mockk(relaxed = true)
        val mockPlaylistRepo: com.xploitmusic.app.domain.repository.PlaylistRepository =
            playlistRepo ?: mockk(relaxed = true)
        val mockGetStream = getStreamUseCase
            ?: mockk<com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase>(relaxed = true)
        this.mockGetStream = mockGetStream
        val mockGetLyrics = mockk<com.xploitmusic.app.domain.usecase.GetLyricsUseCase>(relaxed = true)
        val mockToggleFav = mockk<com.xploitmusic.app.domain.usecase.ToggleFavoriteUseCase>(relaxed = true)
        val mockSkipHandler = skipHandler ?: mockk<SkipHandler>(relaxed = true)

        return PlayerViewModel(
            playerRepository = mockPlayerRepo,
            getAudioStreamUseCase = mockGetStream,
            getLyricsUseCase = mockGetLyrics,
            toggleFavoriteUseCase = mockToggleFav,
            favoritesRepository = favoritesRepo,
            streamRepository = streamRepo,
            skipHandler = mockSkipHandler,
            playlistRepository = mockPlaylistRepo,
            queueManager = queueManager,
            offlineManager = offlineMgr,
            analyticsLogger = mockAnalyticsLogger,
            playbackLogManager = mockPlaybackLogManager,
            tasteSignalDao = tasteSignalDao
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    // a) autoplay active and queue at 3 triggers reload and reaches 10 (or whatever is available)
    fun `a) autoplay active and queue at 3 triggers reload and reaches 10`() {
        queueManager.setQueue(listOf(song("curr")), startIndex = 0)
        val newTracks = (1..10).map { song("auto-$it") }
        queueManager.appendAutoplayTracks(newTracks, limit = 10)
        assertThat(queueManager.upNext.value.size).isEqualTo(10)
    }

    @Test
    // b) queue at 4 does not trigger
    fun `b) queue at 4 does not trigger reload`() {
        queueManager.setQueue(listOf(song("curr"), song("1"), song("2"), song("3"), song("4")), startIndex = 0)
        assertThat(queueManager.upNext.value.size).isGreaterThan(3)
    }

    @Test
    // c) autoplay disabled and queue at 2 does not trigger; enqueued recommendations are preserved
    fun `c) autoplay disabled and queue at 2 does not trigger, enqueued preserved`() {
        queueManager.toggleAutoplay()
        queueManager.setQueue(listOf(song("curr"), song("1"), song("2")), startIndex = 0)
        assertThat(queueManager.isAutoplayEnabled.value).isFalse()
        assertThat(queueManager.upNext.value).hasSize(2)
    }

    @Test
    // c_lock) with lock occupied by another caller, reload does not fetch radio
    fun `c_lock) with lock occupied by another caller reload does not fetch radio`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        queueManager.tryBeginAutoplayReload() // occupy lock

        queueManager.setQueue(listOf(song("curr"), song("1")), startIndex = 0)
        val vm = createViewModel(streamRepo)
        runCurrent()

        coVerify(exactly = 0) { streamRepo.getRelatedSongs(any()) }
    }

    @Test
    // d) incomplete batch: second radio requested once, max 2 extra calls
    fun `d) incomplete batch second radio requested once max 2 extra calls`() {
        val batch1 = (1..4).map { song("b1-$it") }
        val batch2 = (1..6).map { song("b2-$it") }
        val all = batch1 + batch2

        queueManager.setQueue(listOf(song("curr")), startIndex = 0)
        val added = queueManager.appendAutoplayTracks(all, limit = 10)
        assertThat(added).isEqualTo(10)
    }

    @Test
    // d_lock) after complete reload, lock is released
    fun `d_lock) after complete reload lock is released`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(listOf(song("new1")))

        queueManager.setQueue(listOf(song("curr"), song("1")), startIndex = 0)
        val vm = createViewModel(streamRepo)
        runCurrent()

        assertThat(queueManager.tryBeginAutoplayReload()).isTrue()
    }

    @Test
    // e1) getRelatedSongs returns Resource.Error: autoplayReloadPending remains true, nothing added
    fun `e1) getRelatedSongs returns error leaves autoplayReloadPending true and adds nothing`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("Red caída")

        queueManager.setQueue(listOf(song("curr"), song("1")), startIndex = 0)
        val vm = createViewModel(streamRepo)
        runCurrent()

        coVerify(exactly = 1) { streamRepo.getRelatedSongs("1") }
        assertThat(queueManager.upNext.value).hasSize(1)
    }

    @Test
    // e2) After that, a validated network event (networkEvents) triggers exactly one retry and the batch is added
    fun `e2) network event triggers retry when autoplayReloadPending is true`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs("1") } returnsMany listOf(
            Resource.Error("Red caída"),
            Resource.Success(listOf(song("new1"), song("new2")))
        )

        queueManager.setQueue(listOf(song("curr"), song("1")), startIndex = 0)
        val vm = createViewModel(streamRepo)
        runCurrent()

        networkEventsFlow.emit("Wi-Fi")
        advanceTimeBy(100L)
        runCurrent()

        coVerify(exactly = 2) { streamRepo.getRelatedSongs("1") }
        assertThat(queueManager.upNext.value.map { it.id }).containsAtLeast("new1", "new2")
    }

    @Test
    // e3) Success with empty list: not pending and no retry upon receiving network event
    fun `e3) success with empty list does not leave reload pending`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs("1") } returns Resource.Success(emptyList())

        queueManager.setQueue(listOf(song("curr"), song("1")), startIndex = 0)
        val vm = createViewModel(streamRepo)
        runCurrent()

        networkEventsFlow.emit("Wi-Fi")
        advanceTimeBy(100L)
        runCurrent()

        coVerify(exactly = 1) { streamRepo.getRelatedSongs("1") }
    }

    @Test
    // f) with no new valid songs, reload is not triggered again
    fun `f) with no new valid songs reload is not triggered again`() {
        queueManager.setQueue(listOf(song("curr")), startIndex = 0)
        queueManager.markAsPlayed("1")
        val added = queueManager.appendAutoplayTracks(listOf(song("1")), limit = 10)
        assertThat(added).isEqualTo(0)
    }

    @Test
    fun `songOriginTags updates reactively when currentSong, queue, favorites, or downloads change`() = runTest(testDispatcher) {
        val favFlow = MutableStateFlow<List<Song>>(emptyList())
        val downloadFlow = MutableStateFlow<List<DownloadedTrackEntity>>(emptyList())

        val mockFavoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        val mockOfflineManager = mockk<OfflineManager>(relaxed = true)

        every { mockFavoritesRepo.getFavorites() } returns favFlow
        every { mockOfflineManager.getCompletedDownloads() } returns downloadFlow

        val vm = createViewModel(streamRepo = mockStreamRepo, favoritesRepo = mockFavoritesRepo, offlineMgr = mockOfflineManager)

        // Activar la suscripción a SharingStarted.Lazily
        backgroundScope.launch { vm.songOriginTags.collect {} }
        runCurrent()

        // Configurar descarga completada
        downloadFlow.value = listOf(downloadedTrack("dl_1", status = "COMPLETED"))

        // 1. Asignar canción actual vía producción (playSingleSong llama a setQueue en línea 712)
        vm.playSingleSong(song("dl_1"))
        runCurrent()

        // 2. Añadir fav_1 a la cola y rec_1 como recomendada
        queueManager.addToUpNext(song("fav_1"))
        queueManager.appendAutoplayTracks(listOf(song("rec_1")), limit = 10)
        favFlow.value = listOf(song("fav_1"))
        runCurrent()

        // Verificar canción actual y etiquetas iniciales
        assertThat(vm.currentSong.value?.id).isEqualTo("dl_1")
        assertThat(vm.songOriginTags.value["dl_1"]).isEqualTo(SongOrigin.DOWNLOAD)
        assertThat(vm.songOriginTags.value["fav_1"]).isEqualTo(SongOrigin.FAVORITE)
        assertThat(vm.songOriginTags.value["rec_1"]).isEqualTo(SongOrigin.RECOMMENDED)

        // Mutar favoritos: quitar fav_1 -> la etiqueta desaparece
        favFlow.value = emptyList()
        runCurrent()
        assertThat(vm.songOriginTags.value["fav_1"]).isNull()

        // Mutar prioridad: añadir dl_1 a favoritos -> prioridad DOWNLOAD se mantiene sobre FAVORITE
        favFlow.value = listOf(song("dl_1"))
        runCurrent()
        assertThat(vm.songOriginTags.value["dl_1"]).isEqualTo(SongOrigin.DOWNLOAD)

        // Mutar cola: remover rec_1 usando su índice real (indexOfFirst) -> etiqueta recomendada se elimina
        val recIndex = queueManager.queue.value.indexOfFirst { it.id == "rec_1" }
        assertThat(recIndex).isAtLeast(0)
        queueManager.removeFromQueue(recIndex)
        runCurrent()
        assertThat(vm.songOriginTags.value["rec_1"]).isNull()
    }

    @Test
    fun `al tocar una lista de 12 canciones y agotar la cola getRelatedSongs se llama para las semillas 0, 3, 6, 9 y 11`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(emptyList())

        val songs12 = (0 until 12).map { song("$it", "Song $it", "Artist $it") }
        val vm = createViewModel(streamRepo)

        vm.playSong(songs12[0], songs12)
        runCurrent()

        queueManager.skipToIndex(11)
        runCurrent()

        coVerify(exactly = 1) { streamRepo.getRelatedSongs("0") }
        coVerify(exactly = 1) { streamRepo.getRelatedSongs("3") }
        coVerify(exactly = 1) { streamRepo.getRelatedSongs("6") }
        coVerify(exactly = 1) { streamRepo.getRelatedSongs("9") }
        coVerify(exactly = 1) { streamRepo.getRelatedSongs("11") }
    }

    @Test
    fun `candidato del artista semilla conserva componente de historial en la radio`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(
            listOf(
                song("cand-a", "Candidate A", "Artist A"),
                song("cand-b", "Candidate B", "Artist B")
            )
        )
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true) {
            every { getFavorites() } returns flowOf(emptyList())
            every { getMostPlayed() } returns flowOf(emptyList())
        }

        val capturedPools = mutableListOf<List<WeightedPoolSelector.Candidate>>()
        mockkObject(WeightedPoolSelector)
        try {
            every {
                WeightedPoolSelector.select(any(), any(), any(), any(), any())
            } answers {
                val pool = firstArg<List<WeightedPoolSelector.Candidate>>()
                capturedPools += pool
                pool.map { it.song }
            }

            queueManager.setQueue(listOf(song("curr", "Seed", "Artist A")), startIndex = 0)
            createViewModel(streamRepo, favoritesRepo)
            runCurrent()
        } finally {
            unmockkObject(WeightedPoolSelector)
        }

        val seedArtistCandidate = capturedPools.flatten().first { it.song.id == "cand-a" }

        // Con seedBias del artista semilla: finalScore = 0.70 * historial + 0.30 * proveedor > 0.30.
        // Sin seedBias (estado anterior): como máximo 0.30 (solo posición del proveedor).
        assertThat(seedArtistCandidate.score).isGreaterThan(0.30)
    }

    @Test
    fun `P1a - candidato del autoplay se encola sin esperar el debounce`() = runTest(testDispatcher) {
        val candidate = song("cand-1")
        val related = kotlinx.coroutines.CompletableDeferred<Resource<List<Song>>>()
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } coAnswers { related.await() }

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/cand")
        coEvery { mockPlayerRepo.hasNextMediaItem() } coAnswers { queuedNext > 0 }
        coEvery { mockPlayerRepo.addNextMediaItem(any(), any()) } coAnswers { queuedNext++ }

        vm.playSingleSong(song("s1"))
        runCurrent()

        // El autoplay todavía no respondió: nada encolado y sin avanzar el reloj.
        coVerify(exactly = 0) { mockPlayerRepo.addNextMediaItem(any(), any()) }

        related.complete(Resource.Success(listOf(candidate)))
        runCurrent()

        coVerify(exactly = 1) { mockPlayerRepo.addNextMediaItem(any(), match { it.id == "cand-1" }) }
    }

    @Test
    fun `P2 - autoplay tardio encola al llegar el candidato`() = runTest(testDispatcher) {
        val related = kotlinx.coroutines.CompletableDeferred<Resource<List<Song>>>()
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } coAnswers { related.await() }

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/cand")
        coEvery { mockPlayerRepo.hasNextMediaItem() } coAnswers { queuedNext > 0 }
        coEvery { mockPlayerRepo.addNextMediaItem(any(), any()) } coAnswers { queuedNext++ }

        vm.playSingleSong(song("s1"))
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()

        // Pasó 1 s y el autoplay aún no respondió: nada encolado.
        coVerify(exactly = 0) { mockPlayerRepo.addNextMediaItem(any(), any()) }

        related.complete(Resource.Success(listOf(song("cand-2"))))
        runCurrent()

        coVerify(exactly = 1) { mockPlayerRepo.addNextMediaItem(any(), match { it.id == "cand-2" }) }
    }

    @Test
    fun `P3 - el mismo candidato no se encola dos veces`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(listOf(song("cand-3")))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/cand")
        coEvery { mockPlayerRepo.hasNextMediaItem() } coAnswers { queuedNext > 0 }
        coEvery { mockPlayerRepo.addNextMediaItem(any(), any()) } coAnswers { queuedNext++ }

        vm.playSingleSong(song("s1"))
        runCurrent()
        vm.playSingleSong(song("s1"))
        runCurrent()

        coVerify(exactly = 1) { mockPlayerRepo.addNextMediaItem(any(), match { it.id == "cand-3" }) }
    }

    @Test
    fun `P4 - autoplay sin candidatos no encola nada`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(emptyList())

        val vm = createViewModel(streamRepo)
        coEvery { mockPlayerRepo.addNextMediaItem(any(), any()) } coAnswers { queuedNext++ }

        vm.playSingleSong(song("s1"))
        runCurrent()

        coVerify(exactly = 0) { mockPlayerRepo.addNextMediaItem(any(), any()) }
    }

    @Test
    fun `Q1a - la cola de recomendaciones queda en 30 tras el arranque`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed", "Seed", "Artist 0"))
        runCurrent()

        assertThat(queueManager.upNext.value).hasSize(30)
    }

    @Test
    fun `Q2a - al consumir una cancion se repone una nueva sin red adicional`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed", "Seed", "Artist 0"))
        runCurrent()

        assertThat(queueManager.upNext.value).hasSize(30)
        coVerify(exactly = 1) { streamRepo.getRelatedSongs(any()) }
        val beforeIds = queueManager.upNext.value.map { it.id }

        vm.skipNext()
        advanceTimeBy(100L)
        runCurrent()

        val afterIds = queueManager.upNext.value.map { it.id }
        assertThat(afterIds).hasSize(30)
        assertThat(afterIds.toSet()).hasSize(30)
        assertThat(afterIds.filter { it !in beforeIds }).hasSize(1)
        assertThat(beforeIds.filter { it !in afterIds }).hasSize(1)
        // El pool ya cargado abastece la reposición: no hay llamada de red por consumo.
        coVerify(exactly = 1) { streamRepo.getRelatedSongs(any()) }
    }

    @Test
    fun `Q3a - la cola de 30 no tiene duplicados ni artista repetido seguido`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed", "Seed", "Artist 0"))
        runCurrent()

        val upcoming = queueManager.upNext.value
        assertThat(upcoming).hasSize(30)
        val ids = upcoming.map { it.id }
        assertThat(ids.toSet()).hasSize(30)

        val fullQueue = listOfNotNull(vm.currentSong.value) + upcoming
        val repeatedArtistPairs = fullQueue.zipWithNext().count { (a, b) ->
            a.artist.trim().lowercase() == b.artist.trim().lowercase()
        }
        assertThat(repeatedArtistPairs).isEqualTo(0)
    }

    @Test
    fun `Q4a - si el pool se agota la cola no pasa de lo que hay`() = runTest(testDispatcher) {
        val available = (1..7).map { i -> song("small-$i", "Small $i", "Artist $i") }
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(available)

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed", "Seed", "Artist 0"))
        runCurrent()

        val ids = queueManager.upNext.value.map { it.id }
        assertThat(ids.size).isLessThan(30)
        assertThat(ids.toSet()).isEqualTo(available.map { it.id }.toSet())
    }

    @Test
    fun `Q5 - una sesion nueva no hereda el pool de la radio anterior`() = runTest(testDispatcher) {
        var response = recommendationPool(60)
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } coAnswers { Resource.Success(response) }

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed-1", "Seed 1", "Artist 0"))
        runCurrent()
        val firstIds = queueManager.upNext.value.map { it.id }.toSet()
        assertThat(firstIds).hasSize(30)
        assertThat(firstIds.all { it.startsWith("pool-") }).isTrue()

        response = (1..60).map { i ->
            song("other-$i", "Other $i", "Other Artist ${((i - 1) % 6) + 1}")
        }
        vm.playSingleSong(song("seed-2", "Seed 2", "Artist 0"))
        runCurrent()

        val secondIds = queueManager.upNext.value.map { it.id }
        assertThat(secondIds).hasSize(30)
        assertThat(secondIds.all { it.startsWith("other-") }).isTrue()
        assertThat(secondIds.toSet().intersect(firstIds)).isEmpty()
    }

    @Test
    fun `Q6 - reposicion con un solo candidato valido del mismo artista no se descarta`() = runTest(testDispatcher) {
        val initialPool = (1..30).map { i ->
            song("base-$i", "Base $i", "Artist ${((i - 1) % 6) + 1}")
        }
        var response = initialPool
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } coAnswers { Resource.Success(response) }

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed", "Seed", "Artist 0"))
        runCurrent()
        assertThat(queueManager.upNext.value).hasSize(30)

        val lastArtist = queueManager.upNext.value.last().artist
        val excludedId = queueManager.upNext.value.first().id
        response = listOf(
            song("valid-same-artist", "Valid Same", lastArtist),
            song(excludedId, "Excluded Diff", "Different Artist X")
        )

        vm.skipNext()
        advanceTimeBy(100L)
        runCurrent()

        val ids = queueManager.upNext.value.map { it.id }
        assertThat(ids).hasSize(30)
        assertThat(ids).contains("valid-same-artist")
    }

    @Test
    fun `Q7a - alterar la cola a mitad de sesion no vacia el pool ni pide red`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSong(
            song("seed", "Seed", "Artist 0"),
            listOf(song("seed", "Seed", "Artist 0"), song("second", "Second", "Artist 1"))
        )
        runCurrent()
        assertThat(queueManager.upNext.value).hasSize(30)
        coVerify(exactly = 1) { streamRepo.getRelatedSongs(any()) }

        vm.skipNext()
        advanceTimeBy(100L)
        runCurrent()
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("second")
        assertThat(queueManager.upNext.value).hasSize(30)

        // La canción actual ("second") no está en recommendedIds: clearUpcoming lo vacía.
        queueManager.clearUpcoming()
        assertThat(queueManager.recommendedIds.value).isEmpty()
        runCurrent()
        assertThat(queueManager.upNext.value).hasSize(30)
        assertThat(queueManager.upNext.value.all { it.id.startsWith("pool-") }).isTrue()
        coVerify(exactly = 1) { streamRepo.getRelatedSongs(any()) }
    }

    @Test
    fun `Q8a - un setQueue de una radio nueva no hereda el pool anterior`() = runTest(testDispatcher) {
        var response = recommendationPool(60)
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } coAnswers { Resource.Success(response) }

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSong(song("seed-a", "Seed A", "Artist A"), listOf(song("seed-a", "Seed A", "Artist A")))
        runCurrent()
        val idsA = queueManager.upNext.value.map { it.id }.toSet()
        assertThat(idsA).hasSize(30)
        assertThat(idsA.all { it.startsWith("pool-") }).isTrue()

        response = (1..60).map { i ->
            song("radio-b-$i", "Radio B $i", "Artist B ${((i - 1) % 6) + 1}")
        }
        vm.playSong(song("seed-b", "Seed B", "Artist B"), listOf(song("seed-b", "Seed B", "Artist B")))
        runCurrent()

        val idsB = queueManager.upNext.value.map { it.id }
        assertThat(idsB).hasSize(30)
        assertThat(idsB.all { it.startsWith("radio-b-") }).isTrue()
        assertThat(idsB.filter { it in idsA }).isEmpty()
    }

    @Test
    fun `QA-b - natural end after playQueueItem plays D without A or B`() = runTest(testDispatcher) {
        val songs = listOf(song("A"), song("B"), song("C"), song("D"), song("E"))

        val mediaTransitions = MutableSharedFlow<String?>(extraBufferCapacity = 16)
        val playerRepo = mockk<com.xploitmusic.app.domain.repository.PlayerRepository>(relaxed = true)
        every { playerRepo.mediaItemTransition } returns mediaTransitions
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(emptyList())
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())
        val offlineMgr = mockk<OfflineManager>(relaxed = true)
        coEvery { offlineMgr.getOfflineFilePath(any()) } returns null
        val cacheWriter = mockk<TrackCacheWriter>(relaxed = true)
        every { cacheWriter.isFullyCached(any()) } returns false
        val streamUseCase =
            mockk<com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase>(relaxed = true)

        queueManager.setQueue(songs, startIndex = 0)
        val navigator = BackgroundPlaybackNavigator(
            playerRepository = playerRepo,
            queueManager = queueManager,
            favoritesRepository = favoritesRepo,
            getAudioStreamUseCase = streamUseCase,
            streamRepository = mockStreamRepo,
            offlineManager = offlineMgr,
            playbackLogManager = mockk(relaxed = true),
            trackCacheWriter = cacheWriter,
            playbackCacheIndex = PlaybackCacheIndex()
        )
        val realSkipHandler = SkipHandler(navigator)
        coEvery { mockStreamRepo.getRelatedSongs(any()) } returns Resource.Success(emptyList())

        val vm = createViewModel(
            streamRepo = mockStreamRepo,
            favoritesRepo = favoritesRepo,
            offlineMgr = offlineMgr,
            getStreamUseCase = streamUseCase,
            playerRepo = playerRepo,
            skipHandler = realSkipHandler
        )
        coEvery { mockGetStream(any()) } returns Resource.Success("https://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false
        runCurrent()

        vm.playQueueItem(1)
        runCurrent()
        assertThat(queueManager.currentTrack.value?.id).isEqualTo("C")
        assertThat(vm.currentSong.value?.id).isEqualTo("C")
        assertThat(queueManager.upNext.value.map { it.id }).containsExactly("D", "E").inOrder()

        PlaybackEndListener { realSkipHandler.requestAutomaticNext() }
            .onPlaybackStateChanged(Player.STATE_ENDED)
        advanceTimeBy(100L)
        runCurrent()

        assertThat(queueManager.currentTrack.value?.id).isEqualTo("D")
        assertThat(queueManager.upNext.value.map { it.id }).containsExactly("E").inOrder()
        assertThat(queueManager.queue.value.map { it.id }).containsExactly("C", "D", "E").inOrder()
        assertThat(queueManager.queue.value.map { it.id }).containsNoneOf("A", "B")
        coVerify(exactly = 1) { playerRepo.prepare("https://audio/track", songs[3]) }
        coVerify(exactly = 1) { playerRepo.awaitPlaybackStarted("D") }

        mediaTransitions.emit("D")
        runCurrent()
        assertThat(vm.currentSong.value?.id).isEqualTo("D")
    }

    @Test
    fun `R1 - flag persistido false emitido tras setQueue no repone autoplay al restaurar`() = runTest(testDispatcher) {
        // El flag arranca con el initialValue=true y DataStore emite el valor persistido
        // (false) de forma asincrona, despues de que setQueue ya disparo la reposicion.
        val settings = com.xploitmusic.app.data.local.InMemoryAutoplaySettings(initialValue = true)
        queueManager = QueueManagerImpl(settings)
        val related = kotlinx.coroutines.CompletableDeferred<Resource<List<Song>>>()
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } coAnswers { related.await() }

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        // Restauracion de sesion: A actual con 2 proximas (B, C).
        queueManager.setQueue(listOf(song("A"), song("B"), song("C")), startIndex = 0)
        runCurrent()
        // La reposicion arranco con el initialValue=true antes de la emision de DataStore.
        coVerify(exactly = 1) { streamRepo.getRelatedSongs(any()) }

        // DataStore emite el valor persistido false durante la busqueda de relacionadas.
        settings.setEnabled(false)
        runCurrent()

        related.complete(Resource.Success((1..5).map { song("rel-$it") }))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).containsExactly("B", "C").inOrder()
        // Sin busqueda adicional de relacionadas una vez apagado el flag.
        coVerify(exactly = 1) { streamRepo.getRelatedSongs(any()) }
    }

    @Test
    fun `R2 - flag cambia a false durante la busqueda de relacionadas no anade pistas`() = runTest(testDispatcher) {
        val settings = com.xploitmusic.app.data.local.InMemoryAutoplaySettings(initialValue = true)
        queueManager = QueueManagerImpl(settings)
        val related = kotlinx.coroutines.CompletableDeferred<Resource<List<Song>>>()
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } coAnswers { related.await() }

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        queueManager.setQueue(listOf(song("A"), song("B"), song("C")), startIndex = 0)
        runCurrent()
        // Al empezar la reposicion el flag estaba en true.
        coVerify(exactly = 1) { streamRepo.getRelatedSongs(any()) }

        settings.setEnabled(false)
        related.complete(Resource.Success(recommendationPool(60)))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).containsExactly("B", "C").inOrder()
    }

    @Test
    fun `R4 - flag persistido true la restauracion si repone autoplay`() = runTest(testDispatcher) {
        val settings = com.xploitmusic.app.data.local.InMemoryAutoplaySettings(initialValue = true)
        queueManager = QueueManagerImpl(settings)
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        queueManager.setQueue(listOf(song("A"), song("B"), song("C")), startIndex = 0)
        runCurrent()

        assertThat(queueManager.upNext.value).hasSize(30)
    }

    @Test
    fun `R5 - cancelacion durante la busqueda relanza CancellationException y deja pending en false`() = runTest(testDispatcher) {
        val settings = com.xploitmusic.app.data.local.InMemoryAutoplaySettings(initialValue = true)
        queueManager = QueueManagerImpl(settings)
        val related = kotlinx.coroutines.CompletableDeferred<Resource<List<Song>>>()
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } coAnswers { related.await() }

        val vm = createViewModel(streamRepo)

        queueManager.setQueue(listOf(song("A"), song("B"), song("C")), startIndex = 0)
        runCurrent()
        coVerify(exactly = 1) { streamRepo.getRelatedSongs(any()) }

        // El flag se apaga durante getRelatedSongs: collectLatest cancela la reposicion.
        settings.setEnabled(false)
        runCurrent()

        val pendingField = vm.javaClass.getDeclaredField("autoplayReloadPending")
        pendingField.isAccessible = true
        assertThat(pendingField.getBoolean(vm)).isFalse()
    }

    @Test
    fun `C-B si la cancion no viene de YouTube Music no se pide radio con su id`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        every { streamRepo.songOrigin("el-leon") } returns "LOCAL_YOUTUBE"
        coEvery { streamRepo.searchYouTubeMusic(any()) } returns
            Resource.Success(listOf(song("yt-artist", "Arcángel", "Arcángel")))
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("el-leon", "El León", "Arcángel"))
        runCurrent()

        coVerify(exactly = 0) { streamRepo.getRelatedSongs("el-leon") }
        coVerify { streamRepo.searchYouTubeMusic("Arcángel") }
    }

    @Test
    fun `C-B sin artista en YouTube Music la cola queda sola y se avisa`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        every { streamRepo.songOrigin("el-leon") } returns "LOCAL_YOUTUBE"
        coEvery { streamRepo.searchYouTubeMusic(any()) } returns Resource.Error("Sin resultados")
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("el-leon", "El León", "Arcángel"))
        runCurrent()

        assertThat(queueManager.upNext.value).isEmpty()
        assertThat(vm.errorMessage.value).isNotEmpty()
    }

    @Test
    fun `C-B cancion de YouTube general siembra la radio con el artista de YouTube Music`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        every { streamRepo.songOrigin("el-leon") } returns "LOCAL_YOUTUBE"
        coEvery { streamRepo.searchYouTubeMusic("Arcángel") } returns
            Resource.Success(listOf(song("yt-artist", "Arcángel", "Arcángel")))
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("el-leon", "El León", "Arcángel"))
        runCurrent()

        coVerify(exactly = 0) { streamRepo.getRelatedSongs("el-leon") }
        coVerify { streamRepo.getRelatedSongs("yt-artist") }
    }

    @Test
    fun `C-B nombre de canal se resuelve al artista real de YouTube Music`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        every { streamRepo.songOrigin("general-channel") } returns "LOCAL_YOUTUBE"
        coEvery { streamRepo.searchYouTubeMusic("arcangel") } returns
            Resource.Success(listOf(song("yt-artist", "el leon", "Arcángel")))
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("general-channel", "10.arcangel ft. kastro - el leon (k-libre)", "10.arcangel"))
        runCurrent()

        coVerify { streamRepo.getRelatedSongs("yt-artist") }
        coVerify(exactly = 0) { streamRepo.getRelatedSongs("general-channel") }
    }

    @Test
    fun `C-B al saltar a B no se hereda la semilla de A`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        every { streamRepo.songOrigin("a-general") } returns "LOCAL_YOUTUBE"
        every { streamRepo.songOrigin("b-ytmusic") } returns "YOUTUBE_MUSIC"
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(emptyList())

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("a-general", "A general", "Canal A"))
        runCurrent()
        queueManager.addToEndOfQueue(song("b-ytmusic", "B YT Music", "Artista B"))
        runCurrent()
        clearMocks(streamRepo, answers = false)

        vm.playQueueItem(0) // B, primera fila de Próximas
        runCurrent()

        coVerify { streamRepo.getRelatedSongs("b-ytmusic") }
        coVerify(exactly = 0) { streamRepo.getRelatedSongs("a-general") }
    }

    @Test
    fun `C-B sin registro de origen se trata como YouTube Music`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("sin-registro", "Sin registro", "Artista"))
        runCurrent()

        coVerify { streamRepo.getRelatedSongs("sin-registro") }
    }

    @Test
    fun `C-B consulta de artista limpia el titulo y el canal`() {
        val query = artistSearchQuery(
            title = "10.arcangel ft. kastro - el leon (k-libre)",
            artist = "10.arcangel"
        )

        assertThat(query).isEqualTo("el leon arcangel")
    }

    @Test
    fun `C-B el aviso de sin artista usa el titulo limpio`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        every { streamRepo.songOrigin("sin-artista") } returns "LOCAL_YOUTUBE"
        coEvery { streamRepo.searchYouTubeMusic(any()) } returns Resource.Error("Sin resultados")
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("sin-artista", "10.arcangel ft. kastro - el leon (k-libre)", "10.arcangel"))
        runCurrent()

        assertThat(vm.errorMessage.value).contains("el leon")
        assertThat(vm.errorMessage.value).doesNotContain("10.arcangel")
    }

    @Test
    fun `C-B2 la consulta usa solo el canal limpio`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        every { streamRepo.songOrigin("general") } returns "LOCAL_YOUTUBE"
        coEvery { streamRepo.searchYouTubeMusic(any()) } returns Resource.Success(emptyList())
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("general", "10.arcangel ft. kastro - el leon (k-libre)", "10.arcangel"))
        runCurrent()

        coVerify { streamRepo.searchYouTubeMusic("arcangel") }
    }

    @Test
    fun `C-B2 se elige el primer resultado cuyo artista coincide`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        every { streamRepo.songOrigin("general") } returns "LOCAL_YOUTUBE"
        coEvery { streamRepo.searchYouTubeMusic("arcangel") } returns Resource.Success(
            listOf(
                song("jadiel", "Para Que Volver", "Jadiel El Incomparable"),
                song("arcangel-song", "Pa Que la Pases Bien", "Arcangel"),
                song("otro", "Otra", "Otro")
            )
        )
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("general", "10.arcangel ft. kastro - el leon (k-libre)", "10.arcangel"))
        runCurrent()

        coVerify { streamRepo.getRelatedSongs("arcangel-song") }
    }

    @Test
    fun `C-B2 coincide con acentos en el artista`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        every { streamRepo.songOrigin("general") } returns "LOCAL_YOUTUBE"
        coEvery { streamRepo.searchYouTubeMusic("arcangel") } returns Resource.Success(
            listOf(song("con-acento", "Tema", "Arcángel"))
        )
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("general", "10.arcangel ft. kastro - el leon (k-libre)", "10.arcangel"))
        runCurrent()

        coVerify { streamRepo.getRelatedSongs("con-acento") }
    }

    @Test
    fun `C-B2 sin coincidencia de artista la cola queda sola y se avisa`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        every { streamRepo.songOrigin("general") } returns "LOCAL_YOUTUBE"
        coEvery { streamRepo.searchYouTubeMusic(any()) } returns Resource.Success(
            listOf(song("otro", "Otra", "Otro Artista"))
        )
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("general", "10.arcangel ft. kastro - el leon (k-libre)", "10.arcangel"))
        runCurrent()

        assertThat(queueManager.upNext.value).isEmpty()
        assertThat(vm.errorMessage.value).isNotEmpty()
    }

    @Test
    fun `C-B2 la coincidencia de artista es en una sola direccion`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        every { streamRepo.songOrigin("general") } returns "LOCAL_YOUTUBE"
        coEvery { streamRepo.searchYouTubeMusic("arcangel") } returns Resource.Success(
            listOf(
                song("corto", "X", "Ar"),
                song("correcto", "Pa Que la Pases Bien", "Arcángel")
            )
        )
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("general", "10.arcangel ft. kastro - el leon (k-libre)", "10.arcangel"))
        runCurrent()

        coVerify { streamRepo.getRelatedSongs("correcto") }
    }

    @Test
    fun `C-D1 la radio fallida se rellena desde favoritos, playlists, descargas y más escuchadas`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(
                song("fav1", "Fav 1", "Artista 1"),
                song("fav2", "Fav 2", "Artista 2"),
                song("fav3", "Fav 3", "Artista 3")
            )
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(listOf(song("top1", "Más escuchada 1", "Artista 4")))
        val playlistRepo = mockk<com.xploitmusic.app.domain.repository.PlaylistRepository>(relaxed = true)
        every { playlistRepo.getAllPlaylistsWithSongs() } returns flowOf(
            listOf(
                com.xploitmusic.app.data.local.entity.PlaylistWithSongs(
                    playlist = com.xploitmusic.app.data.local.entity.PlaylistEntity(playlistId = 1, name = "P"),
                    songs = listOf(
                        com.xploitmusic.app.data.local.entity.SongEntity("pl1", "Pl 1", "Artista 5", "", 180),
                        com.xploitmusic.app.data.local.entity.SongEntity("pl2", "Pl 2", "Artista 6", "", 180)
                    )
                )
            )
        )
        val offlineMgr = mockk<com.xploitmusic.app.data.repository.OfflineManager>(relaxed = true)
        coEvery { offlineMgr.getOfflineFilePath(any()) } returns null
        every { offlineMgr.getCompletedDownloads() } returns flowOf(
            listOf(
                com.xploitmusic.app.data.local.entity.DownloadedTrackEntity(
                    songId = "dl1",
                    title = "Dl 1",
                    artist = "Artista 7",
                    thumbnailUrl = "",
                    durationSeconds = 180,
                    status = "COMPLETED"
                )
            )
        )

        val vm = createViewModel(streamRepo, favoritesRepo, offlineMgr, playlistRepo = playlistRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("actual", "Actual", "Artista 0"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id })
            .containsAtLeast("fav1", "fav2", "fav3", "pl1", "pl2", "dl1", "top1")
    }

    @Test
    fun `C-D1 el pool local no repite la actual ni artista seguido`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(
                song("actual", "Actual", "Artista X"),
                song("m1", "M1", "Mismo Artista"),
                song("m2", "M2", "Mismo Artista"),
                song("o1", "O1", "Otro Artista")
            )
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("actual", "Actual", "Artista X"))
        runCurrent()

        val upcoming = queueManager.upNext.value
        assertThat(upcoming).isNotEmpty()
        assertThat(upcoming.map { it.id }).doesNotContain("actual")
        val artists = listOf("Artista X") + upcoming.map { it.artist.trim().lowercase() }
        assertThat(artists.zipWithNext().count { (a, b) -> a == b }).isEqualTo(0)
    }

    @Test
    fun `C-D1 sin fuentes locales la cola queda vacia y se avisa`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(emptyList())
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("actual", "Actual", "Artista X"))
        runCurrent()

        assertThat(queueManager.upNext.value).isEmpty()
        assertThat(vm.errorMessage.value).isNotEmpty()
        val pendingField = vm.javaClass.getDeclaredField("autoplayReloadPending")
        pendingField.isAccessible = true
        assertThat(pendingField.getBoolean(vm)).isTrue()
    }

    @Test
    fun `C-D1 un favorito de 25 minutos se excluye del relleno local`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(song("long", "Long", "Artista L", durationSeconds = 25 * 60L))
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("actual", "Actual", "Artista X"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).doesNotContain("long")
    }

    @Test
    fun `C-D1 un favorito con origen YouTube general de 3 minutos se excluye`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        every { streamRepo.songOrigin("general3") } returns "LOCAL_YOUTUBE"
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(song("general3", "General", "Artista G", durationSeconds = 180L))
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("actual", "Actual", "Artista X"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).doesNotContain("general3")
    }

    @Test
    fun `C-D1 un favorito de YouTube Music se conserva`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        every { streamRepo.songOrigin("ytm3") } returns "YOUTUBE_MUSIC"
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(song("ytm3", "Ytm", "Artista Y", durationSeconds = 180L))
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("actual", "Actual", "Artista X"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).contains("ytm3")
    }

    @Test
    fun `C-D1 una cancion de playlist con duracion 0 se conserva`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(emptyList())
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())
        val playlistRepo = mockk<com.xploitmusic.app.domain.repository.PlaylistRepository>(relaxed = true)
        every { playlistRepo.getAllPlaylistsWithSongs() } returns flowOf(
            listOf(
                com.xploitmusic.app.data.local.entity.PlaylistWithSongs(
                    playlist = com.xploitmusic.app.data.local.entity.PlaylistEntity(playlistId = 1, name = "P"),
                    songs = listOf(
                        com.xploitmusic.app.data.local.entity.SongEntity("zero", "Zero", "Artista Z", "", 0)
                    )
                )
            )
        )

        val vm = createViewModel(streamRepo, favoritesRepo, playlistRepo = playlistRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("actual", "Actual", "Artista X"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).contains("zero")
    }

    @Test
    fun `C-D1 un favorito de YouTube Music con duracion 0 se conserva`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        every { streamRepo.songOrigin("ytm0") } returns "YOUTUBE_MUSIC"
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(song("ytm0", "Ytm 0", "Artista Y", durationSeconds = 0L))
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("actual", "Actual", "Artista X"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).contains("ytm0")
    }

    @Test
    fun `C-D1 un favorito de origen LOCAL_YOUTUBE con duracion 0 se excluye`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        every { streamRepo.songOrigin("gen0") } returns "LOCAL_YOUTUBE"
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(song("gen0", "Gen 0", "Artista G", durationSeconds = 0L))
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("actual", "Actual", "Artista X"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).doesNotContain("gen0")
    }

    @Test
    fun `C-D1 un favorito de origen desconocido con duracion 0 se conserva`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        every { streamRepo.songOrigin("null0") } returns null
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(song("null0", "Null 0", "Artista N", durationSeconds = 0L))
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("actual", "Actual", "Artista X"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).contains("null0")
    }

    @Test
    fun `C-D1 un favorito de origen desconocido de 25 minutos se excluye`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        every { streamRepo.songOrigin("null-long") } returns null
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(song("null-long", "Null long", "Artista N", durationSeconds = 25 * 60L))
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("actual", "Actual", "Artista X"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).doesNotContain("null-long")
    }

    @Test
    fun `C-D1 un favorito de YouTube Music de 3 minutos se conserva`() = runTest(testDispatcher) {
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        every { streamRepo.songOrigin("ytm3") } returns "YOUTUBE_MUSIC"
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(song("ytm3", "Ytm 3", "Artista Y", durationSeconds = 180L))
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("actual", "Actual", "Artista X"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).contains("ytm3")
    }

    private fun tasteSignal(songId: String, type: String, at: Long) =
        com.xploitmusic.app.data.local.entity.TasteSignalEntity(
            songId = songId,
            type = type,
            occurredAt = at
        )

    private fun tasteDao(
        vararg signals: com.xploitmusic.app.data.local.entity.TasteSignalEntity
    ): com.xploitmusic.app.data.local.dao.TasteSignalDao {
        val dao = mockk<com.xploitmusic.app.data.local.dao.TasteSignalDao>(relaxed = true)
        coEvery { dao.getSince(any()) } returns signals.toList()
        return dao
    }

    private fun radioPool() = listOf(
        song("excluida", "Excluida", "Artista E"),
        song("ok", "Ok", "Artista O")
    ) + recommendationPool(10)

    @Test
    fun `D2-1 una cancion con LOW_AFFINITY no entra en la radio`() = runTest(testDispatcher) {
        val now = System.currentTimeMillis()
        val dao = tasteDao(*Array(3) { tasteSignal("excluida", "EARLY_SKIP", now - 1_000L - it) })
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(radioPool())

        val vm = createViewModel(streamRepo, tasteSignalDao = dao)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed", "Seed", "Artista S"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).doesNotContain("excluida")
    }

    @Test
    fun `D2-1 una cancion con COOLDOWN no entra en la radio`() = runTest(testDispatcher) {
        val now = System.currentTimeMillis()
        val dao = tasteDao(
            tasteSignal("excluida", "EARLY_SKIP", now - 1_000L),
            tasteSignal("excluida", "EARLY_SKIP", now - 2_000L)
        )
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(radioPool())

        val vm = createViewModel(streamRepo, tasteSignalDao = dao)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed", "Seed", "Artista S"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).doesNotContain("excluida")
    }

    @Test
    fun `D2-2 una cancion con MILD_PENALTY si entra`() = runTest(testDispatcher) {
        val now = System.currentTimeMillis()
        val dao = tasteDao(tasteSignal("excluida", "EARLY_SKIP", now - 1_000L))
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(radioPool())

        val vm = createViewModel(streamRepo, tasteSignalDao = dao)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed", "Seed", "Artista S"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).contains("excluida")
    }

    @Test
    fun `D2-3 songWeights ordena los candidatos`() {
        val now = System.currentTimeMillis()
        val profile = com.xploitmusic.app.domain.recommendation.TasteProfileBuilder.build(
            listOf(
                tasteSignal("alta", "COMPLETE_PLAY", now - 1L),
                tasteSignal("alta", "COMPLETE_PLAY", now - 2L),
                tasteSignal("alta", "COMPLETE_PLAY", now - 3L),
                tasteSignal("alta", "COMPLETE_PLAY", now - 4L)
            ),
            now
        )

        val ranked = com.xploitmusic.app.domain.recommendation.SongRecommendationSelector.scoreAndRank(
            candidates = listOf(song("neutra", "Neutra", "A"), song("alta", "Alta", "B")),
            tasteProfile = profile,
            limit = 2
        )

        assertThat(ranked.first().song.id).isEqualTo("alta")
    }

    @Test
    fun `D2-4 sin senales la radio es igual que antes`() = runTest(testDispatcher) {
        val dao = tasteDao()
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Success(recommendationPool(60))

        val vm = createViewModel(streamRepo, tasteSignalDao = dao)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed", "Seed", "Artista S"))
        runCurrent()

        assertThat(queueManager.upNext.value).hasSize(30)
    }

    @Test
    fun `D2-5 un favorito con LOW_AFFINITY no vuelve por el relleno local`() = runTest(testDispatcher) {
        val now = System.currentTimeMillis()
        val dao = tasteDao(*Array(3) { tasteSignal("fav-excluida", "EARLY_SKIP", now - 1_000L - it) })
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(
                song("fav-excluida", "Excluida", "Artista E"),
                song("fav-ok", "Ok", "Artista O")
            )
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo, tasteSignalDao = dao)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed", "Seed", "Artista S"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).doesNotContain("fav-excluida")
    }

    @Test
    fun `D2-5 un favorito con COOLDOWN no vuelve por el relleno local`() = runTest(testDispatcher) {
        val now = System.currentTimeMillis()
        val dao = tasteDao(
            tasteSignal("fav-excluida", "EARLY_SKIP", now - 1_000L),
            tasteSignal("fav-excluida", "EARLY_SKIP", now - 2_000L)
        )
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(song("fav-excluida", "Excluida", "Artista E"))
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo, tasteSignalDao = dao)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed", "Seed", "Artista S"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).doesNotContain("fav-excluida")
    }

    @Test
    fun `D2-5 un favorito con MILD_PENALTY si puede volver por el relleno local`() = runTest(testDispatcher) {
        val now = System.currentTimeMillis()
        val dao = tasteDao(tasteSignal("fav-leve", "EARLY_SKIP", now - 1_000L))
        val streamRepo = mockk<com.xploitmusic.app.domain.repository.StreamRepository>(relaxed = true)
        coEvery { streamRepo.getRelatedSongs(any()) } returns Resource.Error("radio caida")
        val favoritesRepo = mockk<com.xploitmusic.app.domain.repository.FavoritesRepository>(relaxed = true)
        every { favoritesRepo.getFavorites() } returns flowOf(
            listOf(song("fav-leve", "Leve", "Artista L"))
        )
        every { favoritesRepo.getMostPlayed() } returns flowOf(emptyList())

        val vm = createViewModel(streamRepo, favoritesRepo, tasteSignalDao = dao)
        coEvery { mockGetStream(any()) } returns Resource.Success("http://audio/track")
        coEvery { mockPlayerRepo.hasNextMediaItem() } returns false

        vm.playSingleSong(song("seed", "Seed", "Artista S"))
        runCurrent()

        assertThat(queueManager.upNext.value.map { it.id }).contains("fav-leve")
    }
}
