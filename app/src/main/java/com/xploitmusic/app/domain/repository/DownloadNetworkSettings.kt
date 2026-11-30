package com.xploitmusic.app.domain.repository

import com.xploitmusic.app.domain.model.DownloadNetworkPreference
import kotlinx.coroutines.flow.StateFlow

interface DownloadNetworkSettings {
    val preference: StateFlow<DownloadNetworkPreference>
    fun setPreference(preference: DownloadNetworkPreference)
}
