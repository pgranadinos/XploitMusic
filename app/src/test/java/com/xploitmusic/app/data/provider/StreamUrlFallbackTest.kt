package com.xploitmusic.app.data.provider

import com.google.common.truth.Truth.assertThat
import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.provider.ProviderError
import com.xploitmusic.app.domain.repository.StreamRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Test

class StreamUrlFallbackTest {

    private val repository = mockk<StreamRepository>(relaxed = true)
    private val song = Song("atv-id", "The Bitter End", "Placebo", "", 191L)
    private val ageRestricted = ProviderError.AgeRestricted("LOCAL_YOUTUBE").message.orEmpty()

    @Test
    fun `success devuelve la url sin buscar alternativa`() = runTest {
        val url = repository.resolvePlayableStreamUrl(song, Resource.Success("https://audio/1"))

        assertThat(url).isEqualTo("https://audio/1")
        coVerify(exactly = 0) { repository.getAlternativeStream(any()) }
    }

    @Test
    fun `success con url vacia devuelve null`() = runTest {
        val url = repository.resolvePlayableStreamUrl(song, Resource.Success("   "))

        assertThat(url).isNull()
        coVerify(exactly = 0) { repository.getAlternativeStream(any()) }
    }

    @Test
    fun `restriccion de edad devuelve la version alternativa`() = runTest {
        coEvery { repository.getAlternativeStream(song) } returns "https://audio/alt"

        val url = repository.resolvePlayableStreamUrl(song, Resource.Error(ageRestricted))

        assertThat(url).isEqualTo("https://audio/alt")
        coVerify(exactly = 1) { repository.getAlternativeStream(song) }
    }

    @Test
    fun `restriccion de edad sin alternativa devuelve null`() = runTest {
        coEvery { repository.getAlternativeStream(song) } returns null

        val url = repository.resolvePlayableStreamUrl(song, Resource.Error(ageRestricted))

        assertThat(url).isNull()
        coVerify(exactly = 1) { repository.getAlternativeStream(song) }
    }

    @Test
    fun `error que no es de edad no busca alternativa`() = runTest {
        val url = repository.resolvePlayableStreamUrl(song, Resource.Error("Sin conexión a internet"))

        assertThat(url).isNull()
        coVerify(exactly = 0) { repository.getAlternativeStream(any()) }
    }

    @Test
    fun `si la busqueda falla devuelve null en lugar de romper`() = runTest {
        coEvery { repository.getAlternativeStream(song) } throws RuntimeException("boom")

        val url = repository.resolvePlayableStreamUrl(song, Resource.Error(ageRestricted))

        assertThat(url).isNull()
    }

    @Test
    fun `la cancelacion se propaga`() = runTest {
        coEvery { repository.getAlternativeStream(song) } throws CancellationException("cancelado")

        val error = runCatching {
            repository.resolvePlayableStreamUrl(song, Resource.Error(ageRestricted))
        }.exceptionOrNull()

        assertThat(error).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun `loading no intenta resolver nada`() = runTest {
        val url = repository.resolvePlayableStreamUrl(song, Resource.Loading<String>())

        assertThat(url).isNull()
        coVerify(exactly = 0) { repository.getAlternativeStream(any()) }
    }
}
