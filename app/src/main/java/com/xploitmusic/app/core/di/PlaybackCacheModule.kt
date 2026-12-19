package com.xploitmusic.app.core.di

import android.content.Context
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import com.xploitmusic.app.core.playback.MediaTrackCacheWriter
import com.xploitmusic.app.core.playback.PlaybackCacheDataSourceFactory
import com.xploitmusic.app.core.playback.TrackCacheWriter
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

/**
 * Disk cache shared by playback and the upcoming-track preloader.
 *
 * Keyed by song id (see `playbackCacheKeyFor`), so a refreshed stream URL keeps
 * using the bytes already cached for that song.
 */
@Module
@InstallIn(SingletonComponent::class)
object PlaybackCacheModule {

    internal const val CACHE_DIR_NAME = "playback_cache"

    /** Full tracks for roughly 100 songs; LRU eviction keeps it bounded. */
    internal const val MAX_CACHE_BYTES = 512L * 1024L * 1024L

    @Provides
    @Singleton
    fun providePlaybackCache(@ApplicationContext context: Context): Cache =
        SimpleCache(
            File(context.cacheDir, CACHE_DIR_NAME),
            LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
            StandaloneDatabaseProvider(context)
        )

    @Provides
    @Singleton
    fun provideTrackCacheWriter(writer: MediaTrackCacheWriter): TrackCacheWriter = writer

    @Provides
    @Singleton
    fun provideMediaSourceFactory(
        @ApplicationContext context: Context,
        cache: Cache
    ): MediaSource.Factory {
        val upstream = DefaultDataSource.Factory(context)
        val cacheDataSource = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            // A corrupt or locked cache must never break normal playback.
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return DefaultMediaSourceFactory(context)
            .setDataSourceFactory(PlaybackCacheDataSourceFactory(cacheDataSource, upstream))
    }
}
