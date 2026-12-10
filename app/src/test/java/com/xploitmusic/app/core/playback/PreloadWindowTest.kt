package com.xploitmusic.app.core.playback

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.domain.model.Song
import org.junit.Test

class PreloadWindowTest {

    private fun songs(vararg ids: String): List<Song> =
        ids.map { id -> Song(id, "title-$id", "artist", "", 180L) }

    @Test
    fun `takes the next five tracks after the current one`() {
        val queue = songs("a", "b", "c", "d", "e", "f", "g", "h")

        val window = preloadWindow(queue, "c", 5)

        assertThat(window.map { it.id }).containsExactly("d", "e", "f", "g", "h").inOrder()
    }

    @Test
    fun `near the end only returns the remaining tracks`() {
        val queue = songs("a", "b", "c")

        val window = preloadWindow(queue, "a", 5)

        assertThat(window.map { it.id }).containsExactly("b", "c").inOrder()
    }

    @Test
    fun `unknown current song preloads nothing`() {
        assertThat(preloadWindow(songs("a", "b"), "missing", 5)).isEmpty()
        assertThat(preloadWindow(songs("a", "b"), null, 5)).isEmpty()
        assertThat(preloadWindow(songs("a", "b"), "a", 0)).isEmpty()
    }

    @Test
    fun `window slides forward as tracks are consumed`() {
        val queue = songs("a", "b", "c", "d", "e", "f", "g", "h")

        val first = preloadWindow(queue, "a", 5).map { it.id }
        val second = preloadWindow(queue, "b", 5).map { it.id }

        assertThat(first).containsExactly("b", "c", "d", "e", "f").inOrder()
        assertThat(second).containsExactly("c", "d", "e", "f", "g").inOrder()
    }
}
