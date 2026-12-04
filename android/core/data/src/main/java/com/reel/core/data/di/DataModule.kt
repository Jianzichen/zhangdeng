package com.reel.core.data.di

import com.reel.core.data.home.RoomPlaybackFeedbackRecorder
import com.reel.core.player.PlaybackFeedbackRecorder
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {
    @Binds
    @Singleton
    abstract fun bindPlaybackFeedbackRecorder(impl: RoomPlaybackFeedbackRecorder): PlaybackFeedbackRecorder
}
