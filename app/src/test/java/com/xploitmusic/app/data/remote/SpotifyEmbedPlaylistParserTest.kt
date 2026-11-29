package com.xploitmusic.app.data.remote

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SpotifyEmbedPlaylistParserTest {

    private val playlistId = "37i9dQZF1DWXRqgorJj26U"

    private fun html(trackList: String) = """
        <html><body><div id="__next"></div>
        <script id="__NEXT_DATA__" type="application/json">
        {"props":{"pageProps":{"state":{"data":{"entity":{
          "type":"playlist",
          "name":"Rock en español",
          "uri":"spotify:playlist:$playlistId",
          "coverArt":{"sources":[{"url":"https://i.scdn.co/image/abc","width":300,"height":300}]},
          "trackList":[$trackList]
        }}}}}}
        </script></body></html>
    """.trimIndent()

    private val sampleTracks = """
        {"uri":"spotify:track:4HCOHRCSQelz2GPX8iTamO",
         "title":"Flower In A Hurricane (feat. SZA)",
         "subtitle":"Justice,\u00A0Tame Impala",
         "duration":224877,"isPlayable":true,"entityType":"track"},
        {"uri":"spotify:episode:123",
         "title":"Un episodio","subtitle":"Podcast","duration":1000,"entityType":"episode"},
        {"uri":"spotify:track:2sFepQNyl1WjpROruP8bJ0",
         "title":"Housewife","subtitle":"Tate McRae","duration":208810,
         "isPlayable":false,"entityType":"track"}
    """.trimIndent()

    @Test
    fun `reads name cover and tracks from the embed page`() {
        val embedded = SpotifyEmbedPlaylistParser.parse(html(sampleTracks), playlistId)

        assertThat(embedded).isNotNull()
        embedded!!
        assertThat(embedded.playlist.id).isEqualTo(playlistId)
        assertThat(embedded.playlist.name).isEqualTo("Rock en español")
        assertThat(embedded.playlist.images?.first()?.url).isEqualTo("https://i.scdn.co/image/abc")
        assertThat(embedded.playlist.totalItems).isEqualTo(2)
        assertThat(embedded.truncated).isFalse()
    }

    @Test
    fun `maps uri title duration and artists and skips non track items`() {
        val embedded = SpotifyEmbedPlaylistParser.parse(html(sampleTracks), playlistId)!!

        assertThat(embedded.tracks).hasSize(2)
        val first = embedded.tracks[0]
        assertThat(first.id).isEqualTo("4HCOHRCSQelz2GPX8iTamO")
        assertThat(first.name).isEqualTo("Flower In A Hurricane (feat. SZA)")
        assertThat(first.durationMs).isEqualTo(224877L)
        assertThat(first.artists.map { it.name }).containsExactly("Justice", "Tame Impala").inOrder()
        assertThat(first.type).isEqualTo("track")
    }

    @Test
    fun `does not drop tracks that Spotify marks as not playable`() {
        val embedded = SpotifyEmbedPlaylistParser.parse(html(sampleTracks), playlistId)!!

        val housewife = embedded.tracks.single { it.id == "2sFepQNyl1WjpROruP8bJ0" }
        assertThat(housewife.isPlayable).isNull()
    }

    @Test
    fun `flags the playlist as truncated when it reaches the spotify limit`() {
        val items = (1..SpotifyEmbedPlaylistParser.TRACK_LIMIT).joinToString(",") { index ->
            """{"uri":"spotify:track:id$index","title":"Tema $index","subtitle":"Artista","duration":1000,"entityType":"track"}"""
        }

        val embedded = SpotifyEmbedPlaylistParser.parse(html(items), playlistId)!!

        assertThat(embedded.tracks).hasSize(SpotifyEmbedPlaylistParser.TRACK_LIMIT)
        assertThat(embedded.truncated).isTrue()
    }

    @Test
    fun `returns null when the page has no next data block`() {
        assertThat(SpotifyEmbedPlaylistParser.parse("<html><body>nada</body></html>", playlistId))
            .isNull()
        assertThat(SpotifyEmbedPlaylistParser.parse(html(""), playlistId)?.tracks).isEmpty()
    }
}
