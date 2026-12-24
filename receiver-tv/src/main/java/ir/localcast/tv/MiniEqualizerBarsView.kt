package ir.localcast.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * Minimal 6-bar animated indicator beside the song subtitle.
 * Lightweight, zero allocation inside onDraw, safe on low-RAM Android TV.
 */
class MiniEqualizerBarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val barCount = 6
    private val phases = floatArrayOf(0.0f, 1.1f, 2.3f, 0.7f, 1.9f, 2.9f)
    private val speeds = floatArrayOf(4.2f, 5.4f, 3.8f, 5.0f, 4.5f, 3.5f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(220, 255, 255, 255)
    }
    private val rect = RectF()
    private var playing = false
    private var clock = 0f
    private var lastMs = 0L

    fun setPlaying(isPlaying: Boolean) {
        if (playing != isPlaying) {
            playing = isPlaying
            lastMs = System.currentTimeMillis()
            invalidate()
        }
    }

    fun setBarColor(color: Int) {
        paint.color = Color.argb(225, Color.red(color), Color.green(color), Color.blue(color))
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = System.currentTimeMillis()
        val dt = if (lastMs == 0L) 0.04f else ((now - lastMs) / 1000f).coerceIn(0.01f, 0.09f)
        lastMs = now
        if (playing) clock += dt

        val gap = w * 0.09f
        val barW = ((w - gap * (barCount - 1)) / barCount).coerceAtLeast(2f)
        val radius = barW * 0.5f

        for (i in 0 until barCount) {
            val frac = if (playing) {
                0.24f + 0.72f * abs(sin(clock * speeds[i] + phases[i]))
            } else {
                0.18f
            }
            val barH = (h * frac).coerceAtLeast(barW)
            val left = i * (barW + gap)
            val top = h - barH
            rect.set(left, top, left + barW, h)
            canvas.drawRoundRect(rect, radius, radius, paint)
        }

        if (playing) {
            postInvalidateDelayed(42L) // ~24 fps keeps TV super smooth & light
        }
    }
}
