package com.reel.phone.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.View
import android.widget.RemoteViews
import com.reel.core.model.MediaItem
import com.reel.core.model.PosterUrlUpgrader
import com.reel.core.model.WatchHistory
import com.reel.phone.MainActivity
import com.reel.phone.R
import com.reel.phone.player.PlayerActivity
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Cinema-grade 4x2 Plan A home widget:
 * - Ambient Gaussian-blurred backdrop tinted by the primary film's poster
 * - Left: HD 2:3 vertical poster + serif title + remaining-time copy + rounded progress + 32dp gold play circle
 * - Right: frosted "接下来看" secondary slot + compact Search / Blind-Box quick shortcut pills
 * Also coordinates refreshing the companion 2x2 full-bleed poster widget.
 */
class ContinueWatchingWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
        fetchCoversAndRefreshIfNeeded(context)
    }

    data class WidgetSlot(
        val mediaId: String = "",
        val title: String = "",
        val episodeName: String = "",
        val episodeIndex: Int = 0,
        val siteKey: String = "",
        val siteName: String = "",
        val routeFlag: String = "",
        val vodId: String = "",
        val rawPlayUrl: String = "",
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val posterUrl: String = "",
        val isRecommendation: Boolean = false
    ) {
        val isEmpty: Boolean get() = mediaId.isBlank() || title.isBlank()
    }

    companion object {
        const val PREFS_NAME = "lamplit_cw_widget"
        const val EXTRA_WIDGET_ACTION = "lamplit_widget_action"
        const val EXTRA_WIDGET_MEDIA_ID = "lamplit_widget_media_id"
        const val ACTION_OPEN_SEARCH = "open_search"
        const val ACTION_OPEN_BLIND_BOX = "open_blind_box"
        const val ACTION_OPEN_DETAIL = "open_detail"

        private const val KEY_CACHED_PRIMARY_URL = "cached_poster_url"
        private const val KEY_CACHED_NEXT_URL = "cached_next_url"

        private const val FILE_4X2_BG = "widget_4x2_bg.png"
        private const val FILE_4X2_POSTER = "widget_4x2_poster.png"
        private const val FILE_4X2_NEXT = "widget_4x2_next.png"
        private const val FILE_2X2_FULL = "widget_2x2_full.png"

        private val ioExecutor = Executors.newSingleThreadExecutor()
        private val httpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()

        fun updateSnapshot(
            context: Context,
            mediaId: String,
            title: String,
            episodeName: String,
            episodeIndex: Int,
            siteKey: String,
            siteName: String,
            routeFlag: String,
            vodId: String,
            rawPlayUrl: String,
            positionMs: Long,
            durationMs: Long,
            posterUrl: String? = null,
            backdropUrl: String? = null
        ) {
            val bestCover = PosterUrlUpgrader.upgrade(posterUrl ?: backdropUrl, isBackdrop = false)
            val prevPrimary = readSlot(context, prefix = "")
            val slot0 = WidgetSlot(
                mediaId = mediaId,
                title = title,
                episodeName = episodeName,
                episodeIndex = episodeIndex,
                siteKey = siteKey,
                siteName = siteName,
                routeFlag = routeFlag,
                vodId = vodId,
                rawPlayUrl = rawPlayUrl,
                positionMs = positionMs,
                durationMs = durationMs,
                posterUrl = bestCover,
                isRecommendation = false
            )
            // Preserve previous primary as "接下来看" when switching films from player
            val existingNext = readSlot(context, prefix = "next_")
            val nextSlot = when {
                prevPrimary.mediaId.isNotBlank() && prevPrimary.mediaId != mediaId -> prevPrimary
                else -> existingNext
            }
            persistSlots(context, slot0, nextSlot)
            refreshAllWidgets(context)
            fetchCoversAndRefreshIfNeeded(context)
        }

        fun syncFromHome(
            context: Context,
            continueWatching: List<WatchHistory>,
            featuredFallback: MediaItem?
        ) {
            val first = continueWatching.getOrNull(0)
            val slot0 = if (first != null) {
                WidgetSlot(
                    mediaId = first.mediaId,
                    title = first.title,
                    episodeName = first.episodeName,
                    episodeIndex = first.episodeIndex ?: 0,
                    siteKey = first.siteKey,
                    siteName = first.siteName,
                    routeFlag = first.routeFlag,
                    vodId = first.vodId,
                    rawPlayUrl = first.rawPlayUrl,
                    positionMs = first.positionMs,
                    durationMs = first.durationMs,
                    posterUrl = PosterUrlUpgrader.upgrade(first.posterUrl ?: first.backdropUrl, isBackdrop = false),
                    isRecommendation = false
                )
            } else if (featuredFallback != null) {
                featuredFallback.toRecommendationSlot()
            } else {
                WidgetSlot()
            }

            val second = continueWatching.getOrNull(1)
            val slot1 = when {
                second != null -> WidgetSlot(
                    mediaId = second.mediaId,
                    title = second.title,
                    episodeName = second.episodeName,
                    episodeIndex = second.episodeIndex ?: 0,
                    siteKey = second.siteKey,
                    siteName = second.siteName,
                    routeFlag = second.routeFlag,
                    vodId = second.vodId,
                    rawPlayUrl = second.rawPlayUrl,
                    positionMs = second.positionMs,
                    durationMs = second.durationMs,
                    posterUrl = PosterUrlUpgrader.upgrade(second.posterUrl ?: second.backdropUrl, isBackdrop = false),
                    isRecommendation = false
                )
                featuredFallback != null && featuredFallback.id != slot0.mediaId ->
                    featuredFallback.toRecommendationSlot()
                else -> WidgetSlot()
            }

            val prev0 = readSlot(context, "")
            val prev1 = readSlot(context, "next_")
            if (prev0 == slot0 && prev1 == slot1) {
                fetchCoversAndRefreshIfNeeded(context)
                return
            }
            persistSlots(context, slot0, slot1)
            refreshAllWidgets(context)
            fetchCoversAndRefreshIfNeeded(context)
        }

        private fun MediaItem.toRecommendationSlot(): WidgetSlot = WidgetSlot(
            mediaId = id,
            title = title,
            episodeName = remarks.ifBlank { listOfNotNull(year?.toString(), rawCategory.takeIf(String::isNotBlank)).joinToString(" · ") },
            posterUrl = PosterUrlUpgrader.upgrade(posterUrl ?: backdropUrl, isBackdrop = false),
            isRecommendation = true
        )

        private fun persistSlots(context: Context, slot0: WidgetSlot, slot1: WidgetSlot) {
            val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val prevCached0 = sp.getString(KEY_CACHED_PRIMARY_URL, "").orEmpty()
            val prevCached1 = sp.getString(KEY_CACHED_NEXT_URL, "").orEmpty()
            val edit = sp.edit()
            writeSlot(edit, "", slot0)
            writeSlot(edit, "next_", slot1)
            if (slot0.posterUrl.isBlank() || slot0.posterUrl != prevCached0) {
                edit.remove(KEY_CACHED_PRIMARY_URL)
                runCatching {
                    File(context.applicationContext.cacheDir, FILE_4X2_BG).delete()
                    File(context.applicationContext.cacheDir, FILE_4X2_POSTER).delete()
                    File(context.applicationContext.cacheDir, FILE_2X2_FULL).delete()
                }
            }
            if (slot1.posterUrl.isBlank() || slot1.posterUrl != prevCached1) {
                edit.remove(KEY_CACHED_NEXT_URL)
                runCatching {
                    File(context.applicationContext.cacheDir, FILE_4X2_NEXT).delete()
                }
            }
            edit.apply()
        }

        private fun writeSlot(edit: android.content.SharedPreferences.Editor, prefix: String, slot: WidgetSlot) {
            edit.putString("${prefix}media_id", slot.mediaId)
                .putString("${prefix}title", slot.title)
                .putString("${prefix}ep_name", slot.episodeName)
                .putInt("${prefix}ep_idx", slot.episodeIndex)
                .putString("${prefix}site_key", slot.siteKey)
                .putString("${prefix}site_name", slot.siteName)
                .putString("${prefix}route_flag", slot.routeFlag)
                .putString("${prefix}vod_id", slot.vodId)
                .putString("${prefix}raw_url", slot.rawPlayUrl)
                .putLong("${prefix}pos_ms", slot.positionMs)
                .putLong("${prefix}dur_ms", slot.durationMs)
                .putString("${prefix}poster_url", slot.posterUrl)
                .putBoolean("${prefix}is_rec", slot.isRecommendation)
        }

        internal fun readSlot0(context: Context): WidgetSlot = readSlot(context, "")

        private fun readSlot(context: Context, prefix: String): WidgetSlot {
            val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return WidgetSlot(
                mediaId = sp.getString("${prefix}media_id", "").orEmpty(),
                title = sp.getString("${prefix}title", "").orEmpty(),
                episodeName = sp.getString("${prefix}ep_name", "").orEmpty(),
                episodeIndex = sp.getInt("${prefix}ep_idx", 0),
                siteKey = sp.getString("${prefix}site_key", "").orEmpty(),
                siteName = sp.getString("${prefix}site_name", "").orEmpty(),
                routeFlag = sp.getString("${prefix}route_flag", "").orEmpty(),
                vodId = sp.getString("${prefix}vod_id", "").orEmpty(),
                rawPlayUrl = sp.getString("${prefix}raw_url", "").orEmpty(),
                positionMs = sp.getLong("${prefix}pos_ms", 0L),
                durationMs = sp.getLong("${prefix}dur_ms", 0L),
                posterUrl = sp.getString("${prefix}poster_url", "").orEmpty(),
                isRecommendation = sp.getBoolean("${prefix}is_rec", false)
            )
        }

        internal fun refreshAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids4x2 = manager.getAppWidgetIds(ComponentName(context, ContinueWatchingWidgetProvider::class.java))
            ids4x2.forEach { manager.updateAppWidget(it, buildViews(context)) }
            val ids2x2 = manager.getAppWidgetIds(ComponentName(context, ContinueWatchingSmallWidgetProvider::class.java))
            ids2x2.forEach { manager.updateAppWidget(it, ContinueWatchingSmallWidgetProvider.buildViews(context)) }
        }

        internal fun fetchCoversAndRefreshIfNeeded(context: Context) {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val url0 = prefs.getString("poster_url", "").orEmpty()
            val cached0 = prefs.getString(KEY_CACHED_PRIMARY_URL, "").orEmpty()
            val bgFile = File(appCtx.cacheDir, FILE_4X2_BG)
            val posterFile = File(appCtx.cacheDir, FILE_4X2_POSTER)
            val full2x2File = File(appCtx.cacheDir, FILE_2X2_FULL)
            val needSlot0 = url0.isNotBlank() &&
                (url0 != cached0 || !bgFile.exists() || !posterFile.exists() || !full2x2File.exists())

            val url1 = prefs.getString("next_poster_url", "").orEmpty()
            val cached1 = prefs.getString(KEY_CACHED_NEXT_URL, "").orEmpty()
            val nextFile = File(appCtx.cacheDir, FILE_4X2_NEXT)
            val needSlot1 = url1.isNotBlank() && (url1 != cached1 || !nextFile.exists())

            if (!needSlot0 && !needSlot1) return

            ioExecutor.execute {
                var updated = false
                if (needSlot0) {
                    val raw = downloadBitmap(url0, reqW = 480, reqH = 640)
                    if (raw != null) {
                        runCatching {
                            val bg = WidgetArtRenderer.renderAmbientBackdrop(raw)
                            savePng(bg, bgFile)
                            bg.recycle()

                            val poster = WidgetArtRenderer.renderCrispPoster(raw, 300, 450, 24f)
                            savePng(poster, posterFile)
                            poster.recycle()

                            val full = WidgetArtRenderer.renderFullBleedSquare(raw, 420, 48f)
                            savePng(full, full2x2File)
                            full.recycle()

                            prefs.edit().putString(KEY_CACHED_PRIMARY_URL, url0).apply()
                            updated = true
                        }
                        raw.recycle()
                    }
                }
                if (needSlot1) {
                    val raw = downloadBitmap(url1, reqW = 240, reqH = 360)
                    if (raw != null) {
                        runCatching {
                            val nextPoster = WidgetArtRenderer.renderCrispPoster(raw, 150, 210, 14f)
                            savePng(nextPoster, nextFile)
                            nextPoster.recycle()

                            prefs.edit().putString(KEY_CACHED_NEXT_URL, url1).apply()
                            updated = true
                        }
                        raw.recycle()
                    }
                }
                if (updated) {
                    refreshAllWidgets(appCtx)
                }
            }
        }

        private fun downloadBitmap(targetUrl: String, reqW: Int, reqH: Int): Bitmap? {
            val chain = PosterUrlUpgrader.fallbackChain(targetUrl, isBackdrop = false)
            for (u in chain) {
                val bmp = runCatching {
                    val reqBuilder = Request.Builder()
                        .url(u)
                        .header("User-Agent", PosterUrlUpgrader.DEFAULT_USER_AGENT)
                    PosterUrlUpgrader.resolveReferer(u)?.let { reqBuilder.header("Referer", it) }
                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val bytes = resp.body?.bytes() ?: return@use null
                        WidgetArtRenderer.decodeSampled(bytes, reqW, reqH)
                    }
                }.getOrNull()
                if (bmp != null) return bmp
            }
            return null
        }

        private fun savePng(bitmap: Bitmap, file: File) {
            FileOutputStream(file).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
        }

        internal fun loadFull2x2Bitmap(context: Context): Bitmap {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val url0 = prefs.getString("poster_url", "").orEmpty()
            val cached0 = prefs.getString(KEY_CACHED_PRIMARY_URL, "").orEmpty()
            if (url0.isNotBlank() && url0 == cached0) {
                val file = File(context.cacheDir, FILE_2X2_FULL)
                if (file.exists() && file.length() > 512L) {
                    runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()?.let { return it }
                }
            }
            val placeholder = WidgetArtRenderer.renderPlaceholderPoster(420, 420, 48f)
            val composed = WidgetArtRenderer.renderFullBleedSquare(placeholder, 420, 48f)
            placeholder.recycle()
            return composed
        }

        private fun loadFileOrFallback(
            context: Context,
            fileName: String,
            expectedUrl: String,
            cachedUrl: String,
            fallback: () -> Bitmap
        ): Bitmap {
            if (expectedUrl.isNotBlank() && expectedUrl == cachedUrl) {
                val file = File(context.cacheDir, fileName)
                if (file.exists() && file.length() > 512L) {
                    runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()?.let { return it }
                }
            }
            return fallback()
        }

        internal fun buildSlotLaunchPendingIntent(context: Context, slot: WidgetSlot, reqCode: Int): PendingIntent {
            if (slot.isEmpty) {
                val openApp = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                return PendingIntent.getActivity(context, reqCode, openApp, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
            if (slot.isRecommendation || slot.rawPlayUrl.isBlank()) {
                val openDetail = Intent(context, MainActivity::class.java).apply {
                    putExtra(EXTRA_WIDGET_ACTION, ACTION_OPEN_DETAIL)
                    putExtra(EXTRA_WIDGET_MEDIA_ID, slot.mediaId)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                return PendingIntent.getActivity(context, reqCode, openDetail, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
            val playIntent = Intent(context, PlayerActivity::class.java).apply {
                putExtra("media_id", slot.mediaId)
                putExtra("title", slot.title)
                putExtra("play_url", slot.rawPlayUrl)
                putExtra("ep_name", slot.episodeName)
                putExtra("ep_index", slot.episodeIndex)
                putExtra("site_key", slot.siteKey)
                putExtra("site_name", slot.siteName)
                putExtra("route_flag", slot.routeFlag)
                putExtra("vod_id", slot.vodId)
                putExtra("start_pos", slot.positionMs)
                if (slot.posterUrl.isNotBlank()) putExtra("poster_url", slot.posterUrl)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(context, reqCode, playIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        private fun buildActionPendingIntent(context: Context, action: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                putExtra(EXTRA_WIDGET_ACTION, action)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(context, reqCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        private fun buildViews(context: Context): RemoteViews {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val cached0 = prefs.getString(KEY_CACHED_PRIMARY_URL, "").orEmpty()
            val cached1 = prefs.getString(KEY_CACHED_NEXT_URL, "").orEmpty()
            val slot0 = readSlot(context, "")
            val slot1 = readSlot(context, "next_")

            val views = RemoteViews(context.packageName, R.layout.widget_continue_watching)
            views.setImageViewBitmap(
                R.id.widget_bg_ambient,
                loadFileOrFallback(context, FILE_4X2_BG, slot0.posterUrl, cached0) {
                    WidgetArtRenderer.renderPlaceholderAmbient()
                }
            )
            views.setImageViewBitmap(
                R.id.widget_poster,
                loadFileOrFallback(context, FILE_4X2_POSTER, slot0.posterUrl, cached0) {
                    WidgetArtRenderer.renderPlaceholderPoster(300, 450, 24f)
                }
            )
            views.setImageViewBitmap(
                R.id.widget_next_poster,
                loadFileOrFallback(context, FILE_4X2_NEXT, slot1.posterUrl, cached1) {
                    WidgetArtRenderer.renderPlaceholderPoster(150, 210, 14f)
                }
            )

            if (slot0.isEmpty) {
                views.setTextViewText(R.id.widget_eyebrow, "掌灯 · 私人影院")
                views.setTextViewText(R.id.widget_title, "静候好片")
                views.setTextViewText(R.id.widget_subtitle, "点击打开掌灯开始观影")
                views.setViewVisibility(R.id.widget_progress, View.GONE)
            } else if (slot0.isRecommendation) {
                views.setTextViewText(R.id.widget_eyebrow, "掌灯 · 今日推荐")
                views.setTextViewText(R.id.widget_title, slot0.title)
                views.setTextViewText(R.id.widget_subtitle, slot0.episodeName.ifBlank { "点击查看影片详情" })
                views.setViewVisibility(R.id.widget_progress, View.GONE)
            } else {
                views.setTextViewText(R.id.widget_eyebrow, "掌灯 · 继续放映")
                views.setTextViewText(R.id.widget_title, slot0.title)
                views.setTextViewText(
                    R.id.widget_subtitle,
                    WidgetTimeFormatter.formatRemaining(slot0.episodeName, slot0.positionMs, slot0.durationMs, compact = false)
                )
                views.setViewVisibility(R.id.widget_progress, View.VISIBLE)
                views.setProgressBar(R.id.widget_progress, 100, WidgetTimeFormatter.progressPercent(slot0.positionMs, slot0.durationMs), false)
            }

            if (slot1.isEmpty) {
                views.setTextViewText(R.id.widget_next_label, "发现好片")
                views.setTextViewText(R.id.widget_next_title, "点击探索")
            } else if (slot1.isRecommendation) {
                views.setTextViewText(R.id.widget_next_label, "精选推荐")
                views.setTextViewText(R.id.widget_next_title, slot1.title)
            } else {
                views.setTextViewText(R.id.widget_next_label, "接下来看")
                views.setTextViewText(R.id.widget_next_title, slot1.title)
            }

            val primaryPi = buildSlotLaunchPendingIntent(context, slot0, 11)
            views.setOnClickPendingIntent(R.id.widget_primary_zone, primaryPi)
            views.setOnClickPendingIntent(R.id.widget_play_btn, primaryPi)
            views.setOnClickPendingIntent(R.id.widget_next_card, buildSlotLaunchPendingIntent(context, slot1, 13))
            views.setOnClickPendingIntent(R.id.widget_btn_search, buildActionPendingIntent(context, ACTION_OPEN_SEARCH, 14))
            views.setOnClickPendingIntent(R.id.widget_btn_blindbox, buildActionPendingIntent(context, ACTION_OPEN_BLIND_BOX, 15))
            return views
        }
    }
}
