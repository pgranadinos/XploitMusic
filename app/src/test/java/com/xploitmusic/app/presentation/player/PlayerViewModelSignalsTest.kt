package com.xploitmusic.app.presentation.player

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.core.util.PlaybackLogManager
import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.data.local.dao.TasteSignalDao
import com.xploitmusic.app.data.local.entity.TasteSignalEntity
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.data.repository.QueueManagerImpl
import com.xploitmusic.app.data.service.SkipHandler
import com.xploitmusic.app.domain.model.PlayerError
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.repository.FavoritesRepository
import com.xploitmusic.app.domain.repository.NaturalEnd
import com.xploitmusic.app.domain.repository.PlayerRepository
import com.xploitmusic.app.domain.repository.PositionDiscontinuity
import com.xploitmusic.app.domain.repository.StreamRepository
import com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase
import com.xploitmusic.app.domain.usecase.GetLyricsUseCase
import com.xploitmusic.app.domain.usecase.ToggleFavoriteUseCase
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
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

/**
 * S2/S3/S7: señales de comportamiento al salir de una canción.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelSignalsTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var queueManager: QueueManagerImpl
    private lateinit var dao: RecordingTasteSignalDao

    private val positionFlow = MutableStateFlow(0L)
    private val durationFlow = MutableStateFlow(100_000L)
    private val isPlayingFlow = MutableStateFlow(true)
    private val mediaTransitions = MutableSharedFlow<String?>(extraBufferCapacity = 16)
    private val discontinuities = MutableSharedFlow<PositionDiscontinuity>(extraBufferCapacity = 16)
    private val naturalEnds = MutableSharedFlow<NaturalEnd>(extraBufferCapacity = 16)
    private val playerErrorFlow = MutableSharedFlow<PlayerError>(extraBufferCapacity = 16)
    private val networkTypeFlow = MutableStateFlow("Wi-Fi")
    private val networkEventsFlow = MutableSharedFlow<String>(extraBufferCapacity = 16)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        queueManager = QueueManagerImpl()
        dao = RecordingTasteSignalDao()
        positionFlow.value = 0L
        durationFlow.value = 100_000L
        isPlayingFlow.value = true
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun song(id: String, durationSeconds: Long = 100L, artist: String = "Artist $id") =
        Song(id, "Song $id", artist, "", durationSeconds)

    private fun createViewModel(
        getStream: GetAudioStreamUseCase? = null
    ): PlayerViewModel {
        val playerRepo: PlayerRepository = mockk(relaxed = true) {
            every { isPlaying } returns isPlayingFlow
            every { currentPosition } returns positionFlow
            every { duration } returns durationFlow
            every { trackEnded } returns flowOf(Unit)
            every { mediaItemTransition } returns mediaTransitions
            every { positionDiscontinuity } returns discontinuities
            every { naturalEnd } returns naturalEnds
            every { playerError } returns playerErrorFlow
            coEvery { hasNextMediaItem() } returns false
        }
        val streamUseCase: GetAudioStreamUseCase = getStream ?: mockk(relaxed = true) {
            coEvery { this@mockk(any()) } returns Resource.Success("http://audio/fresh")
        }
        val playbackLogManager: PlaybackLogManager = mockk(relaxed = true) {
            coEvery { currentNetworkType } returns networkTypeFlow
            coEvery { networkEvents } returns networkEventsFlow
        }
        val streamRepo: StreamRepository = mockk(relaxed = true) {
            coEvery { getStreamInfo(any()) } returns Resource.Success("http://audio/fresh")
        }
        val offlineManager: OfflineManager = mockk(relaxed = true)
        coEvery { offlineManager.getOfflineFilePath(any()) } returns null

        return PlayerViewModel(
            playerRepository = playerRepo,
            getAudioStreamUseCase = streamUseCase,
            getLyricsUseCase = mockk<GetLyricsUseCase>(relaxed = true),
            toggleFavoriteUseCase = mockk<ToggleFavoriteUseCase>(relaxed = true),
            favoritesRepository = mockk<FavoritesRepository>(relaxed = true),
            streamRepository = streamRepo,
            skipHandler = mockk<SkipHandler>(relaxed = true),
            playlistRepository = mockk(relaxed = true),
            queueManager = queueManager,
            offlineManager = offlineManager,
            analyticsLogger = mockk(relaxed = true),
            playbackLogManager = playbackLogManager,
            tasteSignalDao = dao
        )
    }

    /** Activa los stateIn Lazily de posición y duración. */
    private fun TestScope.activeCollectors(vm: PlayerViewModel) {
        backgroundScope.launch { vm.currentPosition.collect {} }
        backgroundScope.launch { vm.duration.collect {} }
        runCurrent()
    }

    private fun types(): List<String> = dao.signals.map { it.type }

    @Test
    fun `S2 - salir al 85 por ciento registra COMPLETE_PLAY`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        positionFlow.value = 85_000L
        runCurrent()

        vm.skipNext()
        runCurrent()

        assertThat(types()).containsExactly("COMPLETE_PLAY")
    }

    @Test
    fun `S2 - abandonar al 50 por ciento no registra COMPLETE_PLAY`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        positionFlow.value = 50_000L
        runCurrent()

        vm.skipNext()
        runCurrent()

        assertThat(types()).isEmpty()
    }

    @Test
    fun `S2 - fin natural registra COMPLETE_PLAY`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        positionFlow.value = 100_000L
        runCurrent()

        vm.onAutomaticNext()
        runCurrent()

        assertThat(types()).containsExactly("COMPLETE_PLAY")
    }

    @Test
    fun `S2 - dos toques seguidos no duplican COMPLETE_PLAY de la misma reproduccion`() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            activeCollectors(vm)
            vm.playSingleSong(song("s1"))
            runCurrent()

            positionFlow.value = 85_000L
            runCurrent()

            vm.skipNext()
            vm.skipNext()
            runCurrent()

            assertThat(types().count { it == "COMPLETE_PLAY" }).isEqualTo(1)
        }

    @Test
    fun `S3 - next antes del 30 por ciento registra EARLY_SKIP`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        positionFlow.value = 10_000L
        runCurrent()

        vm.skipNext()
        runCurrent()

        assertThat(types()).containsExactly("EARLY_SKIP")
    }

    @Test
    fun `S3 - next despues del 30 por ciento no registra EARLY_SKIP`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        positionFlow.value = 50_000L
        runCurrent()

        vm.skipNext()
        runCurrent()

        assertThat(types()).isEmpty()
    }

    @Test
    fun `S3 - transicion automatica al final no registra EARLY_SKIP`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        positionFlow.value = 100_000L
        runCurrent()

        vm.onAutomaticNext()
        runCurrent()

        assertThat(types().count { it == "EARLY_SKIP" }).isEqualTo(0)
    }

    @Test
    fun `S7 - restaurar la sesion no registra senales`() = runTest(testDispatcher) {
        val vm = createViewModel()
        queueManager.setQueue(listOf(song("s1")), startIndex = 0)
        runCurrent()

        mediaTransitions.emit("s1")
        runCurrent()

        assertThat(vm.currentSong.value?.id).isEqualTo("s1")
        assertThat(types()).isEmpty()
    }

    @Test
    fun `S7 - reanudar la reproduccion no registra senales`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        isPlayingFlow.value = false
        vm.togglePlayPause()
        runCurrent()

        assertThat(types()).isEmpty()
    }

    @Test
    fun `A1 - skip con estado Error no registra EARLY_SKIP`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        networkTypeFlow.value = "Sin red"
        vm.playSingleSong(song("s2"))
        runCurrent()
        assertThat(vm.playbackState.value)
            .isInstanceOf(com.xploitmusic.app.domain.model.PlaybackState.Error::class.java)

        vm.skipNext()
        runCurrent()

        assertThat(types().count { it == "EARLY_SKIP" }).isEqualTo(0)
    }

    @Test
    fun `A2 - skip con estado Buffering no registra EARLY_SKIP`() = runTest(testDispatcher) {
        var call = 0
        val stream = mockk<GetAudioStreamUseCase>(relaxed = true) {
            coEvery { this@mockk(any()) } coAnswers {
                call++
                if (call == 1) Resource.Success("http://audio/fresh")
                else kotlin.coroutines.suspendCoroutine<Resource<String>> { }
            }
        }
        val vm = createViewModel(stream)
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        vm.playSingleSong(song("s2"))
        runCurrent()
        assertThat(vm.playbackState.value)
            .isInstanceOf(com.xploitmusic.app.domain.model.PlaybackState.Buffering::class.java)

        vm.skipNext()
        runCurrent()

        assertThat(types().count { it == "EARLY_SKIP" }).isEqualTo(0)
    }

    @Test
    fun `B1 - seek adelante de 30 s impide COMPLETE_PLAY al 85 por ciento`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        positionFlow.value = 10_000L
        runCurrent()
        vm.seekTo(40_000L)
        runCurrent()

        positionFlow.value = 85_000L
        runCurrent()
        vm.skipNext()
        runCurrent()

        assertThat(types().count { it == "COMPLETE_PLAY" }).isEqualTo(0)
    }

    @Test
    fun `B2 - seek adelante de 5 s no impide COMPLETE_PLAY al 85 por ciento`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        positionFlow.value = 10_000L
        runCurrent()
        vm.seekTo(15_000L)
        runCurrent()

        positionFlow.value = 85_000L
        runCurrent()
        vm.skipNext()
        runCurrent()

        assertThat(types().count { it == "COMPLETE_PLAY" }).isEqualTo(1)
    }

    @Test
    fun `B3 - seek atras de 30 s no impide COMPLETE_PLAY al 85 por ciento`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        positionFlow.value = 50_000L
        runCurrent()
        vm.seekTo(20_000L)
        runCurrent()

        positionFlow.value = 85_000L
        runCurrent()
        vm.skipNext()
        runCurrent()

        assertThat(types().count { it == "COMPLETE_PLAY" }).isEqualTo(1)
    }

    @Test
    fun `C1 - transicion auto al 80 por ciento registra COMPLETE_PLAY de la saliente`() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            activeCollectors(vm)
            vm.playSingleSong(song("s1"))
            runCurrent()

            discontinuities.emit(PositionDiscontinuity("s1", 80_000L, isAutoTransition = true))
            runCurrent()

            assertThat(types()).containsExactly("COMPLETE_PLAY")
            assertThat(dao.signals.single().songId).isEqualTo("s1")
        }

    @Test
    fun `C2 - transicion auto por debajo del 80 por ciento no registra nada`() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            activeCollectors(vm)
            vm.playSingleSong(song("s1"))
            runCurrent()

            discontinuities.emit(PositionDiscontinuity("s1", 79_999L, isAutoTransition = true))
            runCurrent()

            assertThat(types()).isEmpty()
        }

    @Test
    fun `C3 - transicion auto nunca registra EARLY_SKIP`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        discontinuities.emit(PositionDiscontinuity("s1", 10_000L, isAutoTransition = true))
        runCurrent()

        assertThat(types().count { it == "EARLY_SKIP" }).isEqualTo(0)
    }

    @Test
    fun `C4 - COMPLETE_PLAY de la misma reproduccion no se duplica`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        discontinuities.emit(PositionDiscontinuity("s1", 85_000L, isAutoTransition = true))
        runCurrent()
        discontinuities.emit(PositionDiscontinuity("s1", 100_000L, isAutoTransition = true))
        runCurrent()

        assertThat(types().count { it == "COMPLETE_PLAY" }).isEqualTo(1)
    }

    @Test
    fun `C5 - discontinuidades que no son auto transicion no registran senales`() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            activeCollectors(vm)
            vm.playSingleSong(song("s1"))
            runCurrent()

            discontinuities.emit(PositionDiscontinuity("s1", 100_000L, isAutoTransition = false))
            runCurrent()

            assertThat(types()).isEmpty()
        }

    @Test
    fun `C6 - transicion iniciada por el usuario no repite la evaluacion de salida`() =
        runTest(testDispatcher) {
            var call = 0
            val stream = mockk<GetAudioStreamUseCase>(relaxed = true) {
                coEvery { this@mockk(any()) } coAnswers {
                    call++
                    if (call == 1) Resource.Success("http://audio/fresh")
                    else kotlin.coroutines.suspendCoroutine<Resource<String>> { }
                }
            }
            val vm = createViewModel(stream)
            activeCollectors(vm)
            vm.playSong(song("s1"), listOf(song("s1"), song("s2")))
            runCurrent()

            positionFlow.value = 10_000L
            runCurrent()
            vm.skipNext()
            runCurrent()
            advanceTimeBy(100)
            runCurrent()

            discontinuities.emit(PositionDiscontinuity("s1", 100_000L, isAutoTransition = true))
            runCurrent()

            assertThat(types()).containsExactly("EARLY_SKIP")
        }

    @Test
    fun `C7 - la posicion sale de oldPosition y no de currentPosition`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        positionFlow.value = 0L
        runCurrent()
        assertThat(vm.currentPosition.value).isEqualTo(0L)

        discontinuities.emit(PositionDiscontinuity("s1", 85_000L, isAutoTransition = true))
        runCurrent()

        assertThat(types()).containsExactly("COMPLETE_PLAY")
    }

    @Test
    fun `C8 - sin colectores de UI la transicion auto sigue registrando`() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            vm.playSingleSong(song("s1"))
            runCurrent()

            discontinuities.emit(PositionDiscontinuity("s1", 85_000L, isAutoTransition = true))
            runCurrent()

            assertThat(types()).containsExactly("COMPLETE_PLAY")
        }

    @Test
    fun `C9 - sin duracion conocida no registra nada`() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.playSingleSong(song("s1", durationSeconds = 0L))
        runCurrent()

        discontinuities.emit(PositionDiscontinuity("s1", 100_000L, isAutoTransition = true))
        runCurrent()

        assertThat(types()).isEmpty()
    }

    @Test
    fun `N1 - STATE_ENDED registra COMPLETE_PLAY de la cancion`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        naturalEnds.emit(NaturalEnd("s1", 100_000L))
        runCurrent()

        assertThat(types()).containsExactly("COMPLETE_PLAY")
        assertThat(dao.signals.single().songId).isEqualTo("s1")
    }

    @Test
    fun `N2 - STATE_ENDED no registra EARLY_SKIP`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        // Posición baja: si el fin natural se evaluara como skip, sería EARLY_SKIP.
        positionFlow.value = 10_000L
        runCurrent()

        naturalEnds.emit(NaturalEnd("s1", 100_000L))
        runCurrent()

        assertThat(types().count { it == "EARLY_SKIP" }).isEqualTo(0)
        assertThat(types()).containsExactly("COMPLETE_PLAY")
    }

    @Test
    fun `N3 - la misma cancion no duplica COMPLETE_PLAY`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        naturalEnds.emit(NaturalEnd("s1", 100_000L))
        runCurrent()
        naturalEnds.emit(NaturalEnd("s1", 100_000L))
        runCurrent()

        assertThat(types().count { it == "COMPLETE_PLAY" }).isEqualTo(1)
    }

    @Test
    fun `N4 - STATE_ENDED sin mediaId conocido no registra nada`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        naturalEnds.emit(NaturalEnd(null, 100_000L))
        naturalEnds.emit(NaturalEnd("desconocido", 100_000L))
        runCurrent()

        assertThat(types()).isEmpty()
    }

    @Test
    fun `N5 - sin colectores de UI el fin natural sigue registrando`() = runTest(testDispatcher) {
        val vm = createViewModel()
        vm.playSingleSong(song("s1"))
        runCurrent()

        naturalEnds.emit(NaturalEnd("s1", 100_000L))
        runCurrent()

        assertThat(types()).containsExactly("COMPLETE_PLAY")
    }

    @Test
    fun `N6 - skip manual no registra fin natural ni duplica`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1"))
        runCurrent()

        positionFlow.value = 10_000L
        runCurrent()
        vm.skipNext()
        runCurrent()

        assertThat(types()).containsExactly("EARLY_SKIP")
    }

    @Test
    fun `N7 - fin natural sin duracion del reproductor usa la duracion de la cancion`() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            activeCollectors(vm)
            vm.playSingleSong(song("s1", durationSeconds = 180L))
            runCurrent()

            naturalEnds.emit(NaturalEnd("s1", 0L))
            runCurrent()

            assertThat(types()).containsExactly("COMPLETE_PLAY")
        }

    @Test
    fun `N8 - fin natural sin ninguna duracion no registra nada`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1", durationSeconds = 0L))
        runCurrent()

        naturalEnds.emit(NaturalEnd("s1", 0L))
        runCurrent()

        assertThat(types()).isEmpty()
    }

    @Test
    fun `T1 - la duracion de la saliente manda sobre duration de la nueva`() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            activeCollectors(vm)
            vm.playSingleSong(song("s1", durationSeconds = 200L))
            runCurrent()

            durationFlow.value = 100_000L
            runCurrent()

            discontinuities.emit(PositionDiscontinuity("s1", 150_000L, isAutoTransition = true))
            runCurrent()

            assertThat(types().count { it == "COMPLETE_PLAY" }).isEqualTo(0)
        }

    @Test
    fun `T2 - al 85 por ciento de la saliente registra COMPLETE_PLAY`() = runTest(testDispatcher) {
        val vm = createViewModel()
        activeCollectors(vm)
        vm.playSingleSong(song("s1", durationSeconds = 200L))
        runCurrent()

        durationFlow.value = 100_000L
        runCurrent()

        discontinuities.emit(PositionDiscontinuity("s1", 170_000L, isAutoTransition = true))
        runCurrent()

        assertThat(types()).containsExactly("COMPLETE_PLAY")
        assertThat(dao.signals.single().songId).isEqualTo("s1")
    }

    @Test
    fun `T3 - sin duracion de la saliente no registra aunque la nueva tenga duration`() =
        runTest(testDispatcher) {
            val vm = createViewModel()
            activeCollectors(vm)
            vm.playSong(song("s2"), listOf(song("s1", durationSeconds = 0L), song("s2")))
            runCurrent()

            durationFlow.value = 100_000L
            runCurrent()

            discontinuities.emit(PositionDiscontinuity("s1", 90_000L, isAutoTransition = true))
            runCurrent()

            assertThat(types()).isEmpty()
        }

    private class RecordingTasteSignalDao : TasteSignalDao() {
        val signals = mutableListOf<TasteSignalEntity>()

        override suspend fun insertRaw(signal: TasteSignalEntity): Long {
            signals += signal
            return signals.size.toLong()
        }

        override suspend fun insertRawAll(signals: List<TasteSignalEntity>) {
            this.signals += signals
        }

        override suspend fun getSince(since: Long): List<TasteSignalEntity> =
            signals.filter { it.occurredAt >= since }

        override suspend fun getAll(): List<TasteSignalEntity> = signals.toList()

        override suspend fun purgeOlderThan(cutoff: Long) = Unit

        override suspend fun insert(signal: TasteSignalEntity): Long = insertRaw(signal)
    }
}
