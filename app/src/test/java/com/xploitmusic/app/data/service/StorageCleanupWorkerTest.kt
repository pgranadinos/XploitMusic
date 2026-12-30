package com.xploitmusic.app.data.service

import androidx.room.Room
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.local.XploitDatabase
import com.xploitmusic.app.data.local.entity.DownloadedTrackEntity
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.data.repository.TasteSignalRecorder
import com.xploitmusic.app.domain.repository.DownloadNetworkSettings
import com.xploitmusic.app.domain.repository.DownloadStorageSettings
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class StorageCleanupWorkerTest {

    @Rule
    @JvmField
    val temporaryFolder = TemporaryFolder()

    private lateinit var db: XploitDatabase
    private lateinit var settings: FakeDownloadStorageSettings
    private lateinit var offlineManager: OfflineManager

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            XploitDatabase::class.java
        ).allowMainThreadQueries().build()
        settings = FakeDownloadStorageSettings(512)
        offlineManager = OfflineManager(
            context = RuntimeEnvironment.getApplication(),
            downloadDao = db.downloadDao(),
            downloadNetworkSettings = mockk<DownloadNetworkSettings>(relaxed = true),
            downloadStorageSettings = settings,
            tasteSignalRecorder = TasteSignalRecorder(db.tasteSignalDao())
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `criterio 4 - worker periodico usa el limite vigente con 256 y con 2048`() = runTest {
        settings.maxStorageMb.value = 256
        val first = addCompleted("s1", 200, 1000)
        val second = addCompleted("s2", 200, 2000)
        val third = addCompleted("s3", 200, 3000)

        val result256 = newWorker().doWork()

        assertThat(result256).isInstanceOf(ListenableWorker.Result.Success::class.java)
        assertThat(usedBytes()).isAtMost(mib(256))
        assertThat(usedBytes()).isEqualTo(mib(200))
        assertThat(first.exists()).isFalse()
        assertThat(second.exists()).isFalse()
        assertThat(third.exists()).isTrue()

        clearRowsAndFiles()

        settings.maxStorageMb.value = 2048
        val a = addCompleted("s4", 200, 1000)
        val b = addCompleted("s5", 200, 2000)
        val c = addCompleted("s6", 200, 3000)

        val result2048 = newWorker().doWork()

        assertThat(result2048).isInstanceOf(ListenableWorker.Result.Success::class.java)
        assertThat(usedBytes()).isEqualTo(mib(600))
        assertThat(a.exists()).isTrue()
        assertThat(b.exists()).isTrue()
        assertThat(c.exists()).isTrue()
        assertThat(db.downloadDao().getAll().first()).hasSize(3)
    }

    private fun newWorker(): StorageCleanupWorker = StorageCleanupWorker(
        context = RuntimeEnvironment.getApplication(),
        params = mockk<WorkerParameters>(relaxed = true),
        offlineManager = offlineManager
    )

    private suspend fun clearRowsAndFiles() {
        val rows = db.downloadDao().getAll().first()
        rows.forEach { row ->
            row.filePath?.let { File(it).delete() }
            db.downloadDao().delete(row.songId)
        }
    }

    private suspend fun addCompleted(
        songId: String,
        sizeMiB: Int,
        lastAccessedAt: Long
    ): File {
        val file = File(temporaryFolder.root, "$songId.m4a").apply {
            writeBytes(byteArrayOf(1))
        }
        db.downloadDao().insertRaw(
            DownloadedTrackEntity(
                songId = songId,
                title = "Song $songId",
                artist = "Artist",
                thumbnailUrl = "",
                durationSeconds = 180,
                status = "COMPLETED",
                progress = 100,
                filePath = file.absolutePath,
                fileSizeBytes = mib(sizeMiB),
                downloadedAt = lastAccessedAt,
                lastAccessedAt = lastAccessedAt
            )
        )
        return file
    }

    private suspend fun usedBytes(): Long = db.downloadDao().getTotalStorageUsed() ?: 0L

    private fun mib(value: Int): Long = value.toLong() * 1024L * 1024L

    private class FakeDownloadStorageSettings(initialMb: Int) : DownloadStorageSettings {
        override val maxStorageMb = MutableStateFlow(initialMb)
        override suspend fun readMaxStorageMb(): Int = maxStorageMb.value
        override fun setMaxStorageMb(megabytes: Int) {
            maxStorageMb.value = megabytes
        }
    }
}
