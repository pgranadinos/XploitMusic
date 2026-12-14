package com.xploitmusic.app.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TasteSignalMigrationTest {

    private companion object {
        const val TEST_DB = "taste-signal-migration-test"
    }

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        XploitDatabase::class.java.canonicalName,
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun migration_12_to_13_preserves_songs_and_creates_taste_signals() {
        val db12 = helper.createDatabase(TEST_DB, 12)
        db12.execSQL(
            "INSERT INTO songs (id, title, artist, thumbnailUrl, durationSeconds, streamUrl, genre, " +
                "isFavorite, likedAt, lastPlayedAt, playCount, favoritePosition) " +
                "VALUES ('song_1', 'Title', 'Artist', 'url', 100, NULL, NULL, 1, NULL, NULL, 3, 0)"
        )
        db12.close()

        val db13 = helper.runMigrationsAndValidate(
            TEST_DB,
            13,
            true,
            XploitDatabase.MIGRATION_12_13
        )

        val songCursor = db13.query("SELECT title, playCount FROM songs WHERE id = 'song_1'")
        assertTrue(songCursor.moveToFirst())
        assertEquals("Title", songCursor.getString(0))
        assertEquals(3, songCursor.getInt(1))
        songCursor.close()

        val tableCursor = db13.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'taste_signals'"
        )
        assertTrue(tableCursor.moveToFirst())
        tableCursor.close()

        val indexCursor = db13.query(
            "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'taste_signals'"
        )
        val indices = mutableSetOf<String>()
        while (indexCursor.moveToNext()) {
            indices.add(indexCursor.getString(0))
        }
        indexCursor.close()
        assertTrue(indices.contains("index_taste_signals_songId"))
        assertTrue(indices.contains("index_taste_signals_occurredAt"))

        db13.close()
    }
}
