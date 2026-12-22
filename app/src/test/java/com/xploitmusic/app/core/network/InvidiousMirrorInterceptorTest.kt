package com.xploitmusic.app.core.network

import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class InvidiousMirrorInterceptorTest {

    private fun chainFor(original: Request, sent: io.mockk.CapturingSlot<Request>): Interceptor.Chain {
        val chain = mockk<Interceptor.Chain>()
        every { chain.request() } returns original
        every { chain.proceed(capture(sent)) } answers {
            Response.Builder()
                .request(sent.captured)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("{}".toResponseBody())
                .build()
        }
        return chain
    }

    @Test
    fun `reescribe el host al mirror configurado manteniendo https y la ruta`() {
        val original = Request.Builder()
            .url("https://original.example/api/v1/videos/abc")
            .build()
        val sent = slot<Request>()

        InvidiousMirrorInterceptor(
            mirrors = { listOf("invidious.example") },
            initialHost = "original.example"
        ).intercept(chainFor(original, sent))

        assertThat(sent.captured.url.host).isEqualTo("invidious.example")
        assertThat(sent.captured.url.isHttps).isTrue()
        assertThat(sent.captured.url.encodedPath).isEqualTo("/api/v1/videos/abc")
    }

    @Test
    fun `lista vacia usa los defaults embebidos`() {
        val original = Request.Builder()
            .url("https://original.example/api/v1/videos/abc")
            .build()
        val sent = slot<Request>()

        InvidiousMirrorInterceptor(
            mirrors = { emptyList() },
            initialHost = "original.example"
        ).intercept(chainFor(original, sent))

        assertThat(sent.captured.url.host).isEqualTo("invidious.projectsegfau.lt")
    }

    @Test
    fun `MirrorHealth marca el mirror caido y lo salta`() {
        val health = MirrorHealth()
        health.markUnhealthy("a.example")
        val original = Request.Builder()
            .url("https://original.example/api/v1/videos/abc")
            .build()
        val sent = slot<Request>()

        InvidiousMirrorInterceptor(
            mirrors = { listOf("a.example", "b.example") },
            initialHost = "original.example",
            health = health
        ).intercept(chainFor(original, sent))

        assertThat(sent.captured.url.host).isEqualTo("b.example")
    }

    @Test
    fun `con host inicial vacio no cambia el host original`() {
        val original = Request.Builder()
            .url("https://original.example/api/v1/videos/abc")
            .build()
        val sent = slot<Request>()

        InvidiousMirrorInterceptor(
            mirrors = { emptyList() },
            initialHost = ""
        ).intercept(chainFor(original, sent))

        assertThat(sent.captured.url.host).isEqualTo("original.example")
    }

    @Test
    fun `peticion a host ajeno no se reescribe aunque haya mirrors`() {
        val original = Request.Builder()
            .url("https://otro.example/api/v1/videos/abc")
            .build()
        val sent = slot<Request>()

        InvidiousMirrorInterceptor(
            mirrors = { listOf("a.example") },
            initialHost = ""
        ).intercept(chainFor(original, sent))

        assertThat(sent.captured.url.host).isEqualTo("otro.example")
    }
}
