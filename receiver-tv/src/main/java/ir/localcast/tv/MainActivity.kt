package ir.localcast.tv

import android.content.Intent
import android.graphics.Color
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity() {

    private companion object {
        // How long the current phone may stay silent before another one is accepted
        const val SERVER_STALE_MS = 12_000L
    }

    private lateinit var tvDrawerLayout: DrawerLayout
    private lateinit var tvMainFrame: FrameLayout
    private lateinit var ivHeroBackdrop: ImageView
    private lateinit var viewBackdropScrim: View
    private lateinit var rootTvScroll: androidx.core.widget.NestedScrollView
    private lateinit var tvDrawerContainer: ScrollView
    private lateinit var btnTvOpenMenu: ImageButton
    private lateinit var btnTvCloseMenu: Button
    private lateinit var tvDrawerTitle: TextView
    private lateinit var tvBrandTitle: TextView
    private lateinit var tvStatusPill: TextView
    private lateinit var btnStopBgAudio: Button
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var vpnCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private val homePollGeneration = AtomicInteger(0)
    private var lastServerOkMs = -SERVER_STALE_MS
    private var lastPlaylistSignature: String = ""
    private val autoRefreshRunnable = object : Runnable {
        override fun run() {
            if (!isFinishing && !isDestroyed && currentServerAddress.isNotBlank()) {
                fetchPlaylist(currentServerAddress, silent = true)
            }
            mainHandler.postDelayed(this, 5000L)
        }
    }
    private lateinit var tvVpnBanner: TextView

    // Hero Spotlight views
    private lateinit var tvHeroEyebrow: TextView
    private lateinit var tvHeroTitle: TextView
    private lateinit var tvHeroMeta: TextView
    private lateinit var btnHeroPlay: Button
    private lateinit var btnOpenFoldersModal: Button
    private lateinit var heroArtCard: FrameLayout
    private lateinit var ivHeroArtPlaceholder: ImageView
    private lateinit var ivHeroArt: ImageView

    // Drawer views
    private lateinit var panelConnection: LinearLayout
    private lateinit var tvConnectHeading: TextView
    private lateinit var etManualAddress: EditText
    private lateinit var btnAutoGateway: Button
    private lateinit var btnLoadPlaylist: Button
    private lateinit var tvNetworkMeta: TextView
    private lateinit var tvConnectHint: TextView
    private lateinit var panelCache: LinearLayout
    private lateinit var tvCacheSelected: TextView

    // Playlist views
    private lateinit var tvPlaylistHeading: TextView
    private lateinit var tvBottomHint: TextView
    private lateinit var cardWaiting: LinearLayout
    private lateinit var tvWaitingTitle: TextView
    private lateinit var tvWaitingSub: TextView
    private lateinit var playlistSectionRoot: LinearLayout
    private lateinit var rvTvPlaylist: RecyclerView

    private lateinit var cacheButtons: Map<Int, Button>
    private lateinit var adapter: TvPlaylistAdapter
    private lateinit var modes: BrowserModes

    private val allItems = mutableListOf<TvMediaItem>()
    private val folders = mutableListOf<String>()
    private var selectedFolder: String = "" // "" is the top level
    private var focusedIndex: Int = 0
    private var selectedCacheMb: Int = 100
    private var isLightTheme: Boolean = false
    private var currentServerAddress: String = ""
    private val listening = AtomicBoolean(false)
    private var udpSocket: DatagramSocket? = null
    private var isFetchingPlaylist = false
    private var approvalHintShown = false
    private val heroThumbExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TvIdentity.init(this)
        setContentView(R.layout.activity_main)

        bindViews()

        val prefs = getSharedPreferences("localcast_tv", MODE_PRIVATE)
        selectedCacheMb = prefs.getInt("cache_mb", 100)
        isLightTheme = false // the TV app is dark only
        val gatewayIp = getHotspotGatewayIp()
        val lastAddr = prefs.getString("last_address", "") ?: ""
        val initialAddr = if (lastAddr.isNotBlank()) lastAddr else if (gatewayIp != null) "$gatewayIp:8080" else "192.168.43.1:8080"
        etManualAddress.setText(initialAddr)
        currentServerAddress = initialAddr

        tvNetworkMeta.text = "IP تلویزیون: ${getLocalIp()}" + if (gatewayIp != null) "  •  دروازه: $gatewayIp" else ""

        cacheButtons.forEach { (mb, btn) ->
            btn.setOnClickListener { setCacheMb(mb) }
            attachFocusZoom(btn, 1.05f)
        }
        updateCacheUi()

        attachFocusZoom(btnTvOpenMenu, 1.05f)
        attachFocusZoom(btnHeroPlay, 1.05f)
        attachFocusZoom(btnOpenFoldersModal, 1.05f)
        heroArtCard.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        heroArtCard.clipToOutline = true
        attachFocusZoom(heroArtCard, 1.03f)
        attachFocusZoom(btnAutoGateway, 1.04f)
        attachFocusZoom(btnLoadPlaylist, 1.04f)

        adapter = TvPlaylistAdapter(
            items = mutableListOf(),
            serverAddress = currentServerAddress,
            onFocusItem = { _, index ->
                if (focusedIndex != index) {
                    focusedIndex = index
                    updateHeroSpotlight()
                }
            },
            onClick = { _, index ->
                focusedIndex = index
                updateHeroSpotlight()
                openTile(index)
            }
        )
        rvTvPlaylist.layoutManager = GridLayoutManager(this, 4)
        rvTvPlaylist.isNestedScrollingEnabled = false
        rvTvPlaylist.adapter = adapter

        applyTheme()
        updateHeroSpotlight()

        modes = BrowserModes(this, allItems, folders, { currentServerAddress }, adapter,
            { list, i -> openPlayerAtIndex(currentServerAddress, list, i) },
            { tvDrawerLayout.openDrawer(GravityCompat.START) })
        val drawer = panelConnection.parent as ViewGroup
        var at = drawer.indexOfChild(panelConnection)
        listOf("خانه" to BrowserModes.Mode.HOME, "حالت پوشه" to BrowserModes.Mode.FOLDER,
            "حالت موزیک" to BrowserModes.Mode.MUSIC).forEach { (label, m) ->
            val b = Button(this).apply {
                text = label
                setTextColor(Color.WHITE)
                setBackgroundResource(R.drawable.tv_chip_bg)
                setOnClickListener {
                    modes.show(m)
                    tvDrawerLayout.closeDrawer(GravityCompat.START)
                }
            }
            attachFocusZoom(b, 1.05f)
            drawer.addView(b, at++, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })
        }

        tvDrawerLayout.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) {
                tvMainFrame.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                btnTvCloseMenu.post { btnTvCloseMenu.requestFocus() }
            }

            override fun onDrawerClosed(drawerView: View) {
                tvMainFrame.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                if (modes.mode == BrowserModes.Mode.HOME) btnTvOpenMenu.post { btnTvOpenMenu.requestFocus() }
                else modes.focusFirst()
            }
        })
        btnTvOpenMenu.setOnClickListener { tvDrawerLayout.openDrawer(GravityCompat.START) }
        btnTvCloseMenu.setOnClickListener { tvDrawerLayout.closeDrawer(GravityCompat.START) }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (tvDrawerLayout.isDrawerOpen(GravityCompat.START)) {
                    tvDrawerLayout.closeDrawer(GravityCompat.START)
                } else if (modes.handleBack()) {
                    return
                } else if (selectedFolder.isNotEmpty()) {
                    openDir(parentOf(selectedFolder), selectedFolder)
                } else if (rvTvPlaylist.hasFocus()) {
                    rvTvPlaylist.scrollToPosition(0)
                    btnHeroPlay.requestFocus()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })
        btnOpenFoldersModal.setOnClickListener { showFoldersModal() }
        findViewById<Button>(R.id.btnFolderBack).let { back ->
            attachFocusZoom(back, 1.05f)
            back.setOnClickListener { openDir(parentOf(selectedFolder), selectedFolder) }
        }
        btnStopBgAudio.setOnClickListener {
            TvBackgroundAudio.stopAndRelease()
            updateBgAudioUi()
        }

        btnHeroPlay.setOnClickListener {
            if (getTiles().isEmpty()) tvDrawerLayout.openDrawer(GravityCompat.START)
            else openTile(focusedIndex.coerceIn(0, getTiles().lastIndex))
        }

        heroArtCard.setOnClickListener {
            if (getTiles().isEmpty()) tvDrawerLayout.openDrawer(GravityCompat.START)
            else openTile(focusedIndex.coerceIn(0, getTiles().lastIndex))
        }


        btnAutoGateway.setOnClickListener {
            val gw = getHotspotGatewayIp()
            if (gw != null) {
                val addr = "$gw:8080"
                etManualAddress.setText(addr)
                currentServerAddress = addr
                lastServerOkMs = android.os.SystemClock.elapsedRealtime()
                fetchPlaylist(addr)
            } else {
                Toast.makeText(this, "دروازه شبکه پیدا نشد؛ IP را از گوشی وارد کنید", Toast.LENGTH_SHORT).show()
            }
        }

        btnLoadPlaylist.setOnClickListener {
            val raw = etManualAddress.text.toString().trim()
            if (raw.isEmpty()) {
                Toast.makeText(this, "آدرس IP گوشی را وارد کنید", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val addr = if (raw.contains(":")) raw else "$raw:8080"
            currentServerAddress = addr
            lastServerOkMs = android.os.SystemClock.elapsedRealtime()
            getSharedPreferences("localcast_tv", MODE_PRIVATE).edit().putString("last_address", addr).apply()
            fetchPlaylist(addr)
            tvDrawerLayout.closeDrawer(GravityCompat.START)
        }

        btnHeroPlay.requestFocus()
        fetchPlaylist(initialAddr)
    }

    private fun bindViews() {
        tvDrawerLayout = findViewById(R.id.tvDrawerLayout)
        tvMainFrame = findViewById(R.id.tvMainFrame)
        ivHeroBackdrop = findViewById(R.id.ivHeroBackdrop)
        viewBackdropScrim = findViewById(R.id.viewBackdropScrim)
        rootTvScroll = findViewById(R.id.rootTvScroll)
        tvDrawerContainer = findViewById(R.id.tvDrawerContainer)
        btnTvOpenMenu = findViewById(R.id.btnTvOpenMenu)
        btnTvCloseMenu = findViewById(R.id.btnTvCloseMenu)
        tvDrawerTitle = findViewById(R.id.tvDrawerTitle)
        tvBrandTitle = findViewById(R.id.tvBrandTitle)
        tvStatusPill = findViewById(R.id.tvStatusPill)
        btnStopBgAudio = findViewById(R.id.btnStopBgAudio)
        tvVpnBanner = findViewById(R.id.tvVpnBanner)

        tvHeroEyebrow = findViewById(R.id.tvHeroEyebrow)
        tvHeroTitle = findViewById(R.id.tvHeroTitle)
        tvHeroMeta = findViewById(R.id.tvHeroMeta)
        btnHeroPlay = findViewById(R.id.btnHeroPlay)
        btnOpenFoldersModal = findViewById(R.id.btnOpenFoldersModal)
        heroArtCard = findViewById(R.id.heroArtCard)
        ivHeroArtPlaceholder = findViewById(R.id.ivHeroArtPlaceholder)
        ivHeroArt = findViewById(R.id.ivHeroArt)

        panelConnection = findViewById(R.id.panelConnection)
        tvConnectHeading = findViewById(R.id.tvConnectHeading)
        etManualAddress = findViewById(R.id.etManualAddress)
        btnAutoGateway = findViewById(R.id.btnAutoGateway)
        btnLoadPlaylist = findViewById(R.id.btnLoadPlaylist)
        tvNetworkMeta = findViewById(R.id.tvNetworkMeta)
        tvConnectHint = findViewById(R.id.tvConnectHint)
        panelCache = findViewById(R.id.panelCache)
        tvCacheSelected = findViewById(R.id.tvCacheSelected)

        tvPlaylistHeading = findViewById(R.id.tvPlaylistHeading)
        tvBottomHint = findViewById(R.id.tvBottomHint)
        cardWaiting = findViewById(R.id.cardWaiting)
        tvWaitingTitle = findViewById(R.id.tvWaitingTitle)
        tvWaitingSub = findViewById(R.id.tvWaitingSub)
        playlistSectionRoot = findViewById(R.id.playlistSectionRoot)
        rvTvPlaylist = findViewById(R.id.rvTvPlaylist)

        cacheButtons = mapOf(
            0 to findViewById(R.id.btnCache0),
            100 to findViewById(R.id.btnCache100),
            200 to findViewById(R.id.btnCache200),
            300 to findViewById(R.id.btnCache300)
        )
    }

    private fun applyTheme() {
        val textPrimary = Color.parseColor(if (isLightTheme) "#111113" else "#F4F4F5")
        val textSecondary = Color.parseColor(if (isLightTheme) "#585862" else "#A1A1AA")
        val textMuted = Color.parseColor(if (isLightTheme) "#868692" else "#6C6C75")
        val chipBg = if (isLightTheme) R.drawable.tv_chip_bg_light else R.drawable.tv_chip_bg
        val panelBg = if (isLightTheme) R.drawable.tv_panel_bg_light else R.drawable.tv_panel_bg
        val primaryBg = if (isLightTheme) R.drawable.tv_primary_btn_bg_light else R.drawable.tv_primary_btn_bg
        val primaryFg = Color.parseColor(if (isLightTheme) "#FFFFFF" else "#09090B")

        tvDrawerLayout.setBackgroundResource(if (isLightTheme) R.drawable.tv_bg_gradient_light else R.drawable.tv_bg_gradient)
        tvMainFrame.setBackgroundResource(if (isLightTheme) R.drawable.tv_bg_gradient_light else R.drawable.tv_bg_gradient)
        viewBackdropScrim.setBackgroundResource(if (isLightTheme) R.drawable.tv_hero_fade_light else R.drawable.tv_hero_fade_dark)
        playlistSectionRoot.setBackgroundColor(Color.parseColor(if (isLightTheme) "#F6F6F7" else "#09090B"))
        if (ivHeroBackdrop.drawable != null) {
            ivHeroBackdrop.alpha = if (isLightTheme) 0.42f else 0.58f
        }
        tvDrawerContainer.setBackgroundColor(Color.parseColor(if (isLightTheme) "#FFFFFF" else "#141418"))
        tvBrandTitle.setTextColor(textPrimary)
        tvDrawerTitle.setTextColor(textPrimary)
        btnTvOpenMenu.setBackgroundResource(chipBg)
        btnTvOpenMenu.setColorFilter(textPrimary)
        btnTvCloseMenu.setBackgroundResource(chipBg)
        btnTvCloseMenu.setTextColor(textPrimary)
        btnStopBgAudio.setBackgroundResource(chipBg)
        btnStopBgAudio.setTextColor(textPrimary)
        tvStatusPill.setBackgroundResource(if (isLightTheme) R.drawable.tv_pill_bg_light else R.drawable.tv_pill_bg)
        tvStatusPill.setTextColor(Color.parseColor(if (isLightTheme) "#059669" else "#34D399"))

        tvHeroEyebrow.setBackgroundResource(chipBg)
        tvHeroEyebrow.setTextColor(textSecondary)
        tvHeroTitle.setTextColor(textPrimary)
        tvHeroMeta.setTextColor(textSecondary)
        btnHeroPlay.setBackgroundResource(primaryBg)
        btnHeroPlay.setTextColor(primaryFg)
        btnOpenFoldersModal.setBackgroundResource(chipBg)
        btnOpenFoldersModal.setTextColor(textPrimary)
        heroArtCard.setBackgroundResource(if (isLightTheme) R.drawable.tv_media_card_bg_light else R.drawable.tv_media_card_bg)
        heroArtCard.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        heroArtCard.clipToOutline = true

        panelConnection.setBackgroundResource(panelBg)
        tvConnectHeading.setTextColor(textSecondary)
        etManualAddress.setBackgroundResource(if (isLightTheme) R.drawable.tv_input_bg_light else R.drawable.tv_input_bg)
        etManualAddress.setTextColor(textPrimary)
        etManualAddress.setHintTextColor(textMuted)
        btnAutoGateway.setBackgroundResource(chipBg)
        btnAutoGateway.setTextColor(textPrimary)
        btnLoadPlaylist.setBackgroundResource(primaryBg)
        btnLoadPlaylist.setTextColor(primaryFg)
        tvNetworkMeta.setTextColor(textMuted)
        tvConnectHint.setTextColor(textMuted)

        panelCache.setBackgroundResource(panelBg)
        tvCacheSelected.setTextColor(textSecondary)
        cacheButtons.values.forEach { btn ->
            btn.setBackgroundResource(chipBg)
            btn.setTextColor(textPrimary)
        }

        tvPlaylistHeading.setTextColor(textPrimary)
        tvBottomHint.setTextColor(textMuted)
        cardWaiting.setBackgroundResource(panelBg)
        tvWaitingTitle.setTextColor(textPrimary)
        tvWaitingSub.setTextColor(textSecondary)
        updateCacheUi()
        updateVpnBanner()
        adapter.setLightTheme(isLightTheme)
    }

    private fun parentOf(path: String) = path.substringBeforeLast('/', "")

    private fun getTiles(): List<TvMediaItem> {
        val dirs = folders.filter { it.isNotEmpty() && parentOf(it) == selectedFolder }
            .sortedWith { x, y -> naturalCompare(x, y) }
            .map { path ->
                val count = allItems.count { it.folder == path } + folders.count { it.isNotEmpty() && parentOf(it) == path }
                TvMediaItem("dir:$path", path.substringAfterLast('/'), count.toLong(), false, selectedFolder, false, "", false)
            }
        return dirs + getFilteredItems()
    }

    private fun openTile(index: Int) {
        val item = getTiles().getOrNull(index) ?: return
        if (item.id.startsWith("dir:")) {
            openDir(item.id.removePrefix("dir:"), null)
        } else {
            val files = getFilteredItems()
            openPlayerAtIndex(currentServerAddress, files, files.indexOfFirst { it.id == item.id })
        }
    }

    /** Opens a folder; [from] is the child just left, which gets the focus back. */
    private fun openDir(path: String, from: String?) {
        selectedFolder = path
        focusedIndex = getTiles().indexOfFirst { it.id == "dir:$from" }.coerceAtLeast(0)
        val target = focusedIndex
        applyFilterToList()
        rvTvPlaylist.scrollToPosition(target)
        rvTvPlaylist.post {
            rvTvPlaylist.findViewHolderForAdapterPosition(target)?.itemView?.requestFocus()
                ?: btnOpenFoldersModal.requestFocus()
        }
    }

    private fun showFoldersModal() {
        val paths = listOf("") + folders.filter { it.isNotEmpty() }.sorted()
        val labels = paths.map { path ->
            if (path.isEmpty()) "خانه"
            else "      ".repeat(path.count { it == '/' } + 1) + path.substringAfterLast('/')
        }.toTypedArray()
        AlertDialog.Builder(this, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle("رفتن به پوشه")
            .setSingleChoiceItems(labels, paths.indexOf(selectedFolder)) { dialog, which ->
                dialog.dismiss()
                openDir(paths[which], null)
            }
            .setNegativeButton("بستن", null)
            .show()
    }

    private fun updateHeroSpotlight() {
        val list = getTiles()
        val item = list.getOrNull(focusedIndex) ?: list.firstOrNull()
        btnOpenFoldersModal.text = "پوشه‌ها"
        findViewById<View>(R.id.btnFolderBack).visibility = if (selectedFolder.isEmpty()) View.GONE else View.VISIBLE

        if (item == null) {
            tvHeroEyebrow.text = selectedFolder.ifEmpty { "خانه" }
            tvHeroTitle.text = if (allItems.isEmpty()) "منتظر اتصال به سرور گوشی…" else "این پوشه خالی است"
            tvHeroMeta.text = "گوشی را با هات‌اسپات (وای‌فای) به تلویزیون متصل کنید و دکمه «شروع سرور» را بزنید."
            btnHeroPlay.text = "تنظیمات اتصال"
            ivHeroArt.visibility = View.GONE
            ivHeroArtPlaceholder.visibility = View.VISIBLE
            ivHeroBackdrop.animate().alpha(0f).setDuration(220).start()
            return
        }

        // Adapt hero preview box: 1:1 square for music covers, 16:9 widescreen for videos
        val density = resources.displayMetrics.density
        val squarePx = (196f * density).toInt()
        val lp = heroArtCard.layoutParams as? LinearLayout.LayoutParams
        if (lp != null) {
            if (item.isAudio) {
                if (lp.width != squarePx || lp.weight != 0f) {
                    lp.width = squarePx
                    lp.height = squarePx
                    lp.weight = 0f
                    heroArtCard.layoutParams = lp
                }
            } else {
                if (lp.width != 0 || lp.weight != 0.85f) {
                    lp.width = 0
                    lp.height = squarePx
                    lp.weight = 0.85f
                    heroArtCard.layoutParams = lp
                }
            }
        }
        ivHeroArt.scaleType = ImageView.ScaleType.CENTER_CROP

        tvHeroEyebrow.text = item.folder.ifEmpty { "خانه" }
        tvHeroTitle.text = TvPlaylistAdapter.formatDisplayTitle(item.title)
        val typeLabel = if (item.isAudio) "موزیک" else "ویدیو"
        val subLabel = if (!item.isAudio && item.hasSubtitle) " · زیرنویس فعال" else ""
        tvHeroMeta.text = "${formatSize(item.sizeBytes)} · $typeLabel$subLabel"
        btnHeroPlay.text = "پخش"
        if (item.id.startsWith("dir:")) {
            tvHeroTitle.text = item.title
            tvHeroMeta.text = "پوشه · ${item.sizeBytes} مورد"
            btnHeroPlay.text = "باز کردن"
            ivHeroArt.visibility = View.GONE
            ivHeroArtPlaceholder.visibility = View.VISIBLE
            ivHeroBackdrop.animate().alpha(0f).setDuration(220).start()
            return
        }

        ivHeroArt.tag = item.id
        val cached = adapter.getCachedBitmap(item.id)
        if (cached != null) {
            ivHeroArt.setImageBitmap(cached)
            ivHeroArt.visibility = View.VISIBLE
            ivHeroArtPlaceholder.visibility = View.GONE
            applyHeroBackdrop(item.isAudio, cached)
            return
        }
        val thumbUrl = "http://${currentServerAddress}/thumb?id=${item.id}"
        ivHeroArt.visibility = View.GONE
        ivHeroArtPlaceholder.visibility = View.VISIBLE
        if (!heroThumbExecutor.isShutdown) {
            heroThumbExecutor.execute {
                var conn: HttpURLConnection? = null
                try {
                    conn = (TvIdentity.open(thumbUrl) as HttpURLConnection).apply {
                        connectTimeout = 2500
                        readTimeout = 2500
                    }
                    if (conn.responseCode == 200) {
                        val bytes = conn.inputStream.use { it.readBytes() }
                        val bmp = TvPlaylistAdapter.decodeSampledBitmap(bytes, 640, if (item.isAudio) 640 else 360)
                        if (bmp != null) {
                            adapter.putCachedBitmap(item.id, bmp)
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed && ivHeroArt.tag == item.id) {
                                    ivHeroArt.setImageBitmap(bmp)
                                    ivHeroArt.visibility = View.VISIBLE
                                    ivHeroArtPlaceholder.visibility = View.GONE
                                    applyHeroBackdrop(item.isAudio, bmp)
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    try { conn?.disconnect() } catch (_: Exception) {}
                }
            }
        }
    }

    private fun applyHeroBackdrop(isAudio: Boolean, bmp: android.graphics.Bitmap) {
        val targetAlpha = if (isLightTheme) 0.42f else 0.58f
        if (isAudio) {
            val avg = TvPlaylistAdapter.extractAmbientColor(bmp)
            val tintTop = if (isLightTheme) {
                Color.argb(
                    110,
                    ((Color.red(avg) * 0.45f) + 245f * 0.55f).toInt().coerceIn(0, 255),
                    ((Color.green(avg) * 0.45f) + 245f * 0.55f).toInt().coerceIn(0, 255),
                    ((Color.blue(avg) * 0.45f) + 247f * 0.55f).toInt().coerceIn(0, 255)
                )
            } else {
                Color.argb(
                    125,
                    (Color.red(avg) * 0.65f).toInt().coerceIn(0, 255),
                    (Color.green(avg) * 0.65f).toInt().coerceIn(0, 255),
                    (Color.blue(avg) * 0.65f).toInt().coerceIn(0, 255)
                )
            }
            val endColor = Color.parseColor(if (isLightTheme) "#00F5F5F7" else "#0009090B")
            ivHeroBackdrop.background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(tintTop, endColor)
            )
            ivHeroBackdrop.setImageBitmap(bmp)
            ivHeroBackdrop.animate().alpha(targetAlpha).setDuration(260).start()
        } else {
            ivHeroBackdrop.background = null
            ivHeroBackdrop.setImageBitmap(bmp)
            ivHeroBackdrop.animate().alpha(targetAlpha).setDuration(280).start()
        }
    }

    override fun onStart() {
        super.onStart()
        // Back from the player: give the same phone time to answer before switching
        if (lastServerOkMs > 0L) lastServerOkMs = android.os.SystemClock.elapsedRealtime()
        updateVpnBanner()
        startDiscoveryListener()
        adapter.notifyDataSetChanged()
    }

    override fun onStop() {
        super.onStop()
        stopDiscoveryListener()
    }

    private fun startHomeRemotePoller() {
        val generation = homePollGeneration.incrementAndGet()
        Thread {
            while (generation == homePollGeneration.get()) {
                val addr = currentServerAddress
                // Background music polls for itself; two readers would steal each other's commands
                if (addr.isNotBlank() && !TvBackgroundAudio.hasSession) {
                    var conn: HttpURLConnection? = null
                    try {
                        conn = (TvIdentity.open("http://$addr/remote/poll") as HttpURLConnection).apply {
                            connectTimeout = 2000
                            readTimeout = 2000
                        }
                        if (conn.responseCode == 200) {
                            val cmd = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optString("cmd")
                            if (cmd.isNotBlank()) {
                                mainHandler.post { handleHomeRemoteCommand(cmd) }
                            }
                        }
                    } catch (_: Exception) {
                    } finally {
                        try { conn?.disconnect() } catch (_: Exception) {}
                    }
                }
                try { Thread.sleep(1200L) } catch (_: InterruptedException) { break }
            }
        }.start()
    }

    private fun handleHomeRemoteCommand(cmd: String) {
        if (isFinishing || isDestroyed) return
        when {
            cmd.startsWith("play_item:") -> playItemById(cmd.removePrefix("play_item:"))
            cmd == "stop_exit" || cmd == "stop_bg" -> {
                TvBackgroundAudio.stopAndRelease()
                updateBgAudioUi()
            }
            cmd == "vol:up" -> {
                val am = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager
                am?.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, android.media.AudioManager.FLAG_SHOW_UI)
            }
            cmd == "vol:down" -> {
                val am = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager
                am?.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, android.media.AudioManager.FLAG_SHOW_UI)
            }
            cmd == "mute:toggle" -> {
                val am = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager
                am?.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_TOGGLE_MUTE, android.media.AudioManager.FLAG_SHOW_UI)
            }
        }
    }

    private fun playItemById(id: String) {
        val list = getFilteredItems()
        val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) {
            openPlayerAtIndex(currentServerAddress, list, idx)
            return
        }
        val allSorted = allItems.sortedWith { x, y -> naturalCompare(x.title, y.title) }
        val allIdx = allSorted.indexOfFirst { it.id == id }
        if (allIdx >= 0) {
            val sameFolder = allSorted.filter { it.folder == allSorted[allIdx].folder }
            openPlayerAtIndex(currentServerAddress, sameFolder, sameFolder.indexOfFirst { it.id == id })
            return
        }
        // Just added on the phone, so the list here has not caught up yet
        val address = currentServerAddress
        Thread {
            val fresh = TvPlaylistSource.fetchSorted(address) ?: return@Thread
            val freshIdx = fresh.indexOfFirst { it.id == id }
            if (freshIdx >= 0) runOnUiThread {
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                    openPlayerAtIndex(address, fresh, freshIdx)
                }
            }
        }.start()
    }

    private fun updateBgAudioUi() {
        val active = TvBackgroundAudio.hasSession
        btnStopBgAudio.visibility = if (active) View.VISIBLE else View.GONE
        if (active) {
            val raw = TvBackgroundAudio.getTitle()
            val shortTitle = if (raw.length > 22) raw.take(20) + "…" else raw
            btnStopBgAudio.text = if (shortTitle.isNotBlank()) "■ توقف · $shortTitle" else "■ توقف موزیک"
            btnStopBgAudio.setTextColor(Color.parseColor(if (isLightTheme) "#111113" else "#F4F4F5"))
        }
    }

    override fun onResume() {
        super.onResume()
        registerVpnCallback()
        updateVpnBanner()
        TvBackgroundAudio.onStateChanged = { updateBgAudioUi() }
        TvBackgroundAudio.onPlayItem = { id -> playItemById(id) }
        updateBgAudioUi()
        modes.start()
        mainHandler.removeCallbacks(autoRefreshRunnable)
        mainHandler.postDelayed(autoRefreshRunnable, 1500L)
        startHomeRemotePoller()
    }

    override fun onPause() {
        homePollGeneration.incrementAndGet()
        unregisterVpnCallback()
        modes.stop()
        TvBackgroundAudio.onStateChanged = null
        TvBackgroundAudio.onPlayItem = null
        mainHandler.removeCallbacks(autoRefreshRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        homePollGeneration.incrementAndGet()
        mainHandler.removeCallbacks(autoRefreshRunnable)
        super.onDestroy()
        modes.destroy()
        adapter.shutdown()
        try { heroThumbExecutor.shutdownNow() } catch (_: Exception) {}
    }

    private fun attachFocusZoom(view: View, scale: Float) {
        view.setOnFocusChangeListener { v, hasFocus ->
            val target = if (hasFocus) scale else 1.0f
            v.animate().scaleX(target).scaleY(target).setDuration(130).start()
            v.elevation = if (hasFocus) 14f else 0f
            v.translationZ = if (hasFocus) 14f else 0f
        }
    }

    private fun setCacheMb(mb: Int) {
        selectedCacheMb = mb
        getSharedPreferences("localcast_tv", MODE_PRIVATE).edit().putInt("cache_mb", mb).apply()
        updateCacheUi()
    }

    private fun updateCacheUi() {
        val selectedFg = Color.parseColor(if (isLightTheme) "#FFFFFF" else "#09090B")
        val normalFg = Color.parseColor(if (isLightTheme) "#111113" else "#F4F4F5")
        cacheButtons.forEach { (mb, btn) ->
            val selected = (mb == selectedCacheMb)
            btn.isSelected = selected
            btn.setTextColor(if (selected) selectedFg else normalFg)
        }
        tvCacheSelected.text = if (selectedCacheMb == 0) "کش چرخشی: فقط رم (حداکثر ۲۴ مگابایت)"
        else "کش چرخشی: $selectedCacheMb MB (حذف خودکار بخش دیده‌شده)"
    }

    private fun naturalCompare(a: String, b: String): Int = TvPlaylistSource.naturalCompare(a, b)

    private fun getFilteredItems(): List<TvMediaItem> {
        val list = allItems.filter { it.folder == selectedFolder }
        return list.sortedWith { x, y -> naturalCompare(x.title, y.title) }
    }

    private fun applyFilterToList() {
        val filtered = getTiles()
        val label = if (selectedFolder.isEmpty()) "خانه" else "خانه / " + selectedFolder.replace("/", " / ")
        tvPlaylistHeading.text = "$label (${filtered.size})"
        val focusedPos = rvTvPlaylist.focusedChild?.let { rvTvPlaylist.getChildAdapterPosition(it) } ?: -1
        adapter.update(filtered, currentServerAddress)
        modes.refresh()
        if (focusedPos >= 0 && filtered.isNotEmpty()) {
            val pos = focusedPos.coerceAtMost(filtered.lastIndex)
            rvTvPlaylist.scrollToPosition(pos)
            rvTvPlaylist.post { rvTvPlaylist.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus() }
        } else if (focusedPos >= 0) {
            btnOpenFoldersModal.requestFocus()
        }
        if (filtered.isEmpty()) {
            cardWaiting.visibility = View.VISIBLE
            rvTvPlaylist.visibility = View.GONE
        } else {
            cardWaiting.visibility = View.GONE
            rvTvPlaylist.visibility = View.VISIBLE
        }
        updateHeroSpotlight()
    }

    private fun fetchPlaylist(address: String, silent: Boolean = false) {
        if (isFetchingPlaylist) return
        val clean = address.removePrefix("http://").removePrefix("https://").trimEnd('/')
        isFetchingPlaylist = true
        Thread {
            val loaded = mutableListOf<TvMediaItem>()
            val loadedFolders = linkedSetOf<String>()
            var success = false
            var needsApproval = false
            var conn: HttpURLConnection? = null
            try {
                conn = (TvIdentity.open("http://$clean/playlist") as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                }
                if (conn.responseCode == 200) {
                    val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val fArr = json.optJSONArray("folders")
                    if (fArr != null) {
                        for (i in 0 until fArr.length()) {
                            val fn = fArr.optString(i).trim()
                            if (fn.isNotBlank()) loadedFolders.add(fn)
                        }
                    }
                    val arr = json.optJSONArray("items")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val item = TvPlaylistSource.parseItem(obj)
                            loadedFolders.add(item.folder)
                            loaded.add(item)
                        }
                    }
                    success = true
                }
                needsApproval = conn.responseCode == 403
            } catch (_: Exception) {
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }

            runOnUiThread {
                isFetchingPlaylist = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (needsApproval) {
                    // The phone is answering, so stay with it; the auto refresh tries again
                    currentServerAddress = clean
                    lastServerOkMs = android.os.SystemClock.elapsedRealtime()
                    tvStatusPill.text = "منتظر اجازه روی گوشی"
                    if (!approvalHintShown) {
                        approvalHintShown = true
                        android.widget.Toast.makeText(this, "روی گوشی دکمه «اجازه» را بزنید", android.widget.Toast.LENGTH_LONG).show()
                    }
                    return@runOnUiThread
                }
                if (success) approvalHintShown = false
                if (!success && !silent) {
                    android.widget.Toast.makeText(this, "اتصال برقرار نشد؛ آدرس و وای‌فای گوشی را بررسی کنید", android.widget.Toast.LENGTH_LONG).show()
                }
                if (success) {
                    currentServerAddress = clean
                    lastServerOkMs = android.os.SystemClock.elapsedRealtime()
                    tvStatusPill.text = "متصل"
                    val sig = loaded.sortedWith { x, y -> naturalCompare(x.title, y.title) }
                        .joinToString("|") { "${it.id}:${it.title}:${it.sizeBytes}:${it.folder}:${it.hasSubtitle}" } + loadedFolders.joinToString()
                    val changed = (sig != lastPlaylistSignature)
                    if (!silent || changed) {
                        lastPlaylistSignature = sig
                        allItems.clear()
                        allItems.addAll(loaded)
                        folders.clear()
                        folders.addAll(loadedFolders)
                        if (selectedFolder.isNotEmpty() && !folders.contains(selectedFolder)) {
                            selectedFolder = ""
                        }
                        if (!silent) focusedIndex = 0
                        applyFilterToList()
                        if (!silent && getTiles().isNotEmpty()) {
                            rvTvPlaylist.post {
                                rvTvPlaylist.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                            }
                        }
                    }
                }
            }
        }.start()
    }

    private fun openPlayerAtIndex(address: String, list: List<TvMediaItem>, index: Int) {
        if (list.isEmpty() || index !in list.indices) return
        val clean = address.removePrefix("http://").removePrefix("https://").trimEnd('/')
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_SERVER_ADDRESS, clean)
            putExtra(PlayerActivity.EXTRA_CACHE_MB, selectedCacheMb)
            putExtra(PlayerActivity.EXTRA_START_INDEX, index)
            putStringArrayListExtra(PlayerActivity.EXTRA_QUEUE_IDS, ArrayList(list.map { it.id }))
            putStringArrayListExtra(PlayerActivity.EXTRA_QUEUE_TITLES, ArrayList(list.map { it.title }))
            putExtra(PlayerActivity.EXTRA_QUEUE_IS_AUDIO, list.map { it.isAudio }.toBooleanArray())
            putExtra(PlayerActivity.EXTRA_QUEUE_HAS_SUB, list.map { it.hasSubtitle }.toBooleanArray())
            putStringArrayListExtra(PlayerActivity.EXTRA_QUEUE_SUB_MIME, ArrayList(list.map { it.subtitleMimeType }))
        }
        startActivity(intent)
    }

    private fun startDiscoveryListener() {
        if (!listening.compareAndSet(false, true)) return
        Thread {
            try {
                val socket = DatagramSocket(null)
                socket.reuseAddress = true
                socket.broadcast = true
                socket.bind(InetSocketAddress(45454))
                udpSocket = socket
                val buffer = ByteArray(4096)
                while (listening.get()) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    // One bad packet must not end discovery
                    try {
                        val json = JSONObject(String(packet.data, 0, packet.length, StandardCharsets.UTF_8))
                        if (json.optString("service") != "localcast") continue
                        val ip = json.optString("ip").ifBlank { packet.address.hostAddress ?: "" }
                        if (ip.isBlank()) continue
                        val addr = "$ip:${json.optInt("port", 8080)}"
                        runOnUiThread { onServerDiscovered(addr) }
                    } catch (_: Exception) {}
                }
                socket.close()
            } catch (_: Exception) {}
        }.start()
    }

    private fun onServerDiscovered(addr: String) {
        if (isFinishing || isDestroyed) return
        if (addr != currentServerAddress) {
            // Stay with a phone that still answers, so a second sender cannot take over
            val silentFor = android.os.SystemClock.elapsedRealtime() - lastServerOkMs
            if (isFetchingPlaylist || silentFor < SERVER_STALE_MS) return
        } else if (rvTvPlaylist.visibility == View.VISIBLE) {
            return
        }
        currentServerAddress = addr
        etManualAddress.setText(addr)
        fetchPlaylist(addr)
    }

    private fun stopDiscoveryListener() {
        listening.set(false)
        try { udpSocket?.close(); udpSocket = null } catch (_: Exception) {}
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "نامشخص"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) String.format(Locale.US, "%.2f GB", mb / 1024.0)
        else String.format(Locale.US, "%.1f MB", mb)
    }

    @Suppress("DEPRECATION")
    private fun getHotspotGatewayIp(): String? {
        return try {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            val gw = wm.dhcpInfo?.gateway ?: 0
            if (gw == 0) return null
            val ip = "${gw and 0xFF}.${gw shr 8 and 0xFF}.${gw shr 16 and 0xFF}.${gw shr 24 and 0xFF}"
            if (ip == "0.0.0.0") null else ip
        } catch (_: Exception) { null }
    }

    private fun updateVpnBanner() {
        if (!::tvVpnBanner.isInitialized) return
        val active = isVpnActive()
        tvVpnBanner.visibility = if (active) View.VISIBLE else View.GONE
        tvVpnBanner.setTextColor(Color.parseColor(if (isLightTheme) "#9A6700" else "#E5A93C"))
    }

    private fun registerVpnCallback() {
        if (vpnCallback != null) return
        try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return
            val req = android.net.NetworkRequest.Builder()
                .addTransportType(android.net.NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    mainHandler.post { if (!isFinishing && !isDestroyed) updateVpnBanner() }
                }
                override fun onLost(network: android.net.Network) {
                    mainHandler.postDelayed({ if (!isFinishing && !isDestroyed) updateVpnBanner() }, 300L)
                }
            }
            cm.registerNetworkCallback(req, cb)
            vpnCallback = cb
        } catch (_: Exception) {}
    }

    private fun unregisterVpnCallback() {
        val cb = vpnCallback ?: return
        vpnCallback = null
        try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            cm?.unregisterNetworkCallback(cb)
        } catch (_: Exception) {}
    }

    private fun isVpnActive(): Boolean {
        try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            if (cm != null) {
                for (net in cm.allNetworks) {
                    val caps = cm.getNetworkCapabilities(net)
                    if (caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) {
                        return true
                    }
                }
            }
        } catch (_: Exception) {}
        try {
            val en = java.net.NetworkInterface.getNetworkInterfaces()
            if (en != null) {
                for (iface in java.util.Collections.list(en)) {
                    if (iface.isUp && !iface.isLoopback) {
                        val n = iface.name.lowercase(Locale.ROOT)
                        if (n.startsWith("tun") || n.startsWith("tap") || n.startsWith("ppp") || n.startsWith("wg")) {
                            return true
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return false
    }

    private fun getLocalIp(): String {
        var fallback: String? = null
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return "—"
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val n = iface.name.lowercase(Locale.ROOT)
                if (n.startsWith("tun") || n.startsWith("tap") || n.startsWith("ppp") ||
                    n.startsWith("wg") || n.startsWith("utun") || n.contains("vpn") ||
                    n.contains("clash") || n.contains("tailscale") || n.startsWith("rmnet")
                ) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (n.startsWith("wlan") || n.startsWith("eth") || n.startsWith("ap")) return ip
                        if (fallback == null) fallback = ip
                    }
                }
            }
        } catch (_: Exception) {}
        return fallback ?: "—"
    }
}
