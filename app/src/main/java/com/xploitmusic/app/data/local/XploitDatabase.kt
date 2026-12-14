package com.xploitmusic.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.xploitmusic.app.data.local.dao.DownloadDao
import com.xploitmusic.app.data.local.dao.PlaylistDao
import com.xploitmusic.app.data.local.dao.SearchHistoryDao
import com.xploitmusic.app.data.local.dao.SongDao
import com.xploitmusic.app.data.local.dao.TasteSignalDao
import com.xploitmusic.app.data.local.entity.DownloadedTrackEntity
import com.xploitmusic.app.data.local.entity.PlaylistEntity
import com.xploitmusic.app.data.local.entity.PlaylistSongCrossRef
import com.xploitmusic.app.data.local.entity.SearchHistoryEntity
import com.xploitmusic.app.data.local.entity.SongEntity
import com.xploitmusic.app.data.local.entity.TasteSignalEntity
import com.xploitmusic.app.data.local.entity.PlayHistoryEntity
import com.xploitmusic.app.data.local.dao.PlayHistoryDao

@Database(
    entities = [
        SongEntity::class,
        PlaylistEntity::class,
        PlaylistSongCrossRef::class,
        SearchHistoryEntity::class,
        DownloadedTrackEntity::class,
        PlayHistoryEntity::class,
        TasteSignalEntity::class
    ],
    version = 13,
    exportSchema = true
)
abstract class XploitDatabase : RoomDatabase() {
    abstract fun songDao(): SongDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun downloadDao(): DownloadDao
    abstract fun playHistoryDao(): PlayHistoryDao
    abstract fun tasteSignalDao(): TasteSignalDao

    companion object {
        const val BACKFILL_FAVORITE_POSITION_SQL = """
            UPDATE songs SET favoritePosition = (
                SELECT COUNT(*) FROM songs AS s2
                WHERE s2.isFavorite = 1
                AND (
                    COALESCE(s2.likedAt, 0) > COALESCE(songs.likedAt, 0)
                    OR (COALESCE(s2.likedAt, 0) = COALESCE(songs.likedAt, 0) AND s2.id < songs.id)
                )
            )
            WHERE isFavorite = 1
        """

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE songs ADD COLUMN playCount INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE playlist_song_cross_ref ADD COLUMN position INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `spotify_token` (" +
                            "`id` INTEGER NOT NULL, " +
                            "`access_token` TEXT NOT NULL, " +
                            "`refresh_token` TEXT NOT NULL, " +
                            "`expires_at` INTEGER NOT NULL, " +
                            "`spotify_user_id` TEXT NOT NULL, " +
                            "`display_name` TEXT NOT NULL, " +
                            "`avatar_url` TEXT NOT NULL, " +
                            "PRIMARY KEY(`id`))"
                )
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_songs_isFavorite` ON `songs` (`isFavorite`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_songs_lastPlayedAt` ON `songs` (`lastPlayedAt`)")
                database.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_song_cross_ref_songId` ON `playlist_song_cross_ref` (`songId`)")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE playlists ADD COLUMN source TEXT DEFAULT NULL")
                database.execSQL("ALTER TABLE playlists ADD COLUMN sourceId TEXT DEFAULT NULL")
                database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_playlists_source_sourceId` " +
                        "ON `playlists` (`source`, `sourceId`)"
                )
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE songs ADD COLUMN favoritePosition INTEGER NOT NULL DEFAULT 0")
                database.execSQL(BACKFILL_FAVORITE_POSITION_SQL)
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("DROP TABLE IF EXISTS `spotify_token`")
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `taste_signals` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`songId` TEXT, " +
                        "`type` TEXT NOT NULL, " +
                        "`occurredAt` INTEGER NOT NULL, " +
                        "`genre` TEXT, " +
                        "`originalTag` TEXT)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_taste_signals_songId` " +
                        "ON `taste_signals` (`songId`)"
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_taste_signals_occurredAt` " +
                        "ON `taste_signals` (`occurredAt`)"
                )
            }
        }
    }
}
