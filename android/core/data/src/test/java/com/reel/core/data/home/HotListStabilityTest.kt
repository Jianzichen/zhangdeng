package com.reel.core.data.home

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.reel.core.database.ReelDatabase
import com.reel.core.database.entity.AggregatedFilmEntity
import com.reel.core.model.ContentKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HotListStabilityTest {

    private lateinit var db: ReelDatabase

    @Before
    fun setUp() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, ReelDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun equalScoreFilm(mergeKey: String, title: String, updatedAt: Long = 1000L) = AggregatedFilmEntity(
        mergeKey = mergeKey,
        title = title,
        year = 2025,
        season = null,
        kind = "MOVIE",
        isShortDrama = false,
        unifiedCategory = "国产电影",
        region = "中国大陆",
        posterUrl = "https://img.example/$mergeKey.jpg",
        posterReferer = null,
        backdropUrl = null,
        tmdbId = null,
        tmdbRating = null,
        synopsis = "",
        latestRemarks = "HD",
        isCloudOnly = false,
        playableSourceCount = 1,
        hotScore = 0.35,
        playConfidence = 1.0,
        rankScore = 0.35,
        updatedAt = updatedAt,
        contentKind = ContentKind.MOVIE.name,
        contentKindSignal = "ITEM_CATEGORY",
        contentKindReason = "item_cat:test:电影"
    )

    @Test
    fun reproVsFix_equalScoreHotListOrderRemainsInvariantAcrossRepeatedUpserts() = runBlocking {
        val dao = db.aggregatedHomeDao()
        val initial = listOf(
            equalScoreFilm("film_a|2025", "影片A"),
            equalScoreFilm("film_b|2025", "影片B"),
            equalScoreFilm("film_c|2025", "影片C"),
            equalScoreFilm("film_d|2025", "影片D"),
            equalScoreFilm("film_e|2025", "影片E")
        )
        dao.upsertFilms(initial)

        // Helper querying WITHOUT deterministic tie-breaker (old buggy SQL) to demonstrate reproduction
        fun queryWithoutTieBreaker(): List<String> {
            val out = mutableListOf<String>()
            db.openHelper.readableDatabase.query(
                "SELECT mergeKey FROM aggregated_films WHERE playableSourceCount > 0 ORDER BY rankScore DESC LIMIT 10"
            ).use { c ->
                while (c.moveToNext()) out += c.getString(0)
            }
            return out
        }

        val beforeOldSql = queryWithoutTieBreaker()
        val baselineFixedOrder = dao.observeHotList(10).first().map { it.mergeKey }

        // Simulate tapping film_a -> DetailScreen -> TMDB enrichment UPSERT (changes SQLite rowid!)
        dao.upsertFilms(listOf(initial[0].copy(synopsis = "TMDB简介已补全", updatedAt = 2000L)))

        val afterOldSql = queryWithoutTieBreaker()
        val afterFixedOrder1 = dao.observeHotList(10).first().map { it.mergeKey }

        // Prove reproduction: old SQL without tie-breaker DRIFTS order after UPSERT!
        assertNotEquals("Old SQL without tie-breaker must reproduce rowid drift", beforeOldSql, afterOldSql)
        assertNotEquals("film_a position drifted under old SQL", beforeOldSql.indexOf("film_a|2025"), afterOldSql.indexOf("film_a|2025"))

        // Prove fix: observeHotList / getHotList with mergeKey ASC stays 100% invariant
        assertEquals(baselineFixedOrder, afterFixedOrder1)

        // Repeat 10 consecutive UPSERTs on arbitrary items (simulating repeated detail visits & refreshes)
        for (round in 1..10) {
            val target = initial[round % initial.size]
            dao.upsertFilms(listOf(target.copy(updatedAt = 3000L + round, synopsis = "round-$round")))
            assertEquals(
                "Order drifted on round $round",
                baselineFixedOrder,
                dao.observeHotList(10).first().map { it.mergeKey }
            )
            assertEquals(
                "getHotList order drifted on round $round",
                baselineFixedOrder,
                dao.getHotList(10).map { it.mergeKey }
            )
        }

        println("=== FIX 1 REPRO VS FIX ===")
        println("Old SQL before UPSERT: $beforeOldSql")
        println("Old SQL after  UPSERT: $afterOldSql  (DRIFTED!)")
        println("Fixed observeHotList : $afterFixedOrder1  (10/10 rounds INVARIANT!)")
    }
}
