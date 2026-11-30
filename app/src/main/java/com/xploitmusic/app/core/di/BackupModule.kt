package com.xploitmusic.app.core.di

import com.xploitmusic.app.data.local.backup.AndroidSpotifySessionCleaner
import com.xploitmusic.app.data.local.backup.BackupFileAccess
import com.xploitmusic.app.data.local.backup.ContentResolverBackupFileAccess
import com.xploitmusic.app.data.local.backup.SpotifySessionCleaner
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class BackupModule {

    @Binds
    @Singleton
    abstract fun bindSpotifySessionCleaner(
        impl: AndroidSpotifySessionCleaner
    ): SpotifySessionCleaner

    @Binds
    @Singleton
    abstract fun bindBackupFileAccess(
        impl: ContentResolverBackupFileAccess
    ): BackupFileAccess
}
