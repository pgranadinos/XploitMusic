package com.xploitmusic.app.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.local.XploitDatabase
import com.xploitmusic.app.data.local.entity.DownloadedTrackEntity
import com.xploitmusic.app.domain.repository.DownloadNetworkSettings
import com.xploitmusic.app.domain.repository.DownloadStorageSettings
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * S4 descarga: la señal solo se registra si enqueueDownload devuelve true,
 * y el encolado en Room se mantiene igual que antes.
 */
@RunWith(RobolectricTestRunner::class)
class OfflineManagerSignalsTest {

    private lateinit var db: XploitDatabase
    private lateinit var offlineManager: OfflineManager

    private val entity = DownloadedTrackEntity(
        songId = "song_1",
        title = "Song",
        artist = "Artist",
        thumbnailUrl = "",
        durationSeconds = 180,
        status = "QUEUED"
    )

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            XploitDatabase::class.java
        ).allowMainThreadQueries().build()
        offlineManager = OfflineManager(
            context = RuntimeEnvironment.getApplication(),
            downloadDao = db.downloadDao(),
            downloadNetworkSettings = mockk<DownloadNetworkSettings>(relaxed = true),
            downloadStorageSettings = mockk<DownloadStorageSettings>(relaxed = true) {
                every { maxStorageMb } returns MutableStateFlow(512)
            },
            tasteSignalRecorder = TasteSignalRecorder(db.tasteSignalDao())
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `enqueue true registra una senal DOWNLOAD y false no registra otra`() = runTest {
        assertThat(offlineManager.enqueueAndRecord(entity, genre = "Pop")).isTrue()

        val afterFirst = db.tasteSignalDao().getAll()
        assertThat(afterFirst).hasSize(1)
        assertThat(afterFirst[0].type).isEqualTo("DOWNLOAD")
        assertThat(afterFirst[0].songId).isEqualTo("song_1")
        assertThat(afterFirst[0].genre).isEqualTo("Pop")

        assertThat(offlineManager.enqueueAndRecord(entity, genre = "Pop")).isFalse()

        assertThat(db.tasteSignalDao().getAll()).hasSize(1)
    }

    @Test
    fun `downloadTrack sigue encolando la descarga en Room`() = runTest {
        offlineManager.enqueueAndRecord(entity, genre = "Pop")

        val stored = db.downloadDao().getBySongId("song_1")
        assertThat(stored).isNotNull()
        assertThat(stored?.status).isEqualTo("QUEUED")
    }
}
