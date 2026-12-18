package com.xploitmusic.app.core.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.xploitmusic.app.data.repository.FavoritesRepositoryImpl
import com.xploitmusic.app.data.repository.LocalAudioRepositoryImpl
import com.xploitmusic.app.data.repository.PlayHistoryRepositoryImpl
import com.xploitmusic.app.data.repository.PlayerRepositoryImpl
import com.xploitmusic.app.data.repository.PlaylistRepositoryImpl
import com.xploitmusic.app.data.repository.QueueManagerImpl
import com.xploitmusic.app.data.repository.SearchHistoryRepositoryImpl
import com.xploitmusic.app.data.repository.StreamRepositoryImpl
import com.xploitmusic.app.domain.repository.FavoritesRepository
import com.xploitmusic.app.domain.repository.LocalAudioRepository
import com.xploitmusic.app.domain.repository.PlayHistoryRepository
import com.xploitmusic.app.domain.repository.PlayerRepository
import com.xploitmusic.app.domain.repository.PlaylistRepository
import com.xploitmusic.app.domain.repository.QueueManager
import com.xploitmusic.app.domain.repository.SearchHistoryRepository
import com.xploitmusic.app.domain.repository.StreamRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {
    @Binds
    @Singleton
    abstract fun bindPlayerRepository(impl: PlayerRepositoryImpl): PlayerRepository

    @Binds
    @Singleton
    abstract fun bindStreamRepository(impl: StreamRepositoryImpl): StreamRepository

    @Binds
    @Singleton
    abstract fun bindFavoritesRepository(impl: FavoritesRepositoryImpl): FavoritesRepository

    @Binds
    @Singleton
    abstract fun bindLocalAudioRepository(impl: LocalAudioRepositoryImpl): LocalAudioRepository

    @Binds
    @Singleton
    abstract fun bindQueueManager(impl: QueueManagerImpl): QueueManager

    @Binds
    @Singleton
    abstract fun bindPlaylistRepository(impl: PlaylistRepositoryImpl): PlaylistRepository

    @Binds
    @Singleton
    abstract fun bindSearchHistoryRepository(impl: SearchHistoryRepositoryImpl): SearchHistoryRepository

    @Binds
    @Singleton
    abstract fun bindPlayHistoryRepository(impl: PlayHistoryRepositoryImpl): PlayHistoryRepository

    @Binds
    @Singleton
    abstract fun bindAutoplaySettings(impl: com.xploitmusic.app.data.local.DataStoreAutoplaySettings): com.xploitmusic.app.domain.repository.AutoplaySettings

    @Binds
    @Singleton
    abstract fun bindThemeSettings(impl: com.xploitmusic.app.data.local.DataStoreThemeSettings): com.xploitmusic.app.domain.repository.ThemeSettings

    @Binds
    @Singleton
    abstract fun bindDownloadNetworkSettings(impl: com.xploitmusic.app.data.local.DataStoreDownloadNetworkSettings): com.xploitmusic.app.domain.repository.DownloadNetworkSettings

    @Binds
    @Singleton
    abstract fun bindDownloadStorageSettings(impl: com.xploitmusic.app.data.local.DataStoreDownloadStorageSettings): com.xploitmusic.app.domain.repository.DownloadStorageSettings

    @Binds
    @Singleton
    abstract fun bindBackupSettings(impl: com.xploitmusic.app.data.local.DataStoreBackupSettings): com.xploitmusic.app.domain.repository.BackupSettings

    @Binds
    @Singleton
    abstract fun bindShareSettings(impl: com.xploitmusic.app.data.local.DataStoreShareSettings): com.xploitmusic.app.domain.repository.ShareSettings

    companion object {
        @Provides
        @Singleton
        fun provideAutoplayDataStore(
            @ApplicationContext context: Context
        ): DataStore<Preferences> {
            return PreferenceDataStoreFactory.create(
                produceFile = { context.preferencesDataStoreFile("xploit_settings") }
            )
        }
    }
}
