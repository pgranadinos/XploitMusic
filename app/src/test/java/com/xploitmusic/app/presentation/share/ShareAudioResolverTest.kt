package com.xploitmusic.app.presentation.share

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.data.repository.OfflineManager
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.repository.StreamRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import java.io.File

/**
 * S2: sin fuente de audio no se crea clip y se informa el motivo.
 * C2: el audio reutilizado debe cubrir la ventana del clip (requiredEndMs), con 1 s de tolerancia.
 */
@RunWith(RobolectricTestRunner::class)
class ShareAudioResolverTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val offlineManager = mockk<OfflineManager>()
    private val streamRepository = mockk<StreamRepository>()
    private val resolver = ShareAudioResolver(context, offlineManager, streamRepository, OkHttpClient())
    private val song = Song("sin-fuente", "Sin fuente", "Artista", "", 180)

    @After
    fun tearDown() {
        ShadowMediaMetadataRetriever.reset()
    }

    @Test
    fun `S2 sin fuente de audio no se crea clip y aparece mensaje`() = runTest {
        coEvery { offlineManager.getOfflineFilePath("sin-fuente") } returns null
        coEvery { streamRepository.getStreamInfo("sin-fuente") } returns Resource.Error("Sin red")

        val result = resolver.resolve(song)

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()?.message)
            .contains("No se pudo resolver la fuente de audio para la canción: Sin fuente")
        // Sin audio no hay clip de video: se comparte la portada.
        assertThat(decideExportType(hasAudio = result.isSuccess, isAac = false, isEncoderAvailable = true))
            .isEqualTo(ShareExportType.COVER)
    }

    @Test
    fun `C2a cache de 40s con ventana 0-30s se reutiliza`() = runTest {
        val s = Song("c2a", "C2a", "Artista", "", 180)
        val cached = cacheFile("c2a", durationMs = 40_000)
        coEvery { offlineManager.getOfflineFilePath("c2a") } returns null
        coEvery { streamRepository.getStreamInfo("c2a") } returns Resource.Error("Sin red")

        val result = resolver.resolve(s, requiredEndMs = 30_000L)

        assertThat(result.isSuccess).isTrue()
        assertThat(result.getOrNull()?.file).isEqualTo(cached)
    }

    @Test
    fun `C2b cache de 40s con ventana 2-00 a 2-30 se descarta`() = runTest {
        val s = Song("c2b", "C2b", "Artista", "", 180)
        val cached = cacheFile("c2b", durationMs = 40_000)
        coEvery { offlineManager.getOfflineFilePath("c2b") } returns null
        coEvery { streamRepository.getStreamInfo("c2b") } returns Resource.Error("Sin red")

        val result = resolver.resolve(s, requiredEndMs = 150_000L)

        assertThat(result.isFailure).isTrue()
        assertThat(cached.exists()).isFalse()
    }

    @Test
    fun `C2c cache de 10s con ventana 0-30s se descarta`() = runTest {
        val s = Song("c2c", "C2c", "Artista", "", 180)
        val cached = cacheFile("c2c", durationMs = 10_000)
        coEvery { offlineManager.getOfflineFilePath("c2c") } returns null
        coEvery { streamRepository.getStreamInfo("c2c") } returns Resource.Error("Sin red")

        val result = resolver.resolve(s, requiredEndMs = 30_000L)

        assertThat(result.isFailure).isTrue()
        assertThat(cached.exists()).isFalse()
    }

    @Test
    fun `C2d re-descarga corta devuelve failure en vez de exportar un clip corto`() = runTest {
        val s = Song("c2d", "C2d", "Artista", "", 180)
        val downloadClient = mockDownloadClient(ByteArray(2048))
        val shortResolver = ShareAudioResolver(context, offlineManager, streamRepository, downloadClient)
        coEvery { offlineManager.getOfflineFilePath("c2d") } returns null
        coEvery { streamRepository.getStreamInfo("c2d") } returns Resource.Success("https://audio/x")

        val finalFile = File(File(context.cacheDir, "share"), "audio_c2d.m4a")
        ShadowMediaMetadataRetriever.addMetadata(
            finalFile.absolutePath,
            MediaMetadataRetriever.METADATA_KEY_DURATION,
            "5000"
        )

        val result = shortResolver.resolve(s, requiredEndMs = 30_000L)

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()?.message).contains("corto")
    }

    @Test
    fun `C2f cache de 160s con ventana 2-00 a 2-30 se reutiliza`() = runTest {
        val s = Song("c2f", "C2f", "Artista", "", 180)
        val cached = cacheFile("c2f", durationMs = 160_000)
        coEvery { offlineManager.getOfflineFilePath("c2f") } returns null
        coEvery { streamRepository.getStreamInfo("c2f") } returns Resource.Error("Sin red")

        val result = resolver.resolve(s, requiredEndMs = 150_000L)

        assertThat(result.isSuccess).isTrue()
        assertThat(result.getOrNull()?.file).isEqualTo(cached)
    }

    @Test
    fun `C2e duracion desconocida no se descarta`() = runTest {        val s = Song("c2e", "C2e", "Artista", "", 180)
        val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
        val cached = File(shareDir, "audio_c2e.m4a")
        cached.writeBytes(ByteArray(2048))
        coEvery { offlineManager.getOfflineFilePath("c2e") } returns null
        coEvery { streamRepository.getStreamInfo("c2e") } returns Resource.Error("Sin red")

        val result = resolver.resolve(s, requiredEndMs = 30_000L)

        assertThat(result.isSuccess).isTrue()
        assertThat(result.getOrNull()?.file).isEqualTo(cached)
    }

    private fun cacheFile(songId: String, durationMs: Long): File {
        val shareDir = File(context.cacheDir, "share").apply { mkdirs() }
        val file = File(shareDir, "audio_$songId.m4a")
        file.writeBytes(ByteArray(2048))
        ShadowMediaMetadataRetriever.addMetadata(
            file.absolutePath,
            MediaMetadataRetriever.METADATA_KEY_DURATION,
            durationMs.toString()
        )
        return file
    }

    private fun mockDownloadClient(bytes: ByteArray): OkHttpClient {
        val client = mockk<OkHttpClient>(relaxed = true)
        val builder = mockk<OkHttpClient.Builder>(relaxed = true)
        val call = mockk<Call>()
        every { client.newBuilder() } returns builder
        every { builder.connectTimeout(any(), any()) } returns builder
        every { builder.readTimeout(any(), any()) } returns builder
        every { builder.build() } returns client
        every { client.newCall(any()) } returns call
        every { call.execute() } returns Response.Builder()
            .request(Request.Builder().url("https://audio/x").build())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(bytes.toResponseBody("audio/mp4".toMediaType()))
            .build()
        return client
    }
}
