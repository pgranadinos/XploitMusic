package com.xploitmusic.app.presentation.backup

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.local.XploitDatabase
import com.xploitmusic.app.data.local.backup.BackupFileAccess
import com.xploitmusic.app.data.local.backup.BackupManager
import com.xploitmusic.app.data.local.backup.SpotifySessionCleaner
import com.xploitmusic.app.data.local.entity.SongEntity
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.domain.repository.AutoplaySettings
import com.xploitmusic.app.domain.repository.ThemeSettings
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupViewModelTest {

    private lateinit var db: XploitDatabase
    private lateinit var viewModel: BackupViewModel
    private lateinit var fileAccess: FakeBackupFileAccess

    private val autoplaySettings = mockk<AutoplaySettings>(relaxed = true)
    private val themeSettings = mockk<ThemeSettings>(relaxed = true)
    private val sessionCleaner = mockk<SpotifySessionCleaner>(relaxed = true)
    private val offlineManager = mockk<OfflineManager>(relaxed = true)

    private class FakeBackupFileAccess : BackupFileAccess {
        var written: String? = null
        var toRead: String = ""

        override suspend fun readText(uri: String): String = toRead

        override suspend fun writeText(uri: String, content: String) {
            written = content
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)

        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            XploitDatabase::class.java
        ).allowMainThreadQueries().build()

        every { autoplaySettings.enabled } returns MutableStateFlow(true)
        every { themeSettings.themeMode } returns
            MutableStateFlow(com.xploitmusic.app.core.theme.AppTheme.NOCHE)
        every { offlineManager.findExistingAudioFile(any()) } returns null

        fileAccess = FakeBackupFileAccess()
        val manager = BackupManager(
            database = db,
            autoplaySettings = autoplaySettings,
            themeSettings = themeSettings,
            sessionCleaner = sessionCleaner,
            offlineManager = offlineManager
        )
        viewModel = BackupViewModel(manager, fileAccess)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun awaitSettledState(): BackupUiState =
        viewModel.uiState.first { state ->
            state !is BackupUiState.Working && state != BackupUiState.Idle
        }

    private suspend fun seedFavorite(id: String = "fav_1", title: String = "Favorita") {
        db.songDao().insertSong(
            SongEntity(
                id = id,
                title = title,
                artist = "Artista",
                thumbnailUrl = "",
                durationSeconds = 180,
                isFavorite = true,
                likedAt = 1000L
            )
        )
    }

    @Test
    fun `export writes the json to the selected file`() = runBlocking {
        seedFavorite()

        viewModel.export("content://test/copia.json")
        val state = awaitSettledState()

        assertThat(state).isEqualTo(BackupUiState.Exported)
        assertThat(fileAccess.written).contains("Favorita")
        assertThat(fileAccess.written).doesNotContain("shareClipSeconds")
        assertThat(fileAccess.written).doesNotContain("shareMode")
    }

    @Test
    fun `prepare import shows counts without touching the database`() = runBlocking {
        seedFavorite()
        viewModel.export("content://test/copia.json")
        awaitSettledState()
        val json = fileAccess.written!!

        // Base distinta a la del archivo.
        db.clearAllTables()

        fileAccess.toRead = json
        viewModel.prepareImport("content://test/copia.json")
        val state = awaitSettledState()

        assertThat(state).isInstanceOf(BackupUiState.ImportPreview::class.java)
        val summary = (state as BackupUiState.ImportPreview).summary
        assertThat(summary.favoriteCount).isEqualTo(1)
        assertThat(summary.playlistCount).isEqualTo(0)
        assertThat(summary.songCount).isEqualTo(0)

        // Nada se escribió todavía.
        assertThat(db.songDao().getFavoritesList()).isEmpty()
    }

    @Test
    fun `confirm import merges the database and clears the spotify session`() = runBlocking {
        seedFavorite()
        viewModel.export("content://test/copia.json")
        awaitSettledState()
        val json = fileAccess.written!!

        // Dato local que no está en el archivo: debe sobrevivir.
        seedFavorite(id = "fav_local", title = "Favorita local")

        fileAccess.toRead = json
        viewModel.prepareImport("content://test/copia.json")
        awaitSettledState()

        viewModel.confirmImport()
        val state = awaitSettledState()

        assertThat(state).isEqualTo(BackupUiState.Imported)
        assertThat(db.songDao().getFavoritesList().map { it.id })
            .containsExactly("fav_1", "fav_local")
        coVerify(exactly = 1) { sessionCleaner.clear() }
        coVerify(exactly = 1) { offlineManager.enqueuePendingDownloads() }
    }

    @Test
    fun `corrupt json reports an error and keeps the current data`() = runBlocking {
        seedFavorite()

        fileAccess.toRead = "{ esto no es json"
        viewModel.prepareImport("content://test/roto.json")
        val state = awaitSettledState()

        assertThat(state).isInstanceOf(BackupUiState.Error::class.java)
        assertThat(db.songDao().getFavoritesList()).hasSize(1)
    }

    @Test
    fun `unknown schema version reports an error and keeps the current data`() = runBlocking {
        seedFavorite()

        fileAccess.toRead = """{"schemaVersion": 99, "favorites": []}"""
        viewModel.prepareImport("content://test/futuro.json")
        val state = awaitSettledState()

        assertThat(state).isInstanceOf(BackupUiState.Error::class.java)
        assertThat(db.songDao().getFavoritesList()).hasSize(1)
    }

    @Test
    fun `cancelling the confirmation keeps the current data`() = runBlocking {
        seedFavorite()
        viewModel.export("content://test/copia.json")
        awaitSettledState()
        val json = fileAccess.written!!

        fileAccess.toRead = json
        viewModel.prepareImport("content://test/copia.json")
        assertThat(awaitSettledState()).isInstanceOf(BackupUiState.ImportPreview::class.java)

        viewModel.cancelImport()

        assertThat(viewModel.uiState.value).isEqualTo(BackupUiState.Idle)
        assertThat(db.songDao().getFavoritesList()).hasSize(1)
    }

    @Test
    fun `empty backup import keeps the current database`() = runBlocking {
        seedFavorite()

        fileAccess.toRead = """{"schemaVersion": 1}"""
        viewModel.prepareImport("content://test/vacia.json")
        awaitSettledState()
        viewModel.confirmImport()
        val state = awaitSettledState()

        assertThat(state).isEqualTo(BackupUiState.Imported)
        assertThat(db.songDao().getFavoritesList()).hasSize(1)
    }
}
