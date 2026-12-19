package com.xploitmusic.app.data.service

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.core.playback.TrackCacheWriter
import com.xploitmusic.app.core.util.PlaybackLogManager
import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.repository.QueueManager
import com.xploitmusic.app.domain.repository.StreamRepository
import com.xploitmusic.app.domain.usecase.GetAudioStreamUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpcomingTrackPreloaderTest {

    private val queueManager = mockk<QueueManager>(relaxed = true)
    private val offlineManager = mockk<OfflineManager>(relaxed = true)
    private val streamRepository = mockk<StreamRepository>(relaxed = true)
    private val playbackLogManager = mockk<PlaybackLogManager>(relaxed = true)
    private val writer = RecordingWriter()
    private lateinit var preloader: UpcomingTrackPreloader

    private fun songs(vararg ids: String): List<Song> =
        ids.map { id -> Song(id, "title-$id", "artist", "", 180L) }

    @Before
    fun setUp() {
        preloader = UpcomingTrackPreloader(
            queueManager = queueManager,
            offlineManager = offlineManager,
            getAudioStreamUseCase = GetAudioStreamUseCase(streamRepository),
            streamRepository = streamRepository,
            cacheWriter = writer,
            playbackLogManager = playbackLogManager
        )
        coEvery { offlineManager.getOfflineFilePath(any()) } returns null
        coEvery { streamRepository.getStreamInfo(any()) } answers {
            Resource.Success("https://stream.test/" + firstArg<String>())
        }
    }

    @Test
    fun `caches every upcoming song in queue order`() = runTest {
        preloader.runWindow(songs("b", "c", "d"))

        assertThat(writer.cached).containsExactly("b", "c", "d").inOrder()
    }

    @Test
    fun `skips songs that are already downloaded`() = runTest {
        coEvery { offlineManager.getOfflineFilePath("c") } returns "/data/c.opus"

        preloader.runWindow(songs("b", "c", "d"))

        assertThat(writer.cached).containsExactly("b", "d").inOrder()
        coVerify(exactly = 0) { streamRepository.getStreamInfo("c") }
    }

    @Test
    fun `skips local device songs`() = runTest {
        preloader.runWindow(songs("local_1", "b"))

        assertThat(writer.cached).containsExactly("b")
        coVerify(exactly = 0) { streamRepository.getStreamInfo("local_1") }
    }

    @Test
    fun `a failed resolution does not abort the rest of the window`() = runTest {
        coEvery { streamRepository.getStreamInfo("b") } returns Resource.Error("sin fuente")

        preloader.runWindow(songs("b", "c", "d"))

        assertThat(writer.cached).containsExactly("c", "d").inOrder()
    }

    @Test
    fun `skips songs already present in the playback cache`() = runTest {
        writer.fullyCached += "c"

        preloader.runWindow(songs("b", "c", "d"))

        assertThat(writer.cached).containsExactly("b", "d").inOrder()
        coVerify(exactly = 0) { streamRepository.getStreamInfo("c") }
    }

    private class RecordingWriter : TrackCacheWriter {
        val cached = mutableListOf<String>()
        val fullyCached = mutableSetOf<String>()

        override suspend fun cache(songId: String, url: String): Boolean {
            cached += songId
            return true
        }

        override fun isFullyCached(songId: String): Boolean = songId in fullyCached
    }
}
