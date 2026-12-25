package com.reel.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.reel.core.database.dao.*
import com.reel.core.database.entity.*

@Database(
    entities = [
        WatchHistoryEntity::class,
        SkipConfigEntity::class,
        DiaryEntryEntity::class,
        WatchlistEntity::class,
        CustomListEntity::class,
        CustomListItemEntity::class,
        TmdbCacheEntity::class,
        SourceConfigEntity::class,
        AggregatedFilmEntity::class,
        SourceEntryEntity::class,
        RouteEntryEntity::class,
        PlayabilityRecordEntity::class,
        TrendingSnapshotEntity::class,
        TrendingMatchRecordEntity::class,
        LiveSourceEntity::class
    ],
    version = 8,
    exportSchema = false
)
abstract class ReelDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao
    abstract fun diaryDao(): DiaryDao
    abstract fun watchlistDao(): WatchlistDao
    abstract fun customListDao(): CustomListDao
    abstract fun tmdbCacheDao(): TmdbCacheDao
    abstract fun sourceConfigDao(): SourceConfigDao
    abstract fun aggregatedHomeDao(): AggregatedHomeDao
    abstract fun playabilityDao(): PlayabilityDao
    abstract fun trendingDao(): TrendingDao
    abstract fun liveSourceDao(): LiveSourceDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `aggregated_films` (
                        `mergeKey` TEXT NOT NULL, `title` TEXT NOT NULL, `year` INTEGER, `season` INTEGER,
                        `kind` TEXT NOT NULL, `isShortDrama` INTEGER NOT NULL, `unifiedCategory` TEXT NOT NULL,
                        `region` TEXT NOT NULL, `posterUrl` TEXT, `posterReferer` TEXT, `backdropUrl` TEXT,
                        `tmdbId` INTEGER, `tmdbRating` REAL, `synopsis` TEXT NOT NULL, `latestRemarks` TEXT NOT NULL,
                        `isCloudOnly` INTEGER NOT NULL, `playableSourceCount` INTEGER NOT NULL,
                        `hotScore` REAL NOT NULL, `playConfidence` REAL NOT NULL, `rankScore` REAL NOT NULL,
                        `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`mergeKey`)
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_aggregated_films_rankScore` ON `aggregated_films` (`rankScore`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_aggregated_films_hotScore` ON `aggregated_films` (`hotScore`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_aggregated_films_unifiedCategory` ON `aggregated_films` (`unifiedCategory`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_aggregated_films_isShortDrama` ON `aggregated_films` (`isShortDrama`)")

                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `source_entries` (
                        `mergeKey` TEXT NOT NULL, `siteKey` TEXT NOT NULL, `siteName` TEXT NOT NULL,
                        `vodId` TEXT NOT NULL, `rawTitle` TEXT NOT NULL, `rawPosterUrl` TEXT, `posterReferer` TEXT,
                        `sourceHits` INTEGER NOT NULL, `remarks` TEXT NOT NULL, `rawCategory` TEXT NOT NULL,
                        `region` TEXT NOT NULL, `year` INTEGER, `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`mergeKey`, `siteKey`, `vodId`)
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_source_entries_siteKey` ON `source_entries` (`siteKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_source_entries_mergeKey` ON `source_entries` (`mergeKey`)")

                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `route_entries` (
                        `mergeKey` TEXT NOT NULL, `siteKey` TEXT NOT NULL, `siteName` TEXT NOT NULL,
                        `vodId` TEXT NOT NULL, `routeIndex` INTEGER NOT NULL, `flag` TEXT NOT NULL,
                        `routeType` TEXT NOT NULL, `cloudProvider` TEXT, `cloudDisplayName` TEXT,
                        `sampleUrl` TEXT NOT NULL, `episodesJson` TEXT NOT NULL, `shareAlive` INTEGER,
                        `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`siteKey`, `vodId`, `routeIndex`)
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_route_entries_mergeKey` ON `route_entries` (`mergeKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_route_entries_routeType` ON `route_entries` (`routeType`)")

                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `playability_records` (
                        `mergeKey` TEXT NOT NULL, `siteKey` TEXT NOT NULL, `lastCheckedAt` INTEGER NOT NULL,
                        `checkStatus` TEXT NOT NULL, `latencyMs` INTEGER, `playSuccessCount` INTEGER NOT NULL,
                        `playFailCount` INTEGER NOT NULL, `lastFailAt` INTEGER NOT NULL,
                        PRIMARY KEY(`mergeKey`, `siteKey`)
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playability_records_mergeKey` ON `playability_records` (`mergeKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playability_records_lastCheckedAt` ON `playability_records` (`lastCheckedAt`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `aggregated_films` ADD COLUMN `contentKind` TEXT NOT NULL DEFAULT 'UNKNOWN'")
                db.execSQL("ALTER TABLE `aggregated_films` ADD COLUMN `contentKindSignal` TEXT NOT NULL DEFAULT 'UNKNOWN'")
                db.execSQL("ALTER TABLE `aggregated_films` ADD COLUMN `contentKindReason` TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_aggregated_films_contentKind` ON `aggregated_films` (`contentKind`)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `aggregated_films` ADD COLUMN `firstSeenAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `aggregated_films` ADD COLUMN `remarksChangedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `aggregated_films` ADD COLUMN `scoreBreakdown` TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `trending_snapshots` (
                        `snapshotId` TEXT NOT NULL, `fetchedAt` INTEGER NOT NULL,
                        `sourceSummary` TEXT NOT NULL, `isActive` INTEGER NOT NULL,
                        PRIMARY KEY(`snapshotId`)
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_trending_snapshots_isActive` ON `trending_snapshots` (`isActive`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_trending_snapshots_fetchedAt` ON `trending_snapshots` (`fetchedAt`)")

                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `trending_match_records` (
                        `snapshotId` TEXT NOT NULL, `dedupKey` TEXT NOT NULL, `kind` TEXT NOT NULL,
                        `cleanTitle` TEXT NOT NULL, `normTitle` TEXT NOT NULL, `year` INTEGER,
                        `yearProvenance` TEXT NOT NULL DEFAULT '', `trendScore` INTEGER NOT NULL,
                        `platformCount` INTEGER NOT NULL, `bestRank` INTEGER NOT NULL,
                        `platformsJson` TEXT NOT NULL, `badgeText` TEXT NOT NULL,
                        `matchStatus` TEXT NOT NULL, `matchedMergeKey` TEXT,
                        `rejectReason` TEXT NOT NULL DEFAULT '', `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`snapshotId`, `dedupKey`)
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_trending_match_records_snapshotId_kind_trendScore` ON `trending_match_records` (`snapshotId`, `kind`, `trendScore`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_trending_match_records_matchedMergeKey` ON `trending_match_records` (`matchedMergeKey`)")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `watchlist` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'SERIES'")
                db.execSQL("ALTER TABLE `watchlist` ADD COLUMN `lastKnownRemarks` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `watchlist` ADD COLUMN `latestRemarks` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `watchlist` ADD COLUMN `hasUpdate` INTEGER NOT NULL DEFAULT 0")
                // Deduplicate existing diary_entries by mediaId, keeping the most recent row
                db.execSQL(
                    "DELETE FROM `diary_entries` WHERE id NOT IN (" +
                        "SELECT MAX(id) FROM `diary_entries` GROUP BY `mediaId`" +
                        ")"
                )
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `live_sources` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `urlOrFilePath` TEXT NOT NULL,
                        `epgUrl` TEXT NOT NULL DEFAULT '',
                        `isLocalFile` INTEGER NOT NULL DEFAULT 0,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )"""
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `watch_history` ADD COLUMN `routeFlag` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `watch_history` ADD COLUMN `rawPlayUrl` TEXT NOT NULL DEFAULT ''")
            }
        }
    }
}
