package com.xploitmusic.app.core.network

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MirrorListParserTest {

    @Test
    fun `parsea el esquema valido y separa piped de invidious`() {
        val json = """
            {"schemaVersion":1,"piped":["https://api.piped.private.coffee","https://pipedapi.ducks.party"],
             "invidious":["https://invidious.projectsegfau.lt"]}
        """.trimIndent()

        val result = MirrorListParser.parse(json)

        assertThat(result).isNotNull()
        assertThat(result!!.schemaVersion).isEqualTo(1)
        assertThat(result.piped).containsExactly(
            "api.piped.private.coffee",
            "pipedapi.ducks.party"
        ).inOrder()
        assertThat(result.invidious).containsExactly("invidious.projectsegfau.lt")
    }

    @Test
    fun `json malformado devuelve null`() {
        assertThat(MirrorListParser.parse("no es json")).isNull()
        assertThat(MirrorListParser.parse("")).isNull()
    }

    @Test
    fun `rechaza entradas invalidas`() {
        val json = """
            {"schemaVersion":1,
             "piped":["http://insecure.example","","user:pass@example.com",
                      "example.com?query=1","example.com#frag","localhost",
                      "127.0.0.1","10.0.0.1","192.168.1.1","example.com:99999"],
             "invidious":[]}
        """.trimIndent()

        val result = MirrorListParser.parse(json)

        assertThat(result).isNotNull()
        assertThat(result!!.piped).isEmpty()
    }

    @Test
    fun `rechaza host desnudo sin https`() {
        val json = """
            {"schemaVersion":1,"piped":["api.piped.private.coffee"],"invidious":[]}
        """.trimIndent()

        val result = MirrorListParser.parse(json)

        assertThat(result).isNotNull()
        assertThat(result!!.piped).isEmpty()
    }

    @Test
    fun `deduplica conservando el orden`() {
        val json = """
            {"schemaVersion":1,
             "piped":["https://b.example","https://a.example","https://b.example"],
             "invidious":["https://i.example","https://i.example"]}
        """.trimIndent()

        val result = MirrorListParser.parse(json)

        assertThat(result).isNotNull()
        assertThat(result!!.piped).containsExactly("b.example", "a.example").inOrder()
        assertThat(result.invidious).containsExactly("i.example")
    }

    @Test
    fun `host publico que empieza por fc o fd no se descarta`() {
        val json = """
            {"schemaVersion":1,
             "piped":["https://fdroid.org","https://fcc.example"],
             "invidious":[]}
        """.trimIndent()

        val result = MirrorListParser.parse(json)

        assertThat(result!!.piped).containsExactly("fdroid.org", "fcc.example").inOrder()
    }

    @Test
    fun `IPv6 loopback se rechaza`() {
        val json = """
            {"schemaVersion":1,
             "piped":["https://[::1]/","https://[fe80::1]/"],
             "invidious":[]}
        """.trimIndent()

        val result = MirrorListParser.parse(json)

        assertThat(result!!.piped).isEmpty()
    }

    @Test
    fun `rechaza userinfo en https`() {
        assertThat(pipedOf("https://user:pass@example.com")).isEmpty()
    }

    @Test
    fun `rechaza query en https`() {
        assertThat(pipedOf("https://example.com?query=1")).isEmpty()
    }

    @Test
    fun `rechaza fragment en https`() {
        assertThat(pipedOf("https://example.com#frag")).isEmpty()
    }

    @Test
    fun `rechaza puerto invalido en https`() {
        assertThat(pipedOf("https://example.com:99999")).isEmpty()
    }

    @Test
    fun `descarta la invalida y conserva la valida`() {
        val json = """
            {"schemaVersion":1,
             "piped":["http://bad.example","https://good.example"],
             "invidious":[]}
        """.trimIndent()

        val result = MirrorListParser.parse(json)

        assertThat(result!!.piped).containsExactly("good.example")
    }

    @Test
    fun `IPv4 mapeada en IPv6 se rechaza`() {
        val json = """
            {"schemaVersion":1,
             "piped":["https://[::ffff:127.0.0.1]/","https://[::ffff:10.0.0.1]/"],
             "invidious":[]}
        """.trimIndent()

        val result = MirrorListParser.parse(json)

        assertThat(result!!.piped).isEmpty()
    }

    @Test
    fun `el asset real contiene los mirrors esperados`() {
        val file = java.io.File("src/main/assets/mirrors.json")

        assertThat(file.exists()).isTrue()

        val result = MirrorListParser.parse(file.readText())

        assertThat(result).isNotNull()
        assertThat(result!!.piped).containsExactly(
            "api.piped.private.coffee",
            "pipedapi.ducks.party",
            "pipedapi.adminforge.de",
            "pipedapi.kavin.rocks"
        ).inOrder()
        assertThat(result.invidious).containsExactly(
            "invidious.projectsegfau.lt",
            "yt.chocolatemoo53.com"
        ).inOrder()
    }

    private fun pipedOf(entry: String): List<String> {
        val json = """
            {"schemaVersion":1,"piped":["$entry"],"invidious":[]}
        """.trimIndent()
        return MirrorListParser.parse(json)!!.piped
    }
}
