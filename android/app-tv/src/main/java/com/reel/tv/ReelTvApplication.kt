package com.reel.tv

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.reel.core.database.prefs.ReelPreferences
import com.reel.tv.di.TvTlsCompat
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
        // Low-RAM box safe image loader: cap memory cache to 15% and apply TLS 1.2 compat
        val imageClient = TvTlsCompat.applyTo(
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
        ).build()

        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { imageClient }))
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.15)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("tv_image_cache"))
                    .maxSizeBytes(48L * 1024L * 1024L)
                    .build()
            }
            .crossfade(150)
            .build()
    }
}
