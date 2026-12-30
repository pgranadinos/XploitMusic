package com.xploitmusic.app.data.service

import androidx.room.Room
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.data.local.XploitDatabase
import com.xploitmusic.app.data.local.entity.DownloadedTrackEntity
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.data.repository.TasteSignalRecorder
import com.xploitmusic.app.domain.repository.DownloadNetworkSettings
import com.xploitmusic.app.domain.repository.DownloadStorageSettings
import com.xploitmusic.app.domain.repository.StreamRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class DownloadWorkerTest {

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
        settings = FakeDownloadStorageSettings(1)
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
    fun `uses response content type instead of guessing from signed url`() {
        assertEquals(
            "webm",
            DownloadWorker.extensionForAudio(
                contentType = "audio/webm; codecs=\"opus\"",
                url = "https://example.test/videoplayback?mime=audio%2Fwebm"
            )
        )
        assertEquals(
            "m4a",
            DownloadWorker.extensionForAudio(
                contentType = "audio/mp4; codecs=\"mp4a.40.2\"",
                url = "https://example.test/videoplayback"
            )
        )
    }

    @Test
    fun `uses safe url extension fallback for missing content type`() {
        assertEquals(
            "mp3",
            DownloadWorker.extensionForAudio(null, "https://example.test/audio/song.mp3?token=abc")
        )
        assertEquals(
            "m4a",
            DownloadWorker.extensionForAudio(null, "https://example.test/videoplayback?token=abc")
        )
    }

    @Test
    fun `criterio 3 - al completar descarga sobre el limite se ejecuta eviction y conserva la recien completada`() = runTest {
        settings.maxStorageMb.value = 1
        val oldFile = addCompleted("old", sizeMiB = 1, lastAccessedAt = 1000)
        val track = addQueued("new")

        val downloadsDir = File(RuntimeEnvironment.getApplication().filesDir, "downloads")
        val finalFile = File(downloadsDir, "new.m4a")

        val result = newWorker(songId = "new", responseBytes = ByteArray(1024), responseCode = 200).doWork()

        assertThat(result).isInstanceOf(ListenableWorker.Result.Success::class.java)
        assertThat(finalFile.exists()).isTrue()
        assertThat(oldFile.exists()).isFalse()
        assertThat(db.downloadDao().getBySongId("old")).isNull()
        assertThat(usedBytes()).isAtMost(mib(1))
        assertThat(usedBytes()).isEqualTo(finalFile.length())
        assertThat(db.downloadDao().getBySongId(track.songId)?.status).isEqualTo("COMPLETED")
        assertThat(db.downloadDao().getBySongId(track.songId)?.filePath).isEqualTo(finalFile.absolutePath)
        assertThat(finalFile.delete()).isTrue()
    }

    @Test
    fun `criterio 3b - la descarga recien completada tiene lastAccessedAt mayor que cero`() = runTest {
        settings.maxStorageMb.value = 512
        val track = addQueued("new")

        val result = newWorker(songId = "new", responseBytes = ByteArray(1024), responseCode = 200).doWork()

        assertThat(result).isInstanceOf(ListenableWorker.Result.Success::class.java)
        val completed = db.downloadDao().getBySongId(track.songId)
        assertThat(completed).isNotNull()
        assertThat(completed?.status).isEqualTo("COMPLETED")
        assertThat(completed?.progress).isEqualTo(100)
        assertThat(completed?.lastAccessedAt ?: 0L).isGreaterThan(0L)
        assertThat(completed?.fileSizeBytes ?: 0L).isGreaterThan(0L)
        completed?.filePath?.let { File(it).delete() }
    }

    @Test
    fun `guarda - descarga fallida no dispara eviction`() = runTest {
        settings.maxStorageMb.value = 1
        val oldFile = addCompleted("old", sizeMiB = 1, lastAccessedAt = 1000)
        val track = addQueued("new")

        val result = newWorker(songId = "new", responseBytes = ByteArray(0), responseCode = 500).doWork()

        assertThat(result).isInstanceOf(ListenableWorker.Result.Retry::class.java)
        assertThat(oldFile.exists()).isTrue()
        assertThat(db.downloadDao().getBySongId("old")).isNotNull()
        assertThat(usedBytes()).isEqualTo(mib(1))
        assertThat(db.downloadDao().getBySongId(track.songId)?.status).isEqualTo("QUEUED")
    }

    private fun newWorker(
        songId: String,
        responseBytes: ByteArray,
        responseCode: Int
    ): DownloadWorker {
        val params = mockk<WorkerParameters>(relaxed = true)
        every { params.inputData } returns workDataOf(DownloadWorker.KEY_SONG_ID to songId)
        every { params.runAttemptCount } returns 0
        val streamRepository = mockk<StreamRepository>()
        coEvery { streamRepository.getStreamInfo(songId) } returns Resource.Success("https://audio.test/$songId")
        val client = mockk<OkHttpClient>()
        val call = mockk<Call>()
        every { client.newCall(any()) } returns call
        every { call.execute() } returns Response.Builder()
            .request(Request.Builder().url("https://audio.test/$songId").build())
            .protocol(Protocol.HTTP_1_1)
            .code(responseCode)
            .message(if (responseCode == 200) "OK" else "Error")
            .body(
                object : ResponseBody() {
                    override fun contentType() = "audio/mp4".toMediaType()
                    override fun contentLength(): Long = -1L
                    override fun source(): BufferedSource = Buffer().write(responseBytes)
                }
            )
            .build()
        return DownloadWorker(
            context = RuntimeEnvironment.getApplication(),
            params = params,
            downloadDao = db.downloadDao(),
            offlineManager = offlineManager,
            streamRepository = streamRepository,
            okHttpClient = client
        )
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

    private suspend fun addQueued(songId: String): DownloadedTrackEntity {
        val entity = DownloadedTrackEntity(
            songId = songId,
            title = "Song $songId",
            artist = "Artist",
            thumbnailUrl = "",
            durationSeconds = 180,
            status = "QUEUED"
        )
        db.downloadDao().insertRaw(entity)
        return db.downloadDao().getBySongId(songId)!!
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
