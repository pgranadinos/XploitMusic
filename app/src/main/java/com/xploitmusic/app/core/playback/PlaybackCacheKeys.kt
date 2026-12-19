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

internal fun playbackCacheKeyFor(songId: String, uriScheme: String?): String? =
    when (uriScheme?.lowercase()) {
        "http", "https" -> PLAYBACK_CACHE_KEY_PREFIX + songId
        else -> null
    }
