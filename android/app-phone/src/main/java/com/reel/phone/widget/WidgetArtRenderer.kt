package com.reel.phone.widget

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader

/**
 * Pure JVM helper for human-friendly remaining-time copy & progress math on home widgets.
 */
object WidgetTimeFormatter {
    fun formatRemaining(
        episodeName: String,
        positionMs: Long,
        durationMs: Long,
        compact: Boolean = false
    ): String {
        val ep = episodeName.trim()
        if (durationMs > 0L) {
            val remainMin = ((durationMs - positionMs).coerceAtLeast(0L) / 60_000L)
            val remainText = when {
                remainMin <= 1L -> "即将看完"
                remainMin >= 60L -> {
                    val h = remainMin / 60L
                    val m = remainMin % 60L
                    if (compact) {
                        if (m > 0L) "剩${h}h${m}m" else "剩${h}h"
                    } else {
                        if (m > 0L) "剩 ${h}小时${m}分" else "剩 ${h} 小时"
                    }
                }
                else -> if (compact) "剩${remainMin}分" else "剩 ${remainMin} 分钟"
            }
            return if (ep.isNotBlank()) "$ep · $remainText" else remainText
        }
        return if (ep.isNotBlank()) "看到 $ep" else "继续观看"
    }

    fun progressPercent(positionMs: Long, durationMs: Long): Int =
        if (durationMs > 0L) ((positionMs * 100L) / durationMs).toInt().coerceIn(0, 100) else 0
}

/**
 * High-resolution bitmap renderer for cinema-grade Android home widgets.
 * Uses pure Canvas + fast 2-pass box blur (zero deprecated RenderScript dependency).
 */
object WidgetArtRenderer {

    fun decodeSampled(bytes: ByteArray, reqW: Int, reqH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > reqW * 2 && bounds.outHeight / sample > reqH * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    fun renderAmbientBackdrop(
        src: Bitmap,
        targetW: Int = 720,
        targetH: Int = 340,
        cornerPx: Float = 44f
    ): Bitmap {
        val smallW = 72
        val smallH = 34
        val croppedSmall = centerCrop(src, smallW, smallH, verticalBias = 0.35f)
        val blurredSmall = boxBlur(croppedSmall, radius = 4)
        if (croppedSmall !== src) croppedSmall.recycle()
        val upscaled = Bitmap.createScaledBitmap(blurredSmall, targetW, targetH, true)
        if (blurredSmall !== upscaled) blurredSmall.recycle()

        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, targetW.toFloat(), targetH.toFloat())

        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(upscaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(rect, cornerPx, cornerPx, imgPaint)
        upscaled.recycle()

        // Cinema dark vignette scrim for crisp foreground legibility
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, targetW.toFloat(), targetH.toFloat(),
                intArrayOf(0xD414100C.toInt(), 0xB516120E.toInt(), 0xE0100D0A.toInt()),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, cornerPx, cornerPx, scrimPaint)

        // Subtle warm top-left lamp glow
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                targetW * 0.14f, targetH * 0.10f, targetW * 0.58f,
                intArrayOf(0x28E9B872, 0x00E9B872),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, cornerPx, cornerPx, glowPaint)

        drawHairlineStroke(canvas, rect, cornerPx, 0x33E9B872, 1.8f)
        return out
    }

    fun renderCrispPoster(
        src: Bitmap,
        targetW: Int,
        targetH: Int,
        cornerPx: Float
    ): Bitmap {
        val cropped = centerCrop(src, targetW, targetH, verticalBias = 0.28f)
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, targetW.toFloat(), targetH.toFloat())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(cropped, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)
        if (cropped !== src) cropped.recycle()

        drawHairlineStroke(canvas, rect, cornerPx, 0x29FFFFFF, 1.4f)
        return out
    }

    fun renderFullBleedSquare(
        src: Bitmap,
        size: Int = 420,
        cornerPx: Float = 48f
    ): Bitmap {
        val cropped = centerCrop(src, size, size, verticalBias = 0.25f)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, size.toFloat(), size.toFloat())

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(cropped, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)
        if (cropped !== src) cropped.recycle()

        // Smooth multi-stop bottom scrim (top half remains crystal clear)
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, size.toFloat(),
                intArrayOf(
                    0x00100D0A,
                    0x00100D0A,
                    0x59110E0B,
                    0xDB0E0B09.toInt(),
                    0xF20C0A08.toInt()
                ),
                floatArrayOf(0f, 0.44f, 0.64f, 0.86f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, cornerPx, cornerPx, scrimPaint)

        drawHairlineStroke(canvas, rect, cornerPx, 0x33E9B872, 1.8f)
        return out
    }

    fun renderPlaceholderAmbient(
        targetW: Int = 720,
        targetH: Int = 340,
        cornerPx: Float = 44f
    ): Bitmap {
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, targetW.toFloat(), targetH.toFloat())
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, targetW.toFloat(), targetH.toFloat(),
                intArrayOf(0xFF282018.toInt(), 0xFF191511.toInt(), 0xFF120F0C.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, cornerPx, cornerPx, bg)
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                targetW * 0.22f, targetH * 0.2f, targetW * 0.55f,
                intArrayOf(0x2BE9B872, 0x00E9B872),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, cornerPx, cornerPx, glow)
        drawHairlineStroke(canvas, rect, cornerPx, 0x33E9B872, 1.8f)
        return out
    }

    fun renderPlaceholderPoster(
        targetW: Int,
        targetH: Int,
        cornerPx: Float
    ): Bitmap {
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, targetW.toFloat(), targetH.toFloat())
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, targetH.toFloat(),
                intArrayOf(0xFF3A2E20.toInt(), 0xFF181410.toInt()),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, cornerPx, cornerPx, bg)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E9B872")
            textSize = (targetW * 0.19f).coerceAtLeast(16f)
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        canvas.drawText("掌灯", targetW / 2f, targetH / 2f + textPaint.textSize * 0.32f, textPaint)
        drawHairlineStroke(canvas, rect, cornerPx, 0x29E9B872, 1.4f)
        return out
    }

    private fun centerCrop(
        src: Bitmap,
        targetW: Int,
        targetH: Int,
        verticalBias: Float
    ): Bitmap {
        val scale = maxOf(targetW.toFloat() / src.width, targetH.toFloat() / src.height)
        val scaledW = (src.width * scale).toInt().coerceAtLeast(targetW)
        val scaledH = (src.height * scale).toInt().coerceAtLeast(targetH)
        val scaled = if (scaledW != src.width || scaledH != src.height) {
            Bitmap.createScaledBitmap(src, scaledW, scaledH, true)
        } else {
            src
        }
        val x = ((scaledW - targetW) / 2).coerceIn(0, (scaledW - targetW).coerceAtLeast(0))
        val y = ((scaledH - targetH) * verticalBias).toInt().coerceIn(0, (scaledH - targetH).coerceAtLeast(0))
        val cropped = Bitmap.createBitmap(scaled, x, y, targetW, targetH)
        if (scaled !== src && scaled !== cropped) scaled.recycle()
        return cropped
    }

    private fun drawHairlineStroke(
        canvas: Canvas,
        rect: RectF,
        cornerPx: Float,
        color: Int,
        strokeWidth: Float
    ) {
        val inset = strokeWidth / 2f
        val strokeRect = RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.strokeWidth = strokeWidth
            this.color = color
        }
        canvas.drawRoundRect(strokeRect, cornerPx, cornerPx, strokePaint)
    }

    private fun boxBlur(src: Bitmap, radius: Int): Bitmap {
        val w = src.width
        val h = src.height
        val pix = IntArray(w * h)
        val tmp = IntArray(w * h)
        src.getPixels(pix, 0, w, 0, 0, w, h)
        val window = radius * 2 + 1

        // 2 passes for smooth Gaussian-like ambient blur
        repeat(2) {
            // Horizontal pass
            for (y in 0 until h) {
                val rowOff = y * w
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (i in -radius..radius) {
                    val c = pix[rowOff + i.coerceIn(0, w - 1)]
                    rSum += (c shr 16) and 0xFF
                    gSum += (c shr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (x in 0 until w) {
                    tmp[rowOff + x] = (0xFF shl 24) or ((rSum / window) shl 16) or ((gSum / window) shl 8) or (bSum / window)
                    val outIdx = rowOff + (x - radius).coerceIn(0, w - 1)
                    val inIdx = rowOff + (x + radius + 1).coerceIn(0, w - 1)
                    val cOut = pix[outIdx]
                    val cIn = pix[inIdx]
                    rSum += ((cIn shr 16) and 0xFF) - ((cOut shr 16) and 0xFF)
                    gSum += ((cIn shr 8) and 0xFF) - ((cOut shr 8) and 0xFF)
                    bSum += (cIn and 0xFF) - (cOut and 0xFF)
                }
            }
            // Vertical pass
            for (x in 0 until w) {
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (i in -radius..radius) {
                    val c = tmp[i.coerceIn(0, h - 1) * w + x]
                    rSum += (c shr 16) and 0xFF
                    gSum += (c shr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (y in 0 until h) {
                    pix[y * w + x] = (0xFF shl 24) or ((rSum / window) shl 16) or ((gSum / window) shl 8) or (bSum / window)
                    val outIdx = (y - radius).coerceIn(0, h - 1) * w + x
                    val inIdx = (y + radius + 1).coerceIn(0, h - 1) * w + x
                    val cOut = tmp[outIdx]
                    val cIn = tmp[inIdx]
                    rSum += ((cIn shr 16) and 0xFF) - ((cOut shr 16) and 0xFF)
                    gSum += ((cIn shr 8) and 0xFF) - ((cOut shr 8) and 0xFF)
                    bSum += (cIn and 0xFF) - (cOut and 0xFF)
                }
            }
        }
        return Bitmap.createBitmap(pix, w, h, Bitmap.Config.ARGB_8888)
    }
}
