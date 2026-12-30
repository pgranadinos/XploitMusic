package com.xploitmusic.app.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.local.XploitDatabase
import com.xploitmusic.app.data.local.entity.DownloadedTrackEntity
import com.xploitmusic.app.domain.repository.DownloadNetworkSettings
import com.xploitmusic.app.domain.repository.DownloadStorageSettings
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class OfflineManagerStorageLimitTest {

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
        )
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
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
    fun `criterio 1 - limite configurado 256 MiB expulsa hasta quedar bajo el limite`() = runTest {
        settings.maxStorageMb.value = 256
        val first = addCompleted("s1", 100, 1000)
        val second = addCompleted("s2", 100, 2000)
        val third = addCompleted("s3", 100, 3000)

        offlineManager.evictIfNeeded()

        assertThat(usedBytes()).isAtMost(mib(256))
        assertThat(usedBytes()).isEqualTo(mib(200))
        assertThat(first.exists()).isFalse()
        assertThat(second.exists()).isTrue()
        assertThat(third.exists()).isTrue()
    }

    @Test
    fun `criterio 1 - limite configurado 2048 MiB no expulsa si el total esta bajo el limite`() = runTest {
        settings.maxStorageMb.value = 2048
        val first = addCompleted("s1", 200, 1000)
        val second = addCompleted("s2", 200, 2000)
        val third = addCompleted("s3", 200, 3000)

        offlineManager.evictIfNeeded()

        assertThat(usedBytes()).isEqualTo(mib(600))
        assertThat(first.exists()).isTrue()
        assertThat(second.exists()).isTrue()
        assertThat(third.exists()).isTrue()
    }

    @Test
    fun `criterio 1 - limite configurado 512 MiB usa umbral 512 y no 500`() = runTest {
        settings.maxStorageMb.value = 512
        val file = addCompleted("s1", 505, 1000)

        offlineManager.evictIfNeeded()

        assertThat(usedBytes()).isEqualTo(mib(505))
        assertThat(file.exists()).isTrue()
        assertThat(db.downloadDao().getBySongId("s1")).isNotNull()
    }

    @Test
    fun `criterio 2 - LRU elimina primero lastAccessedAt 1000 y se detiene al quedar bajo el limite`() = runTest {
        settings.maxStorageMb.value = 256
        val first = addCompleted("s1", 100, 1000)
        val second = addCompleted("s2", 100, 2000)
        val third = addCompleted("s3", 100, 3000)

        offlineManager.evictIfNeeded()

        assertThat(usedBytes()).isAtMost(mib(256))
        assertThat(usedBytes()).isEqualTo(mib(200))
        assertThat(first.exists()).isFalse()
        assertThat(second.exists()).isTrue()
        assertThat(third.exists()).isTrue()
        assertThat(db.downloadDao().getBySongId("s1")).isNull()
        assertThat(db.downloadDao().getBySongId("s2")).isNotNull()
        assertThat(db.downloadDao().getBySongId("s3")).isNotNull()
    }

    @Test
    fun `criterio 2 - igualdad exacta con el limite no borra nada`() = runTest {
        settings.maxStorageMb.value = 512
        val first = addCompleted("s1", 256, 1000)
        val second = addCompleted("s2", 256, 2000)

        offlineManager.evictIfNeeded()

        assertThat(usedBytes()).isEqualTo(mib(512))
        assertThat(first.exists()).isTrue()
        assertThat(second.exists()).isTrue()
        assertThat(db.downloadDao().getBySongId("s1")).isNotNull()
        assertThat(db.downloadDao().getBySongId("s2")).isNotNull()
    }

    @Test
    fun `criterio 5 - bajar limite de 2048 a 256 ejecuta limpieza sin esperar otra descarga`() = runTest {
        settings.maxStorageMb.value = 2048
        val first = addCompleted("s1", 200, 1000)
        val second = addCompleted("s2", 200, 2000)
        val third = addCompleted("s3", 200, 3000)

        backgroundScope.launch { offlineManager.observeStorageLimit() }
        runCurrent()
        assertThat(usedBytes()).isEqualTo(mib(600))

        settings.maxStorageMb.value = 256
        runCurrent()

        assertThat(usedBytes()).isAtMost(mib(256))
        assertThat(usedBytes()).isEqualTo(mib(200))
        assertThat(first.exists()).isFalse()
        assertThat(second.exists()).isFalse()
        assertThat(third.exists()).isTrue()
        assertThat(db.downloadDao().getBySongId("s1")).isNull()
        assertThat(db.downloadDao().getBySongId("s2")).isNull()
        assertThat(db.downloadDao().getBySongId("s3")).isNotNull()
    }

    @Test
    fun `arranque - valor provisional 512 no expulsa con limite guardado 2048`() = runTest {
        settings.maxStorageMb.value = 512
        val first = addCompleted("s1", 200, 1000)
        val second = addCompleted("s2", 200, 2000)
        val third = addCompleted("s3", 200, 3000)

        backgroundScope.launch { offlineManager.observeStorageLimit() }
        runCurrent()

        settings.maxStorageMb.value = 2048
        runCurrent()

        assertThat(usedBytes()).isEqualTo(mib(600))
        assertThat(first.exists()).isTrue()
        assertThat(second.exists()).isTrue()
        assertThat(third.exists()).isTrue()
        assertThat(db.downloadDao().getBySongId("s1")).isNotNull()
        assertThat(db.downloadDao().getBySongId("s2")).isNotNull()
        assertThat(db.downloadDao().getBySongId("s3")).isNotNull()
    }

    @Test
    fun `evictIfNeeded sin argumento usa el limite persistido, no el provisional`() = runTest {
        settings.maxStorageMb.value = 512
        settings.persistedMaxStorageMb = 2048
        val first = addCompleted("s1", 200, 1000)
        val second = addCompleted("s2", 200, 2000)
        val third = addCompleted("s3", 200, 3000)

        offlineManager.evictIfNeeded()

        assertThat(usedBytes()).isEqualTo(mib(600))
        assertThat(first.exists()).isTrue()
        assertThat(second.exists()).isTrue()
        assertThat(third.exists()).isTrue()
        assertThat(db.downloadDao().getBySongId("s1")).isNotNull()
        assertThat(db.downloadDao().getBySongId("s2")).isNotNull()
        assertThat(db.downloadDao().getBySongId("s3")).isNotNull()
    }

    @Test
    fun `guarda - limite no cambia cuando el total ya esta bajo el limite`() = runTest {
        settings.maxStorageMb.value = 512
        val file = addCompleted("s1", 100, 1000)

        offlineManager.evictIfNeeded()

        assertThat(usedBytes()).isEqualTo(mib(100))
        assertThat(file.exists()).isTrue()
        assertThat(db.downloadDao().getBySongId("s1")).isNotNull()
    }

    @Test
    fun `guarda - eviction con cero descargas no falla`() = runTest {
        settings.maxStorageMb.value = 256

        offlineManager.evictIfNeeded()

        assertThat(db.downloadDao().getTotalStorageUsed()).isNull()
        assertThat(db.downloadDao().getAll().first()).isEmpty()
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
        var persistedMaxStorageMb: Int? = null

        override suspend fun readMaxStorageMb(): Int =
            persistedMaxStorageMb ?: maxStorageMb.value

        override fun setMaxStorageMb(megabytes: Int) {
            maxStorageMb.value = megabytes
            persistedMaxStorageMb = megabytes
        }
    }
}
