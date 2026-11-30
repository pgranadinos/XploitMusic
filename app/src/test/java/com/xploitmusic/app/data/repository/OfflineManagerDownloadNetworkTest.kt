package com.xploitmusic.app.data.repository

import androidx.work.NetworkType
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.domain.model.DownloadNetworkPreference
import org.junit.Test

class OfflineManagerDownloadNetworkTest {

    @Test
    fun `WIFI_ONLY maps to UNMETERED`() {
        val constraints = OfflineManager.constraintsFor(DownloadNetworkPreference.WIFI_ONLY)
        assertThat(constraints.requiredNetworkType).isEqualTo(NetworkType.UNMETERED)
    }

    @Test
    fun `MOBILE_ALLOWED maps to CONNECTED`() {
        val constraints = OfflineManager.constraintsFor(DownloadNetworkPreference.MOBILE_ALLOWED)
        assertThat(constraints.requiredNetworkType).isEqualTo(NetworkType.CONNECTED)
    }
}
