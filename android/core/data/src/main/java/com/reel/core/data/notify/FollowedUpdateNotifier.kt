package com.reel.core.data.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.reel.core.model.FollowedShow
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FollowedUpdateNotifier @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun notifyUpdatedShows(updatedShows: List<FollowedShow>) {
        if (updatedShows.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        ensureChannel()

        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val pendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                context,
                1001,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val title = if (updatedShows.size == 1) {
            "《${updatedShows.first().title}》更新了"
        } else {
            "你追的 ${updatedShows.size} 部剧集有更新"
        }
        val body = if (updatedShows.size == 1) {
            "最新：${updatedShows.first().latestRemarks.ifBlank { "有新剧集上线" }}"
        } else {
            updatedShows.take(3).joinToString("、") { "《${it.title}》" } + " 等已更新"
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .apply { if (pendingIntent != null) setContentIntent(pendingIntent) }
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "追剧更新提醒",
                        NotificationManager.IMPORTANCE_DEFAULT
                    ).apply {
                        description = "当「我追的剧」检测到新剧集更新时发送系统通知"
                    }
                )
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "reel_followed_updates"
        private const val NOTIFICATION_ID = 202612
    }
}
