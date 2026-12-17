package com.xploitmusic.app.core.network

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

/**
 * P3: un 2xx con texto plano (mirror caído) no debe llegar al parser JSON.
 */
class JsonContentGuardInterceptorTest {

    private val request = Request.Builder().url("https://mirror.example/api/streams/abc").build()

    private fun response(code: Int, body: String, contentType: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("msg")
            .header("Content-Type", contentType)
            .body(body.toResponseBody(contentType.toMediaType()))
            .build()

    @Test
    fun `P3 rechaza texto plano en 2xx`() {
        val chain = mockk<okhttp3.Interceptor.Chain>()
        every { chain.request() } returns request
        every { chain.proceed(any()) } returns
            response(200, "Service has been shutdown", "text/plain")

        val interceptor = JsonContentGuardInterceptor("test-mirror")

        assertThrows(MalformedJsonException::class.java) {
            interceptor.intercept(chain)
        }
    }
}
