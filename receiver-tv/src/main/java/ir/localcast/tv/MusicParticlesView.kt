package ir.localcast.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.audiofx.Visualizer
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Ultra-lightweight floating particle overlay for the TV Music Player.
 * Keeps allocation at zero inside onDraw and stays gentle on low-RAM Android TV 11.
 */
class MusicParticlesView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private class Particle {
        var x = 0f
        var y = 0f
        var vx = 0f
        var vy = 0f
        var radius = 2f
        var alpha = 120
        var phase = 0f
    }

    private val particleCount = 38
    private val particles = Array(particleCount) { Particle() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rng = Random(42)

    private var accentColor = Color.parseColor("#FFFFFF")
    private var effectEnabled = true
    private var playing = false
    private var lastFrameMs = 0L
    private var energy = 0.25f
    private var visualEnergy = 0.25f
    private var directionAngle = -0.35f
    private var ambientClock = 0f

    private var visualizer: Visualizer? = null
    private var attachedSessionId = -1

    init {
        setWillNotDraw(false)
        seedParticles(1280f, 720f)
    }

    private fun seedParticles(w: Float, h: Float) {
        val safeW = if (w > 10f) w else 1280f
        val safeH = if (h > 10f) h else 720f
        for (p in particles) {
            p.x = rng.nextFloat() * safeW
            p.y = rng.nextFloat() * safeH
            p.vx = (rng.nextFloat() - 0.5f) * 16f
            p.vy = -8f - rng.nextFloat() * 18f
            p.radius = 0.85f + rng.nextFloat() * 1.15f
            p.alpha = 185 + rng.nextInt(70)
            p.phase = rng.nextFloat() * 6.283f
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) seedParticles(w.toFloat(), h.toFloat())
    }

    fun setEffectEnabled(enabled: Boolean) {
        effectEnabled = enabled
        visibility = if (enabled) VISIBLE else GONE
        if (enabled) {
            lastFrameMs = System.currentTimeMillis()
            invalidate()
        } else {
            releaseVisualizer()
        }
    }

    fun setPlaying(isPlaying: Boolean) {
        playing = isPlaying
        if (effectEnabled && visibility == VISIBLE) {
            lastFrameMs = System.currentTimeMillis()
            invalidate()
        }
    }

    fun setAccentColor(color: Int) {
        // Blend lightly toward white so particles feel soft and luminous
        val r = ((Color.red(color) * 0.45f) + 255f * 0.55f).toInt().coerceIn(0, 255)
        val g = ((Color.green(color) * 0.45f) + 255f * 0.55f).toInt().coerceIn(0, 255)
        val b = ((Color.blue(color) * 0.45f) + 255f * 0.55f).toInt().coerceIn(0, 255)
        accentColor = Color.rgb(r, g, b)
        if (effectEnabled && visibility == VISIBLE) invalidate()
    }

    fun attachAudioSession(sessionId: Int) {
        if (!effectEnabled || sessionId <= 0 || sessionId == attachedSessionId) return
        releaseVisualizer()
        attachedSessionId = sessionId
        try {
            val v = Visualizer(sessionId)
            val range = Visualizer.getCaptureSizeRange()
            v.captureSize = range[0].coerceAtLeast(128)
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(
                    visualizer: Visualizer?,
                    waveform: ByteArray?,
                    samplingRate: Int
                ) {
                    if (waveform == null || waveform.isEmpty()) return
                    var sum = 0f
                    val step = (waveform.size / 32).coerceAtLeast(1)
                    var count = 0
                    var i = 0
                    while (i < waveform.size) {
                        val vNorm = abs((waveform[i].toInt() and 0xFF) - 128) / 128f
                        sum += vNorm
                        count++
                        i += step
                    }
                    val raw = if (count > 0) (sum / count).coerceIn(0f, 1f) else 0.1f
                    val boosted = (raw * 3.1f).coerceIn(0f, 1.6f)
                    energy = energy * 0.58f + boosted * 0.42f
                    if (raw > 0.24f) {
                        directionAngle += (if ((ambientClock.toInt() % 2) == 0) 0.13f else -0.13f)
                    }
                }

                override fun onFftDataCapture(
                    visualizer: Visualizer?,
                    fft: ByteArray?,
                    samplingRate: Int
                ) {
                    // Unused — waveform capture keeps CPU minimal on Android TV
                }
            }, Visualizer.getMaxCaptureRate() / 2, true, false)
            v.enabled = true
            visualizer = v
        } catch (_: Throwable) {
            // Gracefully fall back to smooth ambient rhythm drift if TV blocks Visualizer
            visualizer = null
        }
    }

    fun releaseVisualizer() {
        attachedSessionId = -1
        try {
            visualizer?.enabled = false
            visualizer?.release()
        } catch (_: Throwable) {
        }
        visualizer = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!effectEnabled) return

        val now = System.currentTimeMillis()
        val dt = if (lastFrameMs == 0L) 0.032f else ((now - lastFrameMs) / 1000f).coerceIn(0.008f, 0.08f)
        lastFrameMs = now

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        ambientClock += dt * (if (playing) 1.0f else 0.22f)

        // Smooth ambient pulse fallback when real Visualizer is unavailable
        if (visualizer == null) {
            val targetEnergy = if (playing) {
                0.26f + 0.62f * abs(sin(ambientClock * 2.4f)) * abs(cos(ambientClock * 0.85f))
            } else 0.10f
            energy = energy * 0.75f + targetEnergy * 0.25f
            directionAngle = -0.35f + sin(ambientClock * 0.35f) * 0.55f
        }

        // Fast attack on beats, smooth fade on quiet moments
        val targetVis = energy.coerceIn(0f, 1.5f)
        val lerp = if (targetVis > visualEnergy) 0.62f else 0.22f
        visualEnergy += (targetVis - visualEnergy) * lerp
        val beatNorm = (visualEnergy / 1.0f).coerceIn(0f, 1f)
        val playFade = if (playing) 1f else 0.35f

        val speedMult = (0.38f + visualEnergy * 2.85f) * (if (playing) 1f else 0.28f)
        val driftX = sin(directionAngle) * 18f * speedMult
        val driftY = -cos(directionAngle) * 14f * speedMult
        val acR = Color.red(accentColor)
        val acG = Color.green(accentColor)
        val acB = Color.blue(accentColor)

        for (p in particles) {
            p.x += (p.vx * speedMult + driftX) * dt
            p.y += (p.vy * speedMult + driftY) * dt

            if (p.x < -12f) p.x = w + 12f
            if (p.x > w + 12f) p.x = -12f
            if (p.y < -12f) p.y = h + 12f
            if (p.y > h + 12f) p.y = -12f

            // Subtle per-particle shimmer combined with strong rhythm-driven opacity
            val shimmer = 0.78f + 0.22f * sin(ambientClock * 2.6f + p.phase)
            val rhythmAlphaFactor = (0.18f + 0.82f * beatNorm) * playFade
            val a = (p.alpha * rhythmAlphaFactor * shimmer).toInt().coerceIn(24, 255)
            paint.color = Color.argb(a, acR, acG, acB)
            canvas.drawCircle(p.x, p.y, p.radius * (0.82f + beatNorm * 0.62f), paint)
        }

        postInvalidateDelayed(21L) // ~47 fps cap
    }

    override fun onDetachedFromWindow() {
        releaseVisualizer()
        super.onDetachedFromWindow()
    }
}
