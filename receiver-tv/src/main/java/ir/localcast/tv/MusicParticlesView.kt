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

    private companion object {
        // Mean waveform deviation below this counts as silence
        const val SILENCE_LEVEL = 0.012f
    }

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
    private var energy = 0f
    private var visualEnergy = 0f
    private var recentPeak = 0f
    private var lastCaptureMs = 0L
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
        var created: Visualizer? = null
        try {
            val v = Visualizer(sessionId)
            created = v
            v.captureSize = Visualizer.getCaptureSizeRange()[0].coerceAtLeast(128)
            // Keep the real loudness, so quiet parts are not amplified
            v.scalingMode = Visualizer.SCALING_MODE_AS_PLAYED
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(
                    visualizer: Visualizer?,
                    waveform: ByteArray?,
                    samplingRate: Int
                ) {
                    if (waveform == null || waveform.isEmpty()) return
                    onLevel(measureLevel(waveform))
                }

                override fun onFftDataCapture(
                    visualizer: Visualizer?,
                    fft: ByteArray?,
                    samplingRate: Int
                ) {
                    // Unused
                }
            }, Visualizer.getMaxCaptureRate(), true, false)
            v.enabled = true
            visualizer = v
            // Remember the session only on success, so a later permission grant can retry
            attachedSessionId = sessionId
        } catch (_: Throwable) {
            try { created?.release() } catch (_: Throwable) {}
            visualizer = null
        }
    }

    private fun measureLevel(waveform: ByteArray): Float {
        var sum = 0f
        for (b in waveform) sum += abs((b.toInt() and 0xFF) - 128) / 128f
        return sum / waveform.size
    }

    private fun onLevel(raw: Float) {
        lastCaptureMs = System.currentTimeMillis()
        if (raw < SILENCE_LEVEL) {
            energy = 0f
        } else {
            // Relative to the recent peak, so low-volume songs still move
            recentPeak = maxOf(raw, recentPeak * 0.99f)
            val level = (raw / maxOf(recentPeak, 0.06f)).coerceIn(0f, 1f)
            energy = level * level * 1.4f
            if (level > 0.82f) {
                directionAngle += if (rng.nextBoolean()) 0.16f else -0.16f
            }
        }
        if (energy > 0f && effectEnabled) invalidate()
    }

    fun releaseVisualizer() {
        attachedSessionId = -1
        try {
            visualizer?.enabled = false
            visualizer?.release()
        } catch (_: Throwable) {
        }
        visualizer = null
        energy = 0f
        recentPeak = 0f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!effectEnabled) return

        val now = System.currentTimeMillis()
        val dt = if (lastFrameMs == 0L) 0.02f else ((now - lastFrameMs) / 1000f).coerceIn(0.008f, 0.05f)
        lastFrameMs = now

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // No audio data (silence, pause or no Visualizer) means no movement
        val fresh = now - lastCaptureMs < 250L
        val target = if (playing && fresh) energy else 0f
        val lerp = if (target > visualEnergy) 0.65f else 0.40f
        visualEnergy += (target - visualEnergy) * lerp
        if (target == 0f && visualEnergy < 0.03f) visualEnergy = 0f

        val beatNorm = visualEnergy.coerceIn(0f, 1f)
        ambientClock += dt * visualEnergy

        val speedMult = visualEnergy * 3.6f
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

            val shimmer = 0.78f + 0.22f * sin(ambientClock * 4f + p.phase)
            val a = (p.alpha * (0.22f + 0.78f * beatNorm) * shimmer).toInt().coerceIn(24, 255)
            paint.color = Color.argb(a, acR, acG, acB)
            canvas.drawCircle(p.x, p.y, p.radius * (0.9f + beatNorm * 0.9f), paint)
        }

        // Redraw only while something is moving; the next audio capture wakes it again
        if (visualEnergy > 0f) postInvalidateDelayed(21L)
    }

    override fun onDetachedFromWindow() {
        releaseVisualizer()
        super.onDetachedFromWindow()
    }
}
