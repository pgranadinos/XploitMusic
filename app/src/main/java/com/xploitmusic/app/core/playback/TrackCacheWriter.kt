package com.xploitmusic.app.core.playback

import android.content.Context
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Downloads a whole track into the playback cache. */
interface TrackCacheWriter {
    suspend fun cache(songId: String, url: String): Boolean

    /** True when the whole track is already cached and needs no network. */
    fun isFullyCached(songId: String): Boolean
}

/**
 * Default for callers that do not use the cache (older tests constructing the
 * ViewModel). Production always injects the real writer.
 */
internal object NoOpTrackCacheWriter : TrackCacheWriter {
    override suspend fun cache(songId: String, url: String): Boolean = false

    override fun isFullyCached(songId: String): Boolean = false
}

/**
 * Writes full tracks to the same [Cache] used for playback, under the stable
 * per-song key. Playback can then start with no network at all.
 */
@Singleton
class MediaTrackCacheWriter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cache: Cache,
    private val cacheIndex: PlaybackCacheIndex
) : TrackCacheWriter {

    override suspend fun cache(songId: String, url: String): Boolean = withContext(Dispatchers.IO) {
        val key = playbackCacheKeyFor(songId, url.substringBefore(':')) ?: return@withContext false
        val dataSource = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(context))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
        try {
            val dataSpec = DataSpec.Builder().setUri(url).setKey(key).build()
            CacheWriter(
                dataSource,
                dataSpec,
                /* temporaryBuffer= */ null,
                /* progressListener= */ null
            ).cache()
            // Keep the URL so a fully cached track can be re-prepared offline.
            cacheIndex.record(songId, url)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            dataSource.close()
        }
    }

    override fun isFullyCached(songId: String): Boolean {
        val key = PLAYBACK_CACHE_KEY_PREFIX + songId
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return length != C.LENGTH_UNSET.toLong() && cache.isCached(key, 0, length)
    }
}
