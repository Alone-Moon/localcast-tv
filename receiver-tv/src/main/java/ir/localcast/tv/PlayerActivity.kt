package ir.localcast.tv

import android.graphics.Color
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

@Suppress("UnsafeOptInUsageError")
class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SERVER_ADDRESS = "server_address"
        const val EXTRA_CACHE_MB = "cache_mb"
        private const val SEEK_STEP_MS = 10_000L
        private const val RAM_BUFFER_BYTES = 24 * 1024 * 1024 // Strict 24 MB RAM cap
        private const val SAVE_INTERVAL_MS = 5_000L
        private const val PREFS_POSITIONS = "localcast_positions"
        private const val PREFS_UI = "localcast_tv"
        private val SUB_SIZES = floatArrayOf(18f, 22f, 28f)
        private val SUB_LABELS = arrayOf("کوچک", "متوسط", "بزرگ")
        private val EQ_NAMES = arrayOf("عادی", "دیالوگ واضح", "سینما", "موزیک", "تقویت بیس")
    }

    private lateinit var playerView: PlayerView
    private lateinit var layoutMusicMode: LinearLayout
    private lateinit var tvMusicTitle: TextView
    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvTopBadge: TextView
    private lateinit var tvCenterHud: TextView

    private var player: ExoPlayer? = null
    private var equalizer: Equalizer? = null
    private var simpleCache: SimpleCache? = null
    private var streamCacheDir: File? = null
    private var currentVideoId: String = "default"
    private var currentTitle: String = "LocalCast"
    private var currentCacheMb: Int = 100
    private var subSizeIndex: Int = 1
    private var eqPresetIndex: Int = 0

    private val handler = Handler(Looper.getMainLooper())
    private val hideHudRunnable = Runnable {
        tvCenterHud.animate().alpha(0f).setDuration(200).withEndAction {
            tvCenterHud.visibility = View.GONE
            tvCenterHud.alpha = 1f
        }.start()
    }
    private val savePositionRunnable = object : Runnable {
        override fun run() {
            saveCurrentPosition()
            handler.postDelayed(this, SAVE_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        playerView = findViewById(R.id.playerView)
        layoutMusicMode = findViewById(R.id.layoutMusicMode)
        tvMusicTitle = findViewById(R.id.tvMusicTitle)
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvTopBadge = findViewById(R.id.tvTopBadge)
        tvCenterHud = findViewById(R.id.tvCenterHud)

        val prefs = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
        subSizeIndex = prefs.getInt("sub_size_idx", 1).coerceIn(0, 2)
        eqPresetIndex = prefs.getInt("eq_preset_idx", 0).coerceIn(0, EQ_NAMES.lastIndex)
        applySubtitleStyle()

        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            tvTopBadge.visibility = visibility
        })

        val serverAddress = intent.getStringExtra(EXTRA_SERVER_ADDRESS) ?: run {
            finish()
            return
        }
        currentCacheMb = intent.getIntExtra(EXTRA_CACHE_MB, 100)

        showStatus("در حال اتصال به $serverAddress ...")
        fetchStatusAndStart(serverAddress, currentCacheMb)
    }

    private fun applySubtitleStyle() {
        playerView.subtitleView?.apply {
            setApplyEmbeddedStyles(true)
            setStyle(
                CaptionStyleCompat(
                    Color.WHITE,
                    Color.parseColor("#99000000"),
                    Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                    Color.BLACK,
                    null
                )
            )
            setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, SUB_SIZES[subSizeIndex])
        }
    }

    private fun updateTopBadge() {
        val cacheLabel = if (currentCacheMb == 0) "رم" else "کش ${currentCacheMb}MB"
        tvTopBadge.text = "$currentTitle  •  $cacheLabel  •  صدا: ${EQ_NAMES[eqPresetIndex]}"
    }

    private fun cycleSubtitleSize() {
        subSizeIndex = (subSizeIndex + 1) % SUB_SIZES.size
        getSharedPreferences(PREFS_UI, MODE_PRIVATE)
            .edit()
            .putInt("sub_size_idx", subSizeIndex)
            .apply()
        applySubtitleStyle()
        showHud("زیرنویس: ${SUB_LABELS[subSizeIndex]}")
    }

    private fun cycleEqualizerPreset() {
        eqPresetIndex = (eqPresetIndex + 1) % EQ_NAMES.size
        getSharedPreferences(PREFS_UI, MODE_PRIVATE)
            .edit()
            .putInt("eq_preset_idx", eqPresetIndex)
            .apply()
        applyEqualizerPreset()
        updateTopBadge()
        showHud("اکولایزر: ${EQ_NAMES[eqPresetIndex]}")
    }

    private fun initEqualizer(audioSessionId: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId <= 0) return
        try {
            equalizer?.release()
            equalizer = Equalizer(0, audioSessionId).apply {
                enabled = true
            }
            applyEqualizerPreset()
        } catch (_: Exception) {
            // Some budget TV firmwares don't expose AudioFX Equalizer safely
            equalizer = null
        }
    }

    /**
     * Maps presets onto whatever frequency bands the TV hardware exposes.
     * Index: 0=Flat, 1=Dialogue, 2=Cinema, 3=Music, 4=Bass Boost
     */
    private fun applyEqualizerPreset() {
        val eq = equalizer ?: return
        try {
            val range = eq.bandLevelRange
            val min = range[0].toInt()
            val max = range[1].toInt()
            val bands = eq.numberOfBands.toInt()
            for (b in 0 until bands) {
                val centerFreqHz = eq.getCenterFreq(b.toShort()) / 1000
                val ratio = when (eqPresetIndex) {
                    1 -> when { // Clear Dialogue
                        centerFreqHz < 250 -> -0.25f
                        centerFreqHz in 800..4000 -> 0.55f
                        else -> 0.1f
                    }
                    2 -> when { // Cinema
                        centerFreqHz < 160 -> 0.45f
                        centerFreqHz in 250..1000 -> -0.05f
                        centerFreqHz > 4000 -> 0.35f
                        else -> 0.1f
                    }
                    3 -> when { // Music (balanced V)
                        centerFreqHz < 180 -> 0.35f
                        centerFreqHz in 500..2000 -> -0.15f
                        centerFreqHz > 5000 -> 0.40f
                        else -> 0.05f
                    }
                    4 -> when { // Bass Boost
                        centerFreqHz < 150 -> 0.70f
                        centerFreqHz in 150..350 -> 0.35f
                        else -> 0.0f
                    }
                    else -> 0.0f // Flat
                }
                val level = if (ratio >= 0f) {
                    (ratio * max).toInt()
                } else {
                    (-ratio * min).toInt()
                }.coerceIn(min, max)
                eq.setBandLevel(b.toShort(), level.toShort())
            }
        } catch (_: Exception) {}
    }

    private fun fetchStatusAndStart(serverAddress: String, cacheMb: Int) {
        Thread {
            var videoId = "default"
            var hasSubtitle = false
            var subtitleMime = "application/x-subrip"
            var title = "LocalCast"
            var isAudio = false
            try {
                val url = URL("http://$serverAddress/status")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    videoId = json.optString("videoId", "default")
                    hasSubtitle = json.optBoolean("hasSubtitle", false)
                    subtitleMime = json.optString("subtitleMimeType", "application/x-subrip")
                    title = json.optString("title", "LocalCast")
                    isAudio = json.optBoolean("isAudio", false)
                }
                conn.disconnect()
            } catch (_: Exception) {}

            runOnUiThread {
                initPlayer(serverAddress, cacheMb, videoId, hasSubtitle, subtitleMime, title, isAudio)
            }
        }.start()
    }

    private fun initPlayer(
        serverAddress: String,
        cacheMb: Int,
        videoId: String,
        hasSubtitle: Boolean,
        subtitleMime: String,
        title: String,
        isAudio: Boolean
    ) {
        currentVideoId = videoId
        currentTitle = title
        updateTopBadge()

        if (isAudio) {
            tvMusicTitle.text = title
            layoutMusicMode.visibility = View.VISIBLE
            playerView.bringToFront()
            tvTopBadge.bringToFront()
            tvCenterHud.bringToFront()
            tvOverlayStatus.bringToFront()
            playerView.setShutterBackgroundColor(Color.TRANSPARENT)
        } else {
            layoutMusicMode.visibility = View.GONE
        }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(10_000, 25_000, 2_500, 5_000)
            .setTargetBufferBytes(RAM_BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)

        val dataSourceFactory = if (cacheMb > 0) {
            streamCacheDir = File(applicationContext.cacheDir, "localcast_stream_cache")
            try {
                streamCacheDir?.deleteRecursively()
            } catch (_: Exception) {}
            streamCacheDir?.mkdirs()

            val evictor = LeastRecentlyUsedCacheEvictor(cacheMb.toLong() * 1024L * 1024L)
            val dbProvider = StandaloneDatabaseProvider(this)
            simpleCache = SimpleCache(streamCacheDir!!, evictor, dbProvider)

            CacheDataSource.Factory()
                .setCache(simpleCache!!)
                .setUpstreamDataSourceFactory(httpFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else {
            httpFactory
        }

        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

        player = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()

        playerView.player = player

        val mediaItemBuilder = MediaItem.Builder()
            .setUri(Uri.parse("http://$serverAddress/video?id=$videoId"))

        if (hasSubtitle && !isAudio) {
            val subConfig = MediaItem.SubtitleConfiguration.Builder(
                Uri.parse("http://$serverAddress/subtitle?id=$videoId")
            )
                .setMimeType(subtitleMime)
                .setLanguage("fa")
                .setLabel("زیرنویس")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            mediaItemBuilder.setSubtitleConfigurations(listOf(subConfig))
        }

        player?.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> hideStatus()
                    Player.STATE_BUFFERING -> showStatus("در حال بافر کردن...")
                    Player.STATE_ENDED -> {
                        clearSavedPosition(currentVideoId)
                        showStatus("پخش به پایان رسید")
                    }
                    Player.STATE_IDLE -> {}
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                initEqualizer(audioSessionId)
            }

            override fun onPlayerError(error: PlaybackException) {
                showStatus("خطا در پخش: ${error.errorCodeName}")
            }
        })

        player?.setMediaItem(mediaItemBuilder.build())

        val savedPos = getSavedPosition(videoId)
        if (savedPos > 10_000L && !isAudio) {
            player?.seekTo(savedPos)
            showHud("ادامه از محل قبلی")
        }

        player?.prepare()
        player?.playWhenReady = true
        showStatus("در حال آماده‌سازی $title ...")
        handler.postDelayed(savePositionRunnable, SAVE_INTERVAL_MS)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val p = player
            if (p != null) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        p.seekTo((p.currentPosition + SEEK_STEP_MS).coerceAtLeast(0L))
                        showHud("۱۰ ثانیه جلو ⏩")
                        playerView.showController()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        p.seekTo((p.currentPosition - SEEK_STEP_MS).coerceAtLeast(0L))
                        showHud("⏪ ۱۰ ثانیه عقب")
                        playerView.showController()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (!playerView.isControllerFullyVisible) {
                            cycleSubtitleSize()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (!playerView.isControllerFullyVisible) {
                            cycleEqualizerPreset()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (!playerView.isControllerFullyVisible) {
                            if (p.isPlaying) {
                                p.pause()
                                showHud("⏸ توقف")
                            } else {
                                p.play()
                                showHud("▶ ادامه")
                            }
                            playerView.showController()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (p.isPlaying) {
                            p.pause()
                            showHud("⏸ توقف")
                        } else {
                            p.play()
                            showHud("▶ ادامه")
                        }
                        playerView.showController()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun showHud(msg: String) {
        handler.removeCallbacks(hideHudRunnable)
        tvCenterHud.text = msg
        tvCenterHud.alpha = 1f
        tvCenterHud.visibility = View.VISIBLE
        handler.postDelayed(hideHudRunnable, 1100L)
    }

    private fun saveCurrentPosition() {
        val p = player ?: return
        if (p.currentPosition > 10_000L && currentVideoId != "default") {
            getSharedPreferences(PREFS_POSITIONS, MODE_PRIVATE)
                .edit()
                .putLong(currentVideoId, p.currentPosition)
                .apply()
        }
    }

    private fun getSavedPosition(videoId: String): Long {
        if (videoId == "default") return 0L
        return getSharedPreferences(PREFS_POSITIONS, MODE_PRIVATE).getLong(videoId, 0L)
    }

    private fun clearSavedPosition(videoId: String) {
        if (videoId == "default") return
        getSharedPreferences(PREFS_POSITIONS, MODE_PRIVATE)
            .edit()
            .remove(videoId)
            .apply()
    }

    private fun showStatus(msg: String) {
        tvOverlayStatus.text = msg
        tvOverlayStatus.visibility = View.VISIBLE
    }

    private fun hideStatus() {
        tvOverlayStatus.visibility = View.GONE
    }

    override fun onPause() {
        saveCurrentPosition()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(savePositionRunnable)
        handler.removeCallbacks(hideHudRunnable)
        saveCurrentPosition()
        super.onDestroy()
        try {
            equalizer?.release()
        } catch (_: Exception) {}
        equalizer = null
        player?.release()
        player = null
        try {
            simpleCache?.release()
        } catch (_: Exception) {}
        simpleCache = null
        try {
            streamCacheDir?.deleteRecursively()
        } catch (_: Exception) {}
    }
}
