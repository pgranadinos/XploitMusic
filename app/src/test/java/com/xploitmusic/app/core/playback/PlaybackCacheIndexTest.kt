package com.xploitmusic.app.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlaybackCacheIndexTest {

    @Test
    fun `remembers remote urls per song`() {
        val index = PlaybackCacheIndex()

        index.record("abc", "https://stream.example/audio?id=1")
        index.record("def", "http://stream.example/audio?id=2")

        assertThat(index.urlFor("abc")).isEqualTo("https://stream.example/audio?id=1")
        assertThat(index.urlFor("def")).isEqualTo("http://stream.example/audio?id=2")
        assertThat(index.urlFor("missing")).isNull()
    }

    @Test
    fun `refreshing a song replaces the remembered url`() {
        val index = PlaybackCacheIndex()

        index.record("abc", "https://stream.example/audio?id=old")
        index.record("abc", "https://stream.example/audio?id=new")

        assertThat(index.urlFor("abc")).isEqualTo("https://stream.example/audio?id=new")
    }

    @Test
    fun `local files and blanks are ignored`() {
        val index = PlaybackCacheIndex()

        index.record("abc", "file:///music/a.m4a")
        index.record("abc", "content://media/a")
        index.record("abc", "")
        index.record("", "https://stream.example/audio")

        assertThat(index.urlFor("abc")).isNull()
        assertThat(index.urlFor("")).isNull()
    }
}
