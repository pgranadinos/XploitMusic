package com.xploitmusic.app.presentation.share

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ShareCacheNamingTest {

    @Test
    fun `audio cache name is deterministic for the same song`() {
        val first = buildAudioCacheName("4Pm9xAeq-Ws", "m4a")
        val second = buildAudioCacheName("4Pm9xAeq-Ws", "m4a")

        assertThat(first).isEqualTo(second)
        assertThat(first).isEqualTo("audio_4Pm9xAeq-Ws.m4a")
    }

    @Test
    fun `audio cache name never contains path separators`() {
        val name = buildAudioCacheName("local/song:with*chars", "m4a")

        assertThat(name).doesNotContain("/")
        assertThat(name).doesNotContain("\\")
        assertThat(name).doesNotContain(":")
        assertThat(name).doesNotContain("*")
    }

    @Test
    fun `video cache name is stable for the same clip`() {
        val first = buildVideoCacheName(
            songId = "abc123",
            isArena = false,
            clipStartMs = 49_556L,
            clipDurationMs = 30_000L,
            lyricSnippet = "línea de letra"
        )
        val second = buildVideoCacheName(
            songId = "abc123",
            isArena = false,
            clipStartMs = 49_556L,
            clipDurationMs = 30_000L,
            lyricSnippet = "línea de letra"
        )

        assertThat(first).isEqualTo(second)
        assertThat(first).startsWith("video_v2_abc123_noche_49556_30s_")
        assertThat(first).endsWith(".mp4")
    }

    @Test
    fun `video cache name changes with theme lyric window or duration`() {
        val base = buildVideoCacheName("abc123", false, 10_000L, 30_000L, "letra")

        assertThat(buildVideoCacheName("abc123", true, 10_000L, 30_000L, "letra")).isNotEqualTo(base)
        assertThat(buildVideoCacheName("abc123", false, 20_000L, 30_000L, "letra")).isNotEqualTo(base)
        assertThat(buildVideoCacheName("abc123", false, 10_000L, 15_000L, "letra")).isNotEqualTo(base)
        assertThat(buildVideoCacheName("abc123", false, 10_000L, 30_000L, "otra letra")).isNotEqualTo(base)
        assertThat(buildVideoCacheName("abc123", false, 10_000L, 30_000L, null)).isNotEqualTo(base)
    }
}
