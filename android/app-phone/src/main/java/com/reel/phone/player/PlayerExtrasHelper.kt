package com.reel.phone.player

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import androidx.core.app.NotificationCompat
import androidx.media3.ui.PlayerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PlayerExtrasHelper {
    private const val AUDIO_CHANNEL_ID = "lamplit_bg_audio"
    private const val AUDIO_NOTIF_ID = 4108

    fun currentClockText(): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    fun currentBatteryPercent(context: Context): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        if (pct in 1..100) return pct
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        return if (level >= 0 && scale > 0) (level * 100 / scale) else 100
    }

    /**
     * N5: Captures clean current video frame without HUD overlay using PixelCopy (API 26+).
     */
    fun captureVideoFrame(playerView: PlayerView?, onResult: (Bitmap?) -> Unit) {
        val surface = playerView?.videoSurfaceView
        if (surface == null || surface.width <= 0 || surface.height <= 0) {
            onResult(null)
            return
        }
        if (surface is TextureView) {
            onResult(runCatching { surface.bitmap }.getOrNull())
            return
        }
        if (surface is SurfaceView && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val bitmap = Bitmap.createBitmap(surface.width, surface.height, Bitmap.Config.ARGB_8888)
            runCatching {
                PixelCopy.request(
                    surface,
                    bitmap,
                    { code ->
                        if (code == PixelCopy.SUCCESS) onResult(bitmap) else onResult(null)
                    },
                    Handler(Looper.getMainLooper())
                )
            }.onFailure { onResult(null) }
        } else {
            onResult(null)
        }
    }

    /**
     * N5: Renders a warm-amber Lamplit film postcard around a captured frame.
     */
    fun renderFilmPostcard(frame: Bitmap, title: String, episodeName: String, timeCode: String): Bitmap {
        val pad = (frame.width * 0.045f).toInt().coerceAtLeast(32)
        val footer = (frame.height * 0.16f).toInt().coerceAtLeast(110)
        val out = Bitmap.createBitmap(frame.width + pad * 2, frame.height + pad * 2 + footer, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // Warm obsidian background
        canvas.drawColor(Color.parseColor("#16130F"))

        // Subtle gold border frame
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4CE9B872")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val frameRect = RectF(pad.toFloat(), pad.toFloat(), (pad + frame.width).toFloat(), (pad + frame.height).toFloat())
        canvas.drawBitmap(frame, null, Rect(pad, pad, pad + frame.width, pad + frame.height), Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.drawRect(frameRect, borderPaint)

        // Title & episode + timestamp
        val textY = pad + frame.height + (footer * 0.44f)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EFE7DA")
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textSize = (frame.width * 0.032f).coerceIn(28f, 52f)
        }
        val label = if (episodeName.isNotBlank()) "$title · $episodeName" else title
        canvas.drawText(label.take(28), pad.toFloat(), textY, titlePaint)

        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E9B872")
            textSize = (frame.width * 0.019f).coerceIn(18f, 30f)
        }
        val metaY = pad + frame.height + (footer * 0.78f)
        canvas.drawText("$timeCode   ·   静候好片，为你掌一盏放映灯", pad.toFloat(), metaY, metaPaint)

        val mark = "掌灯 · LAMPLIT"
        val markW = metaPaint.measureText(mark)
        canvas.drawText(mark, (pad + frame.width - markW), metaY, metaPaint)
        return out
    }

    fun saveBitmapToGallery(context: Context, bitmap: Bitmap, filePrefix: String): Boolean {
        val filename = "${filePrefix}_${System.currentTimeMillis()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Lamplit")
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        return runCatching {
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            } ?: return false
            true
        }.getOrDefault(false)
    }

    /**
     * N4: Lightweight background-audio notification when "熄屏听剧" is active.
     */
    fun showBackgroundAudioNotification(context: Context, title: String, episodeName: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(AUDIO_CHANNEL_ID, "掌灯后台听剧", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val openIntent = Intent(context, PlayerActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, AUDIO_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title.ifBlank { "掌灯 · 后台听剧" })
            .setContentText(episodeName.ifBlank { "正在熄屏播放音频，点击返回播放器" })
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        runCatching { nm.notify(AUDIO_NOTIF_ID, notif) }
    }

    fun cancelBackgroundAudioNotification(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(AUDIO_NOTIF_ID) }
    }
}
