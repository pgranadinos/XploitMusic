package com.xploitmusic.app.data.provider.impl

import com.xploitmusic.app.data.provider.SearchRelevance
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.provider.MultimediaProvider
import com.xploitmusic.app.domain.provider.OperationType
import com.xploitmusic.app.domain.provider.ProviderError
import com.xploitmusic.app.domain.provider.ProviderGateway
import com.xploitmusic.app.domain.provider.config.ProviderConfigManager
import com.xploitmusic.app.domain.provider.config.ProviderMetricsLogger
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

class ProviderGatewayImpl @Inject constructor(
    youTubeMusicProvider: YouTubeMusicProvider,
    private val localYouTubeProvider: LocalYouTubeExtractorProvider,
    bffProvider: BffProvider,
    pipedProvider: PipedProvider,
    invidiousProvider: InvidiousProvider,
    private val configManager: ProviderConfigManager,
    private val metricsLogger: ProviderMetricsLogger
) : ProviderGateway {

    private val providers: Map<String, MultimediaProvider> = mapOf(
        youTubeMusicProvider.providerId to youTubeMusicProvider,
        localYouTubeProvider.providerId to localYouTubeProvider,
        bffProvider.providerId to bffProvider,
        pipedProvider.providerId to pipedProvider,
        invidiousProvider.providerId to invidiousProvider
    )

    private suspend fun <T> executeWithFallback(
        operation: OperationType,
        isUsable: (T) -> Boolean = { true },
        keepBestEffort: Boolean = false,
        sanitize: (String, T) -> T = { _, value -> value },
        providerAllowlist: Set<String>? = null,
        action: suspend (MultimediaProvider) -> Result<T>
    ): Result<T> {
        val fallbackOrder = configManager.getFallbackOrder(operation)
        var lastError: ProviderError? = null
        var bestEffort: T? = null

        for (providerId in fallbackOrder.distinct()) {
            if (providerAllowlist != null && providerId !in providerAllowlist) continue
            val provider = providers[providerId] ?: continue
            val startTime = System.currentTimeMillis()
            
            val result = try {
                action(provider)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            val latency = System.currentTimeMillis() - startTime
            
            result.fold(
                onSuccess = {
                    val sanitized = sanitize(providerId, it)
                    if (isUsable(sanitized)) {
                        metricsLogger.logSuccess(providerId, operation.name, latency)
                        return Result.success(sanitized)
                    }

                    if (bestEffort == null) bestEffort = sanitized
                    val emptyResultError = ProviderError.NotFound(providerId)
                    metricsLogger.logError(providerId, operation.name, emptyResultError)
                    lastError = emptyResultError
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    val providerError = error as? ProviderError
                        ?: ProviderError.NetworkIssue(providerId, error)
                    metricsLogger.logError(providerId, operation.name, providerError)
                    lastError = providerError
                    // La restricción de edad es del contenido, no del proveedor:
                    // ningún otro proveedor podrá extraerlo. Se corta la cadena
                    // para no gastar 6 s por fuente antes de intentar la versión
                    // alternativa.
                    if (providerError is ProviderError.AgeRestricted) {
                        return Result.failure(providerError)
                    }
                    // Siempre continuamos al siguiente provider en la cadena de fallback.
                    // No interrumpimos en FatalError para garantizar máxima disponibilidad.
                }
            )
        }

        // Búsqueda: si ningún proveedor coincide, devolver el mejor intento antes
        // que fallar. Una consulta con erratas debe mostrar algo, no "sin respuesta".
        val fallbackResult = bestEffort
        if (keepBestEffort && fallbackResult != null) {
            return Result.success(fallbackResult)
        }

        return Result.failure(lastError ?: ProviderError.FatalError("GATEWAY", "No suitable providers available for $operation"))
    }

    override suspend fun search(query: String): Result<List<Song>> {
        // Un proveedor puede devolver resultados que no responden a la consulta
        // (YouTube Music con "Arcangel" → canciones "Angel"). Eso se trata como
        // "no usable" y se pasa al siguiente proveedor.
        return executeWithFallback(
            OperationType.SEARCH,
            isUsable = { songs -> songs.isNotEmpty() && SearchRelevance.matches(query, songs) },
            sanitize = { providerId, songs -> recordOrigin(providerId, songs) },
            keepBestEffort = true
        ) { it.search(query) }
    }

    override suspend fun getTrack(videoId: String): Result<Song> {
        return executeWithFallback(OperationType.GET_TRACK) { it.getTrack(videoId) }
    }

    override suspend fun getStream(videoId: String): Result<String> {
        return executeWithFallback(OperationType.GET_STREAM, { it.isNotBlank() }) { it.getStream(videoId) }
    }

    override suspend fun getRelated(videoId: String): Result<List<Song>> {
        // C-D: si la semilla es de YouTube Music, no rellenar con YouTube general.
        val allowlist = if (originOf(videoId) == "YOUTUBE_MUSIC") setOf("YOUTUBE_MUSIC") else null
        val result = executeWithFallback(
            OperationType.GET_RELATED,
            isUsable = { it.isNotEmpty() },
            sanitize = { providerId, songs -> recordOrigin(providerId, songs) },
            providerAllowlist = allowlist
        ) { it.getRelated(videoId) }
        // Restringido a YouTube Music: si falla o viene vacío, la radio devuelve vacío.
        return if (allowlist != null) Result.success(result.getOrElse { emptyList() }) else result
    }

    override suspend fun getTrending(region: String): Result<List<Song>> {
        return executeWithFallback(OperationType.GET_TRENDING, { it.isNotEmpty() }) { it.getTrending(region) }
    }

    override fun invalidateStream(videoId: String) {
        localYouTubeProvider.invalidateStream(videoId)
    }

    /** C-A: de YouTube general solo entran canciones de 1 s a 10 min. */
    private fun filterGeneralYouTube(providerId: String, songs: List<Song>): List<Song> =
        if (providerId in GENERAL_YOUTUBE_PROVIDERS) {
            songs.filter {
                it.durationSeconds in MIN_GENERAL_SONG_DURATION_SECONDS..MAX_SONG_DURATION_SECONDS &&
                    !TRACK_NUMBER_PREFIX.containsMatchIn(it.title.trim())
            }
        } else {
            songs
        }

    // C-B: origen por id, acotado (LRU, 500 entradas).
    private val originBySongId = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
            size > MAX_ORIGIN_ENTRIES
    }
    private val originLock = Any()

    private fun recordOrigin(providerId: String, songs: List<Song>): List<Song> {
        noteOrigin(songs.map { it.id }, providerId)
        return filterGeneralYouTube(providerId, songs)
    }

    override fun noteOrigin(songIds: List<String>, providerId: String) {
        synchronized(originLock) { songIds.forEach { originBySongId[it] = providerId } }
    }

    override fun originOf(songId: String): String? =
        synchronized(originLock) { originBySongId[songId] }

    private companion object {
        private val GENERAL_YOUTUBE_PROVIDERS = setOf("LOCAL_YOUTUBE", "PIPED", "INVIDIOUS")
        private val TRACK_NUMBER_PREFIX = Regex("^\\d{1,3}\\.(?!\\d)")
        private const val MIN_GENERAL_SONG_DURATION_SECONDS = 60L
        private const val MAX_SONG_DURATION_SECONDS = 600L
        private const val MAX_ORIGIN_ENTRIES = 500
    }
}
