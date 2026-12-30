package com.xploitmusic.app.presentation.settings

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.core.theme.AppTheme
import com.xploitmusic.app.core.util.PlaybackLogManager
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.domain.repository.DownloadStorageSettings
import com.xploitmusic.app.domain.repository.QueueManager
import com.xploitmusic.app.domain.repository.ShareMode
import com.xploitmusic.app.domain.repository.ShareSettings
import com.xploitmusic.app.domain.repository.ThemeSettings
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsViewModelLogExportTest {

    @get:Rule
    @JvmField
    val temporaryFolder = TemporaryFolder()

    private lateinit var playbackLogManager: PlaybackLogManager
    private lateinit var viewModel: SettingsViewModel

    @Before
    fun setUp() {
        temporaryFolder.create()
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context: Context = mockk(relaxed = true)
        every { context.filesDir } returns temporaryFolder.root
        playbackLogManager = PlaybackLogManager(context)
        viewModel = buildViewModel()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun buildViewModel(
        logManager: PlaybackLogManager = playbackLogManager
    ): SettingsViewModel {
        val queueManager = mockk<QueueManager>(relaxed = true)
        every { queueManager.isAutoplayEnabled } returns MutableStateFlow(false)
        val offlineManager = mockk<OfflineManager>(relaxed = true)
        every { offlineManager.getStorageUsed() } returns flowOf(0L)
        val themeSettings = mockk<ThemeSettings>(relaxed = true)
        every { themeSettings.themeMode } returns MutableStateFlow(AppTheme.NOCHE)
        val shareSettings = mockk<ShareSettings>(relaxed = true)
        every { shareSettings.shareMode } returns MutableStateFlow(ShareMode.COVER)
        every { shareSettings.clipDurationSeconds } returns MutableStateFlow(15)
        val downloadStorageSettings = mockk<DownloadStorageSettings>(relaxed = true)
        every { downloadStorageSettings.maxStorageMb } returns MutableStateFlow(512)
        return SettingsViewModel(
            queueManager = queueManager,
            offlineManager = offlineManager,
            playbackLogManager = logManager,
            themeSettings = themeSettings,
            shareSettings = shareSettings,
            downloadStorageSettings = downloadStorageSettings
        )
    }

    private suspend fun awaitResult(): SessionLogExportResult =
        withTimeout(5_000) {
            viewModel.sessionLogExport.filterNotNull().first()
        }

    @Test
    fun `C3 - Ready con contenido crea archivo en share`() = runBlocking {
        playbackLogManager.log("TEST", "INFO", "linea-ready")
        val cacheDir = temporaryFolder.newFolder("cacheReady")

        viewModel.exportSessionLog(cacheDir)
        val result = awaitResult()

        assertThat(result).isInstanceOf(SessionLogExportResult.Ready::class.java)
        val file = (result as SessionLogExportResult.Ready).file
        assertThat(file.exists()).isTrue()
        assertThat(file.parentFile).isEqualTo(File(cacheDir, "share"))
        assertThat(file.name).matches("playback_audit_\\d{8}_\\d{6}\\.log")
        assertThat(file.readText()).contains("linea-ready")
    }

    @Test
    fun `C3 - Empty sin logs`() = runBlocking {
        val cacheDir = temporaryFolder.newFolder("cacheEmpty")

        viewModel.exportSessionLog(cacheDir)
        val result = awaitResult()

        assertThat(result).isEqualTo(SessionLogExportResult.Empty)
    }

    @Test
    fun `C3 - Empty con log de 0 bytes`() = runBlocking {
        val logDir = File(temporaryFolder.root, "logs").apply { mkdirs() }
        File(logDir, "playback_audit.log").writeText("")
        val cacheDir = temporaryFolder.newFolder("cacheEmptyZero")

        viewModel.exportSessionLog(cacheDir)
        val result = awaitResult()

        assertThat(result).isEqualTo(SessionLogExportResult.Empty)
    }

    @Test
    fun `C3 - Failed cuando cacheDir es un archivo regular`() = runBlocking {
        val logDir = File(temporaryFolder.root, "logs").apply { mkdirs() }
        File(logDir, "playback_audit.log").writeText("contenido\n")
        val cacheDir = File(temporaryFolder.root, "cacheNoDir").apply {
            writeText("archivo regular")
        }
        assertThat(cacheDir.isFile).isTrue()

        viewModel.exportSessionLog(cacheDir)
        val result = awaitResult()

        assertThat(result).isEqualTo(SessionLogExportResult.Failed)
    }

    @Test
    fun `exportSessionLog usa withLogSnapshot del manager`() = runBlocking {
        val logDir = temporaryFolder.newFolder("logsWiring")
        val currentLog = File(logDir, "playback_audit.log").apply {
            writeText("linea-cableado\n")
        }
        val rotatedLog = File(logDir, "playback_audit.1.log")
        val manager = mockk<PlaybackLogManager>(relaxed = false)
        every { manager.currentLogFile() } returns currentLog
        every { manager.rotatedLogFile() } returns rotatedLog
        coEvery {
            manager.withLogSnapshot(any<(File, File) -> SessionLogExportResult>())
        } answers {
            firstArg<(File, File) -> SessionLogExportResult>().invoke(currentLog, rotatedLog)
        }
        val wiringViewModel = buildViewModel(manager)
        val cacheDir = temporaryFolder.newFolder("cacheWiring")

        wiringViewModel.exportSessionLog(cacheDir)
        val result = withTimeout(5_000) {
            wiringViewModel.sessionLogExport.filterNotNull().first()
        }

        coVerify(exactly = 1) {
            manager.withLogSnapshot<SessionLogExportResult>(any())
        }
        assertThat(result).isInstanceOf(SessionLogExportResult.Ready::class.java)
        assertThat((result as SessionLogExportResult.Ready).file.readText())
            .contains("linea-cableado")
    }
}
