package com.xploitmusic.app.core.network

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
