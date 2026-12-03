package com.xploitmusic.app.data.provider

import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.provider.ProviderError
import com.xploitmusic.app.domain.repository.StreamRepository
import kotlinx.coroutines.CancellationException

/**
 * URL de audio reproducible para [result].
 *
 * Si la resolución falló por restricción de edad, busca una subida alternativa
 * del mismo tema; el resto de errores se devuelven como `null` sin coste extra.
 * Centraliza la regla para que reproducción, segundo plano, descargas y
 * compartir se comporten igual.
 */
suspend fun StreamRepository.resolvePlayableStreamUrl(
    song: Song,
    result: Resource<String>
): String? = when (result) {
    is Resource.Success -> result.data?.takeIf { it.isNotBlank() }
    is Resource.Error -> if (ProviderError.isAgeRestricted(result.message)) {
        getAlternativeStreamSafely(song)
    } else {
        null
    }
    is Resource.Loading -> null
}

/** La búsqueda de alternativa nunca debe tumbar al llamador (salvo cancelación). */
private suspend fun StreamRepository.getAlternativeStreamSafely(song: Song): String? {
    return try {
        getAlternativeStream(song)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
