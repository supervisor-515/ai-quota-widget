package com.quotapulse.app.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.quotapulse.app.R
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Light / dark ink set for B-style widgets. */
data class WidgetPalette(
    val dark: Boolean,
    val alpha: Int = 255,
    val background: Int,
    val text: Int,
    val muted: Int,
    val track: Int,
    val fill: Int,
    val fillWeekly: Int,
    val alert: Int,
    val alertDot: Int,
    val none: Int
) {
    companion object {
        fun of(dark: Boolean) = if (dark) {
            WidgetPalette(
                dark = true,
                background = R.drawable.widget_bg_dark,
                text = 0xFFF2F2F2.toInt(),
                muted = 0xFF9A9A9A.toInt(),
                track = 0xFF2E2E2E.toInt(),
                fill = 0xFFF2F2F2.toInt(),
                fillWeekly = 0xFF8A8A8A.toInt(),
                alert = 0xFFFF3B42.toInt(),
                alertDot = 0xFFFF3B42.toInt(),
                none = 0xFF444444.toInt()
            )
        } else {
            WidgetPalette(
                dark = false,
                background = R.drawable.widget_bg_light,
                text = 0xFF111111.toInt(),
                muted = 0xFF555555.toInt(),
                track = 0xFFC4C4C4.toInt(),
                fill = 0xFF111111.toInt(),
                fillWeekly = 0xFF555555.toInt(),
                alert = 0xFFB5121B.toInt(),
                alertDot = 0xFFD11A24.toInt(),
                none = 0xFFBDBDBD.toInt()
            )
        }
    }
}

/**
 * Renders dot-matrix numbers (Doto) and dot bars as bitmaps so RemoteViews look identical
 * on every launcher (custom fonts and drawn shapes are not reliable in RemoteViews).
 */
object WidgetBarRenderer {

    private var dotoTypeface: Typeface? = null

    private fun doto(context: Context): Typeface =
        dotoTypeface ?: (ResourcesCompat.getFont(context, R.font.doto_black) ?: Typeface.MONOSPACE)
            .also { dotoTypeface = it }

    fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)

    /** Dot-matrix number bitmap, [heightDp] tall. */
    fun renderNumber(context: Context, text: String, heightDp: Float, color: Int): Bitmap {
        val h = dp(context, heightDp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = doto(context)
            this.color = color
            textSize = h.toFloat()
        }
        // Size so that a digit's ink height equals the bitmap height.
        val ref = Rect()
        paint.getTextBounds("8", 0, 1, ref)
        if (ref.height() > 0) paint.textSize = paint.textSize * h / ref.height()
        paint.getTextBounds("8", 0, 1, ref)
        val width = ceil(paint.measureText(text)).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawText(text, 0f, -ref.top.toFloat(), paint)
        return bitmap
    }

    /** A row of dots spanning [widthDp]; the first [fraction] of them is filled. */
    fun renderDots(
        context: Context,
        widthDp: Float,
        pitchDp: Float,
        fraction: Float?,
        fill: Int,
        track: Int
    ): Bitmap {
        val w = dp(context, widthDp)
        val pitch = dp(context, pitchDp).toFloat()
        val h = pitch.roundToInt()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val count = floor(w / pitch).toInt().coerceAtLeast(1)
        val filled = ((fraction ?: 0f).coerceIn(0f, 1f) * count).roundToInt()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = pitch * 0.3f
        for (i in 0 until count) {
            paint.color = if (i < filled) fill else track
            canvas.drawCircle(pitch * i + pitch / 2f, h / 2f, r, paint)
        }
        return bitmap
    }
}
