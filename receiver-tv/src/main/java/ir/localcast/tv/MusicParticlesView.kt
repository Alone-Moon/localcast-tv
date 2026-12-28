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
import kotlin.math.hypot
import kotlin.math.exp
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
        // Only a practically flat waveform counts as silence, so quiet passages keep moving
        const val SILENCE_LEVEL = 0.0012f
        const val SILENT_CAPTURES = 5
        // Speed the particles always have while there is sound
        const val BASE_SPEED = 0.9f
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
    private var bassAverage = 0f
    private var bassRisePeak = 0f
    private var pulse = 0f
    private var tempo = 0f // builds up while beats come quickly
    private var lastBeatMs = 0L
    private var motion = 0f // 0 = frozen, 1 = moving
    private var silentCaptures = 0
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
            v.captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtMost(1024)
            // Keep the real loudness, so quiet parts are not amplified
            v.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED)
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
                    if (fft != null) onBass(measureBass(fft, samplingRate))
                }
            }, Visualizer.getMaxCaptureRate(), true, true)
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
            // A short gap between two beats is not silence
            if (silentCaptures < SILENT_CAPTURES) silentCaptures++
            if (silentCaptures >= SILENT_CAPTURES) {
                energy = 0f
                pulse = 0f
                tempo = 0f
            }
        } else {
            silentCaptures = 0
            recentPeak = maxOf(raw, recentPeak * 0.985f)
            val level = (raw / maxOf(recentPeak, 0.02f)).coerceIn(0f, 1f)
            energy = level * level
            if (effectEnabled) invalidate()
        }
    }

    /** Strength of the low frequencies (kick and bass), about 40 to 200 Hz. */
    private fun measureBass(fft: ByteArray, samplingRateMilliHz: Int): Float {
        val binHz = samplingRateMilliHz / 1000f / fft.size
        if (binHz <= 0f) return 0f
        val last = (200f / binHz).toInt().coerceIn(1, fft.size / 2 - 1)
        var sum = 0f
        for (k in 1..last) sum += hypot(fft[2 * k].toFloat(), fft[2 * k + 1].toFloat())
        return sum / last
    }

    private fun onBass(bass: Float) {
        val rise = (bass - bassAverage).coerceAtLeast(0f)
        bassRisePeak = maxOf(rise, bassRisePeak * 0.97f)
        bassAverage = bassAverage * 0.65f + bass * 0.35f
        if (silentCaptures > 0) return
        val hit = rise / maxOf(bassRisePeak, 6f)
        if (hit > 0.18f) {
            pulse = maxOf(pulse, hit)
            val now = System.currentTimeMillis()
            if (now - lastBeatMs > 120L) {
                tempo = (tempo + 0.2f * (0.5f + hit)).coerceAtMost(1f)
                lastBeatMs = now
            }
            if (hit > 0.7f) directionAngle += if (rng.nextBoolean()) 0.3f else -0.3f
            if (effectEnabled) invalidate()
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
        energy = 0f
        pulse = 0f
        tempo = 0f
        recentPeak = 0f
        bassAverage = 0f
        bassRisePeak = 0f
        silentCaptures = 0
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

        // Always moving while playing; only real silence or pause freezes the particles.
        // Without a Visualizer (permission refused) they keep the base speed.
        val silent = silentCaptures >= SILENT_CAPTURES
        val moving = playing && !silent
        motion += ((if (moving) 1f else 0f) - motion) * 0.25f
        if (!moving && motion < 0.03f) motion = 0f

        val fresh = now - lastCaptureMs < 300L
        val target = if (moving && fresh) energy else 0f
        val lerp = if (target > visualEnergy) 0.6f else 0.2f
        visualEnergy += (target - visualEnergy) * lerp
        // Each beat hits at once and fades quickly; the tempo fades slowly
        pulse = if (moving && pulse > 0.02f) pulse * exp(-dt * 6f) else 0f
        tempo *= exp(-dt * 0.7f)

        // 0 = calm music, 1 = fast and strong
        val intensity = (visualEnergy * 0.3f + tempo * 0.5f + pulse * 0.7f).coerceIn(0f, 1f)
        val speedMult = motion * (BASE_SPEED + visualEnergy * 1.2f + tempo * 2.8f + pulse * 4.5f)
        ambientClock += dt * speedMult * 0.4f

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
            // Calm is see-through, a fast rhythm is nearly solid
            val a = (p.alpha * (0.3f + 0.8f * intensity) * shimmer).toInt().coerceIn(24, 255)
            paint.color = Color.argb(a, acR, acG, acB)
            canvas.drawCircle(p.x, p.y, p.radius * (0.95f + intensity * 0.45f + pulse * 1.1f), paint)
        }

        // Stop redrawing once frozen; sound or play wakes it again
        if (moving || motion > 0f) postInvalidateDelayed(16L)
    }

    override fun onDetachedFromWindow() {
        releaseVisualizer()
        super.onDetachedFromWindow()
    }
}
