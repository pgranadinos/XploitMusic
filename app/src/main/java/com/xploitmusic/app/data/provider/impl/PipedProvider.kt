package com.xploitmusic.app.data.provider.impl

import com.xploitmusic.app.data.provider.SearchRelevance
import com.xploitmusic.app.data.provider.util.executeWithRetry
import com.xploitmusic.app.data.dto.PipedSearchResponse
import com.xploitmusic.app.data.dto.PipedStreamResponse
import com.xploitmusic.app.data.remote.PipedApi
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.provider.MultimediaProvider
import com.xploitmusic.app.domain.provider.ProviderError
import retrofit2.HttpException
import javax.inject.Inject

class PipedProvider @Inject constructor(
    private val api: PipedApi
) : MultimediaProvider {

    override val providerId: String = "PIPED"

    override suspend fun search(query: String): Result<List<Song>> {
        // Dos pasos dentro del mismo proveedor: el catálogo musical de Piped
        // suele venir vacío para artistas sin ficha ("Arcangel"), así que se
        // repite como vídeos. El gateway descarta el resultado si no responde
        // a la consulta, por eso aquí solo se exige que no esté vacío.
        return executeWithRetry(providerId, timeoutMs = 12_000L, maxRetries = 0) {
            val musicResults = api.search(query).toSongs()
            if (musicResults.isNotEmpty() && SearchRelevance.matches(query, musicResults)) {
                musicResults
            } else {
                val videoResults = api.search(query, filter = "videos").toSongs()
                if (videoResults.isEmpty()) throw ProviderError.NotFound(providerId)
                videoResults
            }
        }
    }

    private fun PipedSearchResponse.toSongs(): List<Song> =
        items.filter { it.type == "stream" }.map {
            Song(
                id = it.url.removePrefix("/watch?v="),
                title = it.title,
                artist = it.uploaderName,
                thumbnailUrl = it.thumbnail,
                durationSeconds = it.duration
            )
        }

    override suspend fun getTrack(videoId: String): Result<Song> {
        return executeWithRetry(providerId) {
            val response = fetchStream(videoId)
            Song(
                id = videoId,
                title = response.title ?: "Unknown",
                artist = response.uploader ?: "Unknown",
                thumbnailUrl = response.thumbnailUrl ?: "",
                durationSeconds = response.duration ?: 0L
            )
        }
    }

    override suspend fun getStream(videoId: String): Result<String> {
        // Gateway already tries other providers; avoid spending up to 27 s
        // retrying one source during an automatic track transition.
        return executeWithRetry(providerId, timeoutMs = 6_000L, maxRetries = 0) {
            val response = fetchStream(videoId)
            val stream = response.audioStreams.maxByOrNull { it.bitrate }
            stream?.url ?: throw ProviderError.NotFound(providerId)
        }
    }

    override suspend fun getRelated(videoId: String): Result<List<Song>> {
        return executeWithRetry(providerId) {
            val response = fetchStream(videoId)
            val songs = response.relatedStreams?.map {
                Song(
                    id = it.url.removePrefix("/watch?v="),
                    title = it.title,
                    artist = it.uploaderName ?: "Unknown",
                    thumbnailUrl = it.thumbnail ?: "",
                    durationSeconds = it.duration
                )
            }.orEmpty()
            if (songs.isEmpty()) throw ProviderError.NotFound(providerId)
            songs
        }
    }

    override suspend fun getTrending(region: String): Result<List<Song>> {
        return executeWithRetry(providerId) {
            val response = api.getTrending(region)
            val songs = response.map {
                Song(
                    id = it.url.removePrefix("/watch?v="),
                    title = it.title,
                    artist = it.uploaderName ?: "Unknown",
                    thumbnailUrl = it.thumbnail ?: "",
                    durationSeconds = it.duration
                )
            }
            if (songs.isEmpty()) throw ProviderError.NotFound(providerId)
            songs
        }
    }

    /**
     * Piped responde HTTP 500 con `{"error": ...}` para contenido restringido.
     * Se inspecciona el cuerpo para no perder la causa real detrás de un
     * genérico "HTTP 500".
     */
    private suspend fun fetchStream(videoId: String): PipedStreamResponse {
        return try {
            api.getStream(videoId)
        } catch (e: HttpException) {
            throw e.asProviderError()
        }
    }

    private fun HttpException.asProviderError(): Throwable {
        val body = runCatching { response()?.errorBody()?.string() }.getOrNull().orEmpty()
        return when {
            body.contains("AgeRestrictedContentException", ignoreCase = true) ->
                ProviderError.AgeRestricted(providerId)
            body.contains("SignInConfirmNotBotException", ignoreCase = true) ->
                ProviderError.FatalError(
                    providerId,
                    "YouTube pidió verificación anti-bot en $providerId"
                )
            else -> this
        }
    }
}
