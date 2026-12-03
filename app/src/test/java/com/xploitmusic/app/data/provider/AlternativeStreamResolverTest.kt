package com.xploitmusic.app.data.provider

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.provider.local.NewPipeExtractorClient
import com.xploitmusic.app.domain.model.Song
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AlternativeStreamResolverTest {

    private val extractor = mockk<NewPipeExtractorClient>()
    private val resolver = AlternativeStreamResolver(extractor)

    private fun song(
        id: String,
        title: String,
        artist: String = "Placebo",
        duration: Long = 191L
    ) = Song(id = id, title = title, artist = artist, thumbnailUrl = "", durationSeconds = duration)

    @Test
    fun `returns audio url from a matching alternative upload`() = runTest {
        val original = song("atv-id", "The Bitter End")
        coEvery { extractor.search(any()) } returns listOf(
            song("atv-id", "The Bitter End"),
            song("omv-id", "Placebo - The Bitter End (Official Music Video)")
        )
        coEvery { extractor.getStream("omv-id") } returns "https://audio.example/bitter"

        val url = resolver.resolve(original)

        assertThat(url).isEqualTo("https://audio.example/bitter")
        coVerify(exactly = 0) { extractor.getStream("atv-id") }
    }

    @Test
    fun `ignores candidates whose duration is far from the original`() = runTest {
        val original = song("atv-id", "The Bitter End", duration = 191L)
        coEvery { extractor.search(any()) } returns listOf(
            song("live-id", "Placebo - The Bitter End (Live)", duration = 226L),
            song("omv-id", "Placebo - The Bitter End (Official Audio)", duration = 191L)
        )
        coEvery { extractor.getStream("omv-id") } returns "https://audio.example/bitter"

        val url = resolver.resolve(original)

        assertThat(url).isEqualTo("https://audio.example/bitter")
        coVerify(exactly = 0) { extractor.getStream("live-id") }
    }

    @Test
    fun `matches titles with accents and punctuation`() = runTest {
        val original = song("atv-id", "El León", artist = "Arcangel", duration = 219L)
        coEvery { extractor.search(any()) } returns listOf(
            song("ugc-id", "10.Arcangel Ft Kastro - El Leon", artist = "Musica de Álbum", duration = 219L)
        )
        coEvery { extractor.getStream("ugc-id") } returns "https://audio.example/leon"

        val url = resolver.resolve(original)

        assertThat(url).isEqualTo("https://audio.example/leon")
    }

    @Test
    fun `returns null when the search finds nothing`() = runTest {
        coEvery { extractor.search(any()) } returns emptyList()

        assertThat(resolver.resolve(song("atv-id", "The Bitter End"))).isNull()
    }

    @Test
    fun `returns null when the search throws`() = runTest {
        coEvery { extractor.search(any()) } throws RuntimeException("boom")

        assertThat(resolver.resolve(song("atv-id", "The Bitter End"))).isNull()
    }

    @Test
    fun `returns null when every candidate fails to extract`() = runTest {
        coEvery { extractor.search(any()) } returns listOf(
            song("omv-id", "Placebo - The Bitter End (Official Music Video)")
        )
        coEvery { extractor.getStream("omv-id") } throws RuntimeException("AgeRestricted")

        assertThat(resolver.resolve(song("atv-id", "The Bitter End"))).isNull()
    }

    @Test
    fun `tries at most three candidates`() = runTest {
        val candidates = (1..5).map {
            song("alt-$it", "Placebo - The Bitter End (version $it)")
        }
        coEvery { extractor.search(any()) } returns candidates
        coEvery { extractor.getStream(any()) } throws RuntimeException("nope")

        resolver.resolve(song("atv-id", "The Bitter End"))

        coVerify(exactly = 3) { extractor.getStream(any()) }
    }
}
