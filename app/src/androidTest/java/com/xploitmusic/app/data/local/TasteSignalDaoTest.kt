package com.xploitmusic.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xploitmusic.app.data.local.dao.TasteSignalDao
import com.xploitmusic.app.data.local.entity.TasteSignalEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TasteSignalDaoTest {

    private companion object {
        const val DAY_MS = 24L * 60L * 60L * 1000L
    }

    private lateinit var db: XploitDatabase
    private lateinit var dao: TasteSignalDao

    @Before
    fun createDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, XploitDatabase::class.java)
            .build()
        dao = db.tasteSignalDao()
    }

    @After
    fun closeDb() {
        db.close()
    }

    @Test
    fun insert_and_read_fourteen_day_window() = runTest {
        val now = System.currentTimeMillis()

        dao.insert(
            TasteSignalEntity(
                songId = "song_fresh",
                type = "SEARCH_CLICK",
                occurredAt = now - 3 * DAY_MS,
                genre = "Pop",
                originalTag = "pop"
            )
        )
        dao.insert(
            TasteSignalEntity(
                songId = "song_old",
                type = "COMPLETE_PLAY",
                occurredAt = now - 20 * DAY_MS,
                genre = "Rock",
                originalTag = "rock"
            )
        )
        dao.insert(
            TasteSignalEntity(
                songId = null,
                type = "SEARCH_CLICK",
                occurredAt = now - 1 * DAY_MS
            )
        )

        val window = dao.getSince(now - 14 * DAY_MS)

        assertEquals(2, window.size)
        assertEquals(setOf("song_fresh", null), window.map { it.songId }.toSet())
        assertTrue(window.all { it.occurredAt >= now - 14 * DAY_MS })
    }

    @Test
    fun insert_purges_events_older_than_365_days() = runTest {
        val now = System.currentTimeMillis()

        dao.insertRaw(
            TasteSignalEntity(type = "COMPLETE_PLAY", occurredAt = now - 400 * DAY_MS)
        )
        dao.insertRaw(
            TasteSignalEntity(type = "COMPLETE_PLAY", occurredAt = now - 300 * DAY_MS)
        )

        dao.insert(TasteSignalEntity(type = "SEARCH_CLICK", occurredAt = now))

        val all = dao.getAll()
        assertEquals(2, all.size)
        assertTrue(all.none { it.occurredAt < now - 365 * DAY_MS })
        assertTrue(all.any { it.occurredAt == now })
    }
}
