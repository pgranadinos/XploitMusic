package com.xploitmusic.app.core.util

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TransitionLogTest {

    @Test
    fun `formatea posicion duracion ids y timestamp sin urls ni tokens`() {
        val line = formatTransitionLog(
            previousSongId = "prev-id",
            newSongId = "new-id",
            positionMs = 14_000L,
            durationMs = 210_000L,
            nowMs = 1_700_000_000_000L
        )

        assertThat(line).contains("from=prev-id")
        assertThat(line).contains("to=new-id")
        assertThat(line).contains("pos=14000")
        assertThat(line).contains("dur=210000")
        assertThat(line).contains("ts=1700000000000")
        assertThat(line).doesNotContain("http")
        assertThat(line).doesNotContain("expire")
        assertThat(line).doesNotContain("token")
    }
}
