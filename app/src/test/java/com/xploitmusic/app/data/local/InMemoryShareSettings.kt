package com.xploitmusic.app.data.local

import com.xploitmusic.app.domain.repository.ShareMode
import com.xploitmusic.app.domain.repository.ShareSettings
import com.xploitmusic.app.presentation.share.normalizeClipDuration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class InMemoryShareSettings(
    initialMode: ShareMode = ShareMode.COVER,
    initialClipDuration: Int = 15
) : ShareSettings {
    private val _shareMode = MutableStateFlow(initialMode)
    override val shareMode: StateFlow<ShareMode> = _shareMode.asStateFlow()

    private val _clipDuration = MutableStateFlow(normalizeClipDuration(initialClipDuration))
    override val clipDurationSeconds: StateFlow<Int> = _clipDuration.asStateFlow()

    override fun setShareMode(mode: ShareMode) {
        _shareMode.value = mode
    }

    override fun setClipDuration(seconds: Int) {
        _clipDuration.value = normalizeClipDuration(seconds)
    }

    override suspend fun readShareMode(): ShareMode = _shareMode.value

    override suspend fun readClipDurationSeconds(): Int = _clipDuration.value
}
