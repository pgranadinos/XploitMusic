package com.xploitmusic.app.core.network

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Test
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class MirrorListRemoteClientTest {

    private val validBody = """
        {"schemaVersion":1,"piped":["https://remote.example"],
         "invidious":["https://remote-invidious.example"]}
    """.trimIndent()

    private fun response(
        request: Request,
        code: Int,
        body: String,
        contentType: String
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("HTTP $code")
        .header("Content-Type", contentType)
        .body(body.toResponseBody(contentType.toMediaType()))
        .build()

    private fun responseWithContentLength(
        request: Request,
        declaredLength: Long,
        body: String,
        contentType: String
    ): Response {
        val mediaType = contentType.toMediaType()
        val responseBody = object : ResponseBody() {
            override fun contentType() = mediaType
            override fun contentLength(): Long = declaredLength
            override fun source(): BufferedSource = Buffer().writeUtf8(body)
        }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("HTTP 200")
            .header("Content-Type", contentType)
            .header("Content-Length", declaredLength.toString())
            .body(responseBody)
            .build()
    }

    private fun chunkedResponse(
        request: Request,
        body: String,
        contentType: String
    ): Response {
        val mediaType = contentType.toMediaType()
        val responseBody = object : ResponseBody() {
            override fun contentType() = mediaType
            override fun contentLength(): Long = -1L
            override fun source(): BufferedSource = Buffer().writeUtf8(body)
        }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("HTTP 200")
            .header("Content-Type", contentType)
            .header("Transfer-Encoding", "chunked")
            .body(responseBody)
            .build()
    }

    private fun fakeClient(
        calls: MutableList<String>,
        respond: (Request) -> Response
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            calls += request.url.toString()
            respond(request)
        }
        .build()

    @Test
    fun `fetch rechaza URL no https sin llamar a la red`() = runTest {
        val calls = mutableListOf<String>()
        val client = MirrorListRemoteClient(
            client = fakeClient(calls) { request ->
                response(request, 200, validBody, "application/json")
            },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )

        val insecure = client.fetch("http://config.example/mirrors.json")

        assertThat(insecure).isNull()
        assertThat(calls).isEmpty()
    }

    @Test
    fun `fetch descarga URL https valida`() = runTest {
        val calls = mutableListOf<String>()
        val client = MirrorListRemoteClient(
            client = fakeClient(calls) { request ->
                response(request, 200, validBody, "application/json")
            },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )

        val secure = client.fetch("https://config.example/mirrors.json")

        assertThat(calls).containsExactly("https://config.example/mirrors.json")
        assertThat(secure).isEqualTo(validBody)
    }

    @Test
    fun `fetch devuelve null si Content-Length supera 64 KB`() = runTest {
        val calls = mutableListOf<String>()
        val client = MirrorListRemoteClient(
            client = fakeClient(calls) { request ->
                responseWithContentLength(
                    request = request,
                    declaredLength = 64L * 1024L + 1L,
                    body = validBody,
                    contentType = "application/json"
                )
            },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )

        val result = client.fetch("https://config.example/mirrors.json")

        assertThat(calls).containsExactly("https://config.example/mirrors.json")
        assertThat(result).isNull()
    }

    @Test
    fun `fetch devuelve null si el cuerpo en streaming supera 64 KB sin Content-Length`() = runTest {
        val calls = mutableListOf<String>()
        val oversizedBody = validBody + " ".repeat(64 * 1024)
        val client = MirrorListRemoteClient(
            client = fakeClient(calls) { request ->
                chunkedResponse(
                    request = request,
                    body = oversizedBody,
                    contentType = "application/json"
                )
            },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )

        val result = client.fetch("https://config.example/mirrors.json")

        assertThat(calls).containsExactly("https://config.example/mirrors.json")
        assertThat(result).isNull()
    }

    @Test
    fun `fetch devuelve null ante respuesta no 2xx`() = runTest {
        val calls = mutableListOf<String>()
        val client = MirrorListRemoteClient(
            client = fakeClient(calls) { request ->
                response(request, 404, "not found", "text/plain")
            },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )

        val result = client.fetch("https://config.example/mirrors.json")

        assertThat(calls).containsExactly("https://config.example/mirrors.json")
        assertThat(result).isNull()
    }

    @Test
    fun `fetch ejecuta la descarga en el dispatcher inyectado`() = runTest {
        val calls = mutableListOf<String>()
        val counting = CountingDispatcher(StandardTestDispatcher(testScheduler))
        val client = MirrorListRemoteClient(
            client = fakeClient(calls) { request ->
                response(request, 200, validBody, "application/json")
            },
            ioDispatcher = counting
        )

        val result = client.fetch("https://config.example/mirrors.json")

        assertThat(result).isEqualTo(validBody)
        assertThat(calls).containsExactly("https://config.example/mirrors.json")
        assertThat(counting.dispatches).isGreaterThan(0)
    }

    @Test
    fun `fetch devuelve null si la descarga supera 5 segundos`() = runBlocking {
        val calls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val client = MirrorListRemoteClient(
            client = fakeClient(calls) { request ->
                Thread.sleep(6_000)
                response(request, 200, validBody, "application/json")
            },
            ioDispatcher = Dispatchers.IO
        )

        val result = client.fetch("https://config.example/mirrors.json")

        assertThat(calls).containsExactly("https://config.example/mirrors.json")
        assertThat(result).isNull()
    }

    @Test
    fun `respuesta rápida devuelve el cuerpo`() = runTest {
        val calls = mutableListOf<String>()
        val client = MirrorListRemoteClient(
            client = fakeClient(calls) { request ->
                response(request, 200, validBody, "application/json")
            },
            ioDispatcher = StandardTestDispatcher(testScheduler)
        )

        val result = client.fetch("https://config.example/mirrors.json")

        assertThat(calls).containsExactly("https://config.example/mirrors.json")
        assertThat(result).isEqualTo(validBody)
    }

    private class CountingDispatcher(
        private val delegate: CoroutineDispatcher
    ) : CoroutineDispatcher() {
        var dispatches = 0

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatches++
            delegate.dispatch(context, block)
        }
    }
}
