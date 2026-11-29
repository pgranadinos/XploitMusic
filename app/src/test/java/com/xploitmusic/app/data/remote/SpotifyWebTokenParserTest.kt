package com.xploitmusic.app.data.remote

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SpotifyWebTokenParserTest {

    @Test
    fun `parses an authenticated token and its expiration`() {
        val json = """
            {"clientId":"d8a5ed958d274c2e8f7c6f3a1b2c3d4e",
             "accessToken":"BQDwXyz123",
             "accessTokenExpirationTimestampMs":1764000000000,
             "isAnonymous":false}
        """.trimIndent()

        val token = SpotifyWebTokenParser.parse(json)

        assertThat(token).isNotNull()
        assertThat(token!!.accessToken).isEqualTo("BQDwXyz123")
        assertThat(token.expiresAt).isEqualTo(1764000000000L)
    }

    @Test
    fun `rejects an anonymous token`() {
        val json = """{"accessToken":"BQanon","isAnonymous":true}"""

        assertThat(SpotifyWebTokenParser.parse(json)).isNull()
    }

    @Test
    fun `falls back to a default ttl when expiration is missing`() {
        val before = System.currentTimeMillis()
        val token = SpotifyWebTokenParser.parse("""{"accessToken":"BQx","isAnonymous":false}""")

        assertThat(token).isNotNull()
        assertThat(token!!.expiresAt).isGreaterThan(before)
    }

    @Test
    fun `returns null for malformed or incomplete payloads`() {
        assertThat(SpotifyWebTokenParser.parse("no es json")).isNull()
        assertThat(SpotifyWebTokenParser.parse("[]")).isNull()
        assertThat(SpotifyWebTokenParser.parse("""{"isAnonymous":false}""")).isNull()
        assertThat(SpotifyWebTokenParser.parse("""{"accessToken":"   "}""")).isNull()
    }
}
