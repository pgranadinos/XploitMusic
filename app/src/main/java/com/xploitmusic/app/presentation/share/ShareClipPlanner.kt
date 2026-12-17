package com.xploitmusic.app.presentation.share

enum class ShareExportType {
    COVER,
    MULTIPLE,
    VIDEO
}

fun normalizeClipDuration(seconds: Int): Int {
    return if (seconds == 30) 30 else 15
}

fun decideExportType(hasAudio: Boolean, isAac: Boolean, isEncoderAvailable: Boolean): ShareExportType {
    if (!hasAudio) return ShareExportType.COVER
    if (!isAac || !isEncoderAvailable) return ShareExportType.MULTIPLE
    return ShareExportType.VIDEO
}

/**
 * Computes the clip window (startMs..endMs) for audio exporting.
 * Returns null if the song is too short (< 5000 ms) or invalid.
 */
fun computeClipWindow(positionMs: Long, songDurationMs: Long, clipDurationMs: Long): LongRange? {
    val pos = maxOf(0L, positionMs)
    if (songDurationMs <= 0L) {
        return pos..(pos + clipDurationMs)
    }
    if (songDurationMs < clipDurationMs) {
        return if (songDurationMs >= 5000L) 0L..songDurationMs else null
    }
    val remaining = songDurationMs - pos
    return if (remaining < clipDurationMs) {
        val start = maxOf(0L, songDurationMs - clipDurationMs)
        start..(start + clipDurationMs)
    } else {
        pos..(pos + clipDurationMs)
    }
}

/**
 * Deterministic cache names. Sharing the same song (or the same clip) again must reuse the
 * previous download/export instead of repeating the work, so the names cannot carry a timestamp.
 */
fun audioCachePrefix(songId: String): String = "audio_${sanitizeCacheId(songId)}"

fun buildAudioCacheName(songId: String, extension: String): String =
    "${audioCachePrefix(songId)}.$extension"

fun buildVideoCacheName(
    songId: String,
    isArena: Boolean,
    clipStartMs: Long,
    clipDurationMs: Long,
    lyricSnippet: String?
): String {
    val theme = if (isArena) "arena" else "noche"
    val start = maxOf(0L, clipStartMs)
    val seconds = (clipDurationMs / 1000L).coerceAtLeast(0L)
    val lyric = Integer.toHexString((lyricSnippet ?: "").hashCode())
    // v2: the chroma layout of the encoder changed (interleaved UV), so clips exported by the
    // previous build must never be reused from the cache.
    return "video_v2_${sanitizeCacheId(songId)}_${theme}_${start}_${seconds}s_$lyric.mp4"
}

private fun sanitizeCacheId(id: String): String =
    id.replace(Regex("[^A-Za-z0-9._-]"), "_")
