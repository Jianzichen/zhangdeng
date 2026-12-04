package com.reel.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.reel.core.database.entity.TmdbCacheEntity
import com.reel.core.database.entity.WatchHistoryEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReelDatabaseTest {

    private lateinit var db: ReelDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ReelDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun history_ordersContinueWatchingByLatestFirst() = runTest {
        db.historyDao().upsert(
            WatchHistoryEntity("a", "旧片", null, null, "s1", "量子", "v1", 1, "第1集", 1000, 10000, 100L)
        )
        db.historyDao().upsert(
            WatchHistoryEntity("b", "新片", null, null, "s1", "量子", "v2", 2, "第2集", 2000, 10000, 500L)
        )
        val list = db.historyDao().observeContinueWatching(10).first()
        assertEquals(listOf("b", "a"), list.map { it.mediaId })
    }

    @Test
    fun tmdbCache_returnsNullWhenExpired() = runTest {
        val now = 1_000_000_000L
        val thirtyOneDaysAgo = now - 31L * 24 * 60 * 60 * 1000
        db.tmdbCacheDao().upsert(
            TmdbCacheEntity("mood|2000", 843, "花样年华", "In the Mood for Love", 2000, null, null, "", 8.1, "剧情", thirtyOneDaysAgo)
        )
        val minValid = now - 30L * 24 * 60 * 60 * 1000
        assertNull(db.tmdbCacheDao().getValid("mood|2000", minValid))
    }
}
