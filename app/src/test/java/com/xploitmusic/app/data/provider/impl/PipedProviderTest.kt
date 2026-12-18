package com.xploitmusic.app.data.provider.impl

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.data.dto.PipedSearchResponse
import com.xploitmusic.app.data.dto.PipedSearchResultItem
import com.xploitmusic.app.data.remote.PipedApi
import com.xploitmusic.app.domain.provider.ProviderError
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test

class PipedProviderTest {

    private val api = mockk<PipedApi>()
    private val provider = PipedProvider(api)

    private fun item(id: String, title: String, artist: String) = PipedSearchResultItem(
        url = "/watch?v=$id",
        type = "stream",
        title = title,
        thumbnail = "",
        uploaderName = artist,
        duration = 180
    )

    private fun response(vararg items: PipedSearchResultItem) =
        PipedSearchResponse(items.toList(), null)

    @Test
    fun `falls back to videos when music songs is empty`() = runTest {
        coEvery { api.search("arcangel", "music_songs") } returns response()
        coEvery { api.search("arcangel", "videos") } returns
            response(item("m", "Arcangel - La Maravilla", "Arcangel"))

        val result = provider.search("arcangel")

        assertThat(result.getOrNull()?.map { it.id }).containsExactly("m")
        coVerify(exactly = 1) { api.search("arcangel", "videos") }
    }

    @Test
    fun `falls back to videos when music songs do not match the query`() = runTest {
        coEvery { api.search("arcangel", "music_songs") } returns
            response(item("angel", "Angel", "Romeo Santos"))
        coEvery { api.search("arcangel", "videos") } returns
            response(item("m", "Arcangel - La Maravilla", "Arcangel"))

        val result = provider.search("arcangel")

        assertThat(result.getOrNull()?.map { it.id }).containsExactly("m")
    }

    @Test
    fun `keeps music songs when they match and does not query videos`() = runTest {
        coEvery { api.search("la maravilla", "music_songs") } returns
            response(item("music", "La Maravilla", "Arcangel"))

        val result = provider.search("la maravilla")

        assertThat(result.getOrNull()?.map { it.id }).containsExactly("music")
        coVerify(exactly = 0) { api.search(any(), "videos") }
    }

    @Test
    fun `fails when both filters return nothing`() = runTest {
        coEvery { api.search("nada", "music_songs") } returns response()
        coEvery { api.search("nada", "videos") } returns response()

        val result = provider.search("nada")

        assertThat(result.exceptionOrNull()).isInstanceOf(ProviderError.NotFound::class.java)
    }

    private fun typedItem(
        id: String,
        title: String,
        artist: String,
        duration: Long = 180L,
        type: String = "stream"
    ) = PipedSearchResultItem(
        url = "/watch?v=$id",
        type = type,
        title = title,
        thumbnail = "",
        uploaderName = artist,
        duration = duration
    )

    @Test
    fun `C-A descarta playlists mixes y canales`() = runTest {
        coEvery { api.search("normal", "music_songs") } returns
            response(
                typedItem("pl", "Mix de YouTube", "Artist", type = "playlist"),
                typedItem("ch", "Canal", "Artist", type = "channel"),
                typedItem("ok", "Normal song", "Artist")
            )

        val result = provider.search("normal")

        assertThat(result.getOrNull()?.map { it.id }).containsExactly("ok")
    }
}
