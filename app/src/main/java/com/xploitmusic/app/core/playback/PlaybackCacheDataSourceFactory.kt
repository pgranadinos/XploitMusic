package com.xploitmusic.app.core.playback

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Sends remote media through the playback cache, synthetic cache-only URIs to
 * the cache with no upstream fallback, and local files straight to disk.
 *
 * Without the remote/local split, [androidx.media3.datasource.cache.CacheDataSource]
 * would also copy downloaded/local songs into the cache, duplicating every
 * offline file and evicting the preloaded tracks. Without the cache-only
 * route, a synthetic URI whose span was evicted would fall back to upstream
 * and try to resolve a host that does not exist.
 */
internal class PlaybackCacheDataSourceFactory(
    private val remoteFactory: DataSource.Factory,
    private val localFactory: DataSource.Factory,
    private val cacheOnlyFactory: DataSource.Factory
) : DataSource.Factory {

    override fun createDataSource(): DataSource =
        RoutingDataSource(remoteFactory, localFactory, cacheOnlyFactory)

    private class RoutingDataSource(
        private val remoteFactory: DataSource.Factory,
        private val localFactory: DataSource.Factory,
        private val cacheOnlyFactory: DataSource.Factory
    ) : DataSource {

        private val transferListeners = mutableListOf<TransferListener>()
        private var delegate: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            transferListeners += transferListener
        }

        override fun open(dataSpec: DataSpec): Long {
            val factory = factoryFor(dataSpec.uri)
            val source = factory.createDataSource()
            transferListeners.forEach(source::addTransferListener)
            delegate = source
            return source.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            checkNotNull(delegate) { "read() called before open()" }
                .read(buffer, offset, length)

        override fun getUri(): Uri? = delegate?.uri

        override fun close() {
            delegate?.close()
            delegate = null
        }

        private fun factoryFor(uri: Uri): DataSource.Factory = when {
            uri.scheme.equals("http", ignoreCase = true) ||
                uri.scheme.equals("https", ignoreCase = true) -> remoteFactory
            uri.scheme.equals(PLAYBACK_CACHE_URI_SCHEME, ignoreCase = true) -> cacheOnlyFactory
            else -> localFactory
        }
    }
}
