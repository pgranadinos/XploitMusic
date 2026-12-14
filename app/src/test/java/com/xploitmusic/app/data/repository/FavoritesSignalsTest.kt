package com.xploitmusic.app.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.local.XploitDatabase
import com.xploitmusic.app.domain.model.Song
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * S4 favorito: solo se registra la señal cuando toggleFavorite devuelve true.
 */
@RunWith(RobolectricTestRunner::class)
class FavoritesSignalsTest {

    private lateinit var db: XploitDatabase
    private lateinit var repository: FavoritesRepositoryImpl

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
        repository = FavoritesRepositoryImpl(
            songDao = db.songDao(),
            tasteSignalRecorder = TasteSignalRecorder(db.tasteSignalDao())
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `favorito una vez registra una senal y quitarlo no registra otra`() = runTest {
        assertThat(repository.toggleFavorite(song)).isTrue()

        val afterOn = db.tasteSignalDao().getAll()
        assertThat(afterOn).hasSize(1)
        assertThat(afterOn[0].type).isEqualTo("FAVORITE")
        assertThat(afterOn[0].songId).isEqualTo("song_1")
        assertThat(afterOn[0].genre).isEqualTo("Pop")

        assertThat(repository.toggleFavorite(song)).isFalse()

        assertThat(db.tasteSignalDao().getAll()).hasSize(1)
    }

    @Test
    fun `ON OFF ON registra una senal por cada activacion`() = runTest {
        repository.toggleFavorite(song) // ON
        repository.toggleFavorite(song) // OFF
        repository.toggleFavorite(song) // ON

        val signals = db.tasteSignalDao().getAll()
        assertThat(signals.count { it.type == "FAVORITE" }).isEqualTo(2)
        assertThat(db.songDao().getSongById("song_1")?.isFavorite).isTrue()
    }
}
