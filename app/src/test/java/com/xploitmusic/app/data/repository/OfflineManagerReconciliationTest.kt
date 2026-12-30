package com.xploitmusic.app.data.repository

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.local.dao.DownloadDao
import com.xploitmusic.app.data.local.entity.DownloadedTrackEntity
import com.xploitmusic.app.domain.repository.DownloadNetworkSettings
import com.xploitmusic.app.domain.repository.DownloadStorageSettings
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import java.io.File

class OfflineManagerReconciliationTest {

    private val downloadDao = mockk<DownloadDao>(relaxed = true)
    private val downloadNetworkSettings = mockk<DownloadNetworkSettings>(relaxed = true)
    private val offlineManager = OfflineManager(
        context = mockk(relaxed = true),
        downloadDao = downloadDao,
        downloadNetworkSettings = downloadNetworkSettings,
        downloadStorageSettings = mockk<DownloadStorageSettings>(relaxed = true) {
            every { maxStorageMb } returns MutableStateFlow(512)
        },
        tasteSignalRecorder = mockk(relaxed = true)
    )

    @Before
    fun setUp() {
        clearMocks(downloadDao)
        every { downloadNetworkSettings.preference } returns
            MutableStateFlow(com.xploitmusic.app.domain.model.DownloadNetworkPreference.WIFI_ONLY)
    }

    @Test
    fun `reconcileDownloads keeps COMPLETED status when physical file exists`() = runTest {
        val tempFile = File.createTempFile("test_audio", ".m4a")
        tempFile.writeText("audio bytes")

        val entity = DownloadedTrackEntity(
            songId = "s1",
            title = "Song 1",
            artist = "Artist 1",
            thumbnailUrl = "https://thumb.url/1",
            durationSeconds = 180,
            status = "COMPLETED",
            progress = 100,
            filePath = tempFile.absolutePath,
            fileSizeBytes = tempFile.length()
        )

        coEvery { downloadDao.getCompleted() } returns flowOf(listOf(entity))

        offlineManager.reconcileDownloads()

        coVerify(exactly = 0) { downloadDao.insertRaw(any()) }

        tempFile.delete()
    }

    @Test
    fun `reconcileDownloads changes status to PENDING when physical file is missing but preserves DB row`() = runTest {
        val missingFile = File("non_existent_dir/missing_song.m4a")

        val entity = DownloadedTrackEntity(
            songId = "s2",
            title = "Song 2",
            artist = "Artist 2",
            thumbnailUrl = "https://thumb.url/2",
            durationSeconds = 200,
            status = "COMPLETED",
            progress = 100,
            filePath = missingFile.absolutePath,
            fileSizeBytes = 1024
        )

        coEvery { downloadDao.getCompleted() } returns flowOf(listOf(entity))

        offlineManager.reconcileDownloads()

        val captured = slot<DownloadedTrackEntity>()
        coVerify(exactly = 1) { downloadDao.insertRaw(capture(captured)) }

        assertThat(captured.captured.songId).isEqualTo("s2")
        assertThat(captured.captured.status).isEqualTo("PENDING")
        assertThat(captured.captured.progress).isEqualTo(0)
    }
}
