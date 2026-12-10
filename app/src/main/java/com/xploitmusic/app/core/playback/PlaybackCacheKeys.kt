package com.xploitmusic.app.core.playback

/**
 * Stable Media3 playback-cache key for a song.
 *
 * Stream URLs expire and change between resolutions, so the cache is keyed by
 * the song id instead. The same bytes are then reused by playback and by the
 * preloader even when the URL is refreshed.
 *
 * Local files already live outside the cache and bypass it entirely.
 */
internal const val PLAYBACK_CACHE_KEY_PREFIX = "song_"

/**
 * Synthetic scheme used when a fully cached track has no remembered remote
 * URL (for example, it was cached before the URL index existed).
 *
 * The cache key, not the URI, selects the bytes. This scheme is routed to a
 * cache-only data source, so a missing span can never fall back to a DNS
 * lookup for a fake host.
 */
internal const val PLAYBACK_CACHE_URI_SCHEME = "xploit-cache"

internal const val PLAYBACK_CACHE_UNAVAILABLE_MESSAGE = "No disponible sin conexión"

internal fun playbackCacheKeyFor(songId: String, uriScheme: String?): String? =
    when (uriScheme?.lowercase()) {
        "http", "https", PLAYBACK_CACHE_URI_SCHEME -> PLAYBACK_CACHE_KEY_PREFIX + songId
        else -> null
    }

internal fun playbackCacheUriFor(songId: String): String =
    "$PLAYBACK_CACHE_URI_SCHEME://$songId"
