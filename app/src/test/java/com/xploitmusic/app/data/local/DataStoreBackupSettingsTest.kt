package com.xploitmusic.app.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DataStoreBackupSettingsTest {

    @get:Rule
    @JvmField
    val temporaryFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        temporaryFolder.create()
    }

    @After
    fun tearDown() {
        temporaryFolder.delete()
        Dispatchers.resetMain()
    }

    @Test
    fun `default value is null when key does not exist`() = runTest(testDispatcher) {
        val testFile = temporaryFolder.newFile("test_backup_1.preferences_pb")
        val scope = CoroutineScope(testDispatcher + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { testFile }
        )
        val settings = DataStoreBackupSettings(dataStore)
        runCurrent()
        assertThat(settings.lastExportAt.first()).isNull()
        scope.cancel()
    }

    @Test
    fun `setLastExportAt persists and emits`() = runTest(testDispatcher) {
        val testFile = temporaryFolder.newFile("test_backup_2.preferences_pb")
        val scope = CoroutineScope(testDispatcher + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { testFile }
        )
        val settings = DataStoreBackupSettings(dataStore)
        runCurrent()

        settings.setLastExportAt(1_700_000_000_000L)
        runCurrent()

        assertThat(settings.lastExportAt.first()).isEqualTo(1_700_000_000_000L)
        scope.cancel()
    }

    @Test
    fun `setLastExportAt persists when recreating instance over same file`() = runTest(testDispatcher) {
        val testFile = temporaryFolder.newFile("test_backup_3.preferences_pb")
        val scope1 = CoroutineScope(testDispatcher + Job())
        val dataStore1 = PreferenceDataStoreFactory.create(
            scope = scope1,
            produceFile = { testFile }
        )
        val settings1 = DataStoreBackupSettings(dataStore1)
        runCurrent()
        settings1.setLastExportAt(1_710_000_000_000L)
        runCurrent()
        scope1.cancel()

        val scope2 = CoroutineScope(testDispatcher + Job())
        val dataStore2 = PreferenceDataStoreFactory.create(
            scope = scope2,
            produceFile = { testFile }
        )
        val settings2 = DataStoreBackupSettings(dataStore2)
        runCurrent()

        assertThat(settings2.lastExportAt.first()).isEqualTo(1_710_000_000_000L)
        scope2.cancel()
    }

    @Test
    fun `stored value is exposed on first read`() = runTest(testDispatcher) {
        val testFile = temporaryFolder.newFile("test_backup_4.preferences_pb")
        val scope = CoroutineScope(testDispatcher + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { testFile }
        )
        dataStore.edit { preferences ->
            preferences[longPreferencesKey("last_backup_export_at")] = 1_720_000_000_000L
        }
        val settings = DataStoreBackupSettings(dataStore)
        runCurrent()

        assertThat(settings.lastExportAt.first()).isEqualTo(1_720_000_000_000L)
        scope.cancel()
    }
}
