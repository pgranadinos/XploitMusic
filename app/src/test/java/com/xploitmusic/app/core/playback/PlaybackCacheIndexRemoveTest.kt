package com.xploitmusic.app.core.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlaybackCacheIndexRemoveTest {

    @Test
    fun `remove borra la url memorizada`() {
        val index = PlaybackCacheIndex()
        index.record("song", "https://example.com/audio")

        assertThat(index.urlFor("song")).isNotNull()

        index.remove("song")

        assertThat(index.urlFor("song")).isNull()
    }
}
