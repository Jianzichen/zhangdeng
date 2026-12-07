package com.reel.core.source.di

import com.reel.core.source.adapter.CmsJsonAdapter
import com.reel.core.source.adapter.CmsXmlAdapter
import com.reel.core.source.adapter.VodAdapter
import com.reel.core.source.spider.JarSpiderLoader
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object SourceModule {

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = LegacyTlsHelper.applyIfLegacyAndroid(
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
    ).build()

    @Provides
    @Singleton
    fun provideVodAdapters(
        cmsJsonAdapter: CmsJsonAdapter,
        cmsXmlAdapter: CmsXmlAdapter,
        jarSpiderLoader: JarSpiderLoader
    ): List<VodAdapter> = listOf(cmsJsonAdapter, cmsXmlAdapter, jarSpiderLoader)
}
