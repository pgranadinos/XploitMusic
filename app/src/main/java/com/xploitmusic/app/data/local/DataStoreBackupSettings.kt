package com.xploitmusic.app.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import com.xploitmusic.app.domain.repository.BackupSettings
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
class DataStoreBackupSettings @Inject constructor(
    private val dataStore: DataStore<Preferences>
) : BackupSettings {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val keyLastExportAt = longPreferencesKey("last_backup_export_at")

    override val lastExportAt: StateFlow<Long?> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { preferences -> preferences[keyLastExportAt] }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = null
        )

    override fun setLastExportAt(timestamp: Long) {
        scope.launch {
            dataStore.edit { preferences ->
                preferences[keyLastExportAt] = timestamp
            }
        }
    }
}
