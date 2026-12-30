package com.xploitmusic.app.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import com.xploitmusic.app.domain.repository.DownloadStorageSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DataStoreDownloadStorageSettings @Inject constructor(
    private val dataStore: DataStore<Preferences>
) : DownloadStorageSettings {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val keyMaxStorageMb = intPreferencesKey("download_max_storage_mb")

    override val maxStorageMb: StateFlow<Int> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { preferences ->
            preferences[keyMaxStorageMb] ?: DEFAULT_MAX_STORAGE_MB
        }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = DEFAULT_MAX_STORAGE_MB
        )

    override fun setMaxStorageMb(megabytes: Int) {
        scope.launch {
            dataStore.edit { preferences ->
                preferences[keyMaxStorageMb] = megabytes.coerceAtLeast(1)
            }
        }
    }

    override suspend fun readMaxStorageMb(): Int =
        try {
            dataStore.data.first()[keyMaxStorageMb] ?: DEFAULT_MAX_STORAGE_MB
        } catch (e: IOException) {
            DEFAULT_MAX_STORAGE_MB
        }

    companion object {
        const val DEFAULT_MAX_STORAGE_MB = 512
    }
}
