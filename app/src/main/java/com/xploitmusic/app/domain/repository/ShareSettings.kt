package com.xploitmusic.app.domain.repository

import kotlinx.coroutines.flow.StateFlow

enum class ShareMode(val value: String) {
    COVER("COVER"),
    AUDIO("AUDIO")
}

interface ShareSettings {
    val shareMode: StateFlow<ShareMode>
    fun setShareMode(mode: ShareMode)

    /** Duration of audio clip in seconds for AUDIO share mode (15 or 30). Default: 15. */
    val clipDurationSeconds: StateFlow<Int>
    fun setClipDuration(seconds: Int)

    /**
     * Reads the persisted mode straight from storage.
     * The StateFlow above starts at [ShareMode.COVER] until its collector runs, so reading it
     * with `first()` on the first access after a cold start returns the default instead of the
     * saved value. One-shot flows must use these suspending reads.
     */
    suspend fun readShareMode(): ShareMode

    /** Reads the persisted clip duration (15 or 30) straight from storage. */
    suspend fun readClipDurationSeconds(): Int
}
