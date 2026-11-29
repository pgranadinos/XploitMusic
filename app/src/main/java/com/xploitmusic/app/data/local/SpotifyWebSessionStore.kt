package com.xploitmusic.app.data.local

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Guarda la cookie de sesión del reproductor web de Spotify (`sp_dc`).
 *
 * Es lo único que hace falta para renovar el token de una cuenta que inició sesión en el
 * WebView: el token dura ~1 hora y se vuelve a pedir con esta cookie. Nunca se registra en logs.
 */
@Singleton
class SpotifyWebSessionStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val preferences =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun saveCookie(spDc: String) {
        preferences.edit().putString(KEY_SP_DC, spDc).apply()
    }

    fun cookie(): String? =
        preferences.getString(KEY_SP_DC, null)?.takeIf { it.isNotBlank() }

    fun clear() {
        preferences.edit().remove(KEY_SP_DC).apply()
    }

    private companion object {
        const val PREFERENCES = "spotify_web_session"
        const val KEY_SP_DC = "sp_dc"
    }
}
