package ir.localcast.tv

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import io.github.peerless2012.ass.media.AssHandler
import io.github.peerless2012.ass.media.factory.AssRenderersFactory
import io.github.peerless2012.ass.media.kt.withAssMkvSupport
import io.github.peerless2012.ass.media.parser.AssSubtitleParserFactory
import io.github.peerless2012.ass.media.type.AssRenderType
import io.github.peerless2012.ass.media.widget.AssSubtitleView
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

@Suppress("UnsafeOptInUsageError")
class PlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SERVER_ADDRESS = "server_address"
        const val EXTRA_CACHE_MB = "cache_mb"
        const val EXTRA_START_INDEX = "start_index"
        const val EXTRA_QUEUE_IDS = "queue_ids"
        const val EXTRA_QUEUE_TITLES = "queue_titles"
        const val EXTRA_QUEUE_IS_AUDIO = "queue_is_audio"
        const val EXTRA_QUEUE_HAS_SUB = "queue_has_sub"
        const val EXTRA_QUEUE_SUB_MIME = "queue_sub_mime"

        private const val SEEK_STEP_MS = 10_000L
        private const val MAX_NETWORK_RETRIES = 5
        private const val RAM_BUFFER_BYTES = 24 * 1024 * 1024
        private const val SAVE_INTERVAL_MS = 5_000L
        // Longer than the gap between two polled phone commands
        private const val SUB_DELAY_DEBOUNCE_MS = 2_000L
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
        private val SUB_BG_LABELS = arrayOf("خاموش (فقط سایه)", "کادر نیمه‌شفاف", "کادر مشکی")
        private val SUB_POS_FRACTIONS = floatArrayOf(0.05f, 0.12f, 0.20f)
        private val SUB_POS_LABELS = arrayOf("پایین", "کمی بالاتر", "بالاتر")
        private val EQ_NAMES = arrayOf("عادی", "دیالوگ واضح", "سینما", "موزیک", "تقویت بیس")
    }

    private lateinit var playerView: PlayerView
    private lateinit var layoutMusicMode: FrameLayout
    private lateinit var musicBgGradient: View
    private lateinit var musicParticlesView: MusicParticlesView
    private lateinit var btnToggleParticles: Button
    private lateinit var musicCoverGlow: View
    private lateinit var musicCoverCard: FrameLayout
    private lateinit var miniEqBars: MiniEqualizerBarsView
    private lateinit var tvMusicHint: TextView
    private lateinit var tvMusicNextUp: TextView
    private lateinit var ivMusicPlaceholder: ImageView
    private lateinit var ivMusicCoverArt: ImageView
    private lateinit var tvMusicTitle: TextView
    private lateinit var tvMusicSubtitle: TextView
    private lateinit var pbMusicProgress: ProgressBar
    private lateinit var tvMusicElapsed: TextView
    private lateinit var tvMusicRemaining: TextView
    private var musicParticlesEnabled: Boolean = true
    private var askedVisualizerPerm: Boolean = false
    private val REQ_VISUALIZER_PERM = 904
    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvTopBadge: TextView
    private lateinit var layoutPlayerQuickActions: LinearLayout
    private lateinit var btnPlayerAudioEq: Button
    private lateinit var btnPlayerSubSettings: Button
    private lateinit var tvCenterHud: TextView
    private lateinit var panelSubtitleSettings: ScrollView

    private lateinit var panelNextEpisode: LinearLayout
    private lateinit var tvNextCountdown: TextView
    private lateinit var tvNextTitle: TextView
    private lateinit var btnPlayNextNow: Button
    private lateinit var btnCancelNext: Button

    private lateinit var btnAudioTrack: Button
    private lateinit var btnSubTrack: Button
    private lateinit var btnSubFont: Button
    private lateinit var btnSubSize: Button
    private lateinit var btnSubColor: Button
    private lateinit var btnSubBg: Button
    private lateinit var btnSubPos: Button
    private lateinit var btnSubDelayMinus: Button
    private lateinit var btnSubDelayPlus: Button
    private lateinit var tvSubDelayVal: TextView
    private lateinit var btnSubBold: Button
    private lateinit var btnSubReset: Button
    private lateinit var btnSubClose: Button

    private var player: ExoPlayer? = null
    private var playerListener: Player.Listener? = null
    private var equalizer: android.media.audiofx.Equalizer? = null
    private var simpleCache: SimpleCache? = null
    private var assOverlay: AssSubtitleView? = null
    private val libassEnabled by lazy { getSharedPreferences(PREFS_UI, MODE_PRIVATE).getBoolean("libass", true) }
    private var streamCacheDir: File? = null

    private var serverAddress: String = ""
    private var songPanel: SongPanel? = null
    private var currentCacheMb: Int = 100
    private var queueIds = ArrayList<String>()
    private var queueTitles = ArrayList<String>()
    private var queueIsAudio = BooleanArray(0)
    private var queueHasSub = BooleanArray(0)
    private var queueSubMime = ArrayList<String>()
    private var currentIndex: Int = 0

    private var currentVideoId: String = "default"
    private var currentTitle: String = "LocalCast"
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
    private var subBold: Boolean = false
    private var playbackSpeedIdx: Int = 1
    private val playbackSpeeds = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    private var aspectModeIdx: Int = 0
    private val sleepMinutesList = intArrayOf(0, 15, 30, 60)
    private var sleepIdx: Int = 0
    private val sleepStopRunnable = Runnable {
        player?.pause()
        showHud("تایمر خواب فعال شد")
        finish()
    }
    private var lastStatusPushMs: Long = 0L
    private var isInBackground = false
    private var loadedVideoId: String? = null // the item that is actually inside the player
    private var networkRetries = 0
    private val retryRunnable = Runnable {
        if (!isFinishing && !isDestroyed) player?.prepare()
    }
    private var subDelayMs: Long = 0L
    private var lastAppliedDelayMs: Long = 0L
    private val subDelayReloadRunnable = Runnable {
        if (!isFinishing && !isDestroyed && subDelayMs != lastAppliedDelayMs) applyShiftedSubtitleReload()
    }
    private var eqPresetIndex: Int = 0
    private var selectedAudioTrackIdx: Int = 0
    private var selectedTextTrackIdx: Int = -1 // -1 = auto, -2 = off

    private val handler = Handler(Looper.getMainLooper())
    private var nextCountdownSec = 5
    private val pollingActive = AtomicBoolean(false)

    private val hideHudRunnable = Runnable {
        tvCenterHud.animate().alpha(0f).setDuration(200).withEndAction {
            tvCenterHud.visibility = View.GONE
            tvCenterHud.alpha = 1f
        }.start()
    }
    private val musicChromeHideRunnable = Runnable {
        if (currentIsAudio && !btnToggleParticles.hasFocus()) {
            btnToggleParticles.animate().alpha(0f).setDuration(350).start()
            tvMusicHint.animate().alpha(0f).setDuration(350).start()
        }
    }
    private val musicProgressRunnable = object : Runnable {
        override fun run() {
            if (!currentIsAudio || isFinishing || isDestroyed) return
            val p = player
            if (p != null) {
                val pos = p.currentPosition.coerceAtLeast(0L)
                val dur = p.duration.coerceAtLeast(0L)
                if (dur > 0L) {
                    val frac = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
                    pbMusicProgress.progress = frac
                    tvMusicElapsed.text = formatTimeShort(pos)
                    tvMusicRemaining.text = "-${formatTimeShort((dur - pos).coerceAtLeast(0L))}"
                } else {
                    pbMusicProgress.progress = 0
                    tvMusicElapsed.text = formatTimeShort(pos)
                    tvMusicRemaining.text = "-0:00"
                }
                musicParticlesView.setPlaying(p.isPlaying)
                miniEqBars.setPlaying(p.isPlaying)
                updateMusicNextUpPreview(dur, pos)
            }
            handler.postDelayed(this, 500L)
        }
    }
    private val savePositionRunnable = object : Runnable {
        override fun run() {
            saveCurrentPosition()
            handler.postDelayed(this, SAVE_INTERVAL_MS)
        }
    }
    private val countdownRunnable = object : Runnable {
        override fun run() {
            if (panelNextEpisode.visibility != View.VISIBLE) return
            if (nextCountdownSec <= 0) {
                playQueueIndex(currentIndex + 1)
                return
            }
            tvNextCountdown.text = "قسمت بعدی تا $nextCountdownSec ثانیه..."
            nextCountdownSec--
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TvIdentity.init(this)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        TvBackgroundAudio.stopAndRelease()
        setContentView(R.layout.activity_player)

        playerView = findViewById(R.id.playerView)
        layoutMusicMode = findViewById(R.id.layoutMusicMode)
        musicBgGradient = findViewById(R.id.musicBgGradient)
        musicParticlesView = findViewById(R.id.musicParticlesView)
        btnToggleParticles = findViewById(R.id.btnToggleParticles)
        musicCoverGlow = findViewById(R.id.musicCoverGlow)
        musicCoverCard = findViewById(R.id.musicCoverCard)
        miniEqBars = findViewById(R.id.miniEqBars)
        tvMusicHint = findViewById(R.id.tvMusicHint)
        tvMusicNextUp = findViewById(R.id.tvMusicNextUp)
        ivMusicPlaceholder = findViewById(R.id.ivMusicPlaceholder)
        ivMusicCoverArt = findViewById(R.id.ivMusicCoverArt)
        tvMusicTitle = findViewById(R.id.tvMusicTitle)
        tvMusicSubtitle = findViewById(R.id.tvMusicSubtitle)
        pbMusicProgress = findViewById(R.id.pbMusicProgress)
        pbMusicProgress.isFocusable = true
        pbMusicProgress.setOnFocusChangeListener { v, focused -> v.scaleY = if (focused) 2.5f else 1f }
        tvMusicElapsed = findViewById(R.id.tvMusicElapsed)
        tvMusicRemaining = findViewById(R.id.tvMusicRemaining)
        musicCoverCard.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        musicCoverCard.clipToOutline = true
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvTopBadge = findViewById(R.id.tvTopBadge)
        layoutPlayerQuickActions = findViewById(R.id.layoutPlayerQuickActions)
        btnPlayerAudioEq = findViewById(R.id.btnPlayerAudioEq)
        btnPlayerSubSettings = findViewById(R.id.btnPlayerSubSettings)
        tvCenterHud = findViewById(R.id.tvCenterHud)
        panelSubtitleSettings = findViewById(R.id.panelSubtitleSettings)

        panelNextEpisode = findViewById(R.id.panelNextEpisode)
        tvNextCountdown = findViewById(R.id.tvNextCountdown)
        tvNextTitle = findViewById(R.id.tvNextTitle)
        btnPlayNextNow = findViewById(R.id.btnPlayNextNow)
        btnCancelNext = findViewById(R.id.btnCancelNext)

        btnAudioTrack = findViewById(R.id.btnAudioTrack)
        btnSubTrack = findViewById(R.id.btnSubTrack)
        btnSubFont = findViewById(R.id.btnSubFont)
        btnSubSize = findViewById(R.id.btnSubSize)
        btnSubColor = findViewById(R.id.btnSubColor)
        btnSubBg = findViewById(R.id.btnSubBg)
        btnSubPos = findViewById(R.id.btnSubPos)
        btnSubDelayMinus = findViewById(R.id.btnSubDelayMinus)
        btnSubDelayPlus = findViewById(R.id.btnSubDelayPlus)
        tvSubDelayVal = findViewById(R.id.tvSubDelayVal)
        btnSubBold = findViewById(R.id.btnSubBold)
        btnSubReset = findViewById(R.id.btnSubReset)
        btnSubClose = findViewById(R.id.btnSubClose)

        val prefs = getSharedPreferences(PREFS_UI, MODE_PRIVATE)
        fontIdx = prefs.getInt("sub_font_idx", 0).coerceIn(0, FONT_LABELS.lastIndex)
        sizeIdx = prefs.getInt("sub_size_idx", 1).coerceIn(0, SUB_SIZES.lastIndex)
        colorIdx = prefs.getInt("sub_color_idx", 0).coerceIn(0, SUB_COLORS.lastIndex)
        subBold = prefs.getBoolean("sub_bold", false)
        bgIdx = prefs.getInt("sub_bg_v2_idx", 0).coerceIn(0, SUB_BG_LABELS.lastIndex)
        posIdx = prefs.getInt("sub_pos_idx", 0).coerceIn(0, SUB_POS_FRACTIONS.lastIndex)
        eqPresetIndex = prefs.getInt("eq_preset_idx", 0).coerceIn(0, EQ_NAMES.lastIndex)

        setupSubtitleSettingsPanel()
        applySubtitleStyle()
        musicParticlesEnabled = prefs.getBoolean("music_particles_enabled", true)
        musicParticlesView.setEffectEnabled(musicParticlesEnabled)
        btnToggleParticles.text = if (musicParticlesEnabled) "ذرات: روشن" else "ذرات: خاموش"
        btnToggleParticles.setOnClickListener {
            musicParticlesEnabled = !musicParticlesEnabled
            getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
                .putBoolean("music_particles_enabled", musicParticlesEnabled)
                .apply()
            musicParticlesView.setEffectEnabled(musicParticlesEnabled)
            btnToggleParticles.text = if (musicParticlesEnabled) "ذرات: روشن" else "ذرات: خاموش"
            if (musicParticlesEnabled) {
                player?.audioSessionId?.let { sid -> musicParticlesView.attachAudioSession(sid) }
                musicParticlesView.setPlaying(player?.isPlaying == true)
            }
            showHud(if (musicParticlesEnabled) "ذرات ریتمیک روشن شد" else "ذرات ریتمیک خاموش شد")
            btnToggleParticles.clearFocus()
            layoutMusicMode.requestFocus()
        }
        applyMusicAmbientColors(Color.parseColor("#7F1D1D"), Color.parseColor("#F43F5E"))

        btnPlayNextNow.setOnClickListener {
            handler.removeCallbacks(countdownRunnable)
            panelNextEpisode.visibility = View.GONE
            playQueueIndex(currentIndex + 1)
        }
        btnCancelNext.setOnClickListener {
            handler.removeCallbacks(countdownRunnable)
            panelNextEpisode.visibility = View.GONE
        }

        btnPlayerAudioEq.setOnClickListener {
            cycleEqualizerPreset()
        }
        btnPlayerSubSettings.setOnClickListener {
            panelSubtitleSettings.visibility = View.VISIBLE
            btnAudioTrack.requestFocus()
        }

        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
            tvTopBadge.visibility = visibility
            layoutPlayerQuickActions.visibility = visibility
        })

        serverAddress = intent.getStringExtra(EXTRA_SERVER_ADDRESS) ?: run { finish(); return }
        currentCacheMb = intent.getIntExtra(EXTRA_CACHE_MB, 100)
        queueIds = intent.getStringArrayListExtra(EXTRA_QUEUE_IDS) ?: ArrayList()
        queueTitles = intent.getStringArrayListExtra(EXTRA_QUEUE_TITLES) ?: ArrayList()
        queueIsAudio = intent.getBooleanArrayExtra(EXTRA_QUEUE_IS_AUDIO) ?: BooleanArray(0)
        queueHasSub = intent.getBooleanArrayExtra(EXTRA_QUEUE_HAS_SUB) ?: BooleanArray(0)
        queueSubMime = intent.getStringArrayListExtra(EXTRA_QUEUE_SUB_MIME) ?: ArrayList()
        currentIndex = intent.getIntExtra(EXTRA_START_INDEX, 0).coerceIn(0, (queueIds.size - 1).coerceAtLeast(0))

        startRemotePoller()
        playQueueIndex(currentIndex)
    }

    private fun playQueueIndex(index: Int) {
        if (queueIds.isEmpty() || index !in queueIds.indices) return
        saveCurrentPosition()
        loadedVideoId = null
        handler.removeCallbacks(retryRunnable)
        networkRetries = 0
        handler.removeCallbacks(countdownRunnable)
        handler.removeCallbacks(subDelayReloadRunnable)
        panelNextEpisode.visibility = View.GONE
        rawSubtitleText = null // never shift the previous item's subtitle onto this one

        currentIndex = index
        currentVideoId = queueIds[index]
        currentTitle = queueTitles.getOrElse(index) { "LocalCast" }
        currentIsAudio = if (index < queueIsAudio.size) queueIsAudio[index] else false
        currentHasSub = if (index < queueHasSub.size) queueHasSub[index] else false
        currentSubMime = queueSubMime.getOrElse(index) { "application/x-subrip" }
        subDelayMs = 0L
        lastAppliedDelayMs = 0L
        selectedAudioTrackIdx = 0
        selectedTextTrackIdx = -1

        updateTopBadge()
        updateSubtitleSettingsLabels()

        if (currentHasSub && !currentIsAudio) {
            player?.stop()
            player?.clearMediaItems()
            showStatus("در حال بارگذاری زیرنویس...")
            downloadSubtitleAndLoad()
        } else {
            // A clean playlist also resets the clock libass renders against
            player?.stop()
            player?.clearMediaItems()
            loadCurrentMedia(null)
        }
    }

    private fun setupSubtitleSettingsPanel() {
        updateSubtitleSettingsLabels()
        btnAudioTrack.setOnClickListener { showAudioTrackDialog() }
        btnSubTrack.setOnClickListener { showSubtitleTrackDialog() }
        btnSubFont.setOnClickListener {
            fontIdx = (fontIdx + 1) % FONT_LABELS.size
            saveSubPrefs(); applySubtitleStyle(); updateSubtitleSettingsLabels()
        }
        btnSubSize.setOnClickListener {
            sizeIdx = (sizeIdx + 1) % SUB_SIZES.size
            saveSubPrefs(); applySubtitleStyle(); updateSubtitleSettingsLabels()
        }
        btnSubColor.setOnClickListener {
            colorIdx = (colorIdx + 1) % SUB_COLORS.size
            saveSubPrefs(); applySubtitleStyle(); updateSubtitleSettingsLabels()
        }
        btnSubBg.setOnClickListener {
            bgIdx = (bgIdx + 1) % SUB_BG_LABELS.size
            saveSubPrefs(); applySubtitleStyle(); updateSubtitleSettingsLabels()
        }
        btnSubPos.setOnClickListener {
            posIdx = (posIdx + 1) % SUB_POS_FRACTIONS.size
            saveSubPrefs(); applySubtitleStyle(); updateSubtitleSettingsLabels()
        }
        btnSubBold.setOnClickListener {
            subBold = !subBold
            saveSubPrefs(); applySubtitleStyle(); updateSubtitleSettingsLabels()
        }
        btnSubReset.setOnClickListener {
            resetSubtitleSettings()
        }
        btnSubDelayMinus.setOnClickListener { subDelayMs -= 500L; updateSubtitleSettingsLabels() }
        btnSubDelayPlus.setOnClickListener { subDelayMs += 500L; updateSubtitleSettingsLabels() }
        btnSubClose.setOnClickListener {
            panelSubtitleSettings.visibility = View.GONE
            if (subDelayMs != lastAppliedDelayMs) applyShiftedSubtitleReload()
        }
    }

    private fun formatTrackLabel(format: androidx.media3.common.Format, prefix: String, idx: Int): String {
        val lbl = format.label?.takeIf { it.isNotBlank() }
        val lang = format.language?.takeIf { it.isNotBlank() && it != "und" }
        return when {
            lbl != null && lang != null -> "$lbl ($lang)"
            lbl != null -> lbl
            lang != null -> "$prefix ${idx + 1} ($lang)"
            else -> "$prefix ${idx + 1}"
        }
    }

    private fun buildTracksJson(type: Int, prefix: String): String {
        val p = player ?: return "[]"
        val groups = p.currentTracks.groups.filter { it.type == type }
        val arr = org.json.JSONArray()
        for (i in groups.indices) {
            val g = groups[i]
            val f = g.getTrackFormat(0)
            val isSel = if (type == C.TRACK_TYPE_TEXT) {
                selectedTextTrackIdx != -2 && g.isSelected
            } else {
                g.isSelected
            }
            val obj = JSONObject()
                .put("i", i)
                .put("l", formatTrackLabel(f, prefix, i))
                .put("s", isSel)
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun selectAudioTrack(idx: Int) {
        val p = player ?: return
        val audioGroups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (audioGroups.isEmpty()) {
            btnAudioTrack.text = "ترک صدا: تک‌کانال"
            return
        }
        val safeIdx = idx.coerceIn(0, audioGroups.lastIndex)
        selectedAudioTrackIdx = safeIdx
        val chosen = audioGroups[safeIdx]
        val label = formatTrackLabel(chosen.getTrackFormat(0), "ترک صدا", safeIdx)
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(chosen.mediaTrackGroup, 0))
            .build()
        btnAudioTrack.text = "ترک صدا: $label (${safeIdx + 1}/${audioGroups.size})"
    }

    private fun selectSubtitleTrack(idx: Int) {
        val p = player ?: return
        val textGroups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (idx == -2 || textGroups.isEmpty()) {
            selectedTextTrackIdx = -2
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            btnSubTrack.text = if (textGroups.isEmpty()) "زیرنویس فعال: موجود نیست" else "زیرنویس فعال: خاموش"
            return
        }
        val safeIdx = idx.coerceIn(0, textGroups.lastIndex)
        selectedTextTrackIdx = safeIdx
        val chosen = textGroups[safeIdx]
        val label = formatTrackLabel(chosen.getTrackFormat(0), "زیرنویس", safeIdx)
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(chosen.mediaTrackGroup, 0))
            .build()
        btnSubTrack.text = "زیرنویس فعال: $label (${safeIdx + 1}/${textGroups.size})"
    }

    private fun showAudioTrackDialog() {
        val p = player ?: return
        val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (groups.isEmpty()) {
            showHud("ترک صدای دیگری موجود نیست")
            return
        }
        val labels = groups.mapIndexed { i, g -> formatTrackLabel(g.getTrackFormat(0), "ترک صدا", i) }.toTypedArray()
        val checked = groups.indexOfFirst { it.isSelected }.let { if (it >= 0) it else selectedAudioTrackIdx.coerceIn(0, groups.lastIndex) }
        AlertDialog.Builder(this)
            .setTitle("انتخاب ترک صدا")
            .setSingleChoiceItems(labels, checked) { dlg, which ->
                selectAudioTrack(which)
                showHud(btnAudioTrack.text.toString())
                dlg.dismiss()
            }
            .setNegativeButton("بستن", null)
            .show()
    }

    private fun showSubtitleTrackDialog() {
        val p = player ?: return
        val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (groups.isEmpty()) {
            showHud("زیرنویس موجود نیست")
            return
        }
        val items = ArrayList<String>()
        items.add("خاموش (بدون زیرنویس)")
        groups.forEachIndexed { i, g -> items.add(formatTrackLabel(g.getTrackFormat(0), "زیرنویس", i)) }
        val checked = if (selectedTextTrackIdx == -2) 0 else {
            val sel = groups.indexOfFirst { it.isSelected }
            if (sel >= 0) sel + 1 else 0
        }
        AlertDialog.Builder(this)
            .setTitle("انتخاب زیرنویس")
            .setSingleChoiceItems(items.toTypedArray(), checked) { dlg, which ->
                if (which == 0) selectSubtitleTrack(-2) else selectSubtitleTrack(which - 1)
                showHud(btnSubTrack.text.toString())
                dlg.dismiss()
            }
            .setNegativeButton("بستن", null)
            .show()
    }

    private fun cycleAudioTrack() {
        val p = player ?: return
        val audioGroups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (audioGroups.isEmpty()) {
            btnAudioTrack.text = "ترک صدا: تک‌کانال"
            return
        }
        selectedAudioTrackIdx = (selectedAudioTrackIdx + 1) % audioGroups.size
        val chosen = audioGroups[selectedAudioTrackIdx]
        val format = chosen.getTrackFormat(0)
        val label = format.label ?: format.language ?: "ترک ${selectedAudioTrackIdx + 1}"
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(chosen.mediaTrackGroup, 0))
            .build()
        btnAudioTrack.text = "ترک صدا: $label (${selectedAudioTrackIdx + 1}/${audioGroups.size})"
    }

    private fun cycleSubtitleTrack() {
        val p = player ?: return
        val textGroups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (textGroups.isEmpty()) {
            btnSubTrack.text = "زیرنویس فعال: موجود نیست"
            return
        }
        selectedTextTrackIdx = when {
            selectedTextTrackIdx == -1 -> 0
            selectedTextTrackIdx >= textGroups.lastIndex -> -2 // off
            selectedTextTrackIdx == -2 -> 0
            else -> selectedTextTrackIdx + 1
        }
        if (selectedTextTrackIdx == -2) {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            btnSubTrack.text = "زیرنویس فعال: خاموش"
        } else {
            val chosen = textGroups[selectedTextTrackIdx]
            val format = chosen.getTrackFormat(0)
            val label = format.label ?: format.language ?: "زیرنویس ${selectedTextTrackIdx + 1}"
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(chosen.mediaTrackGroup, 0))
                .build()
            btnSubTrack.text = "زیرنویس فعال: $label (${selectedTextTrackIdx + 1}/${textGroups.size})"
        }
    }

    private fun saveSubPrefs() {
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
            .putInt("sub_font_idx", fontIdx)
            .putInt("sub_size_idx", sizeIdx)
            .putInt("sub_color_idx", colorIdx)
            .putInt("sub_bg_v2_idx", bgIdx)
            .putInt("sub_pos_idx", posIdx)
            .putBoolean("sub_bold", subBold)
            .apply()
    }

    private fun updateSubtitleSettingsLabels() {
        btnSubFont.text = "فونت: ${FONT_LABELS[fontIdx]}"
        btnSubSize.text = "اندازه: ${SUB_SIZE_LABELS[sizeIdx]}"
        btnSubColor.text = "رنگ: ${SUB_COLOR_LABELS[colorIdx]}"
        btnSubBg.text = "پس‌زمینه: ${SUB_BG_LABELS[bgIdx]}"
        btnSubPos.text = "موقعیت: ${SUB_POS_LABELS[posIdx]}"
        btnSubBold.text = if (subBold) "ضخامت: پررنگ" else "ضخامت: معمولی"
        tvSubDelayVal.text = String.format(Locale.US, "%+.1fs", subDelayMs / 1000.0)
    }

    private fun resolveSelectedTypeface(): Typeface {
        val base = when (fontIdx) {
            0 -> {
                val resId = resources.getIdentifier("vazirmatn", "font", packageName)
                val fromRes = if (resId != 0) {
                    try { ResourcesCompat.getFont(this, resId) } catch (_: Exception) { null }
                } else null
                fromRes ?: try {
                    Typeface.createFromAsset(assets, "fonts/vazirmatn.ttf")
                } catch (_: Exception) {
                    Typeface.SANS_SERIF
                }
            }
            2 -> Typeface.SERIF
            3 -> Typeface.MONOSPACE
            else -> Typeface.SANS_SERIF
        }
        return if (subBold) Typeface.create(base, Typeface.BOLD) else base
    }

    private fun resetSubtitleSettings() {
        fontIdx = 0
        sizeIdx = 1
        colorIdx = 0
        bgIdx = 0
        posIdx = 0
        subBold = false
        val delayChanged = (subDelayMs != 0L)
        subDelayMs = 0L
        saveSubPrefs()
        applySubtitleStyle()
        updateSubtitleSettingsLabels()
        if (delayChanged) applyShiftedSubtitleReload()
        showHud("زیرنویس به حالت پیش‌فرض برگشت")
    }

    private fun applySubtitleStyle() {
        val bgColor = when (bgIdx) {
            0 -> Color.TRANSPARENT
            1 -> Color.parseColor("#99000000")
            else -> Color.parseColor("#E6000000")
        }
        val edgeType = if (bgIdx == 0) CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW else CaptionStyleCompat.EDGE_TYPE_OUTLINE
        playerView.subtitleView?.apply {
            setApplyEmbeddedStyles(false)
            setApplyEmbeddedFontSizes(false)
            setStyle(
                CaptionStyleCompat(
                    SUB_COLORS[colorIdx], bgColor, Color.TRANSPARENT, edgeType, Color.BLACK, resolveSelectedTypeface()
                )
            )
            setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, SUB_SIZES[sizeIdx])
            setBottomPaddingFraction(SUB_POS_FRACTIONS[posIdx])
        }
    }

    private fun normalizeAssSubtitle(raw: String): String {
        val persian = Regex("[\u0600-\u06FF]")
        var inEvents = false
        var fieldCount = 10
        return raw.replace("\r\n", "\n").replace("\r", "\n").split("\n").joinToString("\n") { line ->
            if (line.startsWith("[")) inEvents = line.trim().equals("[Events]", ignoreCase = true)
            if (inEvents && line.startsWith("Format:")) fieldCount = line.split(",").size
            if (!inEvents || !line.startsWith("Dialogue:")) return@joinToString line
            val fields = line.split(",", limit = fieldCount).toMutableList()
            if (fields.size < fieldCount || !persian.containsMatchIn(fields.last())) return@joinToString line
            val text = fields.last()
                .replace('\u064A', '\u06CC')
                .replace('\u0649', '\u06CC')
                .replace('\u0643', '\u06A9')
            fields[fields.lastIndex] = "\u200F" + text.replace("\\N", "\\N\u200F")
            fields.joinToString(",")
        }
    }

    private fun normalizePersianSubtitle(raw: String): String {
        if (raw.isBlank()) return raw
        if (raw.contains("[Events]", ignoreCase = true)) return normalizeAssSubtitle(raw)
        val normalized = raw
            .replace('\u064A', '\u06CC') // Arabic Yeh -> Persian Yeh
            .replace('\u0649', '\u06CC') // Alef Maksura -> Persian Yeh
            .replace('\u0643', '\u06A9') // Arabic Kaf -> Persian Kaf
        val persianRegex = Regex("[\u0600-\u06FF]")
        val timeRegex = Regex("^\\d{2}:\\d{2}:\\d{2}[,.]\\d{3}\\s*-->")
        val indexRegex = Regex("^\\d+$")
        val lines = normalized.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        val out = StringBuilder(normalized.length + lines.size * 2)
        for (idx in lines.indices) {
            val line = lines[idx]
            val trimmed = line.trim()
            val shouldAddRlm = trimmed.isNotEmpty()
                && !indexRegex.matches(trimmed)
                && !timeRegex.containsMatchIn(trimmed)
                && !trimmed.startsWith("WEBVTT")
                && !trimmed.startsWith("NOTE")
                && !trimmed.startsWith("STYLE")
                && !trimmed.startsWith("\u200F")
                && !trimmed.startsWith("\u202B")
                && !trimmed.startsWith("\u2067")
                && persianRegex.containsMatchIn(trimmed)
            if (shouldAddRlm) {
                out.append('\u200F').append(line)
            } else {
                out.append(line)
            }
            if (idx < lines.lastIndex) out.append('\n')
        }
        return out.toString()
    }

    private fun decodeSubtitleBytes(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        // Strip BOM if present
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charset.forName("UTF-16LE"))
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charset.forName("UTF-16BE"))
        }
        // Strict UTF-8 check; fall back to Windows-1256 (Persian/Arabic ANSI) on invalid bytes
        return try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: Exception) {
            try {
                String(bytes, Charset.forName("windows-1256"))
            } catch (_: Exception) {
                String(bytes, StandardCharsets.UTF_8)
            }
        }
    }

    private fun downloadSubtitleAndLoad() {
        val idForLoad = currentVideoId
        val mimeForLoad = currentSubMime
        Thread {
            var text: String? = null
            try {
                val conn = (TvIdentity.open("http://$serverAddress/subtitle?id=$idForLoad") as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                if (conn.responseCode == 200) {
                    val decoded = decodeSubtitleBytes(conn.inputStream.readBytes())
                    text = if (libassEnabled && mimeForLoad == "text/x-ssa") decoded else normalizePersianSubtitle(decoded)
                }
                conn.disconnect()
            } catch (_: Exception) {}

            runOnUiThread {
                if (!isFinishing && !isDestroyed && currentVideoId == idForLoad) {
                    rawSubtitleText = text
                    // Written here so a slow, older download can never overwrite the file
                    val subUri = writeTempSubtitleFile(text, subDelayMs, mimeForLoad)
                    lastAppliedDelayMs = subDelayMs
                    loadCurrentMedia(subUri)
                }
            }
        }.start()
    }

    private fun writeTempSubtitleFile(raw: String?, offsetMs: Long, mime: String = currentSubMime): Uri? {
        if (raw.isNullOrBlank()) return null
        return try {
            val shifted = SubtitleShifter.shift(raw, offsetMs)
            val ext = when (mime) {
                "text/vtt" -> "vtt"
                "text/x-ssa" -> "ass"
                else -> "srt"
            }
            val file = File(applicationContext.cacheDir, "localcast_active_sub.$ext")
            file.writeText(shifted, StandardCharsets.UTF_8)
            tempSubtitleFile = file
            Uri.fromFile(file)
        } catch (_: Exception) { null }
    }

    private fun applyShiftedSubtitleReload() {
        val raw = rawSubtitleText ?: return
        val p = player ?: return
        val pos = p.currentPosition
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
        p.setMediaItem(mediaItem, pos)
        p.prepare()
        p.playWhenReady = wasPlaying
        showHud(String.format(Locale.US, "سینک زیرنویس: %+.1fs", subDelayMs / 1000.0))
    }

    private fun ensurePlayerCreated() {
        if (player != null) return

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(10_000, 25_000, 2_500, 5_000)
            .setTargetBufferBytes(RAM_BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(TvIdentity.headers())
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(15_000)
            .setAllowCrossProtocolRedirects(true)

        val networkFactory = if (currentCacheMb > 0) {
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
        } else httpFactory
        // DefaultDataSource reads the local subtitle copy (file://) and sends http to the factory above
        val dataSourceFactory = DefaultDataSource.Factory(this, networkFactory)

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(if (currentIsAudio) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        var mediaSourceFactory: MediaSource.Factory = DefaultMediaSourceFactory(dataSourceFactory)
        var renderersFactory: RenderersFactory = DefaultRenderersFactory(this)
        var ass: AssHandler? = null
        if (libassEnabled) {
            try {
                val renderType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    AssRenderType.OVERLAY_OPEN_GL
                } else {
                    AssRenderType.OVERLAY_CANVAS
                }
                AssFonts.install(applicationContext)
                val created = AssHandler(renderType)
                val parsers = AssSubtitleParserFactory(created)
                val extractors = DefaultExtractorsFactory().withAssMkvSupport(parsers, created)
                mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractors)
                    .setSubtitleParserFactory(parsers)
                renderersFactory = AssRenderersFactory(created, renderersFactory)
                ass = created
            } catch (_: Throwable) {
                // No libass on this device: keep the plain subtitle renderer
            }
        }

        val builtPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setAudioAttributes(audioAttrs, true)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
        player = builtPlayer
        ass?.let { handler ->
            handler.init(builtPlayer)
            val overlay = AssSubtitleView(this, handler)
            playerView.subtitleView?.addView(overlay)
            assOverlay = overlay
        }

        playerView.player = builtPlayer

        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        networkRetries = 0
                        hideStatus()
                    }
                    Player.STATE_BUFFERING -> showStatus("در حال بافر کردن...")
                    Player.STATE_ENDED -> onMediaEnded()
                    Player.STATE_IDLE -> {}
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                initEqualizer(audioSessionId)
                if (currentIsAudio && musicParticlesEnabled) {
                    musicParticlesView.attachAudioSession(audioSessionId)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (currentIsAudio) {
                    musicParticlesView.setPlaying(isPlaying)
                    miniEqBars.setPlaying(isPlaying)
                    animateMusicCoverState(isPlaying)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val isNetwork = error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                if (isNetwork && networkRetries < MAX_NETWORK_RETRIES) {
                    networkRetries++
                    showStatus("ارتباط قطع شد؛ تلاش دوباره $networkRetries از $MAX_NETWORK_RETRIES ...")
                    handler.removeCallbacks(retryRunnable)
                    handler.postDelayed(retryRunnable, networkRetries * 2_000L)
                } else {
                    showStatus("خطا در پخش: ${error.errorCodeName}\nبرای تلاش دوباره Play را بزنید")
                }
            }
        }
        playerListener = listener
        player?.addListener(listener)
    }

    private fun loadCurrentMedia(localSubUri: Uri?) {
        ensurePlayerCreated()

        if (currentIsAudio) {
            val parts = TvPlaylistAdapter.formatDisplayTitle(currentTitle).split(" - ", " — ", limit = 2)
            var audioPos = 0
            var audioTotal = 0
            for (i in queueIds.indices) {
                if (i < queueIsAudio.size && queueIsAudio[i]) {
                    audioTotal++
                    if (i == currentIndex) audioPos = audioTotal
                }
            }
            val trackBadge = if (audioTotal > 1 && audioPos > 0) "  ·  \u200E$audioPos / $audioTotal\u200E" else ""
            if (parts.size == 2 && parts[1].isNotBlank()) {
                tvMusicTitle.text = parts[1].trim()
                tvMusicSubtitle.text = "${parts[0].trim()}$trackBadge"
            } else {
                tvMusicTitle.text = TvPlaylistAdapter.formatDisplayTitle(currentTitle)
                tvMusicSubtitle.text = "LocalCast · در حال پخش موسیقی$trackBadge"
            }
            pbMusicProgress.progress = 0
            tvMusicElapsed.text = "0:00"
            tvMusicRemaining.text = "-0:00"
            playerView.useController = false
            playerView.setShutterBackgroundColor(Color.TRANSPARENT)
            layoutMusicMode.visibility = View.VISIBLE
            layoutMusicMode.bringToFront()
            songPanel?.setCurrent(currentIndex)
            btnToggleParticles.clearFocus()
            if (songPanel?.isOpen != true) layoutMusicMode.requestFocus()
            tvCenterHud.bringToFront()
            tvOverlayStatus.bringToFront()
            panelNextEpisode.bringToFront()
            tvMusicNextUp.visibility = View.GONE
            tvMusicNextUp.alpha = 0f
            revealMusicChrome()
            animateMusicCoverState(true)
            miniEqBars.setPlaying(true)
            musicParticlesView.setEffectEnabled(musicParticlesEnabled)
            musicParticlesView.setPlaying(true)
            if (musicParticlesEnabled) {
                ensureVisualizerPermissionAndAttach(player?.audioSessionId ?: -1)
            }
            loadMusicCoverAndTheme(currentVideoId)
            handler.removeCallbacks(musicProgressRunnable)
            handler.post(musicProgressRunnable)
        } else {
            handler.removeCallbacks(musicProgressRunnable)
            musicParticlesView.setPlaying(false)
            musicParticlesView.releaseVisualizer()
            layoutMusicMode.visibility = View.GONE
            songPanel?.close()
            playerView.useController = true
        }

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

        val p = player ?: return
        p.setMediaItem(builder.build())
        loadedVideoId = currentVideoId
        val savedPos = getSavedPosition(currentVideoId)
        val savedDur = getSharedPreferences(PREFS_POSITIONS, MODE_PRIVATE).getLong("dur_$currentVideoId", 0L)
        val nearEnd = savedDur > 0L && savedPos >= (savedDur * 0.92).toLong()
        if (!nearEnd && savedPos > 10_000L && !currentIsAudio) {
            p.seekTo(savedPos)
            showHud("ادامه از محل قبلی")
        }

        p.prepare()
        p.playWhenReady = currentIsAudio || !isInBackground
        showStatus("در حال آماده‌سازی $currentTitle ...")
        handler.removeCallbacks(savePositionRunnable)
        handler.postDelayed(savePositionRunnable, SAVE_INTERVAL_MS)
    }

    private fun playOrRestart(p: Player) {
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0L)
        if (p.playbackState == Player.STATE_IDLE && p.playerError != null) {
            handler.removeCallbacks(retryRunnable)
            networkRetries = 0
            p.prepare()
        }
        p.play()
    }

    private fun onMediaEnded() {
        markWatched(currentVideoId)
        if (currentIsAudio) {
            val nextSong = (currentIndex + 1 until queueIds.size)
                .firstOrNull { it < queueIsAudio.size && queueIsAudio[it] }
            if (nextSong != null) playQueueIndex(nextSong) else showStatus("پخش به پایان رسید")
            return
        }
        val nextIdx = currentIndex + 1
        if (nextIdx in queueIds.indices) {
            tvNextTitle.text = queueTitles.getOrElse(nextIdx) { "قسمت بعدی" }
            nextCountdownSec = 5
            panelNextEpisode.visibility = View.VISIBLE
            btnPlayNextNow.requestFocus()
            handler.removeCallbacks(countdownRunnable)
            handler.post(countdownRunnable)
        } else {
            showStatus("پخش به پایان رسید")
        }
    }

    private fun startRemotePoller() {
        if (!pollingActive.compareAndSet(false, true)) return
        Thread {
            while (pollingActive.get()) {
                try {
                    val conn = (TvIdentity.open("http://$serverAddress/remote/poll") as HttpURLConnection).apply {
                        connectTimeout = 2000
                        readTimeout = 2000
                    }
                    if (conn.responseCode == 200) {
                        val cmd = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optString("cmd")
                        if (cmd.isNotBlank()) {
                            runOnUiThread { executeRemoteCommand(cmd) }
                        }
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastStatusPushMs >= 1500L) {
                        lastStatusPushMs = now
                        pushLiveStatusToPhone()
                    }
                    conn.disconnect()
                } catch (_: Exception) {}
                try { Thread.sleep(1200L) } catch (_: Exception) { break }
            }
        }.start()
    }

    private fun pushLiveStatusToPhone() {
        var title = currentTitle
        var pos = 0L
        var dur = 0L
        var playing = false
        var audioTracksJson = "[]"
        var subTracksJson = "[]"
        val latch = java.util.concurrent.CountDownLatch(1)
        runOnUiThread {
            try {
                val p = player
                if (p != null) {
                    pos = p.currentPosition.coerceAtLeast(0L)
                    dur = p.duration.coerceAtLeast(0L)
                    playing = p.isPlaying
                    if (!currentIsAudio) {
                        audioTracksJson = buildTracksJson(C.TRACK_TYPE_AUDIO, "ترک صدا")
                        subTracksJson = buildTracksJson(C.TRACK_TYPE_TEXT, "زیرنویس")
                    }
                }
            } catch (_: Exception) {}
            latch.countDown()
        }
        try { latch.await(400L, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) {}
        var conn: HttpURLConnection? = null
        try {
            val encTitle = java.net.URLEncoder.encode(title, "UTF-8")
            val encAudio = java.net.URLEncoder.encode(audioTracksJson, "UTF-8")
            val encSub = java.net.URLEncoder.encode(subTracksJson, "UTF-8")
            val urlStr = "http://$serverAddress/remote/status?title=$encTitle&pos=$pos&dur=$dur&playing=${if (playing) "1" else "0"}&particles=${if (musicParticlesEnabled) "1" else "0"}&isAudio=${if (currentIsAudio) "1" else "0"}&audioTracks=$encAudio&subTracks=$encSub&st=$playbackSpeedIdx,$aspectModeIdx,$sleepIdx,$eqPresetIndex,$fontIdx,$sizeIdx,$colorIdx,$posIdx,$bgIdx,${if (subBold) 1 else 0},$subDelayMs"
            conn = (TvIdentity.open(urlStr) as HttpURLConnection).apply {
                connectTimeout = 1500
                readTimeout = 1500
            }
            conn.responseCode
        } catch (_: Exception) {
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun executeRemoteCommand(cmd: String) {
        if (isFinishing || isDestroyed) return
        val p = player ?: return
        when {
            cmd == "toggle" -> {
                if (p.isPlaying) { p.pause(); showHud("⏸ توقف") }
                else if (currentIsAudio || !isInBackground) { playOrRestart(p); showHud("▶ ادامه") }
            }
            cmd == "seek_fwd" -> {
                p.seekTo((p.currentPosition + SEEK_STEP_MS).coerceAtLeast(0L))
                showHud("۱۰ ثانیه جلو ⏩")
            }
            cmd == "seek_back" -> {
                p.seekTo((p.currentPosition - SEEK_STEP_MS).coerceAtLeast(0L))
                showHud("⏪ ۱۰ ثانیه عقب")
            }
            cmd == "next" -> if (currentIndex + 1 in queueIds.indices) playQueueIndex(currentIndex + 1)
            cmd == "prev" -> if (currentIndex - 1 in queueIds.indices) playQueueIndex(currentIndex - 1)
            cmd.startsWith("play_item:") -> {
                val id = cmd.removePrefix("play_item:")
                val idx = queueIds.indexOf(id)
                if (idx >= 0) playQueueIndex(idx) else reloadQueueAndPlay(id)
            }
            cmd == "eq:cycle" -> {
                cycleEqualizerPreset()
            }
            cmd == "particles:toggle" -> {
                musicParticlesEnabled = !musicParticlesEnabled
                getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit()
                    .putBoolean("music_particles_enabled", musicParticlesEnabled)
                    .apply()
                musicParticlesView.setEffectEnabled(musicParticlesEnabled)
                btnToggleParticles.text = if (musicParticlesEnabled) "ذرات: روشن" else "ذرات: خاموش"
                if (musicParticlesEnabled && currentIsAudio) {
                    musicParticlesView.attachAudioSession(p.audioSessionId)
                    musicParticlesView.setPlaying(p.isPlaying)
                }
                showHud(if (musicParticlesEnabled) "ذرات ریتمیک روشن شد" else "ذرات ریتمیک خاموش شد")
            }
            cmd == "sub:cycle" -> {
                cycleSubtitleTrack()
                showHud(btnSubTrack.text.toString())
            }
            cmd.startsWith("audio:select:") -> {
                val idx = cmd.removePrefix("audio:select:").toIntOrNull()
                if (idx != null) {
                    selectAudioTrack(idx)
                    showHud(btnAudioTrack.text.toString())
                }
            }
            cmd.startsWith("sub:select:") -> {
                val idx = cmd.removePrefix("sub:select:").toIntOrNull()
                if (idx != null) {
                    selectSubtitleTrack(idx)
                    showHud(btnSubTrack.text.toString())
                }
            }
            cmd == "sub_font:cycle" -> {
                fontIdx = (fontIdx + 1) % FONT_LABELS.size
                saveSubPrefs(); applySubtitleStyle(); updateSubtitleSettingsLabels()
                showHud("فونت زیرنویس: ${FONT_LABELS[fontIdx]}")
            }
            cmd == "sub_size:cycle" -> {
                sizeIdx = (sizeIdx + 1) % SUB_SIZES.size
                saveSubPrefs(); applySubtitleStyle(); updateSubtitleSettingsLabels()
                showHud("اندازه زیرنویس: ${SUB_SIZE_LABELS[sizeIdx]}")
            }
            cmd == "sub_color:cycle" -> {
                colorIdx = (colorIdx + 1) % SUB_COLORS.size
                saveSubPrefs(); applySubtitleStyle(); updateSubtitleSettingsLabels()
                showHud("رنگ زیرنویس: ${SUB_COLOR_LABELS[colorIdx]}")
            }
            cmd == "sub_bg:cycle" -> {
                bgIdx = (bgIdx + 1) % SUB_BG_LABELS.size
                saveSubPrefs(); applySubtitleStyle(); updateSubtitleSettingsLabels()
                showHud("پس‌زمینه زیرنویس: ${SUB_BG_LABELS[bgIdx]}")
            }
            cmd == "sub_pos:cycle" -> {
                posIdx = (posIdx + 1) % SUB_POS_LABELS.size
                saveSubPrefs(); applySubtitleStyle(); updateSubtitleSettingsLabels()
                showHud("موقعیت زیرنویس: ${SUB_POS_LABELS[posIdx]}")
            }
            cmd == "sub_bold:toggle" -> {
                subBold = !subBold
                saveSubPrefs(); applySubtitleStyle(); updateSubtitleSettingsLabels()
                showHud(if (subBold) "ضخامت زیرنویس: پررنگ" else "ضخامت زیرنویس: معمولی")
            }
            cmd == "sub_delay:-500" -> changeSubDelayFromPhone(subDelayMs - 500L)
            cmd == "sub_delay:+500" -> changeSubDelayFromPhone(subDelayMs + 500L)
            cmd == "sub_delay:0" -> changeSubDelayFromPhone(0L)
            cmd == "sub_reset" -> {
                resetSubtitleSettings()
            }
            cmd.startsWith("seek_to:") -> {
                val targetMs = cmd.removePrefix("seek_to:").toLongOrNull()
                if (targetMs != null) {
                    p.seekTo(targetMs.coerceAtLeast(0L))
                    val sec = (targetMs / 1000L).coerceAtLeast(0L)
                    showHud(String.format(Locale.US, "پرش به %02d:%02d", sec / 60L, sec % 60L))
                }
            }
            cmd == "vol:up" -> {
                val am = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager
                am?.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, android.media.AudioManager.FLAG_SHOW_UI)
                showHud("صدا +")
            }
            cmd == "vol:down" -> {
                val am = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager
                am?.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, android.media.AudioManager.FLAG_SHOW_UI)
                showHud("صدا −")
            }
            cmd == "mute:toggle" -> {
                val am = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager
                am?.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_TOGGLE_MUTE, android.media.AudioManager.FLAG_SHOW_UI)
                showHud("بی‌صدا / وصل صدا")
            }
            cmd == "speed:cycle" -> {
                playbackSpeedIdx = (playbackSpeedIdx + 1) % playbackSpeeds.size
                val spd = playbackSpeeds[playbackSpeedIdx]
                p.setPlaybackSpeed(spd)
                showHud("سرعت پخش: ${spd}×")
            }
            cmd == "aspect:cycle" -> {
                aspectModeIdx = (aspectModeIdx + 1) % 3
                val mode = when (aspectModeIdx) {
                    0 -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                    1 -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
                    else -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                }
                val label = when (aspectModeIdx) {
                    0 -> "استاندارد (Fit)"
                    1 -> "تمام‌صفحه (Fill)"
                    else -> "زوم (Zoom)"
                }
                playerView.resizeMode = mode
                showHud("کادر تصویر: $label")
            }
            cmd == "sleep:cycle" -> {
                handler.removeCallbacks(sleepStopRunnable)
                sleepIdx = (sleepIdx + 1) % sleepMinutesList.size
                val mins = sleepMinutesList[sleepIdx]
                if (mins > 0) {
                    handler.postDelayed(sleepStopRunnable, mins * 60_000L)
                    showHud("تایمر خواب: $mins دقیقه")
                } else {
                    showHud("تایمر خواب: خاموش")
                }
            }
            cmd == "stop_exit" || cmd == "stop_bg" -> {
                p.pause()
                playerView.player = null
                TvBackgroundAudio.stopAndRelease()
                finish()
            }
            cmd == "audio:cycle" -> {
                val audioGroup = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                if (audioGroup.isNotEmpty()) {
                    selectedAudioTrackIdx = (selectedAudioTrackIdx + 1) % audioGroup.size
                    val target = audioGroup[selectedAudioTrackIdx]
                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                        .setOverrideForType(androidx.media3.common.TrackSelectionOverride(target.mediaTrackGroup, 0))
                        .build()
                    showHud("صدا: ترک ${selectedAudioTrackIdx + 1}")
                }
            }
        }
    }

    // Several quick taps on the phone end in one video reload, not one per tap
    private fun changeSubDelayFromPhone(newDelayMs: Long) {
        subDelayMs = newDelayMs
        updateSubtitleSettingsLabels()
        showHud(String.format(Locale.US, "زمان زیرنویس: %+.1fs", subDelayMs / 1000.0))
        handler.removeCallbacks(subDelayReloadRunnable)
        handler.postDelayed(subDelayReloadRunnable, SUB_DELAY_DEBOUNCE_MS)
    }

    /** The phone picked something outside this queue: another folder, or a newly added file. */
    private fun reloadQueueAndPlay(id: String) {
        Thread {
            val items = TvPlaylistSource.fetchSorted(serverAddress)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val idx = items?.indexOfFirst { it.id == id } ?: -1
                if (items == null || idx < 0) {
                    showHud("این فایل از گوشی دریافت نشد")
                    return@runOnUiThread
                }
                songPanel?.close()
                queueIds = ArrayList(items.map { it.id })
                queueTitles = ArrayList(items.map { it.title })
                queueIsAudio = items.map { it.isAudio }.toBooleanArray()
                queueHasSub = items.map { it.hasSubtitle }.toBooleanArray()
                queueSubMime = ArrayList(items.map { it.subtitleMimeType })
                playQueueIndex(idx)
            }
        }.start()
    }

    private fun updateTopBadge() {
        val cacheLabel = if (currentCacheMb == 0) "رم" else "کش ${currentCacheMb}MB"
        tvTopBadge.text = "$currentTitle  •  $cacheLabel  •  صدا: ${EQ_NAMES[eqPresetIndex]}"
        if (::btnPlayerAudioEq.isInitialized) {
            btnPlayerAudioEq.text = "صدا: ${EQ_NAMES[eqPresetIndex]}"
        }
    }

    private fun cycleEqualizerPreset() {
        eqPresetIndex = (eqPresetIndex + 1) % EQ_NAMES.size
        getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit().putInt("eq_preset_idx", eqPresetIndex).apply()
        applyEqualizerPreset()
        updateTopBadge()
        showHud("اکولایزر: ${EQ_NAMES[eqPresetIndex]}")
    }

    // Pure Audio Bypass: completely release Equalizer when preset is Flat (0)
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
                try { equalizer = android.media.audiofx.Equalizer(0, sessionId).apply { enabled = true } }
                catch (_: Exception) { equalizer = null; return }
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

    private fun isVideoProgressFocused(): Boolean {
        val focused = currentFocus ?: return false
        return focused.id == androidx.media3.ui.R.id.exo_progress
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (currentIsAudio) revealMusicChrome()
            if (panelNextEpisode.visibility == View.VISIBLE && event.keyCode == KeyEvent.KEYCODE_BACK) {
                handler.removeCallbacks(countdownRunnable)
                panelNextEpisode.visibility = View.GONE
                return true
            }
            if (panelSubtitleSettings.visibility == View.VISIBLE) {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    panelSubtitleSettings.visibility = View.GONE
                    if (subDelayMs != lastAppliedDelayMs) applyShiftedSubtitleReload()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
            if (!currentIsAudio && playerView.isControllerFullyVisible && event.keyCode == KeyEvent.KEYCODE_BACK) {
                playerView.hideController()
                return true
            }

            val panel = songPanel
            if (panel != null && panel.isOpen) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_BACK -> { panel.close(); return true }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> return true
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> return super.dispatchKeyEvent(event)
                }
            }

            val p = player
            if (p != null) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        p.seekTo((p.currentPosition + SEEK_STEP_MS).coerceAtLeast(0L))
                        showHud("۱۰ ثانیه جلو ⏩")
                        if (!currentIsAudio) playerView.showController()
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        p.seekTo((p.currentPosition - SEEK_STEP_MS).coerceAtLeast(0L))
                        showHud("⏪ ۱۰ ثانیه عقب")
                        if (!currentIsAudio) playerView.showController()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (currentIsAudio) {
                            if (!pbMusicProgress.isFocused) {
                                val songs = songPanel ?: SongPanel(this) { playQueueIndex(it) }.also { songPanel = it }
                                songs.open(queueIds, queueTitles, queueIsAudio, currentIndex, serverAddress)
                                return true
                            }
                            p.seekTo((p.currentPosition + SEEK_STEP_MS).coerceAtLeast(0L))
                            showHud("۱۰ ثانیه جلو ⏩")
                            return true
                        }
                        if (playerView.isControllerFullyVisible && isVideoProgressFocused()) {
                            p.seekTo((p.currentPosition + SEEK_STEP_MS).coerceAtLeast(0L))
                            showHud("۱۰ ثانیه جلو ⏩")
                            playerView.showController()
                            return true
                        }
                        return super.dispatchKeyEvent(event)
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (currentIsAudio) {
                            p.seekTo((p.currentPosition - SEEK_STEP_MS).coerceAtLeast(0L))
                            showHud("⏪ ۱۰ ثانیه عقب")
                            return true
                        }
                        if (playerView.isControllerFullyVisible && isVideoProgressFocused()) {
                            p.seekTo((p.currentPosition - SEEK_STEP_MS).coerceAtLeast(0L))
                            showHud("⏪ ۱۰ ثانیه عقب")
                            playerView.showController()
                            return true
                        }
                        return super.dispatchKeyEvent(event)
                    }
                    KeyEvent.KEYCODE_MEDIA_NEXT -> {
                        if (currentIndex + 1 in queueIds.indices) {
                            playQueueIndex(currentIndex + 1)
                            showHud("⏭ مورد بعدی")
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                        if (currentIndex - 1 in queueIds.indices) {
                            playQueueIndex(currentIndex - 1)
                            showHud("⏮ مورد قبلی")
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_MENU -> {
                        if (!currentIsAudio) {
                            panelSubtitleSettings.visibility = View.VISIBLE
                            btnAudioTrack.requestFocus()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (currentIsAudio) {
                            if (pbMusicProgress.isFocused) layoutMusicMode.requestFocus()
                            else btnToggleParticles.requestFocus()
                            return true
                        }
                        if (!playerView.isControllerFullyVisible) {
                            playerView.showController()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (currentIsAudio && btnToggleParticles.hasFocus()) {
                            btnToggleParticles.clearFocus()
                            layoutMusicMode.requestFocus()
                            return true
                        }
                        if (currentIsAudio) {
                            pbMusicProgress.requestFocus()
                            return true
                        }
                        if (!currentIsAudio && !playerView.isControllerFullyVisible) {
                            playerView.showController()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (currentIsAudio) {
                            if (btnToggleParticles.hasFocus()) {
                                return super.dispatchKeyEvent(event)
                            }
                            if (p.isPlaying) { p.pause(); showHud("⏸ توقف") }
                            else { playOrRestart(p); showHud("▶ ادامه") }
                            return true
                        }
                        if (!playerView.isControllerFullyVisible) {
                            playerView.showController()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (p.isPlaying) { p.pause(); showHud("⏸ توقف") }
                        else { playOrRestart(p); showHud("▶ ادامه") }
                        if (!currentIsAudio) playerView.showController()
                        return true
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun ensureVisualizerPermissionAndAttach(sessionId: Int) {
        if (!musicParticlesEnabled) return
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            if (sessionId > 0) musicParticlesView.attachAudioSession(sessionId)
        } else if (!askedVisualizerPerm && android.os.Build.VERSION.SDK_INT >= 23) {
            askedVisualizerPerm = true
            try {
                requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_VISUALIZER_PERM)
            } catch (_: Exception) {}
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_VISUALIZER_PERM &&
            grantResults.isNotEmpty() &&
            grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED &&
            musicParticlesEnabled && currentIsAudio
        ) {
            player?.audioSessionId?.let { sid -> musicParticlesView.attachAudioSession(sid) }
        }
    }

    private fun animateMusicCoverState(isPlaying: Boolean) {
        val targetScale = if (isPlaying) 1.0f else 0.91f
        val targetAlpha = if (isPlaying) 1.0f else 0.72f
        val glowAlpha = if (isPlaying) 0.90f else 0.35f
        val targetTz = if (isPlaying) 4f * resources.displayMetrics.density else -8f * resources.displayMetrics.density
        musicCoverCard.animate().scaleX(targetScale).scaleY(targetScale).alpha(targetAlpha).translationZ(targetTz).setDuration(260).start()
        musicCoverGlow.animate().alpha(glowAlpha).setDuration(260).start()
    }

    private fun revealMusicChrome() {
        handler.removeCallbacks(musicChromeHideRunnable)
        btnToggleParticles.animate().alpha(1f).setDuration(180).start()
        tvMusicHint.animate().alpha(1f).setDuration(180).start()
        handler.postDelayed(musicChromeHideRunnable, 5000L)
    }

    private fun updateMusicNextUpPreview(durMs: Long, posMs: Long) {
        if (durMs <= 0L || (durMs - posMs) > 20_000L) {
            if (tvMusicNextUp.visibility == View.VISIBLE) {
                tvMusicNextUp.animate().alpha(0f).setDuration(250).withEndAction {
                    tvMusicNextUp.visibility = View.GONE
                }.start()
            }
            return
        }
        var nextTitle: String? = null
        for (i in (currentIndex + 1) until queueIds.size) {
            if (i < queueIsAudio.size && queueIsAudio[i]) {
                nextTitle = queueTitles.getOrElse(i) { null }
                break
            }
        }
        if (nextTitle.isNullOrBlank()) return
        val formatted = TvPlaylistAdapter.formatDisplayTitle(nextTitle)
        tvMusicNextUp.text = "بعدی: $formatted"
        if (tvMusicNextUp.visibility != View.VISIBLE) {
            tvMusicNextUp.alpha = 0f
            tvMusicNextUp.visibility = View.VISIBLE
            tvMusicNextUp.animate().alpha(1f).setDuration(300).start()
        }
    }

    private fun formatTimeShort(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return if (m >= 60L) {
            String.format(Locale.US, "%d:%02d:%02d", m / 60L, m % 60L, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    private fun applyMusicAmbientColors(dominantColor: Int, accentColor: Int) {
        val bgHsv = FloatArray(3)
        Color.colorToHSV(dominantColor, bgHsv)
        bgHsv[1] = (bgHsv[1] * 1.45f).coerceIn(0f, 1f)
        bgHsv[2] = bgHsv[2].coerceIn(0.55f, 0.82f)
        var richBase = Color.HSVToColor(bgHsv)
        // Very light hues (yellow, cyan) are darkened so white text stays readable
        while (ColorUtils.calculateLuminance(richBase) > 0.22 && bgHsv[2] > 0.3f) {
            bgHsv[2] -= 0.04f
            richBase = Color.HSVToColor(bgHsv)
        }

        val midTone = ColorUtils.blendARGB(richBase, Color.BLACK, 0.6f)
        val deepBlack = Color.parseColor("#050507")
        val grad = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(richBase, midTone, deepBlack)
        )
        musicBgGradient.background = grad

        val d = resources.displayMetrics.density
        // Emit soft luminous glow outward from the cover border using the accent color
        val acR = Color.red(accentColor)
        val acG = Color.green(accentColor)
        val acB = Color.blue(accentColor)
        musicCoverGlow.background = CoverGlowDrawable(accentColor, d)

        val rimWidthPx = (3.4f * d).toInt().coerceAtLeast(4)
        val rimStrokeColor = Color.argb(242, acR, acG, acB)
        val coverFrameDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * d
            setColor(Color.parseColor("#141418"))
            setStroke(rimWidthPx, rimStrokeColor)
        }
        musicCoverCard.background = coverFrameDrawable
        musicCoverCard.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        musicCoverCard.clipToOutline = true
        musicCoverCard.elevation = 18f * d
        val rimOverlay = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            // The stroke is centred half a width inside the edge, so its radius must shrink by the
            // same amount for the outer corner to match the clipped cover
            cornerRadius = 14f * d - rimWidthPx / 2f
            setColor(Color.TRANSPARENT)
            setStroke(rimWidthPx, rimStrokeColor)
        }
        musicCoverCard.foreground = rimOverlay
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val borderGlowColor = Color.argb(245, acR, acG, acB)
            musicCoverCard.outlineSpotShadowColor = borderGlowColor
            musicCoverCard.outlineAmbientShadowColor = borderGlowColor
        }
        miniEqBars.setBarColor(accentColor)
        pbMusicProgress.progressTintList = ColorStateList.valueOf(accentColor)
        musicParticlesView.setAccentColor(accentColor)
    }

    private fun extractCoverColors(bmp: Bitmap): Pair<Int, Int> {
        val scaled = try { Bitmap.createScaledBitmap(bmp, 32, 32, true) } catch (_: Exception) { bmp }
        val bucketCount = 24 // 15° Hue buckets
        val bCount = IntArray(bucketCount)
        val bSumR = LongArray(bucketCount)
        val bSumG = LongArray(bucketCount)
        val bSumB = LongArray(bucketCount)
        val bSumSat = FloatArray(bucketCount)
        val bSumVal = FloatArray(bucketCount)

        var sumR = 0L; var sumG = 0L; var sumB = 0L; var total = 0
        var chromaticTotal = 0
        val hsv = FloatArray(3)
        for (y in 0 until scaled.height) {
            for (x in 0 until scaled.width) {
                val c = scaled.getPixel(x, y)
                val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                sumR += r; sumG += g; sumB += b; total++
                Color.colorToHSV(c, hsv)
                val hue = hsv[0]; val sat = hsv[1]; val valB = hsv[2]
                if (sat > 0.16f && valB > 0.12f) {
                    val idx = ((hue / 15f).toInt()).coerceIn(0, bucketCount - 1)
                    bCount[idx]++
                    bSumR[idx] += r
                    bSumG[idx] += g
                    bSumB[idx] += b
                    bSumSat[idx] += sat
                    bSumVal[idx] += valB
                    chromaticTotal++
                }
            }
        }
        if (scaled !== bmp) {
            try { scaled.recycle() } catch (_: Exception) {}
        }

        val avg = if (total > 0) {
            Color.rgb((sumR / total).toInt(), (sumG / total).toInt(), (sumB / total).toInt())
        } else {
            Color.parseColor("#2A2A34")
        }

        // 1. Dominant background color: most frequent Hue bucket covering >= 8% of the cover
        var domIdx = -1
        var maxCount = 0
        for (i in 0 until bucketCount) {
            if (bCount[i] > maxCount) {
                maxCount = bCount[i]
                domIdx = i
            }
        }
        val finalDom = if (domIdx >= 0 && total > 0 && chromaticTotal >= (total * 0.08f)) {
            val cnt = bCount[domIdx]
            Color.rgb((bSumR[domIdx] / cnt).toInt(), (bSumG[domIdx] / cnt).toInt(), (bSumB[domIdx] / cnt).toInt())
        } else {
            avg
        }

        // 2. Accent color: vivid Hue bucket with at least 5% pixel share (no single-pixel glitches)
        val minAccentShare = (total * 0.05f).toInt().coerceAtLeast(1)
        var accIdx = -1
        var bestAccScore = -1f
        for (i in 0 until bucketCount) {
            val cnt = bCount[i]
            if (cnt >= minAccentShare) {
                val meanSat = bSumSat[i] / cnt
                val meanVal = bSumVal[i] / cnt
                val share = cnt.toFloat() / total.coerceAtLeast(1)
                val score = meanSat * 1.35f + share * 0.55f + (if (meanVal in 0.35f..0.95f) 0.35f else 0.1f)
                if (score > bestAccScore) {
                    bestAccScore = score
                    accIdx = i
                }
            }
        }

        val rawAccent = when {
            accIdx >= 0 -> {
                val cnt = bCount[accIdx]
                Color.rgb((bSumR[accIdx] / cnt).toInt(), (bSumG[accIdx] / cnt).toInt(), (bSumB[accIdx] / cnt).toInt())
            }
            domIdx >= 0 -> finalDom
            else -> Color.parseColor("#E4E4E7")
        }

        Color.colorToHSV(rawAccent, hsv)
        hsv[1] = (hsv[1] * 1.18f).coerceIn(0f, 1f)
        if (hsv[2] < 0.86f) hsv[2] = 0.96f
        val finalAccent = if (total > 0 && (accIdx >= 0 || domIdx >= 0)) Color.HSVToColor(hsv) else Color.parseColor("#E4E4E7")
        return Pair(finalDom, finalAccent)
    }

    private fun loadMusicCoverAndTheme(mediaId: String) {
        ivMusicCoverArt.tag = mediaId
        ivMusicCoverArt.visibility = View.GONE
        ivMusicPlaceholder.visibility = View.VISIBLE
        Thread {
            var bmp: Bitmap? = null
            // Check shared TV disk cache first (zero network wait)
            try {
                val safe = mediaId.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val f = File(applicationContext.cacheDir, "tv_thumbs_v2/$safe.jpg")
                if (f.exists() && f.length() > 100L) {
                    bmp = BitmapFactory.decodeFile(f.absolutePath)
                }
            } catch (_: Exception) {}

            if (bmp == null && serverAddress.isNotBlank()) {
                var conn: HttpURLConnection? = null
                try {
                    conn = (TvIdentity.open("http://$serverAddress/thumb?id=$mediaId") as HttpURLConnection).apply {
                        connectTimeout = 3500
                        readTimeout = 3500
                    }
                    if (conn.responseCode == 200) {
                        val bytes = conn.inputStream.use { it.readBytes() }
                        bmp = TvPlaylistAdapter.decodeSampledBitmap(bytes, 512, 512)
                    }
                } catch (_: Exception) {
                } finally {
                    try { conn?.disconnect() } catch (_: Exception) {}
                }
            }

            val loaded = bmp ?: run {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && ivMusicCoverArt.tag == mediaId) {
                        applyMusicAmbientColors(Color.parseColor("#7F1D1D"), Color.parseColor("#F43F5E"))
                    }
                }
                return@Thread
            }
            val (dom, acc) = extractCoverColors(loaded)
            runOnUiThread {
                if (!isFinishing && !isDestroyed && ivMusicCoverArt.tag == mediaId) {
                    ivMusicCoverArt.setImageBitmap(loaded)
                    ivMusicCoverArt.visibility = View.VISIBLE
                    ivMusicPlaceholder.visibility = View.GONE
                    applyMusicAmbientColors(dom, acc)
                }
            }
        }.start()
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
        val id = loadedVideoId ?: return
        if (id == "default") return
        val pos = p.currentPosition
        val dur = p.duration
        if (pos > 10_000L) {
            val editor = getSharedPreferences(PREFS_POSITIONS, MODE_PRIVATE).edit()
            editor.putLong(id, pos)
            if (dur > 0L) {
                editor.putLong("dur_$id", dur)
                if (pos >= (dur * 0.92).toLong()) {
                    editor.putBoolean("done_$id", true)
                }
            }
            editor.apply()
        }
    }

    private fun getSavedPosition(videoId: String): Long {
        if (videoId == "default") return 0L
        return getSharedPreferences(PREFS_POSITIONS, MODE_PRIVATE).getLong(videoId, 0L)
    }

    private fun markWatched(videoId: String) {
        if (videoId == "default") return
        getSharedPreferences(PREFS_POSITIONS, MODE_PRIVATE).edit()
            .putBoolean("done_$videoId", true)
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
        handler.removeCallbacks(musicProgressRunnable)
        handler.removeCallbacks(musicChromeHideRunnable)
        musicParticlesView.setPlaying(false)
        miniEqBars.setPlaying(false)
        musicParticlesView.releaseVisualizer()
        saveCurrentPosition()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (currentIsAudio && layoutMusicMode.visibility == View.VISIBLE) {
            handler.removeCallbacks(musicProgressRunnable)
            handler.post(musicProgressRunnable)
            if (musicParticlesEnabled) {
                musicParticlesView.setPlaying(player?.isPlaying == true)
                player?.audioSessionId?.let { sid -> musicParticlesView.attachAudioSession(sid) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        isInBackground = false
    }

    override fun onStop() {
        isInBackground = true
        if (!currentIsAudio) player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        pollingActive.set(false)
        handler.removeCallbacks(savePositionRunnable)
        handler.removeCallbacks(hideHudRunnable)
        handler.removeCallbacks(countdownRunnable)
        handler.removeCallbacks(musicProgressRunnable)
        handler.removeCallbacks(musicChromeHideRunnable)
        handler.removeCallbacks(sleepStopRunnable)
        handler.removeCallbacks(retryRunnable)
        handler.removeCallbacks(subDelayReloadRunnable)
        assOverlay?.let { playerView.subtitleView?.removeView(it) }
        assOverlay = null
        songPanel?.release()
        musicParticlesView.releaseVisualizer()
        saveCurrentPosition()
        super.onDestroy()
        val activePlayer = player
        val keepAudioAlive = currentIsAudio && activePlayer != null &&
            activePlayer.playbackState != Player.STATE_ENDED &&
            activePlayer.playbackState != Player.STATE_IDLE &&
            (try { activePlayer.isPlaying || activePlayer.playWhenReady } catch (_: Exception) { false })
        if (keepAudioAlive && activePlayer != null) {
            playerListener?.let { try { activePlayer.removeListener(it) } catch (_: Exception) {} }
            playerListener = null
            playerView.player = null
            val audioUrls = ArrayList<String>()
            val audioTitles = ArrayList<String>()
            var audioIdx = -1
            for (i in queueIds.indices) {
                val isAud = i < queueIsAudio.size && queueIsAudio[i]
                if (isAud) {
                    if (i == currentIndex) audioIdx = audioUrls.size
                    audioUrls.add("http://$serverAddress/video?id=${queueIds[i]}")
                    audioTitles.add(queueTitles.getOrElse(i) { "موزیک" })
                }
            }
            TvBackgroundAudio.handoff(
                applicationContext,
                serverAddress,
                activePlayer,
                equalizer,
                simpleCache,
                streamCacheDir,
                tempSubtitleFile,
                currentTitle,
                audioUrls,
                audioTitles,
                audioIdx
            )
            equalizer = null
            player = null
            simpleCache = null
            streamCacheDir = null
            tempSubtitleFile = null
        } else {
            try { equalizer?.release() } catch (_: Exception) {}
            equalizer = null
            playerListener?.let { l -> try { player?.removeListener(l) } catch (_: Exception) {} }
            playerListener = null
            playerView.player = null
            player?.release()
            player = null
            try { simpleCache?.release() } catch (_: Exception) {}
            simpleCache = null
            try { streamCacheDir?.deleteRecursively() } catch (_: Exception) {}
            try { tempSubtitleFile?.delete() } catch (_: Exception) {}
        }
    }
}
