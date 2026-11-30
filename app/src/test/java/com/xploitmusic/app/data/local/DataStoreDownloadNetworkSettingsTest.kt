package com.xploitmusic.app.data.local

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.domain.model.DownloadNetworkPreference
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
class DataStoreDownloadNetworkSettingsTest {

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
    fun `default value is WIFI_ONLY when key does not exist`() = runTest(testDispatcher) {
        val testFile = temporaryFolder.newFile("test_download_1.preferences_pb")
        val scope = CoroutineScope(testDispatcher + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { testFile }
        )
        val settings = DataStoreDownloadNetworkSettings(dataStore)
        runCurrent()
        assertThat(settings.preference.first()).isEqualTo(DownloadNetworkPreference.WIFI_ONLY)
        scope.cancel()
    }

    @Test
    fun `setPreference MOBILE_ALLOWED persists and emits`() = runTest(testDispatcher) {
        val testFile = temporaryFolder.newFile("test_download_2.preferences_pb")
        val scope = CoroutineScope(testDispatcher + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { testFile }
        )
        val settings = DataStoreDownloadNetworkSettings(dataStore)
        runCurrent()

        settings.setPreference(DownloadNetworkPreference.MOBILE_ALLOWED)
        runCurrent()

        assertThat(settings.preference.first()).isEqualTo(DownloadNetworkPreference.MOBILE_ALLOWED)
        scope.cancel()
    }

    @Test
    fun `setPreference persists when recreating instance over same file`() = runTest(testDispatcher) {
        val testFile = temporaryFolder.newFile("test_download_3.preferences_pb")
        val scope1 = CoroutineScope(testDispatcher + Job())
        val dataStore1 = PreferenceDataStoreFactory.create(
            scope = scope1,
            produceFile = { testFile }
        )
        val settings1 = DataStoreDownloadNetworkSettings(dataStore1)
        runCurrent()
        settings1.setPreference(DownloadNetworkPreference.MOBILE_ALLOWED)
        runCurrent()
        scope1.cancel()

        val scope2 = CoroutineScope(testDispatcher + Job())
        val dataStore2 = PreferenceDataStoreFactory.create(
            scope = scope2,
            produceFile = { testFile }
        )
        val settings2 = DataStoreDownloadNetworkSettings(dataStore2)
        runCurrent()

        assertThat(settings2.preference.first()).isEqualTo(DownloadNetworkPreference.MOBILE_ALLOWED)
        scope2.cancel()
    }

    @Test
    fun `unknown stored value falls back to WIFI_ONLY`() = runTest(testDispatcher) {
        val testFile = temporaryFolder.newFile("test_download_4.preferences_pb")
        val scope = CoroutineScope(testDispatcher + Job())
        val dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { testFile }
        )
        dataStore.edit { preferences ->
            preferences[stringPreferencesKey("download_network")] = "BOGUS"
        }
        val settings = DataStoreDownloadNetworkSettings(dataStore)
        runCurrent()

        assertThat(settings.preference.first()).isEqualTo(DownloadNetworkPreference.WIFI_ONLY)
        scope.cancel()
    }
}
