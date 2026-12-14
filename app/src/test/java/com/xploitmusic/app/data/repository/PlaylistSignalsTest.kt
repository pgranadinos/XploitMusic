package com.xploitmusic.app.data.repository

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.local.XploitDatabase
import com.xploitmusic.app.data.local.entity.PlaylistEntity
import com.xploitmusic.app.domain.model.Song
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * S4 playlist: solo se registra la señal si el insert del DAO no fue ignorado.
 */
@RunWith(RobolectricTestRunner::class)
class PlaylistSignalsTest {

    private lateinit var db: XploitDatabase
    private lateinit var repository: PlaylistRepositoryImpl
    private var playlistId: Long = 0L

    private val song = Song(
        id = "song_1",
        title = "Song",
        artist = "Artist",
        thumbnailUrl = "",
        durationSeconds = 180,
        genre = "Rock"
    )

    @Before
    fun setUp() = runTest {
        db = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            XploitDatabase::class.java
        ).allowMainThreadQueries().build()
        repository = PlaylistRepositoryImpl(
            playlistDao = db.playlistDao(),
            songDao = db.songDao(),
            tasteSignalRecorder = TasteSignalRecorder(db.tasteSignalDao())
        )
        playlistId = db.playlistDao().createPlaylist(PlaylistEntity(name = "Mix"))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `anadir cancion nueva registra una senal y repetir no registra otra`() = runTest {
        repository.addSongToPlaylist(playlistId, song)

        val afterFirst = db.tasteSignalDao().getAll()
        assertThat(afterFirst).hasSize(1)
        assertThat(afterFirst[0].type).isEqualTo("PLAYLIST_ADD")
        assertThat(afterFirst[0].songId).isEqualTo("song_1")
        assertThat(afterFirst[0].genre).isEqualTo("Rock")

        repository.addSongToPlaylist(playlistId, song)

        assertThat(db.tasteSignalDao().getAll()).hasSize(1)
        assertThat(db.playlistDao().getPlaylistCrossRefs(playlistId)).hasSize(1)
    }

    @Test
    fun `el DAO devuelve -1 al repetir la cancion en la playlist`() = runTest {
        db.songDao().upsertNetworkSong(
            com.xploitmusic.app.data.local.entity.SongEntity("song_1", "Song", "Artist", "", 180)
        )
        val first = db.playlistDao().addSongToPlaylist(
            com.xploitmusic.app.data.local.entity.PlaylistSongCrossRef(playlistId, "song_1")
        )
        val second = db.playlistDao().addSongToPlaylist(
            com.xploitmusic.app.data.local.entity.PlaylistSongCrossRef(playlistId, "song_1")
        )

        assertThat(first).isNotEqualTo(-1L)
        assertThat(second).isEqualTo(-1L)
    }
}
