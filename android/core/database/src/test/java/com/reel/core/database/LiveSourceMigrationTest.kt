package com.reel.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.reel.core.database.entity.LiveSourceEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LiveSourceMigrationTest {
    private lateinit var db: ReelDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ReelDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun liveSourceDao_upsertQueryAndDeleteWorks() = runBlocking {
        val dao = db.liveSourceDao()
        val source = LiveSourceEntity(
            id = "live_01",
            name = "央视卫视",
            urlOrFilePath = "https://example.com/live.m3u",
            epgUrl = "https://example.com/epg.xml",
            isLocalFile = false,
            updatedAt = 1000L
        )
        dao.upsert(source)
        assertEquals(1, dao.observeAll().first().size)
        assertEquals("央视卫视", dao.getById("live_01")?.name)

        dao.deleteById("live_01")
        assertNull(dao.getById("live_01"))
    }
}
