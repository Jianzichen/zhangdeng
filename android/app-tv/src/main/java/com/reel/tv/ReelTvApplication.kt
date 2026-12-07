package com.reel.tv

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowHardware
import coil3.request.bitmapConfig
import coil3.request.crossfade
import com.reel.core.database.prefs.ReelPreferences
import com.reel.core.player.TvDeviceTier
import com.reel.core.player.TvHardwareProfile
import com.reel.core.source.di.LegacyTlsHelper
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@HiltAndroidApp
class ReelTvApplication : Application(), SingletonImageLoader.Factory {

    @Inject lateinit var prefs: ReelPreferences
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val builtInKey = BuildConfig.TMDB_API_KEY
        if (builtInKey.isNotBlank()) {
            appScope.launch {
                if (prefs.getTmdbApiKey().isBlank()) {
                    prefs.setTmdbConfig(
                        prefs.getTmdbBaseUrl(),
                        prefs.getTmdbImageBaseUrl(),
                        builtInKey
                    )
                }
            }
        }
    }

    override fun newImageLoader(context: Context): ImageLoader {
        val hwProfile = TvHardwareProfile.detect(context)
        val fastDispatcher = Dispatcher().apply {
            maxRequests = if (hwProfile.totalRamMb <= 1200) 20 else 48
            maxRequestsPerHost = if (hwProfile.totalRamMb <= 1200) 6 else 12
        }
        val imageClient = LegacyTlsHelper.applyIfLegacyAndroid(
            OkHttpClient.Builder()
                .dispatcher(fastDispatcher)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
        ).build()

        val bitmapCfg = if (hwProfile.tier == TvDeviceTier.LOW_RAM_STB) {
            Bitmap.Config.RGB_565
        } else {
            // True 32-bit color for 4K Blu-ray & Smart TVs (eliminates dark-tone banding on posters/backdrops)
            Bitmap.Config.ARGB_8888
        }

        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { imageClient }))
            }
            .bitmapConfig(bitmapCfg)
            .allowHardware(false)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, hwProfile.imageCacheRamPercent)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("tv_image_cache"))
                    .maxSizeBytes(80L * 1024L * 1024L)
                    .build()
            }
            .crossfade(false)
            .build()
    }
}
