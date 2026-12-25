package com.xploitmusic.app.core.network

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class MirrorListCacheTest {

    private val defaults = MirrorLists(
        schemaVersion = 1,
        piped = listOf("default-piped.example"),
        invidious = listOf("default-invidious.example")
    )

    private val validJson = """
        {"schemaVersion":1,"piped":["https://p1.example","https://p2.example"],
         "invidious":["https://i1.example"]}
    """.trimIndent()

    private val remoteJson = """
        {"schemaVersion":1,"piped":["https://remote.example"],
         "invidious":["https://remote-invidious.example"]}
    """.trimIndent()

    private val fixedNow = 1_700_000_000_000L
    private val hourMs = 60L * 60 * 1000
    private val sixHoursMs = 6 * hourMs
    private val remoteConfigUrl = "https://config.example/mirrors.json"

    private fun cachedStore(fetchedAt: Long): FakeDataStore = FakeDataStore(
        mutablePreferencesOf(
            stringPreferencesKey("mirror_list_json") to validJson,
            longPreferencesKey("mirror_list_fetched_at") to fetchedAt
        )
    )

    @Test
    fun `carga la lista desde el seed valido`() = runTest {
        val cache = MirrorListCache(
            dataStore = FakeDataStore(),
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )

        cache.refresh()

        assertThat(cache.mirrors.value.piped)
            .containsExactly("p1.example", "p2.example").inOrder()
        assertThat(cache.mirrors.value.invidious).containsExactly("i1.example")
    }

    @Test
    fun `cache corrupta cae al seed valido`() = runTest {
        val store = FakeDataStore()
        val warm = MirrorListCache(
            dataStore = store,
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
        warm.refresh()
        store.corruptStringValues()

        val cold = MirrorListCache(
            dataStore = store,
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
        cold.refresh()

        assertThat(cold.mirrors.value.piped)
            .containsExactly("p1.example", "p2.example").inOrder()
    }

    @Test
    fun `persiste y reutiliza la ultima lista valida`() = runTest {
        val store = FakeDataStore()
        val first = MirrorListCache(
            dataStore = store,
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
        first.refresh()

        val second = MirrorListCache(
            dataStore = store,
            seedJsonProvider = { "{ roto" },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
        second.refresh()

        assertThat(second.mirrors.value.piped)
            .containsExactly("p1.example", "p2.example").inOrder()
    }

    @Test
    fun `C3 usa el dispatcher inyectado`() = runTest {
        val counting = CountingDispatcher(StandardTestDispatcher(testScheduler))
        val cache = MirrorListCache(
            dataStore = FakeDataStore(),
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = counting
        )

        cache.refresh()

        assertThat(counting.dispatches).isGreaterThan(0)
    }

    @Test
    fun `asset ausente conserva la lista ya cacheada`() = runTest {
        val store = FakeDataStore()
        val warm = MirrorListCache(
            dataStore = store,
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
        warm.refresh()

        val cold = MirrorListCache(
            dataStore = store,
            seedJsonProvider = { throw IllegalStateException("asset ausente") },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )
        cold.refresh()

        assertThat(cold.mirrors.value.piped)
            .containsExactly("p1.example", "p2.example").inOrder()
    }

    @Test
    fun `refresh sin URL no descarga`() = runTest {
        val calls = mutableListOf<String>()
        val cache = MirrorListCache(
            dataStore = FakeDataStore(),
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            remoteFetcher = { url ->
                calls += url
                remoteJson
            },
            now = { fixedNow }
        )

        cache.refresh()

        assertThat(calls).isEmpty()
        assertThat(cache.mirrors.value.piped)
            .containsExactly("p1.example", "p2.example").inOrder()
    }

    @Test
    fun `refresh con URL https valida descarga`() = runTest {
        val calls = mutableListOf<String>()
        val cache = MirrorListCache(
            dataStore = FakeDataStore(),
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            remoteUrl = remoteConfigUrl,
            remoteFetcher = { url ->
                calls += url
                remoteJson
            },
            now = { fixedNow }
        )

        cache.refresh()

        assertThat(calls).containsExactly(remoteConfigUrl)
        assertThat(cache.mirrors.value.piped)
            .containsExactly("remote.example").inOrder()
    }

    @Test
    fun `refresh con URL no https se rechaza sin descargar`() = runTest {
        val calls = mutableListOf<String>()
        val cache = MirrorListCache(
            dataStore = FakeDataStore(),
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            remoteUrl = "http://config.example/mirrors.json",
            remoteFetcher = { url ->
                calls += url
                remoteJson
            },
            now = { fixedNow }
        )

        cache.refresh()

        assertThat(calls).isEmpty()
        assertThat(cache.mirrors.value.piped)
            .containsExactly("p1.example", "p2.example").inOrder()
    }

    @Test
    fun `refresh con TTL vigente evita la descarga`() = runTest {
        val store = cachedStore(fixedNow - 5 * hourMs)
        val calls = mutableListOf<String>()
        val cache = MirrorListCache(
            dataStore = store,
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            remoteUrl = remoteConfigUrl,
            remoteFetcher = { url ->
                calls += url
                remoteJson
            },
            now = { fixedNow }
        )

        cache.refresh()

        assertThat(calls).isEmpty()
        assertThat(cache.mirrors.value.piped)
            .containsExactly("p1.example", "p2.example").inOrder()
        assertThat(store.data.first()[longPreferencesKey("mirror_list_fetched_at")])
            .isEqualTo(fixedNow - 5 * hourMs)
    }

    @Test
    fun `refresh con TTL vencido descarga, valida y persiste lista y timestamp`() = runTest {
        val store = cachedStore(fixedNow - sixHoursMs - 1)
        val calls = mutableListOf<String>()
        val cache = MirrorListCache(
            dataStore = store,
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            remoteUrl = remoteConfigUrl,
            remoteFetcher = { url ->
                calls += url
                remoteJson
            },
            now = { fixedNow }
        )

        cache.refresh()

        assertThat(calls).containsExactly(remoteConfigUrl)
        assertThat(cache.mirrors.value.piped)
            .containsExactly("remote.example").inOrder()
        val prefs = store.data.first()
        assertThat(prefs[stringPreferencesKey("mirror_list_json")])
            .contains("remote.example")
        assertThat(prefs[longPreferencesKey("mirror_list_fetched_at")])
            .isEqualTo(fixedNow)
    }

    @Test
    fun `refresh con respuesta invalida conserva cache y timestamp`() = runTest {
        val previousFetchedAt = fixedNow - sixHoursMs - 1
        val store = cachedStore(previousFetchedAt)
        val calls = mutableListOf<String>()
        val cache = MirrorListCache(
            dataStore = store,
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            remoteUrl = remoteConfigUrl,
            remoteFetcher = { url ->
                calls += url
                "no es json"
            },
            now = { fixedNow }
        )

        cache.refresh()

        assertThat(calls).containsExactly(remoteConfigUrl)
        assertThat(cache.mirrors.value.piped)
            .containsExactly("p1.example", "p2.example").inOrder()
        val prefs = store.data.first()
        assertThat(prefs[stringPreferencesKey("mirror_list_json")]).isEqualTo(validJson)
        assertThat(prefs[longPreferencesKey("mirror_list_fetched_at")])
            .isEqualTo(previousFetchedAt)
    }

    @Test
    fun `refresh con schemaVersion distinto de 1 conserva cache y timestamp`() = runTest {
        val previousFetchedAt = fixedNow - sixHoursMs - 1
        val store = cachedStore(previousFetchedAt)
        val calls = mutableListOf<String>()
        val cache = MirrorListCache(
            dataStore = store,
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            remoteUrl = remoteConfigUrl,
            remoteFetcher = { url ->
                calls += url
                """{"schemaVersion":2,"piped":["https://remote.example"],"invidious":[]}"""
            },
            now = { fixedNow }
        )

        cache.refresh()

        assertThat(calls).containsExactly(remoteConfigUrl)
        assertThat(cache.mirrors.value.piped)
            .containsExactly("p1.example", "p2.example").inOrder()
        val prefs = store.data.first()
        assertThat(prefs[stringPreferencesKey("mirror_list_json")]).isEqualTo(validJson)
        assertThat(prefs[longPreferencesKey("mirror_list_fetched_at")])
            .isEqualTo(previousFetchedAt)
    }

    @Test
    fun `refresh con listas remotas vacias conserva cache y timestamp`() = runTest {
        val previousFetchedAt = fixedNow - sixHoursMs - 1
        val store = cachedStore(previousFetchedAt)
        val calls = mutableListOf<String>()
        val cache = MirrorListCache(
            dataStore = store,
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            remoteUrl = remoteConfigUrl,
            remoteFetcher = { url ->
                calls += url
                """{"schemaVersion":1,"piped":[],"invidious":[]}"""
            },
            now = { fixedNow }
        )

        cache.refresh()

        assertThat(calls).containsExactly(remoteConfigUrl)
        assertThat(cache.mirrors.value.piped)
            .containsExactly("p1.example", "p2.example").inOrder()
        assertThat(cache.mirrors.value.invidious).containsExactly("i1.example")
        val prefs = store.data.first()
        assertThat(prefs[stringPreferencesKey("mirror_list_json")]).isEqualTo(validJson)
        assertThat(prefs[longPreferencesKey("mirror_list_fetched_at")])
            .isEqualTo(previousFetchedAt)
    }

    @Test
    fun `refresh con cuerpo remoto mayor a 64 KB se descarta y conserva cache y timestamp`() = runTest {
        val previousFetchedAt = fixedNow - sixHoursMs - 1
        val store = cachedStore(previousFetchedAt)
        val oversizedJson = remoteJson + " ".repeat(64 * 1024)
        val calls = mutableListOf<String>()
        val cache = MirrorListCache(
            dataStore = store,
            seedJsonProvider = { validJson },
            defaults = defaults,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            remoteUrl = remoteConfigUrl,
            remoteFetcher = { url ->
                calls += url
                oversizedJson
            },
            now = { fixedNow }
        )

        cache.refresh()

        assertThat(oversizedJson.toByteArray().size).isGreaterThan(64 * 1024)
        assertThat(calls).containsExactly(remoteConfigUrl)
        assertThat(cache.mirrors.value.piped)
            .containsExactly("p1.example", "p2.example").inOrder()
        val prefs = store.data.first()
        assertThat(prefs[stringPreferencesKey("mirror_list_json")]).isEqualTo(validJson)
        assertThat(prefs[longPreferencesKey("mirror_list_fetched_at")])
            .isEqualTo(previousFetchedAt)
    }

    private class FakeDataStore(
        initial: Preferences = emptyPreferences()
    ) : DataStore<Preferences> {
        private val state = MutableStateFlow(initial)
        override val data = state

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences
        ): Preferences {
            val updated = transform(state.value)
            state.value = updated
            return updated
        }

        @Suppress("UNCHECKED_CAST")
        fun corruptStringValues() {
            val corrupted = mutablePreferencesOf()
            state.value.asMap().forEach { (key, value) ->
                if (value is String) {
                    corrupted[key as Preferences.Key<String>] = "{ roto"
                }
            }
            state.value = corrupted
        }
    }

    private class CountingDispatcher(
        private val delegate: CoroutineDispatcher
    ) : CoroutineDispatcher() {
        var dispatches = 0

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatches++
            delegate.dispatch(context, block)
        }
    }
}
