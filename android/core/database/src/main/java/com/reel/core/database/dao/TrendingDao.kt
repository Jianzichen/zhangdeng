package com.reel.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.reel.core.database.entity.TrendingMatchRecordEntity
import com.reel.core.database.entity.TrendingSnapshotEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TrendingDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSnapshot(snapshot: TrendingSnapshotEntity)

    @Query("UPDATE trending_snapshots SET isActive = 0")
    suspend fun deactivateAllSnapshots()

    @Query("SELECT * FROM trending_snapshots WHERE isActive = 1 ORDER BY fetchedAt DESC LIMIT 1")
    suspend fun getActiveSnapshot(): TrendingSnapshotEntity?

    @Query("SELECT * FROM trending_snapshots WHERE isActive = 1 ORDER BY fetchedAt DESC LIMIT 1")
    fun observeActiveSnapshot(): Flow<TrendingSnapshotEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMatchRecords(records: List<TrendingMatchRecordEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMatchRecord(record: TrendingMatchRecordEntity)

    @Query(
        """
        SELECT * FROM trending_match_records
        WHERE snapshotId = :snapshotId AND kind = :kind
        ORDER BY trendScore DESC, platformCount DESC, bestRank ASC, cleanTitle ASC
        """
    )
    suspend fun getRecordsForSnapshotAndKind(snapshotId: String, kind: String): List<TrendingMatchRecordEntity>

    @Query(
        """
        SELECT * FROM trending_match_records
        WHERE snapshotId = :snapshotId
        ORDER BY kind ASC, trendScore DESC, platformCount DESC, bestRank ASC, cleanTitle ASC
        """
    )
    suspend fun getRecordsForSnapshot(snapshotId: String): List<TrendingMatchRecordEntity>

    @Query(
        """
        SELECT * FROM trending_match_records
        WHERE snapshotId = :snapshotId AND kind = :kind AND matchStatus = 'MATCHED' AND matchedMergeKey IS NOT NULL
        ORDER BY trendScore DESC, platformCount DESC, bestRank ASC, cleanTitle ASC
        LIMIT :limit
        """
    )
    fun observeMatchedRecords(snapshotId: String, kind: String, limit: Int = 20): Flow<List<TrendingMatchRecordEntity>>

    @Query(
        """
        SELECT r.* FROM trending_match_records r
        INNER JOIN trending_snapshots s ON r.snapshotId = s.snapshotId
        WHERE s.isActive = 1 AND r.kind = :kind AND r.matchStatus = 'MATCHED' AND r.matchedMergeKey IS NOT NULL
        ORDER BY r.trendScore DESC, r.platformCount DESC, r.bestRank ASC, r.cleanTitle ASC
        LIMIT :limit
        """
    )
    fun observeActiveMatchedRecords(kind: String, limit: Int = 20): Flow<List<TrendingMatchRecordEntity>>

    @Query(
        """
        SELECT * FROM trending_match_records
        WHERE snapshotId = :snapshotId AND matchStatus = 'MATCHED' AND matchedMergeKey IS NOT NULL
        """
    )
    suspend fun getMatchedRecordsForSnapshot(snapshotId: String): List<TrendingMatchRecordEntity>

    @Query("DELETE FROM trending_match_records WHERE snapshotId != :keepSnapshotId")
    suspend fun pruneOldMatchRecords(keepSnapshotId: String)

    @Query("DELETE FROM trending_snapshots WHERE snapshotId != :keepSnapshotId")
    suspend fun pruneOldSnapshots(keepSnapshotId: String)

    @Query("DELETE FROM trending_match_records")
    suspend fun clearAllMatchRecords()

    @Query("DELETE FROM trending_snapshots")
    suspend fun clearAllSnapshots()
}
