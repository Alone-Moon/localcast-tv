package ir.localcast.tv

import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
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
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale

@Suppress("UnsafeOptInUsageError")
class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SERVER_ADDRESS = "server_address"
        const val EXTRA_CACHE_MB = "cache_mb"
        const val EXTRA_VIDEO_ID = "video_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_IS_AUDIO = "is_audio"
        const val EXTRA_HAS_SUB = "has_sub"
        const val EXTRA_SUB_MIME = "sub_mime"

        private const val SEEK_STEP_MS = 10_000L
        private const val RAM_BUFFER_BYTES = 24 * 1024 * 1024
        private const val SAVE_INTERVAL_MS = 5_000L
        private const val PREFS_POSITIONS = "localcast_positions"
        private const val PREFS_UI = "localcast_tv"

        private val FONT_LABELS = arrayOf("وزیرمتن (Vazirmatn)", "ساده (Sans)", "سریف (Serif)", "مونواسپیس")
        private val SUB_SIZES = floatArrayOf(18f, 22f, 26f, 32f)
        private val SUB_SIZE_LABELS = arrayOf("کوچک", "متوسط", "بزرگ", "خیلی بزرگ")
        private val SUB_COLORS = intArrayOf(
            Color.WHITE,
            Color.parseColor("#FDE047"),
            Color.parseColor("#7DD3FC"),
            Color.parseColor("#86EFAC")
        )
        private val SUB_COLOR_LABELS = arrayOf("سفید", "زرد سینمایی", "آبی روشن", "سبز ملایم")
        private val SUB_BG_LABELS = arrayOf("کادر نیمه‌شفاف", "فقط سایه", "کادر مشکی")
        private val SUB_POS_FRACTIONS = floatArrayOf(0.05f, 0.12f, 0.20f)
        private val SUB_POS_LABELS = arrayOf("پایین", "کمی بالاتر", "بالاتر")
        private val EQ_NAMES = arrayOf("عادی", "دیالوگ واضح", "سینما", "موزیک", "تقویت بیس")
    }

    private lateinit var playerView: PlayerView
    private lateinit var layoutMusicMode: LinearLayout
    private lateinit var tvMusicTitle: TextView
    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvTopBadge: TextView
    private lateinit var tvCenterHud: TextView
    private lateinit var panelSubtitleSettings: LinearLayout

    private lateinit var btnSubFont: Button
    private lateinit var btnSubSize: Button
    private lateinit var btnSubColor: Button
    private lateinit var btnSubBg: Button
    private lateinit var btnSubPos: Button
    private lateinit var btnSubDelayMinus: Button
    private lateinit var btnSubDelayPlus: Button
    private lateinit var tvSubDelayVal: TextView
    private lateinit var btnSubClose: Button

    private var player: ExoPlayer? = null
    private var equalizer: android.media.audiofx.Equalizer? = null
    private var simpleCache: SimpleCache? = null
    private var streamCacheDir: File? = null

    private var serverAddress: String = ""
    private var currentVideoId: String = "default"
    private var currentTitle: String = "LocalCast"
    private var currentCacheMb: Int = 100
    private var currentIsAudio: Boolean = false
    private var currentHasSub: Boolean = false
    private var currentSubMime: String = "application/x-subrip"
    private var rawSubtitleText: String? = null
    private var tempSubtitleFile: File? = null

    private var fontIdx: Int = 0
    private var sizeIdx: Int = 1
    private var colorIdx: Int = 0
    private var bgIdx: Int = 0
    private var posIdx: Int = 0
    private var subDelayMs: Long = 0L
    private var lastAppliedDelayMs: Long = 0L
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
        panelSubtitleSettings = findViewById(R.id.panelSubtitleSettings)

        btnSubFont = findViewById(R.id.btnSubFont)
        btnSubSize = findViewById(R.id.btnSubSize)
        btnSubColor = findViewById(R.id.btnSubColor)
        btnSubBg = findViewById(R.id.btnSubBg)
        btnSubPos = findViewById(R.id.btnSubPos)
        btnSubDelayMinus = findViewById(R.id.btnSubDelayMinus)
        btnSubDelayPlus = findViewById(R.id.btnSubDelayPlus)
        tvSubDelayVal = findViewById(R.id.tvSubDelayVal)
        btnSubClose = findViewById(R.id.btnSubClose)

        val prefs = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
        fontIdx = prefs.getInt("sub_font_idx", 0).coerceIn(0, FONT_LABELS.lastIndex)
        sizeIdx = prefs.getInt("sub_size_idx", 1).coerceIn(0, SUB_SIZES.lastIndex)
        colorIdx = prefs.getInt("sub_color_idx", 0).coerceIn(0, SUB_COLORS.lastIndex)
        bgIdx = prefs.getInt("sub_bg_idx", 0).coerceIn(0, SUB_BG_LABELS.lastIndex)
        posIdx = prefs.getInt("sub_pos_idx", 0).coerceIn(0, SUB_POS_FRACTIONS.lastIndex)
        eqPresetIndex = prefs.getInt("eq_preset_idx", 0).coerceIn(0, EQ_NAMES.lastIndex)

        setupSubtitleSettingsPanel()
        applySubtitleStyle()

        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            tvTopBadge.visibility = visibility
        })

        serverAddress = intent.getStringExtra(EXTRA_SERVER_ADDRESS) ?: run { finish(); return }
        currentCacheMb = intent.getIntExtra(EXTRA_CACHE_MB, 100)
        currentVideoId = intent.getStringExtra(EXTRA_VIDEO_ID) ?: "default"
        currentTitle = intent.getStringExtra(EXTRA_TITLE) ?: "LocalCast"
        currentIsAudio = intent.getBooleanExtra(EXTRA_IS_AUDIO, false)
        currentHasSub = intent.getBooleanExtra(EXTRA_HAS_SUB, false)
        currentSubMime = intent.getStringExtra(EXTRA_SUB_MIME) ?: "application/x-subrip"

        updateTopBadge()
        if (currentHasSub && !currentIsAudio) {
            showStatus("در حال بارگذاری زیرنویس...")
            downloadSubtitleAndInit()
        } else {
            initPlayer(null)
        }
    }

    private fun setupSubtitleSettingsPanel() {
        updateSubtitleSettingsLabels()
        btnSubFont.setOnClickListener {
            fontIdx = (fontIdx + 1) % FONT_LABELS.size
            saveSubPrefs()
            applySubtitleStyle()
            updateSubtitleSettingsLabels()
        }
        btnSubSize.setOnClickListener {
            sizeIdx = (sizeIdx + 1) % SUB_SIZES.size
            saveSubPrefs()
            applySubtitleStyle()
            updateSubtitleSettingsLabels()
        }
        btnSubColor.setOnClickListener {
            colorIdx = (colorIdx + 1) % SUB_COLORS.size
            saveSubPrefs()
            applySubtitleStyle()
            updateSubtitleSettingsLabels()
        }
        btnSubBg.setOnClickListener {
            bgIdx = (bgIdx + 1) % SUB_BG_LABELS.size
            saveSubPrefs()
            applySubtitleStyle()
            updateSubtitleSettingsLabels()
        }
        btnSubPos.setOnClickListener {
            posIdx = (posIdx + 1) % SUB_POS_FRACTIONS.size
            saveSubPrefs()
            applySubtitleStyle()
            updateSubtitleSettingsLabels()
        }
        btnSubDelayMinus.setOnClickListener {
            subDelayMs -= 500L
            updateSubtitleSettingsLabels()
        }
        btnSubDelayPlus.setOnClickListener {
            subDelayMs += 500L
            updateSubtitleSettingsLabels()
        }
        btnSubClose.setOnClickListener {
            panelSubtitleSettings.visibility = View.GONE
            if (subDelayMs != lastAppliedDelayMs) {
                applyShiftedSubtitleReload()
            }
        }
    }

    private fun saveSubPrefs() {
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
            .putInt("sub_font_idx", fontIdx)
            .putInt("sub_size_idx", sizeIdx)
            .putInt("sub_color_idx", colorIdx)
            .putInt("sub_bg_idx", bgIdx)
            .putInt("sub_pos_idx", posIdx)
            .apply()
    }

    private fun updateSubtitleSettingsLabels() {
        btnSubFont.text = "فونت: ${FONT_LABELS[fontIdx]}"
        btnSubSize.text = "اندازه: ${SUB_SIZE_LABELS[sizeIdx]}"
        btnSubColor.text = "رنگ: ${SUB_COLOR_LABELS[colorIdx]}"
        btnSubBg.text = "پس‌زمینه: ${SUB_BG_LABELS[bgIdx]}"
        btnSubPos.text = "موقعیت: ${SUB_POS_LABELS[posIdx]}"
        tvSubDelayVal.text = String.format(Locale.US, "%+.1fs", subDelayMs / 1000.0)
    }

    private fun resolveSelectedTypeface(): Typeface {
        return when (fontIdx) {
            0 -> {
                val resId = resources.getIdentifier("vazirmatn", "font", packageName)
                if (resId != 0) {
                    try { ResourcesCompat.getFont(this, resId) ?: Typeface.SANS_SERIF } catch (_: Exception) { Typeface.SANS_SERIF }
                } else {
                    Typeface.SANS_SERIF
                }
            }
            2 -> Typeface.SERIF
            3 -> Typeface.MONOSPACE
            else -> Typeface.SANS_SERIF
        }
    }

    private fun applySubtitleStyle() {
        val bgColor = when (bgIdx) {
            1 -> Color.TRANSPARENT
            2 -> Color.parseColor("#E6000000")
            else -> Color.parseColor("#99000000")
        }
        val edgeType = if (bgIdx == 1) CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW else CaptionStyleCompat.EDGE_TYPE_OUTLINE
        playerView.subtitleView?.apply {
            setApplyEmbeddedStyles(false)
            setStyle(
                CaptionStyleCompat(
                    SUB_COLORS[colorIdx],
                    bgColor,
                    Color.TRANSPARENT,
                    edgeType,
                    Color.BLACK,
                    resolveSelectedTypeface()
                )
            )
            setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, SUB_SIZES[sizeIdx])
            setBottomPaddingFraction(SUB_POS_FRACTIONS[posIdx])
        }
    }

    private fun downloadSubtitleAndInit() {
        Thread {
            var text: String? = null
            try {
                val url = URL("http://$serverAddress/subtitle?id=$currentVideoId")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                if (conn.responseCode == 200) {
                    text = conn.inputStream.readBytes().toString(StandardCharsets.UTF_8)
                }
                conn.disconnect()
            } catch (_: Exception) {}

            rawSubtitleText = text
            val subUri = writeTempSubtitleFile(text, subDelayMs)
            runOnUiThread { initPlayer(subUri) }
        }.start()
    }

    private fun writeTempSubtitleFile(raw: String?, offsetMs: Long): Uri? {
        if (raw.isNullOrBlank()) return null
        return try {
            val shifted = SubtitleShifter.shift(raw, offsetMs)
            val ext = if (currentSubMime == "text/vtt") "vtt" else "srt"
            val file = File(applicationContext.cacheDir, "localcast_active_sub.$ext")
            file.writeText(shifted, StandardCharsets.UTF_8)
            tempSubtitleFile = file
            Uri.fromFile(file)
        } catch (_: Exception) {
            null
        }
    }

    private fun applyShiftedSubtitleReload() {
        val raw = rawSubtitleText ?: return
        val p = player ?: return
        val currentPos = p.currentPosition
        val wasPlaying = p.isPlaying
        val subUri = writeTempSubtitleFile(raw, subDelayMs) ?: return
        lastAppliedDelayMs = subDelayMs

        val subConfig = MediaItem.SubtitleConfiguration.Builder(subUri)
            .setMimeType(currentSubMime)
            .setLanguage("fa")
            .setLabel("زیرنویس")
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()

        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse("http://$serverAddress/video?id=$currentVideoId"))
            .setSubtitleConfigurations(listOf(subConfig))
            .build()

        p.setMediaItem(mediaItem, currentPos)
        p.prepare()
        p.playWhenReady = wasPlaying
        showHud(String.format(Locale.US, "سینک زیرنویس: %+.1fs", subDelayMs / 1000.0))
    }

    private fun updateTopBadge() {
        val cacheLabel = if (currentCacheMb == 0) "رم" else "کش ${currentCacheMb}MB"
        tvTopBadge.text = "$currentTitle  •  $cacheLabel  •  صدا: ${EQ_NAMES[eqPresetIndex]}"
    }

    private fun cycleEqualizerPreset() {
        eqPresetIndex = (eqPresetIndex + 1) % EQ_NAMES.size
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit().putInt("eq_preset_idx", eqPresetIndex).apply()
        applyEqualizerPreset()
        updateTopBadge()
        showHud("اکولایزر: ${EQ_NAMES[eqPresetIndex]}")
    }

    private fun initEqualizer(audioSessionId: Int) {
        if (eqPresetIndex == 0 || audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId <= 0) {
            try { equalizer?.release() } catch (_: Exception) {}
            equalizer = null
            return
        }
        try {
            equalizer?.release()
            equalizer = android.media.audiofx.Equalizer(0, audioSessionId).apply { enabled = true }
            applyEqualizerPreset()
        } catch (_: Exception) {
            equalizer = null
        }
    }

    private fun applyEqualizerPreset() {
        if (eqPresetIndex == 0) {
            try {
                equalizer?.enabled = false
                equalizer?.release()
            } catch (_: Exception) {}
            equalizer = null
            return
        }
        if (equalizer == null) {
            val sessionId = player?.audioSessionId ?: C.AUDIO_SESSION_ID_UNSET
            if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId > 0) {
                try {
                    equalizer = android.media.audiofx.Equalizer(0, sessionId).apply { enabled = true }
                } catch (_: Exception) {
                    equalizer = null
                    return
                }
            }
        }
        val eq = equalizer ?: return
        try {
            eq.enabled = true
            val range = eq.bandLevelRange
            val min = range[0].toInt()
            val max = range[1].toInt()
            val bands = eq.numberOfBands.toInt()
            for (b in 0 until bands) {
                val freq = eq.getCenterFreq(b.toShort()) / 1000
                val ratio = when (eqPresetIndex) {
                    1 -> when { freq < 250 -> -0.25f; freq in 800..4000 -> 0.55f; else -> 0.1f }
                    2 -> when { freq < 160 -> 0.45f; freq in 250..1000 -> -0.05f; freq > 4000 -> 0.35f; else -> 0.1f }
                    3 -> when { freq < 180 -> 0.35f; freq in 500..2000 -> -0.15f; freq > 5000 -> 0.40f; else -> 0.05f }
                    4 -> when { freq < 150 -> 0.70f; freq in 150..350 -> 0.35f; else -> 0.0f }
                    else -> 0.0f
                }
                val level = if (ratio >= 0f) (ratio * max).toInt() else (-ratio * min).toInt()
                eq.setBandLevel(b.toShort(), level.coerceIn(min, max).toShort())
            }
        } catch (_: Exception) {}
    }

    private fun initPlayer(localSubUri: Uri?) {
        if (currentIsAudio) {
            tvMusicTitle.text = currentTitle
            layoutMusicMode.visibility = View.VISIBLE
            playerView.bringToFront()
            tvTopBadge.bringToFront()
            tvCenterHud.bringToFront()
            tvOverlayStatus.bringToFront()
            panelSubtitleSettings.bringToFront()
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

        val dataSourceFactory = if (currentCacheMb > 0) {
            streamCacheDir = File(applicationContext.cacheDir, "localcast_stream_cache")
            try { streamCacheDir?.deleteRecursively() } catch (_: Exception) {}
            streamCacheDir?.mkdirs()

            val evictor = LeastRecentlyUsedCacheEvictor(currentCacheMb.toLong() * 1024L * 1024L)
            val dbProvider = StandaloneDatabaseProvider(this)
            simpleCache = SimpleCache(streamCacheDir!!, evictor, dbProvider)

            CacheDataSource.Factory()
                .setCache(simpleCache!!)
                .setUpstreamDataSourceFactory(httpFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else {
            httpFactory
        }

        player = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()

        playerView.player = player

        val builder = MediaItem.Builder()
            .setUri(Uri.parse("http://$serverAddress/video?id=$currentVideoId"))

        if (localSubUri != null && !currentIsAudio) {
            val subConfig = MediaItem.SubtitleConfiguration.Builder(localSubUri)
                .setMimeType(currentSubMime)
                .setLanguage("fa")
                .setLabel("زیرنویس")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            builder.setSubtitleConfigurations(listOf(subConfig))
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

        player?.setMediaItem(builder.build())
        val savedPos = getSavedPosition(currentVideoId)
        if (savedPos > 10_000L && !currentIsAudio) {
            player?.seekTo(savedPos)
            showHud("ادامه از محل قبلی")
        }

        player?.prepare()
        player?.playWhenReady = true
        showStatus("در حال آماده‌سازی $currentTitle ...")
        handler.postDelayed(savePositionRunnable, SAVE_INTERVAL_MS)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (panelSubtitleSettings.visibility == View.VISIBLE) {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    panelSubtitleSettings.visibility = View.GONE
                    if (subDelayMs != lastAppliedDelayMs) {
                        applyShiftedSubtitleReload()
                    }
                    return true
                }
                return super.dispatchKeyEvent(event)
            }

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
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MENU -> {
                        if (!currentIsAudio && !playerView.isControllerFullyVisible) {
                            panelSubtitleSettings.visibility = View.VISIBLE
                            btnSubFont.requestFocus()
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
                            if (p.isPlaying) { p.pause(); showHud("⏸ توقف") }
                            else { p.play(); showHud("▶ ادامه") }
                            playerView.showController()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (p.isPlaying) { p.pause(); showHud("⏸ توقف") }
                        else { p.play(); showHud("▶ ادامه") }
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
            getSharedPreferences(PREFS_POSITIONS, MODE_PRIVATE).edit()
                .putLong(currentVideoId, p.currentPosition).apply()
        }
    }

    private fun getSavedPosition(videoId: String): Long {
        if (videoId == "default") return 0L
        return getSharedPreferences(PREFS_POSITIONS, MODE_PRIVATE).getLong(videoId, 0L)
    }

    private fun clearSavedPosition(videoId: String) {
        if (videoId == "default") return
        getSharedPreferences(PREFS_POSITIONS, MODE_PRIVATE).edit().remove(videoId).apply()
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
        try { equalizer?.release() } catch (_: Exception) {}
        equalizer = null
        player?.release()
        player = null
        try { simpleCache?.release() } catch (_: Exception) {}
        simpleCache = null
        try { streamCacheDir?.deleteRecursively() } catch (_: Exception) {}
        try { tempSubtitleFile?.delete() } catch (_: Exception) {}
    }
}
