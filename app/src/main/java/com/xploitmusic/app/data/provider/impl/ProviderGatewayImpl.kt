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
        action: suspend (MultimediaProvider) -> Result<T>
    ): Result<T> {
        val fallbackOrder = configManager.getFallbackOrder(operation)
        var lastError: ProviderError? = null
        var bestEffort: T? = null

        for (providerId in fallbackOrder.distinct()) {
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
                    if (isUsable(it)) {
                        metricsLogger.logSuccess(providerId, operation.name, latency)
                        return Result.success(it)
                    }

                    if (bestEffort == null) bestEffort = it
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
        return executeWithFallback(OperationType.GET_RELATED, { it.isNotEmpty() }) { it.getRelated(videoId) }
    }

    override suspend fun getTrending(region: String): Result<List<Song>> {
        return executeWithFallback(OperationType.GET_TRENDING, { it.isNotEmpty() }) { it.getTrending(region) }
    }

    override fun invalidateStream(videoId: String) {
        localYouTubeProvider.invalidateStream(videoId)
    }
}
