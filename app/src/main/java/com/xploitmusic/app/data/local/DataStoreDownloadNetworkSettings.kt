package com.xploitmusic.app.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.xploitmusic.app.domain.model.DownloadNetworkPreference
import com.xploitmusic.app.domain.repository.DownloadNetworkSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DataStoreDownloadNetworkSettings @Inject constructor(
    private val dataStore: DataStore<Preferences>
) : DownloadNetworkSettings {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val keyDownloadNetwork = stringPreferencesKey("download_network")

    override val preference: StateFlow<DownloadNetworkPreference> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { preferences ->
            val rawValue = preferences[keyDownloadNetwork]
                ?: DownloadNetworkPreference.WIFI_ONLY.name
            try {
                DownloadNetworkPreference.valueOf(rawValue)
            } catch (_: Exception) {
                DownloadNetworkPreference.WIFI_ONLY
            }
        }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = DownloadNetworkPreference.WIFI_ONLY
        )

    override fun setPreference(preference: DownloadNetworkPreference) {
        scope.launch {
            dataStore.edit { preferences ->
                preferences[keyDownloadNetwork] = preference.name
            }
        }
    }
}
