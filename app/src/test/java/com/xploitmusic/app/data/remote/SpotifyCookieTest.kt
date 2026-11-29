package com.xploitmusic.app.data.remote

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SpotifyCookieTest {

    @Test
    fun `extracts sp_dc from a cookie header`() {
        val header = "sp_t=abc; sp_dc=AQBxyz123; OptanonConsent=group"

        assertThat(SpotifyCookie.extractSpDc(header)).isEqualTo("AQBxyz123")
    }

    @Test
    fun `returns null when sp_dc is missing or empty`() {
        assertThat(SpotifyCookie.extractSpDc("sp_t=abc; otros=1")).isNull()
        assertThat(SpotifyCookie.extractSpDc("sp_dc=")).isNull()
        assertThat(SpotifyCookie.extractSpDc(null)).isNull()
        assertThat(SpotifyCookie.extractSpDc("")).isNull()
    }

    @Test
    fun `does not confuse a cookie whose name starts with sp_dc`() {
        assertThat(SpotifyCookie.extractSpDc("sp_dcx=no")).isNull()
    }
}
