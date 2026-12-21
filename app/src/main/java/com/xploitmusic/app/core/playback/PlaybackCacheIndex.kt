package com.xploitmusic.app.core.playback

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Remembers the last remote URL used for each song.
 *
 * A fully cached track can be prepared again with no network, but ExoPlayer
 * still needs a URI to build the [androidx.media3.common.MediaItem]. The cache
 * key (`song_<id>`) is what actually selects the bytes, so the remembered URL
 * only has to be a valid http(s) URI; it is never fetched while the track is
 * fully cached.
 *
 * Local files are ignored on purpose: they bypass the playback cache.
 */
@Singleton
class PlaybackCacheIndex @Inject constructor() {

    private val urls = ConcurrentHashMap<String, String>()

    fun record(songId: String, url: String) {
        if (songId.isBlank() || url.isBlank()) return
        val scheme = url.substringBefore(':', missingDelimiterValue = "")
        if (!scheme.equals("http", ignoreCase = true) && !scheme.equals("https", ignoreCase = true)) return
        urls[songId] = url
    }

    fun urlFor(songId: String): String? = urls[songId]

    fun remove(songId: String) {
        urls.remove(songId)
    }
}
