package com.reel.core.database.dao

import androidx.room.*
import com.reel.core.database.entity.*
import kotlinx.coroutines.flow.Flow

data class ContentKindCountRow(
    val contentKind: String,
    val count: Int
)

@Dao
interface AggregatedHomeDao {
    @Query(
        "SELECT * FROM aggregated_films " +
            "WHERE playableSourceCount > 0 AND isCloudOnly = 0 " +
            "AND contentKind IN ('MOVIE', 'TV', 'ANIME', 'VARIETY', 'DOCUMENTARY') " +
            "ORDER BY rankScore DESC, hotScore DESC, mergeKey ASC LIMIT :limit"
    )
    fun observeHotList(limit: Int = 100): Flow<List<AggregatedFilmEntity>>

    @Query(
        "SELECT * FROM aggregated_films " +
            "WHERE playableSourceCount > 0 AND isCloudOnly = 0 " +
            "AND contentKind IN ('MOVIE', 'TV', 'ANIME', 'VARIETY', 'DOCUMENTARY') " +
            "ORDER BY rankScore DESC, hotScore DESC, mergeKey ASC LIMIT :limit"
    )
    suspend fun getHotList(limit: Int = 100): List<AggregatedFilmEntity>

    @Query("SELECT * FROM aggregated_films WHERE isShortDrama = 1 AND isCloudOnly = 0 ORDER BY hotScore DESC, mergeKey ASC LIMIT :limit")
    fun observeShortDramas(limit: Int = 30): Flow<List<AggregatedFilmEntity>>

    @Query("SELECT * FROM aggregated_films WHERE isShortDrama = 0 AND isCloudOnly = 0 AND unifiedCategory = :category ORDER BY rankScore DESC, hotScore DESC, mergeKey ASC LIMIT :limit")
    fun observeByCategory(category: String, limit: Int = 20): Flow<List<AggregatedFilmEntity>>

    @Query("SELECT * FROM aggregated_films WHERE isShortDrama = 0 AND isCloudOnly = 0 AND contentKind = :contentKind ORDER BY rankScore DESC, hotScore DESC, mergeKey ASC LIMIT :limit")
    fun observeByContentKind(contentKind: String, limit: Int = 30): Flow<List<AggregatedFilmEntity>>

    @Query(
        "SELECT * FROM aggregated_films " +
            "WHERE isShortDrama = 0 AND isCloudOnly = 0 " +
            "AND contentKind IN ('MOVIE', 'TV', 'ANIME', 'VARIETY', 'DOCUMENTARY') " +
            "ORDER BY rankScore DESC, hotScore DESC, mergeKey ASC LIMIT :limit"
    )
    fun observeAggregatedLibrary(limit: Int = 300): Flow<List<AggregatedFilmEntity>>

    @Query(
        "SELECT * FROM aggregated_films " +
            "WHERE contentKind IN ('MOVIE', 'TV', 'ANIME', 'VARIETY', 'DOCUMENTARY') " +
            "ORDER BY hotScore DESC, mergeKey ASC LIMIT :limit"
    )
    suspend fun getTopCandidatesByHot(limit: Int = 300): List<AggregatedFilmEntity>

    @Query("SELECT * FROM aggregated_films ORDER BY hotScore DESC LIMIT :limit")
    suspend fun getAllFilmsByHot(limit: Int = 500): List<AggregatedFilmEntity>

    @Query("SELECT contentKind, COUNT(*) AS count FROM aggregated_films GROUP BY contentKind")
    fun observeContentKindCounts(): Flow<List<ContentKindCountRow>>

    @Query("SELECT contentKind, COUNT(*) AS count FROM aggregated_films GROUP BY contentKind")
    suspend fun getContentKindCounts(): List<ContentKindCountRow>

    @Query("SELECT * FROM aggregated_films WHERE mergeKey = :mergeKey LIMIT 1")
    suspend fun getFilm(mergeKey: String): AggregatedFilmEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFilms(films: List<AggregatedFilmEntity>)

    @Transaction
    suspend fun replaceAllFilms(films: List<AggregatedFilmEntity>) {
        clearFilms()
        if (films.isNotEmpty()) upsertFilms(films)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSourceEntries(entries: List<SourceEntryEntity>)

    @Query("SELECT * FROM source_entries WHERE mergeKey = :mergeKey")
    suspend fun getSourceEntriesForFilm(mergeKey: String): List<SourceEntryEntity>

    @Query("SELECT * FROM source_entries WHERE siteKey = :siteKey")
    suspend fun getSourceEntriesForSite(siteKey: String): List<SourceEntryEntity>

    @Query("SELECT * FROM source_entries")
    suspend fun getAllSourceEntries(): List<SourceEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRoutes(routes: List<RouteEntryEntity>)

    @Query("SELECT * FROM route_entries WHERE mergeKey = :mergeKey")
    suspend fun getRoutesForFilm(mergeKey: String): List<RouteEntryEntity>

    @Query("SELECT * FROM route_entries WHERE mergeKey = :mergeKey AND siteKey = :siteKey")
    suspend fun getRoutesForFilmAndSite(mergeKey: String, siteKey: String): List<RouteEntryEntity>

    @Query("DELETE FROM aggregated_films")
    suspend fun clearFilms()

    @Query("DELETE FROM source_entries")
    suspend fun clearSourceEntries()

    @Query("DELETE FROM route_entries")
    suspend fun clearRoutes()

    @Query("DELETE FROM source_entries WHERE siteKey = :siteKey")
    suspend fun deleteSourceEntriesForSite(siteKey: String)

    @Query("DELETE FROM route_entries WHERE siteKey = :siteKey")
    suspend fun deleteRoutesForSite(siteKey: String)
}

@Dao
interface PlayabilityDao {
    @Query("SELECT * FROM playability_records WHERE mergeKey = :mergeKey")
    suspend fun getForFilm(mergeKey: String): List<PlayabilityRecordEntity>

    @Query("SELECT * FROM playability_records WHERE mergeKey = :mergeKey AND siteKey = :siteKey LIMIT 1")
    suspend fun get(mergeKey: String, siteKey: String): PlayabilityRecordEntity?

    @Query("SELECT * FROM playability_records WHERE mergeKey IN (:mergeKeys)")
    suspend fun getForFilms(mergeKeys: List<String>): List<PlayabilityRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: PlayabilityRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(records: List<PlayabilityRecordEntity>)

    @Query("SELECT * FROM playability_records")
    suspend fun getAll(): List<PlayabilityRecordEntity>
}
