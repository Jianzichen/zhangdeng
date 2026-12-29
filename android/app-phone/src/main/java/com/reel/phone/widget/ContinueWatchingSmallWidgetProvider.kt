package com.reel.phone.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.view.View
import android.widget.RemoteViews
import com.reel.phone.R

/**
 * Cinema-grade 2x2 full-bleed poster widget.
 * Uses pre-composited 420x420 HD poster + multi-stop bottom scrim + hairline gold stroke,
 * paired with a compact 30dp warm-gold circular play button and remaining-time copy.
 */
class ContinueWatchingSmallWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
        ContinueWatchingWidgetProvider.fetchCoversAndRefreshIfNeeded(context)
    }

    companion object {
        internal fun buildViews(context: Context): RemoteViews {
            val slot0 = ContinueWatchingWidgetProvider.readSlot0(context)
            val views = RemoteViews(context.packageName, R.layout.widget_continue_watching_small)
            views.setImageViewBitmap(
                R.id.widget_small_poster,
                ContinueWatchingWidgetProvider.loadFull2x2Bitmap(context)
            )
            when {
                slot0.isEmpty -> {
                    views.setTextViewText(R.id.widget_small_badge, "掌灯")
                    views.setTextViewText(R.id.widget_small_title, "掌灯")
                    views.setTextViewText(R.id.widget_small_subtitle, "点击开始看片")
                    views.setViewVisibility(R.id.widget_small_progress, View.GONE)
                }
                slot0.isRecommendation -> {
                    views.setTextViewText(R.id.widget_small_badge, "推荐")
                    views.setTextViewText(R.id.widget_small_title, slot0.title)
                    views.setTextViewText(R.id.widget_small_subtitle, slot0.episodeName.ifBlank { "今日精选好片" })
                    views.setViewVisibility(R.id.widget_small_progress, View.GONE)
                }
                else -> {
                    views.setTextViewText(R.id.widget_small_badge, "掌灯")
                    views.setTextViewText(R.id.widget_small_title, slot0.title)
                    views.setTextViewText(
                        R.id.widget_small_subtitle,
                        WidgetTimeFormatter.formatRemaining(slot0.episodeName, slot0.positionMs, slot0.durationMs, compact = true)
                    )
                    views.setViewVisibility(R.id.widget_small_progress, View.VISIBLE)
                    views.setProgressBar(
                        R.id.widget_small_progress,
                        100,
                        WidgetTimeFormatter.progressPercent(slot0.positionMs, slot0.durationMs),
                        false
                    )
                }
            }
            views.setOnClickPendingIntent(
                R.id.widget_small_root,
                ContinueWatchingWidgetProvider.buildSlotLaunchPendingIntent(context, slot0, 12)
            )
            return views
        }
    }
}
