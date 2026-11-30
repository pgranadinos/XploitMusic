package com.xploitmusic.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.xploitmusic.app.data.local.entity.SpotifyTokenEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DataStoreSpotifyTokenStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private val dataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create(
            produceFile = {
                val dir = File(context.noBackupFilesDir, "datastore")
                if (!dir.exists()) dir.mkdirs()
                File(dir, "spotify_session.preferences_pb")
            }
        )
    }

    private val keyAccessToken = stringPreferencesKey("access_token")
    private val keyRefreshToken = stringPreferencesKey("refresh_token")
    private val keyExpiresAt = longPreferencesKey("expires_at")
    private val keySpotifyUserId = stringPreferencesKey("spotify_user_id")
    private val keyDisplayName = stringPreferencesKey("display_name")
    private val keyAvatarUrl = stringPreferencesKey("avatar_url")

    val tokenFlow: Flow<SpotifyTokenEntity?> = dataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { preferences ->
            val accessToken = preferences[keyAccessToken]
            val refreshToken = preferences[keyRefreshToken]
            if (!accessToken.isNullOrBlank() && !refreshToken.isNullOrBlank()) {
                SpotifyTokenEntity(
                    id = 1,
                    accessToken = accessToken,
                    refreshToken = refreshToken,
                    expiresAt = preferences[keyExpiresAt] ?: 0L,
                    spotifyUserId = preferences[keySpotifyUserId] ?: "",
                    displayName = preferences[keyDisplayName] ?: "",
                    avatarUrl = preferences[keyAvatarUrl] ?: ""
                )
            } else {
                null
            }
        }

    suspend fun getToken(): SpotifyTokenEntity? {
        return tokenFlow.stateIn(scope, SharingStarted.Eagerly, null).value
    }

    suspend fun saveToken(token: SpotifyTokenEntity) {
        dataStore.edit { preferences ->
            preferences[keyAccessToken] = token.accessToken
            preferences[keyRefreshToken] = token.refreshToken
            preferences[keyExpiresAt] = token.expiresAt
            preferences[keySpotifyUserId] = token.spotifyUserId
            preferences[keyDisplayName] = token.displayName
            preferences[keyAvatarUrl] = token.avatarUrl
        }
    }

    suspend fun deleteToken() {
        dataStore.edit { preferences ->
            preferences.clear()
        }
    }
}
