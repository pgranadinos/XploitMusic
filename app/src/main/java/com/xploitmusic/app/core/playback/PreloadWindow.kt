package com.xploitmusic.app.core.playback

import com.xploitmusic.app.domain.model.Song

/**
 * Songs that must be ready to start if the network disappears: the next
 * [limit] entries after [currentSongId] in playback order.
 *
 * The window is recomputed on every transition, so it slides forward as tracks
 * are consumed instead of downloading a fixed block once.
 */
internal fun preloadWindow(
    queue: List<Song>,
    currentSongId: String?,
    limit: Int
): List<Song> {
    if (limit <= 0 || currentSongId.isNullOrBlank()) return emptyList()
    val currentIndex = queue.indexOfFirst { it.id == currentSongId }
    if (currentIndex < 0) return emptyList()
    return queue.drop(currentIndex + 1).take(limit)
}
