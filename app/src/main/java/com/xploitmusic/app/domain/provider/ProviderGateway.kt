package com.xploitmusic.app.domain.provider

import com.xploitmusic.app.domain.model.Song

interface ProviderGateway {
    suspend fun search(query: String): Result<List<Song>>
    suspend fun getTrack(videoId: String): Result<Song>
    suspend fun getStream(videoId: String): Result<String>
    suspend fun getRelated(videoId: String): Result<List<Song>>
    suspend fun getTrending(region: String): Result<List<Song>>
    fun invalidateStream(videoId: String)
    /** Proveedor que sirvió [songId] en la última búsqueda/radio; null si no hay registro. */
    fun originOf(songId: String): String?
    /** Registra el proveedor que sirvió [songIds] (origen para la semilla de autoplay). */
    fun noteOrigin(songIds: List<String>, providerId: String)
}
