package com.xploitmusic.app.core.network

import com.google.common.truth.Truth.assertThat
import com.google.gson.stream.MalformedJsonException
import io.mockk.every
import io.mockk.mockk
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertThrows
import org.junit.Test

class PipedMirrorInterceptorTest {

    private val mirrors = PipedMirrorInterceptor.PIPED_MIRRORS

    private fun request(host: String = mirrors.first()): Request =
        Request.Builder().url("https://$host/streams/abc123").build()

    private fun response(
        request: Request,
        code: Int,
        body: String,
        contentType: String
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("msg")
        .header("Content-Type", contentType)
        .body(body.toResponseBody(contentType.toMediaType()))
        .build()

    private fun jsonResponse(request: Request, code: Int = 200, body: String = """{"audioStreams":[]}""") =
        response(request, code, body, "application/json")

    private fun textResponse(request: Request, code: Int = 200, body: String = "Service has been shutdown") =
        response(request, code, body, "text/plain")

    @Test
    fun `accepts json response from the primary mirror`() {
        val req = request()
        val hits = mutableListOf<String>()
        val chain = mockk<okhttp3.Interceptor.Chain>()
        every { chain.request() } returns req
        every { chain.proceed(any()) } answers {
            val target = firstArg<Request>()
            hits += target.url.host
            jsonResponse(target)
        }

        val result = PipedMirrorInterceptor().intercept(chain)

        assertThat(result.code).isEqualTo(200)
        assertThat(result.body!!.string()).contains("audioStreams")
        assertThat(hits).containsExactly(mirrors.first())
    }

    @Test
    fun `usa la lista activa en runtime`() {
        val req = request()
        val hits = mutableListOf<String>()
        val chain = mockk<okhttp3.Interceptor.Chain>()
        every { chain.request() } returns req
        every { chain.proceed(any()) } answers {
            val target = firstArg<Request>()
            hits += target.url.host
            jsonResponse(target)
        }

        PipedMirrorInterceptor(
            mirrors = { listOf("https://custom.example") },
            initialHost = mirrors.first()
        ).intercept(chain)

        assertThat(hits).containsExactly("custom.example")
    }

    @Test
    fun `rechaza entradas invalidas de la lista activa`() {
        val req = request()
        val hits = mutableListOf<String>()
        val chain = mockk<okhttp3.Interceptor.Chain>()
        every { chain.request() } returns req
        every { chain.proceed(any()) } answers {
            val target = firstArg<Request>()
            hits += target.url.host
            jsonResponse(target)
        }

        PipedMirrorInterceptor(
            mirrors = {
                listOf(
                    "http://insecure.example",
                    "user@bad.example",
                    "bad.example?query=1",
                    "bad.example#frag",
                    "https://good.example"
                )
            },
            initialHost = mirrors.first()
        ).intercept(chain)

        assertThat(hits).containsExactly("good.example")
    }

    @Test
    fun `lista vacia cae a PIPED_MIRRORS`() {
        val req = request("original.example")
        val hits = mutableListOf<String>()
        val chain = mockk<okhttp3.Interceptor.Chain>()
        every { chain.request() } returns req
        every { chain.proceed(any()) } answers {
            val target = firstArg<Request>()
            hits += target.url.host
            jsonResponse(target)
        }

        PipedMirrorInterceptor(
            mirrors = { emptyList() },
            initialHost = "original.example"
        ).intercept(chain)

        assertThat(hits.first()).isEqualTo(PipedMirrorInterceptor.PIPED_MIRRORS.first())
    }

    @Test
    fun `skips mirror that answers 200 with plain text`() {
        val req = request()
        val hits = mutableListOf<String>()
        val chain = mockk<okhttp3.Interceptor.Chain>()
        every { chain.request() } returns req
        every { chain.proceed(any()) } answers {
            val target = firstArg<Request>()
            hits += target.url.host
            if (target.url.host == mirrors.first()) {
                textResponse(target)
            } else {
                jsonResponse(target)
            }
        }

        val result = PipedMirrorInterceptor().intercept(chain)

        assertThat(result.code).isEqualTo(200)
        assertThat(result.header("Content-Type")).contains("json")
        assertThat(hits.first()).isEqualTo(mirrors.first())
        assertThat(hits).containsExactly(mirrors.first(), mirrors[1]).inOrder()
    }

    @Test
    fun `accepts json body even when content type is not json`() {
        val req = request()
        val chain = mockk<okhttp3.Interceptor.Chain>()
        every { chain.request() } returns req
        every { chain.proceed(any()) } answers {
            val target = firstArg<Request>()
            response(target, 200, """{"items":[]}""", "text/plain")
        }

        val result = PipedMirrorInterceptor().intercept(chain)

        assertThat(result.code).isEqualTo(200)
        assertThat(result.body!!.string()).isEqualTo("""{"items":[]}""")
    }

    @Test
    fun `returns json error response without switching mirrors`() {
        val req = request()
        val hits = mutableListOf<String>()
        val chain = mockk<okhttp3.Interceptor.Chain>()
        every { chain.request() } returns req
        every { chain.proceed(any()) } answers {
            val target = firstArg<Request>()
            hits += target.url.host
            jsonResponse(target, code = 500, body = """{"error":"AgeRestrictedContentException"}""")
        }

        val result = PipedMirrorInterceptor().intercept(chain)

        assertThat(result.code).isEqualTo(500)
        assertThat(hits).containsExactly(mirrors.first())
    }

    @Test
    fun `throws MalformedJsonException when every mirror answers plain text`() {
        val req = request()
        val chain = mockk<okhttp3.Interceptor.Chain>()
        every { chain.request() } returns req
        every { chain.proceed(any()) } answers { textResponse(firstArg<Request>()) }

        assertThrows(MalformedJsonException::class.java) {
            PipedMirrorInterceptor().intercept(chain)
        }
    }

    @Test
    fun `circuit breaker skips a mirror marked unhealthy by a previous call`() {
        val req = request()
        val interceptor = PipedMirrorInterceptor(initialHost = mirrors.first())

        val firstHits = mutableListOf<String>()
        val firstChain = mockk<okhttp3.Interceptor.Chain>()
        every { firstChain.request() } returns req
        every { firstChain.proceed(any()) } answers {
            val target = firstArg<Request>()
            firstHits += target.url.host
            if (target.url.host == mirrors.first()) {
                textResponse(target)
            } else {
                jsonResponse(target)
            }
        }
        interceptor.intercept(firstChain)

        val secondHits = mutableListOf<String>()
        val secondChain = mockk<okhttp3.Interceptor.Chain>()
        every { secondChain.request() } returns req
        every { secondChain.proceed(any()) } answers {
            val target = firstArg<Request>()
            secondHits += target.url.host
            jsonResponse(target)
        }
        interceptor.intercept(secondChain)

        assertThat(firstHits).containsExactly(mirrors.first(), mirrors[1]).inOrder()
        assertThat(secondHits).containsExactly(mirrors[1])
    }

    @Test
    fun `does not interfere with non piped requests`() {
        val req = request("example.com")
        val hits = mutableListOf<String>()
        val chain = mockk<okhttp3.Interceptor.Chain>()
        every { chain.request() } returns req
        every { chain.proceed(any()) } answers {
            val target = firstArg<Request>()
            hits += target.url.host
            jsonResponse(target)
        }

        val result = PipedMirrorInterceptor().intercept(chain)

        assertThat(result.code).isEqualTo(200)
        assertThat(hits).containsExactly("example.com")
    }
}
