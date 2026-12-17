package com.xploitmusic.app.presentation.share

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ShareDurationPolicyTest {

    @Test
    fun `15 and 30 are valid durations and remaining numbers normalize to 15`() {
        assertThat(normalizeClipDuration(15)).isEqualTo(15)
        assertThat(normalizeClipDuration(30)).isEqualTo(30)
        assertThat(normalizeClipDuration(0)).isEqualTo(15)
        assertThat(normalizeClipDuration(10)).isEqualTo(15)
        assertThat(normalizeClipDuration(60)).isEqualTo(15)
        assertThat(normalizeClipDuration(-5)).isEqualTo(15)
    }
}
