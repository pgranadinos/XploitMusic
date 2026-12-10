package com.xploitmusic.app.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlaybackCacheKeysTest {

    @Test
    fun `remote urls use a stable key per song`() {
        assertThat(playbackCacheKeyFor("abc123", "https")).isEqualTo("song_abc123")
        assertThat(playbackCacheKeyFor("abc123", "HTTP")).isEqualTo("song_abc123")
        assertThat(playbackCacheKeyFor("abc123", "http")).isEqualTo("song_abc123")
    }

    @Test
    fun `synthetic cache uris keep the same stable key`() {
        assertThat(playbackCacheKeyFor("abc123", PLAYBACK_CACHE_URI_SCHEME)).isEqualTo("song_abc123")
        assertThat(playbackCacheUriFor("abc123")).isEqualTo("xploit-cache://abc123")
    }

    @Test
    fun `local sources bypass the playback cache`() {
        assertThat(playbackCacheKeyFor("abc123", "file")).isNull()
        assertThat(playbackCacheKeyFor("abc123", "content")).isNull()
        assertThat(playbackCacheKeyFor("abc123", null)).isNull()
    }
}
