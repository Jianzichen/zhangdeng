package com.reel.phone.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.reel.phone.R

/**
 * Item 12: Compact 2x2 mini poster Continue Watching widget.
 * Shares cached HD cover bitmap & snapshot prefs with [ContinueWatchingWidgetProvider].
 */
class ContinueWatchingSmallWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
        ContinueWatchingWidgetProvider.fetchCoverAndRefreshIfNeeded(context)
    }

    companion object {
        internal fun buildViews(context: Context): RemoteViews {
            val prefs = context.getSharedPreferences(ContinueWatchingWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE)
            val mediaId = prefs.getString("media_id", "").orEmpty()
            val title = prefs.getString("title", "").orEmpty()
            val epName = prefs.getString("ep_name", "").orEmpty()
            val pos = prefs.getLong("pos_ms", 0L)
            val dur = prefs.getLong("dur_ms", 0L)
            val pct = if (dur > 0L) ((pos * 100L) / dur).toInt().coerceIn(0, 100) else 0

            val views = RemoteViews(context.packageName, R.layout.widget_continue_watching_small)
            views.setImageViewBitmap(R.id.widget_small_poster, ContinueWatchingWidgetProvider.loadCoverBitmap(context, cornerPx = 28f))
            if (mediaId.isBlank() || title.isBlank()) {
                views.setTextViewText(R.id.widget_small_title, "掌灯")
                views.setTextViewText(R.id.widget_small_subtitle, "点击开始看片")
                views.setTextViewText(R.id.widget_small_badge, "打开")
                views.setProgressBar(R.id.widget_small_progress, 100, 0, false)
            } else {
                views.setTextViewText(R.id.widget_small_title, title)
                views.setTextViewText(R.id.widget_small_subtitle, if (epName.isNotBlank()) epName else "已看 $pct%")
                views.setTextViewText(R.id.widget_small_badge, "▶ 续播")
                views.setProgressBar(R.id.widget_small_progress, 100, pct, false)
            }
            views.setOnClickPendingIntent(R.id.widget_small_root, ContinueWatchingWidgetProvider.buildLaunchPendingIntent(context, 12))
            return views
        }
    }
}
