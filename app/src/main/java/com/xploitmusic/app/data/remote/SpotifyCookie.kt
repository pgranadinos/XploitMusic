package com.xploitmusic.app.data.remote

/**
 * Utilidades para leer cookies de Spotify sin depender de Android, para poder probarlas con JUnit.
 */
object SpotifyCookie {

    /**
     * Extrae `sp_dc` de la cabecera que devuelve `CookieManager.getCookie(url)`, que tiene la
     * forma `nombre=valor; nombre2=valor2`.
     */
    fun extractSpDc(cookieHeader: String?): String? =
        cookieHeader.orEmpty()
            .split(';')
            .asSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith(SP_DC_PREFIX, ignoreCase = true) }
            ?.substringAfter('=')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private const val SP_DC_PREFIX = "sp_dc="
}
