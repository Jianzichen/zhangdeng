package com.reel.core.database.di

import android.content.Context
import androidx.room.Room
import com.reel.core.database.ReelDatabase
import com.reel.core.database.dao.*
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): ReelDatabase =
        Room.databaseBuilder(context, ReelDatabase::class.java, "reel.db")
            .addMigrations(
                ReelDatabase.MIGRATION_1_2,
                ReelDatabase.MIGRATION_2_3,
                ReelDatabase.MIGRATION_3_4,
                ReelDatabase.MIGRATION_4_5,
                ReelDatabase.MIGRATION_5_6,
                ReelDatabase.MIGRATION_6_7,
                ReelDatabase.MIGRATION_7_8
            )
            .fallbackToDestructiveMigration()
            .build()

    @Provides fun provideHistoryDao(db: ReelDatabase): HistoryDao = db.historyDao()
    @Provides fun provideDiaryDao(db: ReelDatabase): DiaryDao = db.diaryDao()
    @Provides fun provideWatchlistDao(db: ReelDatabase): WatchlistDao = db.watchlistDao()
    @Provides fun provideCustomListDao(db: ReelDatabase): CustomListDao = db.customListDao()
    @Provides fun provideTmdbCacheDao(db: ReelDatabase): TmdbCacheDao = db.tmdbCacheDao()
    @Provides fun provideSourceConfigDao(db: ReelDatabase): SourceConfigDao = db.sourceConfigDao()
    @Provides fun provideAggregatedHomeDao(db: ReelDatabase): AggregatedHomeDao = db.aggregatedHomeDao()
    @Provides fun providePlayabilityDao(db: ReelDatabase): PlayabilityDao = db.playabilityDao()
    @Provides fun provideTrendingDao(db: ReelDatabase): TrendingDao = db.trendingDao()
    @Provides fun provideLiveSourceDao(db: ReelDatabase): LiveSourceDao = db.liveSourceDao()
}
