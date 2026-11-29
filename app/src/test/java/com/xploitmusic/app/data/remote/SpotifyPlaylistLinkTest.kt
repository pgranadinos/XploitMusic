package com.xploitmusic.app.data.remote

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SpotifyPlaylistLinkTest {

    @Test
    fun `reads the id from a web link with query params`() {
        val link = "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc123&pt=xyz"

        assertThat(SpotifyPlaylistLink.parse(link)).isEqualTo("37i9dQZF1DXcBWIGoYBM5M")
    }

    @Test
    fun `reads the id from a link with locale prefix`() {
        val link = "https://open.spotify.com/intl-es/playlist/37i9dQZF1DWXRqgorJj26U"

        assertThat(SpotifyPlaylistLink.parse(link)).isEqualTo("37i9dQZF1DWXRqgorJj26U")
    }

    @Test
    fun `reads the id from a spotify uri and from a bare id`() {
        assertThat(SpotifyPlaylistLink.parse("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"))
            .isEqualTo("37i9dQZF1DXcBWIGoYBM5M")
        assertThat(SpotifyPlaylistLink.parse("  37i9dQZF1DXcBWIGoYBM5M  "))
            .isEqualTo("37i9dQZF1DXcBWIGoYBM5M")
    }

    @Test
    fun `rejects album links and text without a playlist`() {
        assertThat(SpotifyPlaylistLink.parse("https://open.spotify.com/album/4aawyAB9vmqN3uQ7FjRGTy"))
            .isNull()
        assertThat(SpotifyPlaylistLink.parse("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC"))
            .isNull()
        assertThat(SpotifyPlaylistLink.parse("hola")).isNull()
        assertThat(SpotifyPlaylistLink.parse("")).isNull()
    }
}
