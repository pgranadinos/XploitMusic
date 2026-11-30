package com.xploitmusic.app.data.local.backup

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import com.xploitmusic.app.data.local.DataStoreSpotifyTokenStore
import com.xploitmusic.app.data.local.SpotifyOAuthSessionStore
import com.xploitmusic.app.data.local.SpotifyWebSessionStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Implementación real del borrado de sesión. Es la misma limpieza que hace
 * [com.xploitmusic.app.data.repository.SpotifyRepositoryImpl.logout], reutilizada
 * desde la importación de copias.
 */
@Singleton
class AndroidSpotifySessionCleaner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tokenStore: DataStoreSpotifyTokenStore
) : SpotifySessionCleaner {

    override suspend fun clear() {
        withContext(Dispatchers.IO) {
            SpotifyOAuthSessionStore(context).clear()
            SpotifyWebSessionStore(context).clear()
            tokenStore.deleteToken()

            // Las cookies del WebView viven en app_webview/, fuera de las
            // preferencias; se borran aquí para que Spotify pida login otra vez.
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }.onFailure { error ->
                Log.w(TAG, "No se pudieron borrar las cookies del WebView", error)
            }
        }
    }

    private companion object {
        const val TAG = "SpotifySessionCleaner"
    }
}
