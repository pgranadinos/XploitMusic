package com.xploitmusic.app.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.local.XploitDatabase
import com.xploitmusic.app.data.local.dao.TasteSignalDao
import com.xploitmusic.app.data.local.entity.TasteSignalEntity
import com.xploitmusic.app.domain.model.Song
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Recorder: cada señal se persiste con su tipo, canción y género.
 */
@RunWith(RobolectricTestRunner::class)
class TasteSignalRecorderTest {

    private lateinit var db: XploitDatabase
    private lateinit var recorder: TasteSignalRecorder

    private val song = Song(
        id = "song_1",
        title = "Song",
        artist = "Artist",
        thumbnailUrl = "",
        durationSeconds = 180,
        genre = "Pop"
    )

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            XploitDatabase::class.java
        ).allowMainThreadQueries().build()
        recorder = TasteSignalRecorder(db.tasteSignalDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `recordSearchClick guarda SEARCH_CLICK con songId y genre`() = runTest {
        recorder.recordSearchClick(song)

        val signals = db.tasteSignalDao().getAll()
        assertThat(signals).hasSize(1)
        assertThat(signals[0].type).isEqualTo("SEARCH_CLICK")
        assertThat(signals[0].songId).isEqualTo("song_1")
        assertThat(signals[0].genre).isEqualTo("Pop")
        assertThat(signals[0].occurredAt).isGreaterThan(0L)
    }

    @Test
    fun `cada metodo guarda su tipo de senal`() = runTest {
        recorder.recordFavorite(song)
        recorder.recordPlaylistAdd(song)
        recorder.recordDownload(song)

        val types = db.tasteSignalDao().getAll().map { it.type }.toSet()
        assertThat(types).containsExactly("FAVORITE", "PLAYLIST_ADD", "DOWNLOAD")
    }

    @Test
    fun `guarda el genero canonico y el tag original crudo`() = runTest {
        // Caso real de TasteGenreNormalizerTest: "rap" -> HIP_HOP (label "Hip-Hop").
        recorder.recordSearchClick(song.copy(genre = "rap"))

        val signal = db.tasteSignalDao().getAll().single()
        assertThat(signal.genre).isEqualTo("Hip-Hop")
        assertThat(signal.originalTag).isEqualTo("rap")
    }

    @Test
    fun `sin genero guarda genre nulo y no inventa originalTag`() = runTest {
        recorder.recordSearchClick(song.copy(genre = null))

        val signal = db.tasteSignalDao().getAll().single()
        assertThat(signal.genre).isNull()
        assertThat(signal.originalTag).isNull()
    }

    @Test
    fun `un fallo de Room al insertar no se propaga`() = runTest {
        val failing = TasteSignalRecorder(FailingDao(IOException("disco lleno")))

        val result = runCatching { failing.recordFavorite(song) }

        assertThat(result.isSuccess).isTrue()
    }

    @Test
    fun `una CancellationException si se propaga`() = runTest {
        val failing = TasteSignalRecorder(FailingDao(CancellationException("cancelado")))

        val result = runCatching { failing.recordFavorite(song) }

        assertThat(result.exceptionOrNull()).isInstanceOf(CancellationException::class.java)
    }

    private class FailingDao(private val failure: Exception) : TasteSignalDao() {
        override suspend fun insertRaw(signal: TasteSignalEntity): Long = 0L
        override suspend fun insertRawAll(signals: List<TasteSignalEntity>) = Unit
        override suspend fun getSince(since: Long): List<TasteSignalEntity> = emptyList()
        override suspend fun getAll(): List<TasteSignalEntity> = emptyList()
        override suspend fun purgeOlderThan(cutoff: Long) = Unit
        override suspend fun insert(signal: TasteSignalEntity): Long = throw failure
    }
}
