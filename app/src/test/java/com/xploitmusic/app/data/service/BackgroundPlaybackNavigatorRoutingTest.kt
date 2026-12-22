package com.xploitmusic.app.data.service

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.core.playback.PlaybackCacheIndex
import com.xploitmusic.app.core.playback.TrackCacheWriter
import com.xploitmusic.app.core.util.PlaybackLogManager
import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.data.repository.QueueManagerImpl
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.repository.FavoritesRepository
import com.xploitmusic.app.domain.repository.PlayerRepository
import com.xploitmusic.app.domain.repository.StreamRepository
import com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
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
class BackgroundPlaybackNavigatorRoutingTest {

    private val dispatcher = StandardTestDispatcher()

    private lateinit var playerRepository: PlayerRepository
    private lateinit var getAudioStream: GetAudioStreamUseCase
    private lateinit var streamRepository: StreamRepository
    private lateinit var offlineManager: OfflineManager
    private lateinit var queueManager: QueueManagerImpl
    private lateinit var mockLogManager: PlaybackLogManager
    private lateinit var trackCacheWriter: TrackCacheWriter
    private lateinit var navigator: BackgroundPlaybackNavigator

    private fun song(id: String) = Song(id, "Song $id", "Artist", "", 180L)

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

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        playerRepository = mockk(relaxed = true)
        getAudioStream = mockk()
        val favoritesRepository: FavoritesRepository = mockk()
        every { favoritesRepository.getFavorites() } returns flowOf(emptyList())
        every { favoritesRepository.getMostPlayed() } returns flowOf(emptyList())
        streamRepository = mockk()
        offlineManager = mockk()
        queueManager = QueueManagerImpl()
        mockLogManager = mockk(relaxed = true)
        trackCacheWriter = mockk(relaxed = true)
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
            PlaybackCacheIndex()
        )
        coEvery { offlineManager.getOfflineFilePath(any()) } returns null
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `403 se enruta como NetworkError con origen 403`() {
        val error = badHttp403()

        val result = failureToResolveResult(error, "Source error")

        assertThat(result).isInstanceOf(ResolveResult.NetworkError::class.java)
        assertThat(networkFailureOrigin(error)).isEqualTo("origen=fallo-stream-403")
    }

    @Test
    fun `error de red se enruta como NetworkError con origen red`() {
        val error = IOException("Broken pipe")

        val result = failureToResolveResult(error, error.message)

        assertThat(result).isInstanceOf(ResolveResult.NetworkError::class.java)
        assertThat(networkFailureOrigin(error)).isEqualTo("origen=fallo-red-resolver")
    }

    @Test
    fun `error no relacionado se enruta como Unplayable`() {
        val error = IllegalStateException("otra cosa")

        val result = failureToResolveResult(error, error.message)

        assertThat(result).isInstanceOf(ResolveResult.Unplayable::class.java)
    }

    @Test
    fun `403 con reintento exitoso mantiene foreground hasta arrancar y no pausa`() = runTest {
        val first = song("1")
        val second = song("2")
        queueManager.setQueue(listOf(first, second), 0)
        coEvery { getAudioStream("2") } returns Resource.Success("https://audio/2")
        var awaits = 0
        coEvery { playerRepository.awaitPlaybackStarted("2") } answers {
            awaits++
            if (awaits == 1) throw badHttp403()
        }

        navigator.navigateNext()

        verify {
            mockLogManager.setKeepForegroundForPendingResume(
                true,
                "bg-reintento-stream-403"
            )
        }
        verify {
            mockLogManager.setKeepForegroundForPendingResume(
                false,
                "bg-ready-exito-403"
            )
        }
        coVerify(exactly = 0) { playerRepository.pause() }
    }

    @Test
    fun `403 con reintento fallido apaga la bandera y pausa`() = runTest {
        val first = song("1")
        val second = song("2")
        queueManager.setQueue(listOf(first, second), 0)
        var streamCalls = 0
        coEvery { getAudioStream("2") } answers {
            streamCalls++
            if (streamCalls == 1) {
                Resource.Success("https://audio/2")
            } else {
                Resource.Error("fallo de stream")
            }
        }
        coEvery { playerRepository.awaitPlaybackStarted("2") } throws badHttp403()

        navigator.navigateNext()

        verify {
            mockLogManager.setKeepForegroundForPendingResume(
                false,
                "bg-reintentos-agotados-403"
            )
        }
        verify { mockLogManager.log("PAUSA", "WARN", "origen=fallo-stream-403") }
        coVerify { playerRepository.pause() }
    }

    @Test
    fun `403 cancelado durante el reintento apaga la bandera y propaga`() = runTest {
        val first = song("1")
        val second = song("2")
        queueManager.setQueue(listOf(first, second), 0)
        coEvery { getAudioStream("2") } returns Resource.Success("https://audio/2")
        coEvery { playerRepository.awaitPlaybackStarted("2") } throws badHttp403()

        val job = launch { navigator.navigateNext() }
        runCurrent()
        job.cancel()
        runCurrent()

        verify {
            mockLogManager.setKeepForegroundForPendingResume(
                false,
                "bg-reintento-cancelado-403"
            )
        }
        assertThat(job.isCancelled).isTrue()
    }

    @Test
    fun `retryCurrentSongOnHttp403 exitoso mantiene foreground y no pausa`() = runTest {
        val current = song("1")
        val next = song("2")
        queueManager.setQueue(listOf(current, next), 0)
        coEvery { getAudioStream("1") } returns Resource.Success("https://audio/fresh")
        coEvery { playerRepository.awaitPlaybackStarted("1") } returns Unit

        navigator.retryCurrentSongOnHttp403("1")

        verify {
            mockLogManager.setKeepForegroundForPendingResume(
                true,
                "bg-reintento-stream-403"
            )
        }
        verify {
            mockLogManager.setKeepForegroundForPendingResume(
                false,
                "bg-ready-exito-403"
            )
        }
        coVerify { playerRepository.prepare("https://audio/fresh", current) }
        coVerify(exactly = 0) { playerRepository.pause() }
    }

    @Test
    fun `retryCurrentSongOnHttp403 fallido apaga la bandera y pausa`() = runTest {
        val current = song("1")
        val next = song("2")
        queueManager.setQueue(listOf(current, next), 0)
        coEvery { getAudioStream("1") } returns Resource.Error("fallo de stream")

        navigator.retryCurrentSongOnHttp403("1")

        verify {
            mockLogManager.setKeepForegroundForPendingResume(
                false,
                "bg-reintentos-agotados-403"
            )
        }
        verify { mockLogManager.log("PAUSA", "WARN", "origen=fallo-stream-403") }
        coVerify { playerRepository.pause() }
    }

    @Test
    fun `retryCurrentSongOnHttp403 cancelado apaga la bandera y propaga`() = runTest {
        val current = song("1")
        val next = song("2")
        queueManager.setQueue(listOf(current, next), 0)
        coEvery { getAudioStream("1") } returns Resource.Success("https://audio/fresh")
        coEvery { playerRepository.awaitPlaybackStarted("1") } returns Unit

        val job = launch { navigator.retryCurrentSongOnHttp403("1") }
        runCurrent()
        job.cancel()
        runCurrent()

        verify {
            mockLogManager.setKeepForegroundForPendingResume(
                false,
                "bg-reintento-cancelado-403"
            )
        }
        assertThat(job.isCancelled).isTrue()
    }

    @Test
    fun `retryCurrentSongOnHttp403 con id distinto no toca la bandera`() = runTest {
        val current = song("1")
        val next = song("2")
        queueManager.setQueue(listOf(current, next), 0)

        navigator.retryCurrentSongOnHttp403("otro")

        verify(exactly = 0) {
            mockLogManager.setKeepForegroundForPendingResume(any(), any())
        }
        coVerify(exactly = 0) { playerRepository.pause() }
    }
}
