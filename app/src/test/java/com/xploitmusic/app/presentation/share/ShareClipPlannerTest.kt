package com.xploitmusic.app.presentation.share

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ShareClipPlannerTest {

    @Test
    fun `position 0 with 200s song and 15s clip returns 0 to 15s window`() {
        val window = computeClipWindow(positionMs = 0L, songDurationMs = 200_000L, clipDurationMs = 15_000L)
        assertThat(window).isEqualTo(0L..15_000L)
    }

    @Test
    fun `position 60s with 200s song and 15s clip returns 60s to 75s window`() {
        val window = computeClipWindow(positionMs = 60_000L, songDurationMs = 200_000L, clipDurationMs = 15_000L)
        assertThat(window).isEqualTo(60_000L..75_000L)
    }

    @Test
    fun `position 195s near end of 200s song with 15s clip shifts start back to 185s`() {
        val window = computeClipWindow(positionMs = 195_000L, songDurationMs = 200_000L, clipDurationMs = 15_000L)
        assertThat(window).isEqualTo(185_000L..200_000L)
    }

    @Test
    fun `song 10s with 15s clip returns 0 to 10s window`() {
        val window = computeClipWindow(positionMs = 0L, songDurationMs = 10_000L, clipDurationMs = 15_000L)
        assertThat(window).isEqualTo(0L..10_000L)
    }

    @Test
    fun `song 3s shorter than 5s minimum with 15s clip returns null for fallback`() {
        val window = computeClipWindow(positionMs = 0L, songDurationMs = 3_000L, clipDurationMs = 15_000L)
        assertThat(window).isNull()
    }

    @Test
    fun `unknown song duration returns position to position plus clip window`() {
        val window = computeClipWindow(positionMs = 5_000L, songDurationMs = 0L, clipDurationMs = 15_000L)
        assertThat(window).isEqualTo(5_000L..20_000L)
    }

    @Test
    fun `30s clip duration computes correct window`() {
        val window = computeClipWindow(positionMs = 10_000L, songDurationMs = 200_000L, clipDurationMs = 30_000L)
        assertThat(window).isEqualTo(10_000L..40_000L)
    }

    @Test
    fun `negative position is treated as 0`() {
        val window = computeClipWindow(positionMs = -5_000L, songDurationMs = 200_000L, clipDurationMs = 15_000L)
        assertThat(window).isEqualTo(0L..15_000L)
    }
}
