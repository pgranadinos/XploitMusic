package com.xploitmusic.app.core.network

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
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
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val _mirrors = MutableStateFlow(defaults)
    val mirrors: StateFlow<MirrorLists> = _mirrors.asStateFlow()

    suspend fun refresh() = withContext(ioDispatcher) {
        val cached = runCatching {
            dataStore.data.first()[KEY]?.let(MirrorListParser::parse)
        }.getOrNull()
        if (cached != null) {
            _mirrors.value = cached
            return@withContext
        }

        val seedJson = runCatching { seedJsonProvider() }.getOrNull()
        val seeded = seedJson?.let { runCatching { MirrorListParser.parse(it) }.getOrNull() }
        _mirrors.value = seeded ?: defaults

        if (seeded != null && seedJson != null) {
            runCatching {
                dataStore.edit { preferences -> preferences[KEY] = seedJson }
            }
        }
    }

    private companion object {
        val KEY = stringPreferencesKey("mirror_list_json")
    }
}
