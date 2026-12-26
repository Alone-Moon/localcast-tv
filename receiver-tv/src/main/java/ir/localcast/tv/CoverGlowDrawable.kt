package ir.localcast.tv

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/** Soft light around the square cover: fades to nothing, with no visible edge. */
class CoverGlowDrawable(private val color: Int, private val density: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        val reach = 72f * density
        val step = 2f * density
        val corner = 14f * density
        val cover = RectF(bounds).apply { inset(reach, reach) }
        if (cover.isEmpty) return

        // Solid light under the cover edge (still visible when the cover shrinks on pause)
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(MAX_ALPHA)
        canvas.drawRoundRect(cover, corner, corner, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = step
        val rings = (reach / step).toInt()
        for (i in 0 until rings) {
            val grow = i * step + step / 2f
            val fade = 1f - grow / reach
            paint.color = withAlpha((MAX_ALPHA * fade * fade).toInt())
            rect.set(cover)
            rect.inset(-grow, -grow)
            canvas.drawRoundRect(rect, corner + grow, corner + grow, paint)
        }
    }

    private fun withAlpha(a: Int): Int =
        Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private companion object {
        const val MAX_ALPHA = 190
    }
}
