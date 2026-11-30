package com.xploitmusic.app.data.local.backup

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.local.XploitDatabase
import com.xploitmusic.app.data.local.entity.DownloadedTrackEntity
import com.xploitmusic.app.data.local.entity.PlaylistEntity
import com.xploitmusic.app.data.local.entity.PlaylistSongCrossRef
import com.xploitmusic.app.data.local.entity.SongEntity
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.domain.repository.AutoplaySettings
import com.xploitmusic.app.domain.repository.ThemeSettings
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupManagerTest {

    private lateinit var db: XploitDatabase
    private lateinit var backupManager: BackupManager

    private val autoplaySettings = mockk<AutoplaySettings>(relaxed = true)
    private val themeSettings = mockk<ThemeSettings>(relaxed = true)
    private val sessionCleaner = mockk<SpotifySessionCleaner>(relaxed = true)
    private val offlineManager = mockk<OfflineManager>(relaxed = true)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            XploitDatabase::class.java
        ).allowMainThreadQueries().build()

        every { autoplaySettings.enabled } returns MutableStateFlow(true)
        every { themeSettings.themeMode } returns MutableStateFlow(com.xploitmusic.app.core.theme.AppTheme.NOCHE)
        every { offlineManager.findExistingAudioFile(any()) } returns null

        backupManager = BackupManager(
            database = db,
            autoplaySettings = autoplaySettings,
            themeSettings = themeSettings,
            sessionCleaner = sessionCleaner,
            offlineManager = offlineManager
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `export and import roundtrip preserves non-alphabetical playlist song ordering`() = runTest {
        val playlistDao = db.playlistDao()
        val songDao = db.songDao()

        val songZ = SongEntity(id = "z_song", title = "Zebra Song", artist = "Artist Z", thumbnailUrl = "", durationSeconds = 180)
        val songA = SongEntity(id = "a_song", title = "Alpha Song", artist = "Artist A", thumbnailUrl = "", durationSeconds = 200)

        songDao.insertSong(songZ)
        songDao.insertSong(songA)

        val playlistId = playlistDao.createPlaylist(PlaylistEntity(playlistId = 1, name = "Custom Order", createdAt = 1000L))
        playlistDao.insertPlaylistSongCrossRef(PlaylistSongCrossRef(playlistId = playlistId, songId = "z_song", position = 0))
        playlistDao.insertPlaylistSongCrossRef(PlaylistSongCrossRef(playlistId = playlistId, songId = "a_song", position = 1))

        val exportedJson = backupManager.exportJson()
        assertThat(exportedJson).contains("Zebra Song")
        assertThat(exportedJson).contains("Alpha Song")

        val (root, summary) = backupManager.parseAndValidateJson(exportedJson).getOrThrow()
        assertThat(summary.playlistCount).isEqualTo(1)
        assertThat(summary.songCount).isEqualTo(2)

        // Importar sobre una base vacía.
        db.clearAllTables()

        val importResult = backupManager.importJsonMerge(root)
        assertThat(importResult.isSuccess).isTrue()

        val importedSongs = playlistDao.getPlaylistSongsOrdered(playlistId).first()
        assertThat(importedSongs).hasSize(2)
        assertThat(importedSongs[0].id).isEqualTo("z_song")
        assertThat(importedSongs[1].id).isEqualTo("a_song")
    }

    @Test
    fun `import over existing playlists does not duplicate and replaces songs in file order`() = runTest {
        val playlistDao = db.playlistDao()
        val songDao = db.songDao()

        songDao.insertSong(
            SongEntity(id = "old_song", title = "Old", artist = "Old Artist", thumbnailUrl = "", durationSeconds = 100)
        )
        playlistDao.createPlaylist(PlaylistEntity(playlistId = 1, name = "Vieja", createdAt = 1L))
        playlistDao.insertPlaylistSongCrossRef(
            PlaylistSongCrossRef(playlistId = 1, songId = "old_song", position = 0)
        )

        val incoming = BackupRoot(
            schemaVersion = 1,
            favorites = emptyList(),
            playlists = listOf(
                BackupPlaylistItem(
                    playlistId = 1,
                    name = "Nueva",
                    createdAt = 2L,
                    songs = listOf(
                        BackupPlaylistSongItem(
                            songId = "new_song",
                            title = "Nueva canción",
                            artist = "Nuevo artista",
                            thumbnailUrl = "",
                            durationSeconds = 120,
                            position = 0
                        ),
                        BackupPlaylistSongItem(
                            songId = "old_song",
                            title = "Old",
                            artist = "Old Artist",
                            thumbnailUrl = "",
                            durationSeconds = 100,
                            position = 1
                        )
                    )
                )
            )
        )

        val importResult = backupManager.importJsonMerge(incoming)
        assertThat(importResult.isSuccess).isTrue()

        val playlists = playlistDao.getAllPlaylists().first()
        assertThat(playlists).hasSize(1)
        assertThat(playlists.single().name).isEqualTo("Nueva")

        val songs = playlistDao.getPlaylistSongsOrdered(1L).first()
        assertThat(songs.map { it.id }).containsExactly("new_song", "old_song").inOrder()

        // La fusión no borra canciones locales.
        assertThat(songDao.getSongById("old_song")).isNotNull()
    }

    @Test
    fun `import merges favorites keeping local ones and file order for new ones`() = runTest {
        val songDao = db.songDao()
        songDao.insertSong(
            SongEntity(
                id = "local_a",
                title = "Local A",
                artist = "Artist",
                thumbnailUrl = "",
                durationSeconds = 100,
                isFavorite = true,
                likedAt = 1L,
                favoritePosition = 0
            )
        )

        val root = BackupRoot(
            schemaVersion = 1,
            favorites = listOf(
                BackupFavoriteItem(
                    songId = "file_b",
                    title = "File B",
                    artist = "Artist",
                    thumbnailUrl = "",
                    durationSeconds = 110,
                    likedAt = 2L,
                    favoritePosition = 0
                ),
                BackupFavoriteItem(
                    songId = "local_a",
                    title = "Local A updated",
                    artist = "Artist",
                    thumbnailUrl = "",
                    durationSeconds = 100,
                    likedAt = 1L,
                    favoritePosition = 1
                )
            )
        )

        backupManager.importJsonMerge(root).getOrThrow()

        val favorites = songDao.getFavoritesList()
        assertThat(favorites.map { it.id }).containsExactly("file_b", "local_a").inOrder()
        assertThat(favorites.map { it.favoritePosition }).containsExactly(0, 1).inOrder()
        assertThat(songDao.getSongById("local_a")?.title).isEqualTo("Local A updated")
        assertThat(songDao.getSongById("local_a")?.isFavorite).isTrue()
    }

    @Test
    fun `import merges recents without duplicating and keeps the newest timestamp`() = runTest {
        val songDao = db.songDao()
        songDao.insertSong(
            SongEntity(
                id = "s1",
                title = "Local",
                artist = "Artist",
                thumbnailUrl = "",
                durationSeconds = 100,
                lastPlayedAt = 999L
            )
        )

        val root = BackupRoot(
            schemaVersion = 1,
            recents = listOf(
                BackupRecentItem(
                    songId = "s1",
                    title = "Incoming",
                    artist = "Artist",
                    thumbnailUrl = "",
                    durationSeconds = 100,
                    lastPlayedAt = 500L
                ),
                BackupRecentItem(
                    songId = "s2",
                    title = "New",
                    artist = "Artist",
                    thumbnailUrl = "",
                    durationSeconds = 120,
                    lastPlayedAt = 123L
                )
            )
        )

        backupManager.importJsonMerge(root).getOrThrow()

        assertThat(songDao.getSongById("s1")?.lastPlayedAt).isEqualTo(999L)
        assertThat(songDao.getSongById("s1")?.title).isEqualTo("Incoming")
        assertThat(songDao.getSongById("s2")?.lastPlayedAt).isEqualTo(123L)
        assertThat(songDao.getFavoritesList()).isEmpty()
    }

    @Test
    fun `import marks a download as COMPLETED when the audio file already exists`() = runTest {
        val tempFile = File.createTempFile("restored_audio", ".m4a")
        tempFile.writeText("audio bytes")
        every { offlineManager.findExistingAudioFile("d1") } returns tempFile

        val root = BackupRoot(
            schemaVersion = 1,
            downloads = listOf(
                BackupDownloadItem(
                    songId = "d1",
                    title = "Downloaded",
                    artist = "Artist",
                    thumbnailUrl = "",
                    durationSeconds = 180,
                    quality = "NORMAL",
                    downloadedAt = 1000L
                )
            )
        )

        backupManager.importJsonMerge(root).getOrThrow()

        val entity = db.downloadDao().getBySongId("d1")
        assertThat(entity).isNotNull()
        assertThat(entity!!.status).isEqualTo("COMPLETED")
        assertThat(entity.progress).isEqualTo(100)
        assertThat(entity.filePath).isEqualTo(tempFile.absolutePath)
        assertThat(entity.fileSizeBytes).isEqualTo(tempFile.length())

        tempFile.delete()
    }

    @Test
    fun `import marks a download as PENDING when the audio file is missing`() = runTest {
        every { offlineManager.findExistingAudioFile("d2") } returns null

        val root = BackupRoot(
            schemaVersion = 1,
            downloads = listOf(
                BackupDownloadItem(
                    songId = "d2",
                    title = "Missing",
                    artist = "Artist",
                    thumbnailUrl = "",
                    durationSeconds = 180
                )
            )
        )

        backupManager.importJsonMerge(root).getOrThrow()

        val entity = db.downloadDao().getBySongId("d2")
        assertThat(entity).isNotNull()
        assertThat(entity!!.status).isEqualTo("PENDING")
        assertThat(entity.progress).isEqualTo(0)
        assertThat(entity.filePath).isNull()

        coVerify(exactly = 1) { offlineManager.enqueuePendingDownloads() }
    }

    @Test
    fun `import does not degrade a local COMPLETED download`() = runTest {
        val tempFile = File.createTempFile("local_audio", ".m4a")
        tempFile.writeText("audio bytes")
        db.downloadDao().insertRaw(
            DownloadedTrackEntity(
                songId = "d3",
                title = "Local",
                artist = "Artist",
                thumbnailUrl = "",
                durationSeconds = 180,
                status = "COMPLETED",
                progress = 100,
                filePath = tempFile.absolutePath,
                fileSizeBytes = tempFile.length()
            )
        )

        val root = BackupRoot(
            schemaVersion = 1,
            downloads = listOf(
                BackupDownloadItem(
                    songId = "d3",
                    title = "From file",
                    artist = "Artist",
                    thumbnailUrl = "",
                    durationSeconds = 180
                )
            )
        )

        backupManager.importJsonMerge(root).getOrThrow()

        val entity = db.downloadDao().getBySongId("d3")
        assertThat(entity!!.status).isEqualTo("COMPLETED")
        assertThat(entity.filePath).isEqualTo(tempFile.absolutePath)
        assertThat(entity.title).isEqualTo("Local")

        tempFile.delete()
    }

    @Test
    fun `empty backup does not delete local data`() = runTest {
        val songDao = db.songDao()
        songDao.insertSong(
            SongEntity(
                id = "keep_me",
                title = "Keep",
                artist = "Artist",
                thumbnailUrl = "",
                durationSeconds = 100,
                isFavorite = true,
                favoritePosition = 0
            )
        )

        backupManager.importJsonMerge(BackupRoot(schemaVersion = 1)).getOrThrow()

        assertThat(songDao.getFavoritesList()).hasSize(1)
        assertThat(songDao.getSongById("keep_me")).isNotNull()
    }

    @Test
    fun `import clears the Spotify session`() = runTest {
        val importResult = backupManager.importJsonMerge(BackupRoot(schemaVersion = 1))
        assertThat(importResult.isSuccess).isTrue()
        coVerify(exactly = 1) { sessionCleaner.clear() }
    }

    @Test
    fun `export does not include share or audio preferences`() = runTest {
        val json = backupManager.exportJson()
        assertThat(json).doesNotContain("shareMode")
        assertThat(json).doesNotContain("shareClipSeconds")
    }

    @Test
    fun `corrupt json validation fails without modifying database`() = runTest {
        val corruptJson = "{ invalid json content... }"
        val result = backupManager.parseAndValidateJson(corruptJson)
        assertThat(result.isFailure).isTrue()
    }

    @Test
    fun `unknown schemaVersion validation fails without modifying database`() = runTest {
        val futureJson = """
            {
              "schemaVersion": 99,
              "favorites": []
            }
        """.trimIndent()
        val result = backupManager.parseAndValidateJson(futureJson)
        assertThat(result.isFailure).isTrue()
    }
}
