package com.xploitmusic.app.presentation.share

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ShareFallbackPolicyTest {

    @Test
    fun `decideExportType chooses VIDEO when audio exists and format is AAC and encoder is available`() {
        val result = decideExportType(hasAudio = true, isAac = true, isEncoderAvailable = true)
        assertThat(result).isEqualTo(ShareExportType.VIDEO)
    }

    @Test
    fun `decideExportType chooses MULTIPLE fallback when audio is not AAC`() {
        val result = decideExportType(hasAudio = true, isAac = false, isEncoderAvailable = true)
        assertThat(result).isEqualTo(ShareExportType.MULTIPLE)
    }

    @Test
    fun `decideExportType chooses MULTIPLE fallback when encoder is not available`() {
        val result = decideExportType(hasAudio = true, isAac = true, isEncoderAvailable = false)
        assertThat(result).isEqualTo(ShareExportType.MULTIPLE)
    }

    @Test
    fun `decideExportType chooses COVER fallback when no audio exists`() {
        val result = decideExportType(hasAudio = false, isAac = true, isEncoderAvailable = true)
        assertThat(result).isEqualTo(ShareExportType.COVER)
    }
}
