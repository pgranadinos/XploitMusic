package com.xploitmusic.app.domain.repository

import com.xploitmusic.app.core.util.Resource
import com.xploitmusic.app.domain.model.SearchResults
import com.xploitmusic.app.domain.model.Song
import com.xploitmusic.app.domain.model.LatamCharts
import com.xploitmusic.app.data.remote.XploitHomeFeedResponse

interface StreamRepository {
    suspend fun searchSongs(query: String): Resource<List<Song>>
    suspend fun searchMixed(query: String): Resource<SearchResults>
    suspend fun getStreamInfo(songId: String): Resource<String> // Returns audio URL
    /** Origen de [songId] según el último resultado de búsqueda/radio; null = desconocido. */
    fun songOrigin(songId: String): String?
    /** Búsqueda acotada a YouTube Music (para resolver el artista real). */
    suspend fun searchYouTubeMusic(query: String): Resource<List<Song>>

    /**
     * URL de una subida alternativa del mismo tema, para cuando la pista
     * original está restringida por edad. `null` si no hay alternativa.
     */
    suspend fun getAlternativeStream(song: Song): String?

    suspend fun getRelatedSongs(songId: String): Resource<List<Song>>
    
    // Nueva función consolidada para el Home
    suspend fun getHomeFeed(): Resource<XploitHomeFeedResponse>
    
    suspend fun getTrending(region: String? = null): Resource<List<Song>>
    suspend fun getLatamCharts(forceRefresh: Boolean = false): Resource<LatamCharts>
    suspend fun getDiscovery(): Resource<List<Song>>
    suspend fun getGenreSongs(genre: String): Resource<List<Song>>
    fun invalidateStream(songId: String)
}
