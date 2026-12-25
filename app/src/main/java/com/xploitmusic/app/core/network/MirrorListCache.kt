package com.xploitmusic.app.core.network

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

class MirrorListCache(
    private val dataStore: DataStore<Preferences>,
    private val seedJsonProvider: () -> String?,
    private val defaults: MirrorLists,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val remoteUrl: String = "",
    private val remoteFetcher: suspend (String) -> String? = { null },
    private val now: () -> Long = System::currentTimeMillis
) {
    private val _mirrors = MutableStateFlow(defaults)
    val mirrors: StateFlow<MirrorLists> = _mirrors.asStateFlow()

    suspend fun refresh() = withContext(ioDispatcher) {
        val preferences = runCatching { dataStore.data.first() }.getOrNull()
        val cached = runCatching {
            preferences?.get(KEY)?.let(MirrorListParser::parse)
        }.getOrNull()

        if (cached != null) {
            _mirrors.value = cached
        } else {
            val seedJson = runCatching { seedJsonProvider() }.getOrNull()
            val seeded = seedJson?.let { runCatching { MirrorListParser.parse(it) }.getOrNull() }
            _mirrors.value = seeded ?: defaults

            if (seeded != null && seedJson != null) {
                runCatching {
                    dataStore.edit { prefs -> prefs[KEY] = seedJson }
                }
            }
        }

        if (remoteUrl.isBlank() || MirrorListParser.normalize(remoteUrl) == null) return@withContext

        val fetchedAt = preferences?.get(KEY_FETCHED_AT)
        if (fetchedAt != null && now() - fetchedAt < REMOTE_TTL_MS) return@withContext

        val remoteJson = runCatching { remoteFetcher(remoteUrl) }.getOrNull() ?: return@withContext
        if (remoteJson.toByteArray(Charsets.UTF_8).size > MAX_REMOTE_BODY_BYTES) {
            return@withContext
        }

        val remote = runCatching { MirrorListParser.parse(remoteJson) }.getOrNull()
            ?: return@withContext
        if (remote.schemaVersion != 1 || (remote.piped.isEmpty() && remote.invidious.isEmpty())) return@withContext

        _mirrors.value = remote
        val timestamp = now()
        runCatching {
            dataStore.edit { prefs ->
                prefs[KEY] = remoteJson
                prefs[KEY_FETCHED_AT] = timestamp
            }
        }
    }

    private companion object {
        val KEY = stringPreferencesKey("mirror_list_json")
        val KEY_FETCHED_AT = longPreferencesKey("mirror_list_fetched_at")
        const val REMOTE_TTL_MS = 6L * 60L * 60L * 1000L
        const val MAX_REMOTE_BODY_BYTES = 64 * 1024
    }
}
