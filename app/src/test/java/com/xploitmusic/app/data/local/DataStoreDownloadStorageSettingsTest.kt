package com.xploitmusic.app.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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
class DataStoreDownloadStorageSettingsTest {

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
    fun `default value is 512 MB when key does not exist`() = runTest(testDispatcher) {
        val testFile = temporaryFolder.newFile("test_storage_1.preferences_pb")
        val scope = CoroutineScope(testDispatcher + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { testFile }
        )
        val settings = DataStoreDownloadStorageSettings(dataStore)
        runCurrent()
        assertThat(settings.maxStorageMb.first()).isEqualTo(512)
        scope.cancel()
    }

    @Test
    fun `setMaxStorageMb persists and emits`() = runTest(testDispatcher) {
        val testFile = temporaryFolder.newFile("test_storage_2.preferences_pb")
        val scope = CoroutineScope(testDispatcher + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { testFile }
        )
        val settings = DataStoreDownloadStorageSettings(dataStore)
        runCurrent()

        settings.setMaxStorageMb(1536)
        runCurrent()

        assertThat(settings.maxStorageMb.first()).isEqualTo(1536)
        scope.cancel()
    }

    @Test
    fun `setMaxStorageMb persists when recreating instance over same file`() = runTest(testDispatcher) {
        val testFile = temporaryFolder.newFile("test_storage_3.preferences_pb")
        val scope1 = CoroutineScope(testDispatcher + Job())
        val dataStore1 = PreferenceDataStoreFactory.create(
            scope = scope1,
            produceFile = { testFile }
        )
        val settings1 = DataStoreDownloadStorageSettings(dataStore1)
        runCurrent()
        settings1.setMaxStorageMb(1024)
        runCurrent()
        scope1.cancel()

        val scope2 = CoroutineScope(testDispatcher + Job())
        val dataStore2 = PreferenceDataStoreFactory.create(
            scope = scope2,
            produceFile = { testFile }
        )
        val settings2 = DataStoreDownloadStorageSettings(dataStore2)
        runCurrent()

        assertThat(settings2.maxStorageMb.first()).isEqualTo(1024)
        scope2.cancel()
    }

    @Test
    fun `stored value is exposed on first read`() = runTest(testDispatcher) {
        val testFile = temporaryFolder.newFile("test_storage_4.preferences_pb")
        val scope = CoroutineScope(testDispatcher + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { testFile }
        )
        dataStore.edit { preferences ->
            preferences[intPreferencesKey("download_max_storage_mb")] = 2048
        }
        val settings = DataStoreDownloadStorageSettings(dataStore)
        runCurrent()

        assertThat(settings.maxStorageMb.first()).isEqualTo(2048)
        scope.cancel()
    }
}
