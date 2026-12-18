package com.xploitmusic.app.data.provider.impl

import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.provider.OperationType
import com.xploitmusic.app.domain.provider.ProviderError
import com.xploitmusic.app.domain.provider.config.ProviderConfigManager
import com.xploitmusic.app.domain.provider.config.ProviderMetricsLogger
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

class ProviderGatewayImplTest {

    private lateinit var youTubeMusicProvider: YouTubeMusicProvider
    private lateinit var localYouTubeProvider: LocalYouTubeExtractorProvider
    private lateinit var bffProvider: BffProvider
    private lateinit var pipedProvider: PipedProvider
    private lateinit var invidiousProvider: InvidiousProvider
    private lateinit var configManager: ProviderConfigManager
    private lateinit var metricsLogger: ProviderMetricsLogger
    private lateinit var gateway: ProviderGatewayImpl

    @Before
    fun setUp() {
        youTubeMusicProvider = mockk()
        localYouTubeProvider = mockk()
        bffProvider = mockk()
        pipedProvider = mockk()
        invidiousProvider = mockk()
        configManager = mockk()
        metricsLogger = mockk(relaxed = true)

        every { youTubeMusicProvider.providerId } returns "YOUTUBE_MUSIC"
        every { localYouTubeProvider.providerId } returns "LOCAL_YOUTUBE"
        every { bffProvider.providerId } returns "XPLOIT_BFF"
        every { pipedProvider.providerId } returns "PIPED"
        every { invidiousProvider.providerId } returns "INVIDIOUS"

        gateway = ProviderGatewayImpl(
            youTubeMusicProvider = youTubeMusicProvider,
            localYouTubeProvider = localYouTubeProvider,
            bffProvider = bffProvider,
            pipedProvider = pipedProvider,
            invidiousProvider = invidiousProvider,
            configManager = configManager,
            metricsLogger = metricsLogger
        )
    }

    @Test
    fun `local extractor is used before remote stream providers`() = runTest {
        every { configManager.getFallbackOrder(OperationType.GET_STREAM) } returns
            listOf("LOCAL_YOUTUBE", "PIPED", "XPLOIT_BFF")
        coEvery { localYouTubeProvider.getStream("track") } returns
            Result.success("https://googlevideo.example/audio")

        val result = gateway.getStream("track")

        assertThat(result.getOrNull()).isEqualTo("https://googlevideo.example/audio")
        coVerify(exactly = 0) { pipedProvider.getStream(any()) }
        coVerify(exactly = 0) { bffProvider.getStream(any()) }
    }

    @Test
    fun `remote provider remains fallback when local extraction fails`() = runTest {
        every { configManager.getFallbackOrder(OperationType.GET_STREAM) } returns
            listOf("LOCAL_YOUTUBE", "PIPED")
        coEvery { localYouTubeProvider.getStream("track") } returns
            Result.failure(ProviderError.NetworkIssue("LOCAL_YOUTUBE"))
        coEvery { pipedProvider.getStream("track") } returns
            Result.success("https://fallback.example/audio")

        val result = gateway.getStream("track")

        assertThat(result.getOrNull()).isEqualTo("https://fallback.example/audio")
        coVerify(exactly = 1) { pipedProvider.getStream("track") }
    }

    @Test
    fun `search falls back after provider failure`() = runTest {
        val expected = listOf(song("piped-result", "Rock Anthem"))
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns
            listOf("XPLOIT_BFF", "PIPED", "INVIDIOUS")
        coEvery { bffProvider.search("rock") } returns
            Result.failure(ProviderError.RateLimited("XPLOIT_BFF"))
        coEvery { pipedProvider.search("rock") } returns Result.success(expected)

        val result = gateway.search("rock")

        assertThat(result.getOrNull()).isEqualTo(expected)
        coVerify(exactly = 1) { bffProvider.search("rock") }
        coVerify(exactly = 1) { pipedProvider.search("rock") }
        coVerify(exactly = 0) { invidiousProvider.search(any()) }
        verify { metricsLogger.logError("XPLOIT_BFF", "SEARCH", any()) }
        verify { metricsLogger.logSuccess("PIPED", "SEARCH", any()) }
    }

    @Test
    fun `duplicate provider ids are executed once`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns
            listOf("PIPED", "PIPED", "XPLOIT_BFF")
        coEvery { pipedProvider.search("pop") } returns Result.failure(Exception("down"))
        coEvery { bffProvider.search("pop") } returns Result.success(listOf(song("bff-result", "Pop Star")))

        val result = gateway.search("pop")

        assertThat(result.isSuccess).isTrue()
        coVerify(exactly = 1) { pipedProvider.search("pop") }
        coVerify(exactly = 1) { bffProvider.search("pop") }
    }

    @Test
    fun `search skips a provider whose results do not answer the query`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns
            listOf("YOUTUBE_MUSIC", "LOCAL_YOUTUBE")
        coEvery { youTubeMusicProvider.search("arcangel la maravilla") } returns
            Result.success(listOf(song("angel", "Angel", "Romeo Santos")))
        coEvery { localYouTubeProvider.search("arcangel la maravilla") } returns
            Result.success(listOf(song("maravilla", "Arcangel - La Maravilla", "Arcangel")))

        val result = gateway.search("arcangel la maravilla")

        assertThat(result.getOrNull()?.map { it.id }).containsExactly("maravilla")
        coVerify(exactly = 1) { localYouTubeProvider.search("arcangel la maravilla") }
        verify { metricsLogger.logError("YOUTUBE_MUSIC", "SEARCH", any<ProviderError.NotFound>()) }
    }

    @Test
    fun `search does not stop at artist results when the requested song title is missing`() = runTest {
        // Caso real: "Arcangel Kastro el leon" devolvía el disco de Arcángel y
        // Kastro sin "El León", y la búsqueda terminaba ahí.
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns
            listOf("YOUTUBE_MUSIC", "LOCAL_YOUTUBE")
        coEvery { youTubeMusicProvider.search("arcangel kastro el leon") } returns
            Result.success(
                listOf(
                    song("amenaza", "La Amenaza Lirical", "Arcángel, Kastro y Randy"),
                    song("quien", "Quién Contra Mí", "Arcángel")
                )
            )
        coEvery { localYouTubeProvider.search("arcangel kastro el leon") } returns
            Result.success(
                listOf(song("leon", "Arcangel Ft. Kastro - El León", "RGTN Archives"))
            )

        val result = gateway.search("arcangel kastro el leon")

        assertThat(result.getOrNull()?.map { it.id }).containsExactly("leon")
        coVerify(exactly = 1) { localYouTubeProvider.search("arcangel kastro el leon") }
    }

    @Test
    fun `search returns the best effort when no provider matches the query`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns
            listOf("YOUTUBE_MUSIC")
        coEvery { youTubeMusicProvider.search("arcangel") } returns
            Result.success(listOf(song("angel", "Angel", "Romeo Santos")))

        val result = gateway.search("arcangel")

        assertThat(result.getOrNull()?.map { it.id }).containsExactly("angel")
    }

    @Test
    fun `empty related result continues fallback`() = runTest {
        val expected = listOf(song("related"))
        every { configManager.getFallbackOrder(OperationType.GET_RELATED) } returns
            listOf("XPLOIT_BFF", "PIPED")
        coEvery { bffProvider.getRelated("seed") } returns Result.success(emptyList())
        coEvery { pipedProvider.getRelated("seed") } returns Result.success(expected)

        val result = gateway.getRelated("seed")

        assertThat(result.getOrNull()).isEqualTo(expected)
        verify { metricsLogger.logError("XPLOIT_BFF", "GET_RELATED", any<ProviderError.NotFound>()) }
        coVerify(exactly = 1) { pipedProvider.getRelated("seed") }
    }

    @Test
    fun `blank stream url continues fallback`() = runTest {
        every { configManager.getFallbackOrder(OperationType.GET_STREAM) } returns
            listOf("XPLOIT_BFF", "PIPED")
        coEvery { bffProvider.getStream("track") } returns Result.success("   ")
        coEvery { pipedProvider.getStream("track") } returns Result.success("https://audio.example/track")

        val result = gateway.getStream("track")

        assertThat(result.getOrNull()).isEqualTo("https://audio.example/track")
        coVerify(exactly = 1) { pipedProvider.getStream("track") }
    }

    @Test
    fun `cancellation is rethrown without trying next provider`() = runTest {
        every { configManager.getFallbackOrder(OperationType.GET_STREAM) } returns
            listOf("XPLOIT_BFF", "PIPED")
        coEvery { bffProvider.getStream("track") } returns
            Result.failure(CancellationException("cancelled"))

        var thrown: CancellationException? = null
        try {
            gateway.getStream("track")
        } catch (error: CancellationException) {
            thrown = error
        }

        assertThat(thrown).isNotNull()
        coVerify(exactly = 0) { pipedProvider.getStream(any()) }
    }

    @Test
    fun `age restricted stream stops the fallback chain immediately`() = runTest {
        every { configManager.getFallbackOrder(OperationType.GET_STREAM) } returns
            listOf("LOCAL_YOUTUBE", "PIPED", "INVIDIOUS")
        coEvery { localYouTubeProvider.getStream("track") } returns
            Result.failure(ProviderError.AgeRestricted("LOCAL_YOUTUBE"))

        val result = gateway.getStream("track")

        assertThat(result.exceptionOrNull()).isInstanceOf(ProviderError.AgeRestricted::class.java)
        coVerify(exactly = 0) { pipedProvider.getStream(any()) }
        coVerify(exactly = 0) { invidiousProvider.getStream(any()) }
    }

    @Test
    fun `C-A descarta de YouTube general lo que no es cancion`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns
            listOf("YOUTUBE_MUSIC", "LOCAL_YOUTUBE")
        coEvery { youTubeMusicProvider.search("leon") } returns
            Result.failure(ProviderError.NotFound("YOUTUBE_MUSIC"))
        coEvery { localYouTubeProvider.search("leon") } returns
            Result.success(
                listOf(
                    song("long", "Leon largo", duration = 25 * 60L),
                    song("zero", "Leon cero", duration = 0L),
                    song("ok", "Leon", duration = 180L)
                )
            )

        val result = gateway.search("leon")

        assertThat(result.getOrNull()?.map { it.id }).containsExactly("ok")
    }

    @Test
    fun `C-A descarta de la radio de YouTube general lo que no es cancion`() = runTest {
        every { configManager.getFallbackOrder(OperationType.GET_RELATED) } returns
            listOf("LOCAL_YOUTUBE")
        coEvery { localYouTubeProvider.getRelated("seed") } returns
            Result.success(
                listOf(
                    song("long", "Largo", duration = 25 * 60L),
                    song("zero", "Cero", duration = 0L),
                    song("ok", "Cancion", duration = 180L)
                )
            )

        val result = gateway.getRelated("seed")

        assertThat(result.getOrNull()?.map { it.id }).containsExactly("ok")
    }

    @Test
    fun `C-A no filtra YouTube Music`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns
            listOf("YOUTUBE_MUSIC")
        coEvery { youTubeMusicProvider.search("leon") } returns
            Result.success(
                listOf(
                    song("long", "Leon largo", duration = 25 * 60L),
                    song("zero", "Leon cero", duration = 0L)
                )
            )

        val result = gateway.search("leon")

        assertThat(result.getOrNull()?.map { it.id }).containsExactly("long", "zero")
    }

    @Test
    fun `C-C1 descarta de YouTube general canciones de 45 s`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns listOf("LOCAL_YOUTUBE")
        coEvery { localYouTubeProvider.search("leon") } returns
            Result.success(listOf(song("short45", "Leon 45", duration = 45L)))

        val result = gateway.search("leon")

        assertThat(result.getOrNull()?.map { it.id }).doesNotContain("short45")
    }

    @Test
    fun `C-C1 conserva de YouTube general canciones de 60 s`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns listOf("LOCAL_YOUTUBE")
        coEvery { localYouTubeProvider.search("leon") } returns
            Result.success(listOf(song("ok60", "Leon 60", duration = 60L)))

        val result = gateway.search("leon")

        assertThat(result.getOrNull()?.map { it.id }).contains("ok60")
    }

    @Test
    fun `C-C1 descarta de YouTube general canciones de 59 s`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns listOf("LOCAL_YOUTUBE")
        coEvery { localYouTubeProvider.search("leon") } returns
            Result.success(listOf(song("short59", "Leon 59", duration = 59L)))

        val result = gateway.search("leon")

        assertThat(result.getOrNull()?.map { it.id }).doesNotContain("short59")
    }

    @Test
    fun `C-C1 no filtra YouTube Music por duracion corta`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns listOf("YOUTUBE_MUSIC")
        coEvery { youTubeMusicProvider.search("leon") } returns
            Result.success(listOf(song("ytm45", "Leon YTM", duration = 45L)))

        val result = gateway.search("leon")

        assertThat(result.getOrNull()?.map { it.id }).contains("ytm45")
    }

    @Test
    fun `C-C2 descarta titulo con numero de pista 10 de YouTube general`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns listOf("LOCAL_YOUTUBE")
        coEvery { localYouTubeProvider.search("arcangel") } returns
            Result.success(listOf(song("track10", "10.arcangel ft. kastro - el leon")))

        val result = gateway.search("arcangel")

        assertThat(result.getOrNull()?.map { it.id }).doesNotContain("track10")
    }

    @Test
    fun `C-C2 descarta titulo con numero de pista 15 de YouTube general`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns listOf("LOCAL_YOUTUBE")
        coEvery { localYouTubeProvider.search("arcangel") } returns
            Result.success(listOf(song("track15", "15. Arcangel Ft. Kastro - El León")))

        val result = gateway.search("arcangel")

        assertThat(result.getOrNull()?.map { it.id }).doesNotContain("track15")
    }

    @Test
    fun `C-C2 conserva titulo sin numero de pista`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns listOf("LOCAL_YOUTUBE")
        coEvery { localYouTubeProvider.search("arcangel") } returns
            Result.success(listOf(song("plain", "Arcángel - Sigues Con Él")))

        val result = gateway.search("arcangel")

        assertThat(result.getOrNull()?.map { it.id }).contains("plain")
    }

    @Test
    fun `C-C2 conserva titulo con decimal 3 punto 5`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns listOf("LOCAL_YOUTUBE")
        coEvery { localYouTubeProvider.search("millones") } returns
            Result.success(listOf(song("decimal", "3.5 Millones")))

        val result = gateway.search("millones")

        assertThat(result.getOrNull()?.map { it.id }).contains("decimal")
    }

    @Test
    fun `C-C2 no filtra YouTube Music por numero de pista`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns listOf("YOUTUBE_MUSIC")
        coEvery { youTubeMusicProvider.search("arcangel") } returns
            Result.success(listOf(song("ytm-track", "10. Arcangel Feat. Kastro")))

        val result = gateway.search("arcangel")

        assertThat(result.getOrNull()?.map { it.id }).contains("ytm-track")
    }

    @Test
    fun `C-B el registro de origen se limita a 500 entradas`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns listOf("PIPED")
        coEvery { pipedProvider.search("x") } returns
            Result.success((0..500).map { song("id-$it", "Cancion $it") })

        gateway.search("x")

        assertThat(gateway.originOf("id-0")).isNull()
        assertThat(gateway.originOf("id-500")).isEqualTo("PIPED")
    }

    @Test
    fun `C-D semilla de YouTube Music no rellena con YouTube general`() = runTest {
        every { configManager.getFallbackOrder(OperationType.SEARCH) } returns listOf("YOUTUBE_MUSIC")
        coEvery { youTubeMusicProvider.search("q") } returns Result.success(listOf(song("seed")))
        gateway.search("q")

        every { configManager.getFallbackOrder(OperationType.GET_RELATED) } returns
            listOf("YOUTUBE_MUSIC", "LOCAL_YOUTUBE")
        coEvery { youTubeMusicProvider.getRelated("seed") } returns Result.success(emptyList())
        coEvery { localYouTubeProvider.getRelated("seed") } returns
            Result.success(listOf(song("general")))

        val result = gateway.getRelated("seed")

        assertThat(result.getOrNull()).isEmpty()
    }

    @Test
    fun `C-D sin origen la radio sigue usando YouTube general`() = runTest {
        every { configManager.getFallbackOrder(OperationType.GET_RELATED) } returns
            listOf("YOUTUBE_MUSIC", "LOCAL_YOUTUBE")
        coEvery { youTubeMusicProvider.getRelated("sin-origen") } returns Result.success(emptyList())
        coEvery { localYouTubeProvider.getRelated("sin-origen") } returns
            Result.success(listOf(song("general")))

        val result = gateway.getRelated("sin-origen")

        assertThat(result.getOrNull()?.map { it.id }).containsExactly("general")
    }

    private fun song(id: String, title: String = "Song $id", artist: String = "Artist", duration: Long = 180L) = Song(
        id = id,
        title = title,
        artist = artist,
        thumbnailUrl = "",
        durationSeconds = duration
    )
}
