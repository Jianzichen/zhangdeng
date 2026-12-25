package com.reel.phone.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.widget.RemoteViews
import com.reel.core.model.PosterUrlUpgrader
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
 * Item 12: Vintage cinema-ticket home-screen Continue Watching widget (4x2) with HD rounded cover.
 * Also coordinates refreshing the companion 2x2 mini poster widget.
 */
class ContinueWatchingWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
        fetchCoverAndRefreshIfNeeded(context)
    }

    companion object {
        const val PREFS_NAME = "lamplit_cw_widget"
        private const val KEY_MEDIA_ID = "media_id"
        private const val KEY_TITLE = "title"
        private const val KEY_EP_NAME = "ep_name"
        private const val KEY_EP_IDX = "ep_idx"
        private const val KEY_SITE_KEY = "site_key"
        private const val KEY_SITE_NAME = "site_name"
        private const val KEY_ROUTE_FLAG = "route_flag"
        private const val KEY_VOD_ID = "vod_id"
        private const val KEY_RAW_URL = "raw_url"
        private const val KEY_POS_MS = "pos_ms"
        private const val KEY_DUR_MS = "dur_ms"
        private const val KEY_POSTER_URL = "poster_url"
        private const val KEY_CACHED_URL = "cached_poster_url"
        private const val COVER_FILE_NAME = "widget_cover_hd.png"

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
            val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val prevCachedUrl = sp.getString(KEY_CACHED_URL, "").orEmpty()
            sp.edit()
                .putString(KEY_MEDIA_ID, mediaId)
                .putString(KEY_TITLE, title)
                .putString(KEY_EP_NAME, episodeName)
                .putInt(KEY_EP_IDX, episodeIndex)
                .putString(KEY_SITE_KEY, siteKey)
                .putString(KEY_SITE_NAME, siteName)
                .putString(KEY_ROUTE_FLAG, routeFlag)
                .putString(KEY_VOD_ID, vodId)
                .putString(KEY_RAW_URL, rawPlayUrl)
                .putLong(KEY_POS_MS, positionMs)
                .putLong(KEY_DUR_MS, durationMs)
                .putString(KEY_POSTER_URL, bestCover)
                .apply {
                    if (bestCover.isBlank() || bestCover != prevCachedUrl) {
                        remove(KEY_CACHED_URL)
                    }
                }
                .apply()
            if (bestCover.isBlank()) {
                runCatching { File(context.applicationContext.cacheDir, COVER_FILE_NAME).delete() }
            }

            refreshAllWidgets(context)
            fetchCoverAndRefreshIfNeeded(context)
        }

        internal fun refreshAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids4x2 = manager.getAppWidgetIds(ComponentName(context, ContinueWatchingWidgetProvider::class.java))
            ids4x2.forEach { manager.updateAppWidget(it, buildViews(context)) }
            val ids2x2 = manager.getAppWidgetIds(ComponentName(context, ContinueWatchingSmallWidgetProvider::class.java))
            ids2x2.forEach { manager.updateAppWidget(it, ContinueWatchingSmallWidgetProvider.buildViews(context)) }
        }

        internal fun fetchCoverAndRefreshIfNeeded(context: Context) {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val targetUrl = prefs.getString(KEY_POSTER_URL, "").orEmpty()
            val cachedUrl = prefs.getString(KEY_CACHED_URL, "").orEmpty()
            val coverFile = File(appCtx.cacheDir, COVER_FILE_NAME)
            if (targetUrl.isBlank()) return
            if (targetUrl == cachedUrl && coverFile.exists() && coverFile.length() > 1024L) return

            ioExecutor.execute {
                val chain = PosterUrlUpgrader.fallbackChain(targetUrl, isBackdrop = false)
                for (u in chain) {
                    val ok = runCatching {
                        val reqBuilder = Request.Builder()
                            .url(u)
                            .header("User-Agent", PosterUrlUpgrader.DEFAULT_USER_AGENT)
                        PosterUrlUpgrader.resolveReferer(u)?.let { reqBuilder.header("Referer", it) }
                        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                            if (!resp.isSuccessful) return@use false
                            val bytes = resp.body?.bytes() ?: return@use false
                            val raw = decodeSampled(bytes, 240, 360) ?: return@use false
                            val rounded = cropAndRound(raw, 180, 270, 18f)
                            FileOutputStream(coverFile).use { fos ->
                                rounded.compress(Bitmap.CompressFormat.PNG, 100, fos)
                            }
                            if (raw !== rounded) raw.recycle()
                            rounded.recycle()
                            true
                        }
                    }.getOrDefault(false)
                    if (ok) {
                        prefs.edit().putString(KEY_CACHED_URL, targetUrl).apply()
                        refreshAllWidgets(appCtx)
                        break
                    }
                }
            }
        }

        internal fun loadCoverBitmap(context: Context, cornerPx: Float = 18f): Bitmap {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val targetUrl = prefs.getString(KEY_POSTER_URL, "").orEmpty()
            val cachedUrl = prefs.getString(KEY_CACHED_URL, "").orEmpty()
            if (targetUrl.isNotBlank() && targetUrl == cachedUrl) {
                val file = File(context.cacheDir, COVER_FILE_NAME)
                if (file.exists() && file.length() > 512L) {
                    runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()?.let { return it }
                }
            }
            return createPlaceholderCover(180, 270, cornerPx)
        }

        internal fun buildLaunchPendingIntent(context: Context, reqCode: Int): PendingIntent {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val mediaId = prefs.getString(KEY_MEDIA_ID, "").orEmpty()
            val title = prefs.getString(KEY_TITLE, "").orEmpty()
            if (mediaId.isBlank() || title.isBlank()) {
                val openApp = Intent(context, MainActivity::class.java)
                return PendingIntent.getActivity(context, reqCode, openApp, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
            val playIntent = Intent(context, PlayerActivity::class.java).apply {
                putExtra("media_id", mediaId)
                putExtra("title", title)
                putExtra("play_url", prefs.getString(KEY_RAW_URL, "").orEmpty())
                putExtra("ep_name", prefs.getString(KEY_EP_NAME, "").orEmpty())
                putExtra("ep_index", prefs.getInt(KEY_EP_IDX, 0))
                putExtra("site_key", prefs.getString(KEY_SITE_KEY, "").orEmpty())
                putExtra("site_name", prefs.getString(KEY_SITE_NAME, "").orEmpty())
                putExtra("route_flag", prefs.getString(KEY_ROUTE_FLAG, "").orEmpty())
                putExtra("vod_id", prefs.getString(KEY_VOD_ID, "").orEmpty())
                putExtra("start_pos", prefs.getLong(KEY_POS_MS, 0L))
                val poster = prefs.getString(KEY_POSTER_URL, "").orEmpty()
                if (poster.isNotBlank()) putExtra("poster_url", poster)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(context, reqCode, playIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        private fun buildViews(context: Context): RemoteViews {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val mediaId = prefs.getString(KEY_MEDIA_ID, "").orEmpty()
            val title = prefs.getString(KEY_TITLE, "").orEmpty()
            val epName = prefs.getString(KEY_EP_NAME, "").orEmpty()
            val pos = prefs.getLong(KEY_POS_MS, 0L)
            val dur = prefs.getLong(KEY_DUR_MS, 0L)
            val pct = if (dur > 0L) ((pos * 100L) / dur).toInt().coerceIn(0, 100) else 0

            val views = RemoteViews(context.packageName, R.layout.widget_continue_watching)
            views.setImageViewBitmap(R.id.widget_poster, loadCoverBitmap(context))
            if (mediaId.isBlank() || title.isBlank()) {
                views.setTextViewText(R.id.widget_title, "掌灯 · 静候好片")
                views.setTextViewText(R.id.widget_subtitle, "点击打开掌灯开始观影")
                views.setTextViewText(R.id.widget_play_btn, "打开")
                views.setProgressBar(R.id.widget_progress, 100, 0, false)
            } else {
                views.setTextViewText(R.id.widget_title, title)
                val sub = if (epName.isNotBlank()) "看到 $epName · 已看 $pct%" else "已观看 $pct%"
                views.setTextViewText(R.id.widget_subtitle, sub)
                views.setTextViewText(R.id.widget_play_btn, "▶ 继续")
                views.setProgressBar(R.id.widget_progress, 100, pct, false)
            }
            views.setOnClickPendingIntent(R.id.widget_root, buildLaunchPendingIntent(context, 11))
            return views
        }

        private fun decodeSampled(bytes: ByteArray, reqW: Int, reqH: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > reqW * 2 && bounds.outHeight / sample > reqH * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }

        private fun cropAndRound(src: Bitmap, targetW: Int, targetH: Int, radius: Float): Bitmap {
            val scale = maxOf(targetW.toFloat() / src.width, targetH.toFloat() / src.height)
            val scaledW = (src.width * scale).toInt().coerceAtLeast(targetW)
            val scaledH = (src.height * scale).toInt().coerceAtLeast(targetH)
            val scaled = Bitmap.createScaledBitmap(src, scaledW, scaledH, true)
            val x = (scaledW - targetW) / 2
            val y = (scaledH - targetH) / 2
            val cropped = Bitmap.createBitmap(scaled, x, y, targetW, targetH)
            if (scaled !== cropped && scaled !== src) scaled.recycle()

            val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(cropped, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            canvas.drawRoundRect(RectF(0f, 0f, targetW.toFloat(), targetH.toFloat()), radius, radius, paint)
            cropped.recycle()
            return out
        }

        private fun createPlaceholderCover(w: Int, h: Int, radius: Float): Bitmap {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Color.parseColor("#382D20"), Color.parseColor("#181410"), Shader.TileMode.CLAMP)
            }
            canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), radius, radius, bg)
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E9B872")
                textSize = 32f
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }
            canvas.drawText("掌灯", w / 2f, h / 2f + 10f, textPaint)
            return out
        }
    }
}
