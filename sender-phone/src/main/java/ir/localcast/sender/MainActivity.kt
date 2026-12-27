package ir.localcast.sender

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import java.util.Locale
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private companion object {
        const val PREFS_UI = "localcast_ui_prefs"
        const val KEY_LIGHT_THEME = "is_light_theme"
        const val DEFAULT_FOLDER = "عمومی"
    }

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var rootPhoneLayout: RelativeLayout
    private lateinit var drawerContainer: ScrollView
    private lateinit var drawerContent: LinearLayout
    private lateinit var drawerDividerTop: View
    private lateinit var tvDrawerTitle: TextView
    private lateinit var btnOpenMenu: ImageButton
    private lateinit var btnCloseMenu: ImageButton
    private lateinit var brandMarkBox: FrameLayout
    private lateinit var ivBrandCast: ImageView
    private lateinit var tvAppTitle: TextView
    private lateinit var pillStatus: LinearLayout
    private lateinit var tvServerBadge: TextView
    private lateinit var viewStatusDot: View
    private lateinit var tvVpnBanner: TextView
    private var vpnCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private lateinit var tvPlaylistTitle: TextView
    private lateinit var btnAddSubsBatch: TextView
    private lateinit var layoutFolderChips: LinearLayout
    private lateinit var layoutEmpty: LinearLayout
    private lateinit var ivEmptyIcon: ImageView
    private lateinit var tvEmptyTitle: TextView
    private lateinit var tvEmptySub: TextView
    private lateinit var rvPlaylist: RecyclerView
    private lateinit var bottomBarWrap: FrameLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var tvActiveLabel: TextView
    private lateinit var tvActiveName: TextView
    private lateinit var btnToggleServer: Button
    private lateinit var btnOpenRemote: ImageButton
    private lateinit var fabAddMedia: FloatingActionButton

    // Drawer Views
    private lateinit var cardIpContainer: LinearLayout
    private lateinit var tvIpLabel: TextView
    private lateinit var boxIpAddress: LinearLayout
    private lateinit var tvServerAddress: TextView
    private lateinit var tvServerSubStatus: TextView
    private lateinit var btnCopyIp: ImageButton
    private lateinit var btnRefreshIp: ImageButton
    private lateinit var tvThemeLabel: TextView
    private lateinit var themeSegmentBox: LinearLayout
    private lateinit var btnThemeDark: TextView
    private lateinit var btnThemeLight: TextView
    private lateinit var tvFoldersHeader: TextView
    private lateinit var btnNewFolder: TextView
    private lateinit var layoutDrawerFolders: LinearLayout

    private lateinit var adapter: PlaylistAdapter
    private val playlist = mutableListOf<MediaEntry>()
    private val folders = mutableListOf<String>()
    private var selectedFolderFilter: String = "همه"
    private var activeId: String? = null
    private var pendingSubtitleTargetId: String? = null
    private var isServerRunning: Boolean = false
    private var isLightTheme: Boolean = false

    private val eqLabels = listOf("استاندارد", "سینمایی", "تقویت دیالوگ", "موزیک")
    private val subBgLabels = listOf("خاموش", "نیمه‌شفاف", "تیره")
    private var localEqIdx = 0
    private var localSubBgIdx = 0

    private val multiMediaPicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) addMediaUris(uris)
    }

    private val singleSubtitlePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val targetId = pendingSubtitleTargetId
        pendingSubtitleTargetId = null
        if (uri != null && targetId != null) {
            tryTakePersistableReadPermission(uri)
            val subName = queryFileInfo(uri).first
            val idx = playlist.indexOfFirst { it.id == targetId }
            if (idx >= 0) {
                playlist[idx] = playlist[idx].withSubtitle(uri.toString(), subName)
                saveAndRefreshPlaylist()
                Toast.makeText(this, "زیرنویس متصل شد: $subName", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val batchSubtitlePicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) attachSubtitlesByName(uris)
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == StreamService.ACTION_STATUS_UPDATE) {
                isServerRunning = intent.getBooleanExtra(StreamService.EXTRA_RUNNING, false)
                val streamingActive = intent.getBooleanExtra(StreamService.EXTRA_STREAMING_ACTIVE, false)
                val addr = intent.getStringExtra(StreamService.EXTRA_ADDRESS)
                if (!addr.isNullOrBlank()) tvServerAddress.text = addr
                updateServerUi(isServerRunning, streamingActive)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val topContainer = findViewById<View>(R.id.topContainer)
        bottomBarWrap = findViewById(R.id.bottomBarWrap)
        drawerContent = findViewById(R.id.drawerContent)
        addPairingSettings()
        val baseTopPad = topContainer.paddingTop
        val baseBottomPad = bottomBarWrap.paddingBottom
        val baseDrawerTop = drawerContent.paddingTop
        val baseDrawerBottom = drawerContent.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topContainer.setPadding(topContainer.paddingLeft, baseTopPad + bars.top, topContainer.paddingRight, topContainer.paddingBottom)
            bottomBarWrap.setPadding(bottomBarWrap.paddingLeft, bottomBarWrap.paddingTop, bottomBarWrap.paddingRight, baseBottomPad + bars.bottom)
            drawerContent.setPadding(drawerContent.paddingLeft, baseDrawerTop + bars.top, drawerContent.paddingRight, baseDrawerBottom + bars.bottom)
            insets
        }

        bindViews()
        isLightTheme = getSharedPreferences(PREFS_UI, MODE_PRIVATE).getBoolean(KEY_LIGHT_THEME, false)

        requestNotificationPermissionIfNeeded()
        refreshDisplayedIp()

        adapter = PlaylistAdapter(
            items = mutableListOf(),
            activeId = null,
            onSelect = { entry ->
                activeId = entry.id
                PlaylistStore.setActiveId(this, entry.id)
                refreshPlaylistUi()
                if (isServerRunning) RemoteCommandBus.push("play_item:${entry.id}")
                Toast.makeText(this, "فعال: ${entry.title}", Toast.LENGTH_SHORT).show()
            },
            onPickSubtitle = { entry ->
                pendingSubtitleTargetId = entry.id
                singleSubtitlePicker.launch(arrayOf("*/*"))
            },
            onPickFolder = { entry ->
                showMoveToFolderDialog(entry)
            },
            onMore = { entry ->
                showItemMoreDialog(entry)
            }
        )

        rvPlaylist.layoutManager = LinearLayoutManager(this)
        rvPlaylist.adapter = adapter

        playlist.clear()
        playlist.addAll(PlaylistStore.loadItems(this))
        folders.clear()
        folders.addAll(PlaylistStore.loadFolders(this))
        activeId = PlaylistStore.getActiveId(this) ?: playlist.firstOrNull()?.id
        if (activeId != null && playlist.none { it.id == activeId }) {
            activeId = playlist.firstOrNull()?.id
        }

        applyTheme()
        rebuildFolderChips()
        rebuildDrawerFolders()
        refreshPlaylistUi()

        btnOpenMenu.setOnClickListener {
            rebuildDrawerFolders()
            drawerLayout.openDrawer(GravityCompat.START)
        }
        btnCloseMenu.setOnClickListener { drawerLayout.closeDrawer(GravityCompat.START) }

        btnThemeDark.setOnClickListener {
            if (isLightTheme) {
                isLightTheme = false
                getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit().putBoolean(KEY_LIGHT_THEME, false).apply()
                applyTheme()
                rebuildFolderChips()
                rebuildDrawerFolders()
            }
        }
        btnThemeLight.setOnClickListener {
            if (!isLightTheme) {
                isLightTheme = true
                getSharedPreferences(PREFS_UI, MODE_PRIVATE).edit().putBoolean(KEY_LIGHT_THEME, true).apply()
                applyTheme()
                rebuildFolderChips()
                rebuildDrawerFolders()
            }
        }

        fabAddMedia.setOnClickListener {
            multiMediaPicker.launch(arrayOf("video/*", "audio/*"))
        }

        btnNewFolder.setOnClickListener { showCreateFolderDialog() }

        btnAddSubsBatch.setOnClickListener {
            if (playlist.isEmpty()) Toast.makeText(this, "اول حداقل یک ویدیو اضافه کنید", Toast.LENGTH_SHORT).show()
            else batchSubtitlePicker.launch(arrayOf("*/*"))
        }

        btnCopyIp.setOnClickListener {
            val text = tvServerAddress.text.toString()
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("LocalCast IP", text))
            Toast.makeText(this, "کپی شد: $text", Toast.LENGTH_SHORT).show()
        }

        btnRefreshIp.setOnClickListener {
            refreshDisplayedIp()
            Toast.makeText(this, "آدرس شبکه به‌روزرسانی شد", Toast.LENGTH_SHORT).show()
        }

        btnOpenRemote.setOnClickListener { showRemoteDialog() }

        btnToggleServer.setOnClickListener {
            if (isServerRunning) stopStreamService() else startStreamService()
        }

        isServerRunning = StreamService.isRunning
        updateServerUi(isServerRunning, StreamService.isStreamingActive)
    }

    private fun bindViews() {
        drawerLayout = findViewById(R.id.drawerLayout)
        rootPhoneLayout = findViewById(R.id.rootPhoneLayout)
        drawerContainer = findViewById(R.id.drawerContainer)
        drawerDividerTop = findViewById(R.id.drawerDividerTop)
        tvDrawerTitle = findViewById(R.id.tvDrawerTitle)
        btnOpenMenu = findViewById(R.id.btnOpenMenu)
        btnCloseMenu = findViewById(R.id.btnCloseMenu)
        brandMarkBox = findViewById(R.id.brandMarkBox)
        ivBrandCast = findViewById(R.id.ivBrandCast)
        tvAppTitle = findViewById(R.id.tvAppTitle)
        pillStatus = findViewById(R.id.pillStatus)
        tvServerBadge = findViewById(R.id.tvServerBadge)
        viewStatusDot = findViewById(R.id.viewStatusDot)
        tvVpnBanner = findViewById(R.id.tvVpnBanner)
        tvPlaylistTitle = findViewById(R.id.tvPlaylistTitle)
        btnAddSubsBatch = findViewById(R.id.btnAddSubsBatch)
        layoutFolderChips = findViewById(R.id.layoutFolderChips)
        layoutEmpty = findViewById(R.id.layoutEmpty)
        ivEmptyIcon = findViewById(R.id.ivEmptyIcon)
        tvEmptyTitle = findViewById(R.id.tvEmptyTitle)
        tvEmptySub = findViewById(R.id.tvEmptySub)
        rvPlaylist = findViewById(R.id.rvPlaylist)
        bottomBar = findViewById(R.id.bottomBar)
        tvActiveLabel = findViewById(R.id.tvActiveLabel)
        tvActiveName = findViewById(R.id.tvActiveName)
        btnToggleServer = findViewById(R.id.btnToggleServer)
        btnToggleServer.backgroundTintList = null
        btnOpenRemote = findViewById(R.id.btnOpenRemote)
        fabAddMedia = findViewById(R.id.fabAddMedia)

        cardIpContainer = findViewById(R.id.cardIpContainer)
        tvIpLabel = findViewById(R.id.tvIpLabel)
        boxIpAddress = findViewById(R.id.boxIpAddress)
        tvServerAddress = findViewById(R.id.tvServerAddress)
        tvServerSubStatus = findViewById(R.id.tvServerSubStatus)
        btnCopyIp = findViewById(R.id.btnCopyIp)
        btnRefreshIp = findViewById(R.id.btnRefreshIp)
        tvThemeLabel = findViewById(R.id.tvThemeLabel)
        themeSegmentBox = findViewById(R.id.themeSegmentBox)
        btnThemeDark = findViewById(R.id.btnThemeDark)
        btnThemeLight = findViewById(R.id.btnThemeLight)
        tvFoldersHeader = findViewById(R.id.tvFoldersHeader)
        btnNewFolder = findViewById(R.id.btnNewFolder)
        layoutDrawerFolders = findViewById(R.id.layoutDrawerFolders)
    }

    private fun applyTheme() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = isLightTheme
        controller.isAppearanceLightNavigationBars = isLightTheme

        if (isLightTheme) {
            window.statusBarColor = Color.parseColor("#F6F6F7")
            window.navigationBarColor = Color.parseColor("#F6F6F7")
            drawerLayout.setBackgroundResource(R.drawable.bg_phone_gradient_light)
            rootPhoneLayout.setBackgroundResource(R.drawable.bg_phone_gradient_light)
            drawerContainer.setBackgroundColor(Color.parseColor("#FFFFFF"))
            drawerDividerTop.setBackgroundColor(Color.parseColor("#14111113"))
            tvDrawerTitle.setTextColor(Color.parseColor("#111113"))
            btnOpenMenu.setColorFilter(Color.parseColor("#111113"))
            btnCloseMenu.setColorFilter(Color.parseColor("#111113"))
            brandMarkBox.setBackgroundResource(R.drawable.bg_brand_mark_light)
            ivBrandCast.setColorFilter(Color.parseColor("#FFFFFF"))
            tvAppTitle.setTextColor(Color.parseColor("#111113"))
            tvPlaylistTitle.setTextColor(Color.parseColor("#111113"))
            btnAddSubsBatch.setBackgroundResource(R.drawable.bg_pill_subtle_light)
            btnAddSubsBatch.setTextColor(Color.parseColor("#5A5A64"))
            ivEmptyIcon.setColorFilter(Color.parseColor("#8A8A95"))
            tvEmptyTitle.setTextColor(Color.parseColor("#111113"))
            tvEmptySub.setTextColor(Color.parseColor("#5A5A64"))
            bottomBar.setBackgroundResource(R.drawable.bg_bottom_bar_light)
            btnOpenRemote.setBackgroundResource(R.drawable.bg_pill_subtle_light)
            btnOpenRemote.setColorFilter(Color.parseColor("#111113"))
            tvActiveName.setTextColor(Color.parseColor("#111113"))
            tvActiveLabel.setTextColor(Color.parseColor("#5A5A64"))
            fabAddMedia.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#FFFFFF"))
            fabAddMedia.imageTintList = ColorStateList.valueOf(Color.parseColor("#111113"))

            // Drawer
            tvIpLabel.setTextColor(Color.parseColor("#8A8A95"))
            cardIpContainer.setBackgroundResource(R.drawable.bg_glass_card_light)
            boxIpAddress.setBackgroundResource(R.drawable.bg_ip_box_light)
            tvServerAddress.setTextColor(Color.parseColor("#111113"))
            tvServerSubStatus.setTextColor(Color.parseColor("#8A8A95"))
            btnRefreshIp.setColorFilter(Color.parseColor("#5A5A64"))
            btnCopyIp.setColorFilter(Color.parseColor("#111113"))
            tvThemeLabel.setTextColor(Color.parseColor("#8A8A95"))
            themeSegmentBox.setBackgroundResource(R.drawable.bg_glass_card_light)
            btnThemeDark.setBackgroundColor(Color.TRANSPARENT)
            btnThemeDark.setTextColor(Color.parseColor("#5A5A64"))
            btnThemeLight.setBackgroundResource(R.drawable.bg_cta_pill_light)
            btnThemeLight.setTextColor(Color.parseColor("#FFFFFF"))
            tvFoldersHeader.setTextColor(Color.parseColor("#8A8A95"))
            btnNewFolder.setBackgroundResource(R.drawable.bg_cta_pill_light)
            btnNewFolder.setTextColor(Color.parseColor("#FFFFFF"))
        } else {
            window.statusBarColor = Color.parseColor("#09090B")
            window.navigationBarColor = Color.parseColor("#09090B")
            drawerLayout.setBackgroundResource(R.drawable.bg_phone_gradient)
            rootPhoneLayout.setBackgroundResource(R.drawable.bg_phone_gradient)
            drawerContainer.setBackgroundColor(Color.parseColor("#131316"))
            drawerDividerTop.setBackgroundColor(Color.parseColor("#14FFFFFF"))
            tvDrawerTitle.setTextColor(Color.parseColor("#F4F4F5"))
            btnOpenMenu.setColorFilter(Color.parseColor("#F4F4F5"))
            btnCloseMenu.setColorFilter(Color.parseColor("#F4F4F5"))
            brandMarkBox.setBackgroundResource(R.drawable.bg_brand_mark)
            ivBrandCast.setColorFilter(Color.parseColor("#09090B"))
            tvAppTitle.setTextColor(Color.parseColor("#F4F4F5"))
            tvPlaylistTitle.setTextColor(Color.parseColor("#F4F4F5"))
            btnAddSubsBatch.setBackgroundResource(R.drawable.bg_pill_subtle)
            btnAddSubsBatch.setTextColor(Color.parseColor("#9B9BA4"))
            ivEmptyIcon.setColorFilter(Color.parseColor("#64646D"))
            tvEmptyTitle.setTextColor(Color.parseColor("#F4F4F5"))
            tvEmptySub.setTextColor(Color.parseColor("#9B9BA4"))
            bottomBar.setBackgroundResource(R.drawable.bg_bottom_bar)
            btnOpenRemote.setBackgroundResource(R.drawable.bg_pill_subtle)
            btnOpenRemote.setColorFilter(Color.parseColor("#F4F4F5"))
            tvActiveName.setTextColor(Color.parseColor("#F4F4F5"))
            tvActiveLabel.setTextColor(Color.parseColor("#9B9BA4"))
            fabAddMedia.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#18181C"))
            fabAddMedia.imageTintList = ColorStateList.valueOf(Color.parseColor("#F4F4F5"))

            // Drawer
            tvIpLabel.setTextColor(Color.parseColor("#64646D"))
            cardIpContainer.setBackgroundResource(R.drawable.bg_glass_card)
            boxIpAddress.setBackgroundResource(R.drawable.bg_ip_box)
            tvServerAddress.setTextColor(Color.parseColor("#F4F4F5"))
            tvServerSubStatus.setTextColor(Color.parseColor("#64646D"))
            btnRefreshIp.setColorFilter(Color.parseColor("#9B9BA4"))
            btnCopyIp.setColorFilter(Color.parseColor("#F4F4F5"))
            tvThemeLabel.setTextColor(Color.parseColor("#64646D"))
            themeSegmentBox.setBackgroundResource(R.drawable.bg_glass_card)
            btnThemeDark.setBackgroundResource(R.drawable.bg_cta_pill_dark)
            btnThemeDark.setTextColor(Color.parseColor("#09090B"))
            btnThemeLight.setBackgroundColor(Color.TRANSPARENT)
            btnThemeLight.setTextColor(Color.parseColor("#9B9BA4"))
            tvFoldersHeader.setTextColor(Color.parseColor("#64646D"))
            btnNewFolder.setBackgroundResource(R.drawable.bg_cta_pill_dark)
            btnNewFolder.setTextColor(Color.parseColor("#09090B"))
        }

        updateServerUi(isServerRunning, StreamService.isStreamingActive)
        updateVpnBanner()
        adapter.setLightTheme(isLightTheme)
    }

    override fun onStart() {
        super.onStart()
        refreshDisplayedIp()
        guideHandler.post(guideTick)
        val filter = IntentFilter(StreamService.ACTION_STATUS_UPDATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(statusReceiver, filter)
        }
    }

    override fun onStop() {
        super.onStop()
        guideHandler.removeCallbacks(guideTick)
        try { unregisterReceiver(statusReceiver) } catch (_: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        adapter.shutdown()
    }

    private fun dialogTheme(): Int = if (isLightTheme) {
        androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert
    } else {
        androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
    }

    private fun styleFolderDialog(dlg: AlertDialog, isDestructive: Boolean = false) {
        val d = resources.displayMetrics.density
        val bg = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = 18f * d
            setColor(Color.parseColor(if (isLightTheme) "#FFFFFF" else "#16161B"))
            setStroke((1f * d).toInt().coerceAtLeast(1), Color.parseColor(if (isLightTheme) "#E4E4E7" else "#2A2A32"))
        }
        dlg.window?.setBackgroundDrawable(bg)
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            setTextColor(Color.parseColor(when {
                isDestructive -> if (isLightTheme) "#DC2626" else "#F87171"
                isLightTheme -> "#111113"
                else -> "#F4F4F5"
            }))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(
            Color.parseColor(if (isLightTheme) "#64646D" else "#A1A1AA")
        )
    }

    private fun showItemMoreDialog(entry: MediaEntry) {
        val options = mutableListOf<String>()
        options.add("انتقال به پوشه")
        if (!entry.isAudio) {
            options.add(if (!entry.subtitleName.isNullOrBlank()) "تغییر زیرنویس متصل" else "افزودن زیرنویس")
        }
        options.add("حذف از لیست پخش")

        AlertDialog.Builder(this, dialogTheme())
            .setTitle(entry.title)
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    "انتقال به پوشه" -> showMoveToFolderDialog(entry)
                    "افزودن زیرنویس", "تغییر زیرنویس متصل" -> {
                        pendingSubtitleTargetId = entry.id
                        singleSubtitlePicker.launch(arrayOf("*/*"))
                    }
                    "حذف از لیست پخش" -> {
                        playlist.removeAll { it.id == entry.id }
                        if (activeId == entry.id) {
                            activeId = playlist.firstOrNull()?.id
                            PlaylistStore.setActiveId(this, activeId)
                        }
                        saveAndRefreshPlaylist()
                        rebuildDrawerFolders()
                    }
                }
            }
            .show()
    }

    private fun rebuildDrawerFolders() {
        layoutDrawerFolders.removeAllViews()
        val density = resources.displayMetrics.density
        val padH = (10 * density).toInt()
        val padV = (8 * density).toInt()
        val btnSize = (30 * density).toInt()

        for (idx in folders.indices) {
            val name = folders[idx]
            val isProtected = (name == DEFAULT_FOLDER)
            val count = playlist.count { it.folder == name }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(if (isLightTheme) R.drawable.bg_glass_card_light else R.drawable.bg_glass_card)
                setPadding(padH, padV, padH, padV)
            }
            val rowLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            rowLp.bottomMargin = (7 * density).toInt()

            val icon = ImageView(this).apply {
                setImageResource(if (isProtected) R.drawable.ic_lock else R.drawable.ic_folder)
                setColorFilter(Color.parseColor(if (isLightTheme) "#5A5A64" else "#9B9BA4"))
            }
            row.addView(icon, LinearLayout.LayoutParams((16 * density).toInt(), (16 * density).toInt()))

            val label = TextView(this).apply {
                text = "$name  ($count)"
                textSize = 13f
                setTextColor(Color.parseColor(if (isLightTheme) "#111113" else "#F4F4F5"))
                setPadding((8 * density).toInt(), 0, (4 * density).toInt(), 0)
            }
            row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val btnUp = ImageButton(this).apply {
                setImageResource(R.drawable.ic_arrow_up)
                setBackgroundColor(Color.TRANSPARENT)
                alpha = if (idx == 0) 0.25f else 1f
                isEnabled = idx > 0
                setOnClickListener {
                    if (idx > 0) {
                        val tmp = folders[idx - 1]
                        folders[idx - 1] = folders[idx]
                        folders[idx] = tmp
                        PlaylistStore.saveFolders(this@MainActivity, folders)
                        rebuildDrawerFolders()
                        rebuildFolderChips()
                    }
                }
            }
            row.addView(btnUp, LinearLayout.LayoutParams(btnSize, btnSize))

            val btnDown = ImageButton(this).apply {
                setImageResource(R.drawable.ic_arrow_down)
                setBackgroundColor(Color.TRANSPARENT)
                alpha = if (idx == folders.lastIndex) 0.25f else 1f
                isEnabled = idx < folders.lastIndex
                setOnClickListener {
                    if (idx < folders.lastIndex) {
                        val tmp = folders[idx + 1]
                        folders[idx + 1] = folders[idx]
                        folders[idx] = tmp
                        PlaylistStore.saveFolders(this@MainActivity, folders)
                        rebuildDrawerFolders()
                        rebuildFolderChips()
                    }
                }
            }
            row.addView(btnDown, LinearLayout.LayoutParams(btnSize, btnSize))

            if (!isProtected) {
                val btnEdit = ImageButton(this).apply {
                    setImageResource(R.drawable.ic_edit)
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener { showRenameFolderDialog(name) }
                }
                row.addView(btnEdit, LinearLayout.LayoutParams(btnSize, btnSize))

                val btnDel = ImageButton(this).apply {
                    setImageResource(R.drawable.ic_delete)
                    setColorFilter(Color.parseColor("#F87171"))
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener { confirmDeleteFolder(name) }
                }
                row.addView(btnDel, LinearLayout.LayoutParams(btnSize, btnSize))
            }

            layoutDrawerFolders.addView(row, rowLp)
        }
    }

    private fun showCreateFolderDialog() {
        val input = EditText(this).apply {
            hint = "نام پوشه جدید…"
            setTextColor(Color.parseColor(if (isLightTheme) "#111113" else "#F4F4F5"))
            setHintTextColor(Color.parseColor(if (isLightTheme) "#8A8A95" else "#71717A"))
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                Color.parseColor(if (isLightTheme) "#D4D4D8" else "#52525B")
            )
            setPadding(40, 28, 40, 28)
        }
        val dlg = AlertDialog.Builder(this, dialogTheme())
            .setTitle("ساخت پوشه جدید")
            .setView(input)
            .setPositiveButton("افزودن") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotBlank() && name != "همه" && !folders.contains(name)) {
                    folders.add(name)
                    PlaylistStore.saveFolders(this, folders)
                    selectedFolderFilter = name
                    rebuildFolderChips()
                    rebuildDrawerFolders()
                    refreshPlaylistUi()
                }
            }
            .setNegativeButton("انصراف", null)
            .create()
        dlg.show()
        styleFolderDialog(dlg)
    }

    private fun showRenameFolderDialog(oldName: String) {
        val input = EditText(this).apply {
            setText(oldName)
            setSelection(oldName.length)
            setTextColor(Color.parseColor(if (isLightTheme) "#111113" else "#F4F4F5"))
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                Color.parseColor(if (isLightTheme) "#D4D4D8" else "#52525B")
            )
            setPadding(40, 28, 40, 28)
        }
        val dlg = AlertDialog.Builder(this, dialogTheme())
            .setTitle("تغییر نام پوشه")
            .setView(input)
            .setPositiveButton("ذخیره") { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isBlank() || newName == "همه") return@setPositiveButton
                if (newName != oldName && folders.contains(newName)) {
                    Toast.makeText(this, "این نام قبلاً وجود دارد", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val idx = folders.indexOf(oldName)
                if (idx >= 0) folders[idx] = newName
                for (i in playlist.indices) {
                    if (playlist[i].folder == oldName) {
                        playlist[i] = playlist[i].withFolder(newName)
                    }
                }
                if (selectedFolderFilter == oldName) selectedFolderFilter = newName
                saveAndRefreshPlaylist()
                rebuildFolderChips()
                rebuildDrawerFolders()
                Toast.makeText(this, "نام پوشه ویرایش شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .create()
        dlg.show()
        styleFolderDialog(dlg)
    }

    private fun confirmDeleteFolder(name: String) {
        val dlg = AlertDialog.Builder(this, dialogTheme())
            .setTitle("حذف پوشه «$name»؟")
            .setMessage("تمام فایل‌های داخل این پوشه به پوشه «$DEFAULT_FOLDER» منتقل می‌شوند.")
            .setPositiveButton("حذف") { _, _ ->
                folders.remove(name)
                for (i in playlist.indices) {
                    if (playlist[i].folder == name) {
                        playlist[i] = playlist[i].withFolder(DEFAULT_FOLDER)
                    }
                }
                if (selectedFolderFilter == name) selectedFolderFilter = "همه"
                saveAndRefreshPlaylist()
                rebuildFolderChips()
                rebuildDrawerFolders()
                Toast.makeText(this, "پوشه حذف شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .create()
        dlg.show()
        styleFolderDialog(dlg, isDestructive = true)
    }

    private fun showMoveToFolderDialog(entry: MediaEntry) {
        val arr = folders.toTypedArray()
        if (arr.isEmpty()) return
        AlertDialog.Builder(this, dialogTheme())
            .setTitle("انتقال به پوشه")
            .setItems(arr) { _, which ->
                val chosen = arr[which]
                val idx = playlist.indexOfFirst { it.id == entry.id }
                if (idx >= 0) {
                    playlist[idx] = playlist[idx].withFolder(chosen)
                    saveAndRefreshPlaylist()
                    rebuildDrawerFolders()
                }
            }
            .show()
    }

    private fun showRemoteDialog() {
        if (!isServerRunning) {
            Toast.makeText(this, "ابتدا سرور را روشن کنید", Toast.LENGTH_SHORT).show()
            return
        }
        if (!RemoteCommandBus.isTvConnected()) {
            Toast.makeText(this, "تلویزیون وصل نیست؛ برنامه را روی تلویزیون باز کنید", Toast.LENGTH_LONG).show()
            return
        }
        val d = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).toInt()

        // Obsidian / Editorial Light palette matching the main app
        val cardBg = Color.parseColor(if (isLightTheme) "#FFFFFF" else "#141418")
        val cardStroke = Color.parseColor(if (isLightTheme) "#E4E4E9" else "#26262E")
        val chipBg = Color.parseColor(if (isLightTheme) "#F3F3F6" else "#1C1C22")
        val chipStroke = Color.parseColor(if (isLightTheme) "#DCDCE3" else "#2E2E37")
        val textPrimary = Color.parseColor(if (isLightTheme) "#111113" else "#F4F4F5")
        val textMuted = Color.parseColor(if (isLightTheme) "#63636E" else "#A1A1AA")
        val primaryBg = Color.parseColor(if (isLightTheme) "#111113" else "#F4F4F5")
        val primaryFg = Color.parseColor(if (isLightTheme) "#FFFFFF" else "#09090B")
        val dangerBg = Color.parseColor(if (isLightTheme) "#14EF4444" else "#1FEF4444")
        val dangerStroke = Color.parseColor(if (isLightTheme) "#44EF4444" else "#55EF4444")
        val dangerFg = Color.parseColor(if (isLightTheme) "#DC2626" else "#FCA5A5")
        val accentFg = Color.parseColor(if (isLightTheme) "#059669" else "#34D399")

        fun roundedBox(fill: Int, stroke: Int, radiusDp: Float, strokeDp: Float = 1f): android.graphics.drawable.GradientDrawable {
            return android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = radiusDp * d
                setColor(fill)
                if (strokeDp > 0f) setStroke((strokeDp * d).toInt().coerceAtLeast(1), stroke)
            }
        }

        fun styleChip(b: Button, fg: Int = textPrimary, sizeSp: Float = 11.5f) {
            b.backgroundTintList = null
            b.background = roundedBox(chipBg, chipStroke, 11f, 1f)
            b.setTextColor(fg)
            b.textSize = sizeSp
            b.isAllCaps = false
            b.minHeight = 0
            b.minimumHeight = 0
            b.minWidth = 0
            b.minimumWidth = 0
            b.setPadding(dp(8), 0, dp(8), 0)
            b.stateListAnimator = null
            b.elevation = 0f
        }

        fun stylePrimary(b: Button) {
            b.backgroundTintList = null
            b.background = roundedBox(primaryBg, primaryBg, 12f, 0f)
            b.setTextColor(primaryFg)
            b.textSize = 12.5f
            b.isAllCaps = false
            b.setTypeface(null, android.graphics.Typeface.BOLD)
            b.minHeight = 0
            b.minimumHeight = 0
            b.stateListAnimator = null
            b.elevation = 0f
        }

        fun styleDanger(b: Button) {
            b.backgroundTintList = null
            b.background = roundedBox(dangerBg, dangerStroke, 11f, 1f)
            b.setTextColor(dangerFg)
            b.textSize = 11.5f
            b.isAllCaps = false
            b.minHeight = 0
            b.minimumHeight = 0
            b.stateListAnimator = null
            b.elevation = 0f
        }

        fun makeSectionCard(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(cardBg, cardStroke, 14f, 1f)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        fun makeRow(topDp: Int = 6): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(topDp) }
        }

        fun sectionTitle(label: String): TextView = TextView(this).apply {
            text = label
            textSize = 11.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(textMuted)
            setPadding(dp(2), 0, dp(2), dp(6))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(12))
        }

        // 1. Primary CTA: Pick any video or song to cast immediately
        val btnPickMediaR = Button(this).apply {
            text = "انتخاب ویدیو یا آهنگ برای پخش"
            stylePrimary(this)
            setOnClickListener {
                if (playlist.isEmpty()) {
                    Toast.makeText(this@MainActivity, "لیست پخش خالی است", Toast.LENGTH_SHORT).show()
                } else {
                    val titles = playlist.map { (if (it.isAudio) "♪ " else "▸ ") + it.displayTitle() }.toTypedArray()
                    AlertDialog.Builder(this@MainActivity, dialogTheme())
                        .setTitle("پخش روی تلویزیون")
                        .setItems(titles) { _, which ->
                            val picked = playlist[which]
                            RemoteCommandBus.push("play_item:${picked.id}")
                            Toast.makeText(this@MainActivity, "پخش «${picked.title}» ارسال شد", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("انصراف", null)
                        .show()
                }
            }
        }
        root.addView(btnPickMediaR, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply {
            bottomMargin = dp(10)
        })

        // 2. Now Playing + SeekBar + Transport Card
        val playerCard = makeSectionCard()
        val tvLiveNow = TextView(this).apply {
            text = if (RemoteCommandBus.isStatusFresh() && RemoteCommandBus.getStatusTitle().isNotBlank())
                RemoteCommandBus.getStatusTitle()
            else "آماده کنترل تلویزیون"
            textSize = 12.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(textPrimary)
        }
        val tvSeekTime = TextView(this).apply {
            text = "00:00 / 00:00"
            textSize = 10.5f
            setTextColor(accentFg)
            setPadding(0, dp(2), 0, dp(4))
        }
        var userDraggingSeek = false
        val seekBarR = android.widget.SeekBar(this).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(primaryBg)
            thumbTintList = android.content.res.ColorStateList.valueOf(primaryBg)
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val dur = RemoteCommandBus.getStatusDurMs()
                        if (dur > 0L) {
                            val sec = (dur * progress / 1000L) / 1000L
                            val dSec = dur / 1000L
                            tvSeekTime.text = String.format(Locale.US, "%02d:%02d / %02d:%02d", sec / 60L, sec % 60L, dSec / 60L, dSec % 60L)
                        }
                    }
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) { userDraggingSeek = true }
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {
                    userDraggingSeek = false
                    val dur = RemoteCommandBus.getStatusDurMs()
                    val prog = sb?.progress ?: 0
                    if (dur > 0L) RemoteCommandBus.push("seek_to:${dur * prog / 1000L}")
                }
            })
        }
        playerCard.addView(tvLiveNow)
        playerCard.addView(tvSeekTime)
        playerCard.addView(seekBarR, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val transportRow = makeRow(8)
        val transportButtons = listOf(
            "⏮" to "prev",
            "−10" to "seek_back",
            "⏯" to "toggle",
            "+10" to "seek_fwd",
            "⏭" to "next"
        )
        for ((idx, pair) in transportButtons.withIndex()) {
            val (label, cmd) = pair
            val b = Button(this).apply {
                text = label
                if (cmd == "toggle") {
                    stylePrimary(this)
                    textSize = 16f
                } else {
                    styleChip(this, textPrimary, if (label.length == 1) 15f else 11.5f)
                }
                setOnClickListener { RemoteCommandBus.push(cmd) }
            }
            val lp = LinearLayout.LayoutParams(0, dp(40), if (cmd == "toggle") 1.25f else 1f)
            if (idx > 0) lp.marginStart = dp(5)
            transportRow.addView(b, lp)
        }
        playerCard.addView(transportRow)
        root.addView(playerCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        // 3. Volume, Playback Tools & Audio Card
        val mediaCard = makeSectionCard()
        mediaCard.addView(sectionTitle("صدا و پخش"))

        val volRow = makeRow(0)
        volRow.addView(Button(this).apply {
            text = "صدا −"; styleChip(this)
            setOnClickListener { RemoteCommandBus.push("vol:down") }
        }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(5) })
        volRow.addView(Button(this).apply {
            text = "بی‌صدا"; styleChip(this)
            setOnClickListener { RemoteCommandBus.push("mute:toggle") }
        }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(5) })
        volRow.addView(Button(this).apply {
            text = "صدا +"; styleChip(this)
            setOnClickListener { RemoteCommandBus.push("vol:up") }
        }, LinearLayout.LayoutParams(0, dp(36), 1f))
        mediaCard.addView(volRow)

        val toolsRow = makeRow(6)
        val speedLabels = arrayOf("0.75×", "1.0×", "1.25×", "1.5×", "2.0×")
        val aspectLabels = arrayOf("Fit", "Fill", "Zoom")
        val sleepLabels = arrayOf("خواب: خاموش", "۱۵ دقیقه", "۳۰ دقیقه", "۶۰ دقیقه")
        var spdI = 1
        var aspI = 0
        var slpI = 0
        toolsRow.addView(Button(this).apply {
            text = "سرعت: ${speedLabels[spdI]}"; styleChip(this, textPrimary, 10.5f)
            setOnClickListener {
                spdI = (spdI + 1) % speedLabels.size
                text = "سرعت: ${speedLabels[spdI]}"
                RemoteCommandBus.push("speed:cycle")
            }
        }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(5) })
        val btnAspect = Button(this).apply {
            text = "کادر: ${aspectLabels[aspI]}"; styleChip(this, textPrimary, 10.5f)
            setOnClickListener {
                aspI = (aspI + 1) % aspectLabels.size
                text = "کادر: ${aspectLabels[aspI]}"
                RemoteCommandBus.push("aspect:cycle")
            }
        }
        toolsRow.addView(btnAspect, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(5) })
        toolsRow.addView(Button(this).apply {
            text = sleepLabels[slpI]; styleChip(this, textPrimary, 10.5f)
            setOnClickListener {
                slpI = (slpI + 1) % sleepLabels.size
                text = sleepLabels[slpI]
                RemoteCommandBus.push("sleep:cycle")
            }
        }, LinearLayout.LayoutParams(0, dp(36), 1.15f))
        mediaCard.addView(toolsRow)

        val audioEqRow = makeRow(6)
        val btnEq = Button(this).apply {
            text = "اکولایزر: ${eqLabels[localEqIdx]}"
            styleChip(this)
            setOnClickListener {
                localEqIdx = (localEqIdx + 1) % eqLabels.size
                text = "اکولایزر: ${eqLabels[localEqIdx]}"
                RemoteCommandBus.push("eq:cycle")
            }
        }
        val btnAudio = Button(this).apply {
            text = "انتخاب ترک صدا"
            styleChip(this)
            setOnClickListener {
                try {
                    val arr = org.json.JSONArray(RemoteCommandBus.getStatusAudioTracks())
                    if (arr.length() == 0) {
                        Toast.makeText(this@MainActivity, "لیست ترک‌های صدا هنوز دریافت نشده", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val labels = Array(arr.length()) { idx -> arr.getJSONObject(idx).optString("l", "ترک ${idx + 1}") }
                    val ids = IntArray(arr.length()) { idx -> arr.getJSONObject(idx).optInt("i", idx) }
                    var checked = -1
                    for (idx in 0 until arr.length()) {
                        if (arr.getJSONObject(idx).optBoolean("s", false)) { checked = idx; break }
                    }
                    AlertDialog.Builder(this@MainActivity, dialogTheme())
                        .setTitle("انتخاب ترک صدا")
                        .setSingleChoiceItems(labels, checked) { d, which ->
                            RemoteCommandBus.push("audio:select:${ids[which]}")
                            Toast.makeText(this@MainActivity, "ترک صدا: ${labels[which]}", Toast.LENGTH_SHORT).show()
                            d.dismiss()
                        }
                        .setNegativeButton("بستن", null)
                        .show()
                } catch (_: Exception) {
                    RemoteCommandBus.push("audio:cycle")
                }
            }
        }
        audioEqRow.addView(btnEq, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(5) })
        audioEqRow.addView(btnAudio, LinearLayout.LayoutParams(0, dp(36), 1f))
        mediaCard.addView(audioEqRow)

        val particlesRow = makeRow(6)
        var localParticlesOn = RemoteCommandBus.isStatusParticles()
        val btnParticlesR = Button(this).apply {
            text = if (localParticlesOn) "ذرات ریتمیک موزیک: روشن" else "ذرات ریتمیک موزیک: خاموش"
            styleChip(this, if (localParticlesOn) accentFg else textMuted, 11.5f)
            setOnClickListener {
                localParticlesOn = !localParticlesOn
                text = if (localParticlesOn) "ذرات ریتمیک موزیک: روشن" else "ذرات ریتمیک موزیک: خاموش"
                setTextColor(if (localParticlesOn) accentFg else textMuted)
                RemoteCommandBus.push("particles:toggle")
            }
        }
        particlesRow.addView(btnParticlesR, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)))
        mediaCard.addView(particlesRow)
        root.addView(mediaCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        // 4. Full Subtitle Control Studio Card
        val subPrefs = getSharedPreferences("localcast_ui", MODE_PRIVATE)
        val fontLabels = arrayOf("وزیرمتن", "ساده", "سریف", "مونو")
        val sizeLabels = arrayOf("کوچک", "متوسط", "بزرگ", "خیلی بزرگ")
        val colorLabels = arrayOf("سفید", "زرد", "آبی", "سبز")
        val posLabels = arrayOf("پایین", "بالاتر", "وسط پایین")
        var fIdx = subPrefs.getInt("rmt_sub_font", 0).coerceIn(0, fontLabels.lastIndex)
        var sIdx = subPrefs.getInt("rmt_sub_size", 1).coerceIn(0, sizeLabels.lastIndex)
        var cIdx = subPrefs.getInt("rmt_sub_color", 0).coerceIn(0, colorLabels.lastIndex)
        var pIdx = subPrefs.getInt("rmt_sub_pos", 0).coerceIn(0, posLabels.lastIndex)
        var bOn = subPrefs.getBoolean("rmt_sub_bold", false)
        var dMs = subPrefs.getLong("rmt_sub_delay", 0L)

        val subCard = makeSectionCard()
        subCard.addView(sectionTitle("استودیوی کنترل زیرنویس"))

        val subTrackRow = makeRow(0)
        subTrackRow.addView(Button(this).apply {
            text = "انتخاب ترک زیرنویس"
            styleChip(this, accentFg, 11.5f)
            setOnClickListener {
                try {
                    val arr = org.json.JSONArray(RemoteCommandBus.getStatusSubTracks())
                    if (arr.length() == 0) {
                        Toast.makeText(this@MainActivity, "لیست زیرنویس‌ها هنوز دریافت نشده", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val labels = Array(arr.length() + 1) { idx ->
                        if (idx == 0) "خاموش (بدون زیرنویس)"
                        else arr.getJSONObject(idx - 1).optString("l", "زیرنویس $idx")
                    }
                    val ids = IntArray(arr.length() + 1) { idx ->
                        if (idx == 0) -2 else arr.getJSONObject(idx - 1).optInt("i", idx - 1)
                    }
                    var checked = 0
                    for (idx in 0 until arr.length()) {
                        if (arr.getJSONObject(idx).optBoolean("s", false)) { checked = idx + 1; break }
                    }
                    AlertDialog.Builder(this@MainActivity, dialogTheme())
                        .setTitle("انتخاب ترک زیرنویس")
                        .setSingleChoiceItems(labels, checked) { d, which ->
                            RemoteCommandBus.push("sub:select:${ids[which]}")
                            Toast.makeText(this@MainActivity, "زیرنویس: ${labels[which]}", Toast.LENGTH_SHORT).show()
                            d.dismiss()
                        }
                        .setNegativeButton("بستن", null)
                        .show()
                } catch (_: Exception) {
                    RemoteCommandBus.push("sub:cycle")
                }
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)))
        subCard.addView(subTrackRow)

        val btnSubFontR = Button(this).apply {
            text = "فونت: ${fontLabels[fIdx]}"; styleChip(this)
            setOnClickListener {
                fIdx = (fIdx + 1) % fontLabels.size
                subPrefs.edit().putInt("rmt_sub_font", fIdx).apply()
                text = "فونت: ${fontLabels[fIdx]}"
                RemoteCommandBus.push("sub_font:cycle")
            }
        }
        val btnSubSizeR = Button(this).apply {
            text = "اندازه: ${sizeLabels[sIdx]}"; styleChip(this)
            setOnClickListener {
                sIdx = (sIdx + 1) % sizeLabels.size
                subPrefs.edit().putInt("rmt_sub_size", sIdx).apply()
                text = "اندازه: ${sizeLabels[sIdx]}"
                RemoteCommandBus.push("sub_size:cycle")
            }
        }
        subCard.addView(makeRow(6).apply {
            addView(btnSubFontR, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(5) })
            addView(btnSubSizeR, LinearLayout.LayoutParams(0, dp(36), 1f))
        })

        val btnSubColorR = Button(this).apply {
            text = "رنگ: ${colorLabels[cIdx]}"; styleChip(this)
            setOnClickListener {
                cIdx = (cIdx + 1) % colorLabels.size
                subPrefs.edit().putInt("rmt_sub_color", cIdx).apply()
                text = "رنگ: ${colorLabels[cIdx]}"
                RemoteCommandBus.push("sub_color:cycle")
            }
        }
        val btnSubBgR = Button(this).apply {
            text = "پس‌زمینه: ${subBgLabels[localSubBgIdx]}"; styleChip(this)
            setOnClickListener {
                localSubBgIdx = (localSubBgIdx + 1) % subBgLabels.size
                text = "پس‌زمینه: ${subBgLabels[localSubBgIdx]}"
                RemoteCommandBus.push("sub_bg:cycle")
            }
        }
        subCard.addView(makeRow(6).apply {
            addView(btnSubColorR, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(5) })
            addView(btnSubBgR, LinearLayout.LayoutParams(0, dp(36), 1f))
        })

        val btnSubPosR = Button(this).apply {
            text = "موقعیت: ${posLabels[pIdx]}"; styleChip(this)
            setOnClickListener {
                pIdx = (pIdx + 1) % posLabels.size
                subPrefs.edit().putInt("rmt_sub_pos", pIdx).apply()
                text = "موقعیت: ${posLabels[pIdx]}"
                RemoteCommandBus.push("sub_pos:cycle")
            }
        }
        val btnSubBoldR = Button(this).apply {
            text = if (bOn) "ضخامت: پررنگ" else "ضخامت: معمولی"; styleChip(this)
            setOnClickListener {
                bOn = !bOn
                subPrefs.edit().putBoolean("rmt_sub_bold", bOn).apply()
                text = if (bOn) "ضخامت: پررنگ" else "ضخامت: معمولی"
                RemoteCommandBus.push("sub_bold:toggle")
            }
        }
        subCard.addView(makeRow(6).apply {
            addView(btnSubPosR, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(5) })
            addView(btnSubBoldR, LinearLayout.LayoutParams(0, dp(36), 1f))
        })

        val btnDelayZero = Button(this).apply {
            text = String.format(Locale.US, "زمان: %+.1fs", dMs / 1000.0)
            styleChip(this, textPrimary, 11f)
            setOnClickListener {
                dMs = 0L
                subPrefs.edit().putLong("rmt_sub_delay", 0L).apply()
                text = "زمان: +0.0s"
                RemoteCommandBus.push("sub_delay:0")
            }
        }
        val btnDelayMinus = Button(this).apply {
            text = "−0.5s"; styleChip(this, textPrimary, 11f)
            setOnClickListener {
                dMs -= 500L
                subPrefs.edit().putLong("rmt_sub_delay", dMs).apply()
                btnDelayZero.text = String.format(Locale.US, "زمان: %+.1fs", dMs / 1000.0)
                RemoteCommandBus.push("sub_delay:-500")
            }
        }
        val btnDelayPlus = Button(this).apply {
            text = "+0.5s"; styleChip(this, textPrimary, 11f)
            setOnClickListener {
                dMs += 500L
                subPrefs.edit().putLong("rmt_sub_delay", dMs).apply()
                btnDelayZero.text = String.format(Locale.US, "زمان: %+.1fs", dMs / 1000.0)
                RemoteCommandBus.push("sub_delay:+500")
            }
        }
        subCard.addView(makeRow(6).apply {
            addView(btnDelayMinus, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(5) })
            addView(btnDelayZero, LinearLayout.LayoutParams(0, dp(36), 1.3f).apply { marginEnd = dp(5) })
            addView(btnDelayPlus, LinearLayout.LayoutParams(0, dp(36), 1f))
        })

        val btnSubResetR = Button(this).apply {
            text = "بازنشانی زیرنویس"
            styleDanger(this)
            setOnClickListener {
                fIdx = 0; sIdx = 1; cIdx = 0; localSubBgIdx = 0; pIdx = 0; bOn = false; dMs = 0L
                subPrefs.edit()
                    .putInt("rmt_sub_font", 0).putInt("rmt_sub_size", 1)
                    .putInt("rmt_sub_color", 0).putInt("rmt_sub_pos", 0)
                    .putBoolean("rmt_sub_bold", false).putLong("rmt_sub_delay", 0L)
                    .apply()
                btnSubFontR.text = "فونت: ${fontLabels[0]}"
                btnSubSizeR.text = "اندازه: ${sizeLabels[1]}"
                btnSubColorR.text = "رنگ: ${colorLabels[0]}"
                btnSubBgR.text = "پس‌زمینه: ${subBgLabels[0]}"
                btnSubPosR.text = "موقعیت: ${posLabels[0]}"
                btnSubBoldR.text = "ضخامت: معمولی"
                btnDelayZero.text = "زمان: +0.0s"
                RemoteCommandBus.push("sub_reset")
                Toast.makeText(this@MainActivity, "تنظیمات زیرنویس بازنشانی شد", Toast.LENGTH_SHORT).show()
            }
        }
        subCard.addView(btnSubResetR, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)).apply {
            topMargin = dp(8)
        })
        root.addView(subCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        fun detectIsAudioMode(): Boolean {
            if (RemoteCommandBus.isStatusFresh()) return RemoteCommandBus.isStatusIsAudio()
            val t = RemoteCommandBus.getStatusTitle().lowercase()
            if (t.isNotBlank()) {
                val match = playlist.firstOrNull { it.title.equals(RemoteCommandBus.getStatusTitle(), ignoreCase = true) }
                if (match != null) return match.isAudio
                if (listOf(".mp3", ".m4a", ".flac", ".wav", ".ogg", ".aac", ".opus").any { t.endsWith(it) }) return true
            }
            return RemoteCommandBus.isStatusIsAudio()
        }

        var localIsAudioMode = detectIsAudioMode()
        fun applyMediaModeUi(isAudioMode: Boolean) {
            // Music-only controls
            particlesRow.visibility = if (isAudioMode) View.VISIBLE else View.GONE
            // Video-only controls
            btnAspect.visibility = if (isAudioMode) View.GONE else View.VISIBLE
            btnAudio.visibility = if (isAudioMode) View.GONE else View.VISIBLE
            subCard.visibility = if (isAudioMode) View.GONE else View.VISIBLE
            // Adjust right margin on btnEq so it spans cleanly when btnAudio is hidden
            val eqLp = btnEq.layoutParams as? LinearLayout.LayoutParams
            if (eqLp != null) {
                eqLp.marginEnd = if (isAudioMode) 0 else dp(5)
                btnEq.layoutParams = eqLp
            }
        }
        applyMediaModeUi(localIsAudioMode)

        // 5. Stop & Exit TV Player
        root.addView(Button(this).apply {
            text = "■ توقف کامل و بازگشت به لیست پخش"
            styleDanger(this)
            setOnClickListener {
                RemoteCommandBus.push("stop_exit")
                Toast.makeText(this@MainActivity, "دستور توقف ارسال شد", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)))

        val dialogBg = Color.parseColor(if (isLightTheme) "#F6F6F7" else "#09090B")
        val scrollWrapper = android.widget.ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(Color.TRANSPARENT)
            addView(root)
        }

        val statusHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val statusTick = object : Runnable {
            override fun run() {
                if (RemoteCommandBus.isStatusFresh()) {
                    (transportRow.getChildAt(2) as Button).text = if (RemoteCommandBus.isStatusPlaying()) "⏸" else "▶"
                    val st = RemoteCommandBus.statusSettings.split(",").mapNotNull { it.toLongOrNull() }
                    if (st.size == 11) {
                        fun at(i: Int, size: Int) = st[i].toInt().coerceIn(0, size - 1)
                        spdI = at(0, speedLabels.size); aspI = at(1, aspectLabels.size); slpI = at(2, sleepLabels.size)
                        localEqIdx = at(3, eqLabels.size); fIdx = at(4, fontLabels.size); sIdx = at(5, sizeLabels.size)
                        cIdx = at(6, colorLabels.size); pIdx = at(7, posLabels.size); localSubBgIdx = at(8, subBgLabels.size)
                        bOn = st[9] == 1L; dMs = st[10]
                        (toolsRow.getChildAt(0) as Button).text = "سرعت: ${speedLabels[spdI]}"
                        (toolsRow.getChildAt(2) as Button).text = sleepLabels[slpI]
                        btnAspect.text = "کادر: ${aspectLabels[aspI]}"
                        btnEq.text = "اکولایزر: ${eqLabels[localEqIdx]}"
                        btnSubFontR.text = "فونت: ${fontLabels[fIdx]}"
                        btnSubSizeR.text = "اندازه: ${sizeLabels[sIdx]}"
                        btnSubColorR.text = "رنگ: ${colorLabels[cIdx]}"
                        btnSubPosR.text = "موقعیت: ${posLabels[pIdx]}"
                        btnSubBgR.text = "پس‌زمینه: ${subBgLabels[localSubBgIdx]}"
                        btnSubBoldR.text = if (bOn) "ضخامت: پررنگ" else "ضخامت: معمولی"
                        btnDelayZero.text = String.format(Locale.US, "زمان: %+.1fs", dMs / 1000.0)
                    }
                    val t = RemoteCommandBus.getStatusTitle()
                    if (t.isNotBlank()) tvLiveNow.text = t
                    val isAudNow = RemoteCommandBus.isStatusIsAudio()
                    if (isAudNow != localIsAudioMode) {
                        localIsAudioMode = isAudNow
                        applyMediaModeUi(isAudNow)
                    }
                    val pOn = RemoteCommandBus.isStatusParticles()
                    if (pOn != localParticlesOn) {
                        localParticlesOn = pOn
                        btnParticlesR.text = if (pOn) "ذرات ریتمیک موزیک: روشن" else "ذرات ریتمیک موزیک: خاموش"
                        btnParticlesR.setTextColor(if (pOn) accentFg else textMuted)
                    }
                    val pos = RemoteCommandBus.getStatusPosMs()
                    val dur = RemoteCommandBus.getStatusDurMs()
                    if (dur > 0L && !userDraggingSeek) {
                        seekBarR.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
                        val pS = pos / 1000L
                        val dS = dur / 1000L
                        tvSeekTime.text = String.format(Locale.US, "%02d:%02d / %02d:%02d", pS / 60L, pS % 60L, dS / 60L, dS % 60L)
                    }
                }
                statusHandler.postDelayed(this, 1000L)
            }
        }
        statusHandler.post(statusTick)

        val dlg = AlertDialog.Builder(this, dialogTheme()).create()
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }
        val tvDlgTitle = TextView(this).apply {
            text = "کنترل از راه دور تلویزیون"
            textSize = 15.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(textPrimary)
            gravity = Gravity.START
        }
        val btnCloseDlg = Button(this).apply {
            text = "بستن"
            styleChip(this, textPrimary, 11.5f)
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { dlg.dismiss() }
        }
        headerRow.addView(tvDlgTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(btnCloseDlg, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)))

        val divider = View(this).apply {
            setBackgroundColor(cardStroke)
        }
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBox(dialogBg, cardStroke, 20f, 1f)
            clipToOutline = true
            addView(headerRow)
            addView(divider, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
            addView(scrollWrapper, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        dlg.setView(shell)
        dlg.setOnDismissListener { statusHandler.removeCallbacks(statusTick) }
        dlg.show()
        dlg.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(
                (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun rebuildFolderChips() {
        layoutFolderChips.removeAllViews()
        val allNames = mutableListOf("همه")
        allNames.addAll(folders)
        val density = resources.displayMetrics.density
        for (name in allNames) {
            val selected = (name == selectedFolderFilter)
            val chip = TextView(this).apply {
                text = name
                textSize = 13f
                if (isLightTheme) {
                    setBackgroundResource(R.drawable.bg_folder_chip_light)
                    setTextColor(if (selected) Color.WHITE else Color.parseColor("#666670"))
                } else {
                    setBackgroundResource(R.drawable.bg_folder_chip)
                    setTextColor(if (selected) Color.parseColor("#09090B") else Color.parseColor("#8F8F99"))
                }
                setPadding((14 * density).toInt(), (7 * density).toInt(), (14 * density).toInt(), (7 * density).toInt())
                isSelected = selected
                setOnClickListener {
                    selectedFolderFilter = name
                    rebuildFolderChips()
                    refreshPlaylistUi()
                }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.marginEnd = (6 * density).toInt()
            layoutFolderChips.addView(chip, lp)
        }
    }

    override fun onResume() {
        super.onResume()
        registerVpnCallback()
        updateVpnBanner()
    }

    override fun onPause() {
        unregisterVpnCallback()
        super.onPause()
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
                    runOnUiThread { if (!isFinishing && !isDestroyed) updateVpnBanner() }
                }
                override fun onLost(network: android.net.Network) {
                    window.decorView.postDelayed({ if (!isFinishing && !isDestroyed) updateVpnBanner() }, 300L)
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

    private fun updateVpnBanner() {
        if (!::tvVpnBanner.isInitialized) return
        val vpnOn = NetworkUtils.isVpnActive(this)
        tvVpnBanner.visibility = if (vpnOn) View.VISIBLE else View.GONE
        tvVpnBanner.setTextColor(Color.parseColor(if (isLightTheme) "#9A6700" else "#E5A93C"))
    }

    private fun refreshDisplayedIp() {
        val ip = NetworkUtils.getBestLocalIpv4()
        tvServerAddress.text = "$ip:${StreamService.HTTP_PORT}"
    }

    private fun isSubtitleFileName(name: String): Boolean {
        val low = name.lowercase(Locale.ROOT)
        return low.endsWith(".srt") || low.endsWith(".vtt") || low.endsWith(".ass") || low.endsWith(".ssa")
    }

    private fun addMediaUris(uris: List<Uri>) {
        val targetFolder = if (selectedFolderFilter == "همه") DEFAULT_FOLDER else selectedFolderFilter
        var added = 0
        val pendingSubUris = mutableListOf<Uri>()
        for (uri in uris) {
            val uriStr = uri.toString()
            tryTakePersistableReadPermission(uri)
            val info = queryFileInfo(uri)
            val name = info.first
            if (isSubtitleFileName(name)) {
                pendingSubUris.add(uri)
                continue
            }
            if (playlist.any { it.uri == uriStr }) continue
            val size = info.second
            val mime = contentResolver.getType(uri) ?: guessMime(name)
            val isAudio = mime.startsWith("audio/")
            val id = "m_${abs((name + "_" + size + "_" + uriStr).hashCode())}"
            playlist.add(
                MediaEntry(id, uriStr, name, mime, size, isAudio, targetFolder, null, null)
            )
            added++
        }
        if (activeId == null) {
            activeId = playlist.firstOrNull()?.id
            PlaylistStore.setActiveId(this, activeId)
        }
        saveAndRefreshPlaylist()
        rebuildDrawerFolders()
        if (pendingSubUris.isNotEmpty()) {
            attachSubtitlesByName(pendingSubUris)
        }
        if (added > 0) Toast.makeText(this, "$added فایل به پوشه «$targetFolder» اضافه شد", Toast.LENGTH_SHORT).show()
    }

    private fun attachSubtitlesByName(uris: List<Uri>) {
        var matched = 0
        for (uri in uris) {
            tryTakePersistableReadPermission(uri)
            val subName = queryFileInfo(uri).first
            fun stripLang(s: String): String {
                var b = s.substringBeforeLast('.').lowercase(Locale.ROOT).trim()
                for (suf in listOf(".fa", ".fas", ".per", ".persian", ".en", ".eng", ".ar")) {
                    if (b.endsWith(suf)) b = b.removeSuffix(suf).trim()
                }
                return b
            }
            val subBase = stripLang(subName)
            val idx = playlist.indexOfFirst { entry ->
                !entry.isAudio && stripLang(entry.title) == subBase
            }
            if (idx >= 0) {
                playlist[idx] = playlist[idx].withSubtitle(uri.toString(), subName)
                matched++
            }
        }
        saveAndRefreshPlaylist()
        Toast.makeText(this, if (matched > 0) "$matched زیرنویس هم‌نام متصل شد" else "فایل هم‌نام پیدا نشد", Toast.LENGTH_SHORT).show()
    }

    private fun saveAndRefreshPlaylist() {
        PlaylistStore.saveItems(this, playlist)
        PlaylistStore.saveFolders(this, folders)
        refreshPlaylistUi()
    }

    private fun refreshPlaylistUi() {
        val filtered = if (selectedFolderFilter == "همه") playlist
        else playlist.filter { it.folder == selectedFolderFilter }

        tvPlaylistTitle.text = "لیست پخش (${filtered.size})"
        if (filtered.isEmpty()) {
            layoutEmpty.visibility = View.VISIBLE
            rvPlaylist.visibility = View.GONE
        } else {
            layoutEmpty.visibility = View.GONE
            rvPlaylist.visibility = View.VISIBLE
        }
        val active = playlist.firstOrNull { it.id == activeId } ?: playlist.firstOrNull()
        tvEmptyTitle.text = if (playlist.isEmpty()) "هنوز فایلی اضافه نکرده‌اید" else "این پوشه خالی است"
        tvActiveName.text = active?.displayTitle() ?: "فایلی انتخاب نشده"
        adapter.updateData(filtered, activeId)
    }

    private fun startStreamService() {
        val intent = Intent(this, StreamService::class.java).apply { action = StreamService.ACTION_START }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopStreamService() {
        val intent = Intent(this, StreamService::class.java).apply { action = StreamService.ACTION_STOP }
        startService(intent)
    }

    private val guideHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val guideTick = object : Runnable {
        override fun run() {
            updateGuide()
            askPairingIfNeeded()
            guideHandler.postDelayed(this, 2000L)
        }
    }

    private var pairingDialog: AlertDialog? = null

    private fun askPairingIfNeeded() {
        if (isFinishing || pairingDialog?.isShowing == true) return
        val request = PairingStore.nextPending() ?: return
        val notifications = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        val dialog = AlertDialog.Builder(this, dialogTheme())
            .setTitle("اتصال تلویزیون")
            .setMessage("«${request.name}» می‌خواهد به فایل‌های لیست دسترسی داشته باشد. اجازه می‌دهید؟")
            .setCancelable(false)
            .setPositiveButton("اجازه") { _, _ ->
                PairingStore.approve(this, request)
                notifications.cancel(StreamService.PAIR_NOTIF_ID)
            }
            .setNegativeButton("رد") { _, _ ->
                PairingStore.deny(request)
                notifications.cancel(StreamService.PAIR_NOTIF_ID)
            }
            .show()
        styleFolderDialog(dialog)
        pairingDialog = dialog
    }

    private fun addPairingSettings() {
        val gray = Color.parseColor("#8E8E93")
        val top = (20 * resources.displayMetrics.density).toInt()
        val toggle = androidx.appcompat.widget.SwitchCompat(this).apply {
            text = "اجازه گرفتن برای تلویزیون جدید"
            textSize = 13f
            setTextColor(gray)
            isChecked = PairingStore.isEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked -> PairingStore.setEnabled(this@MainActivity, checked) }
        }
        val forget = TextView(this).apply {
            text = "فراموش کردن تلویزیون‌های تأییدشده"
            textSize = 12f
            setTextColor(gray)
            setPadding(0, top / 2, 0, top / 2)
            setOnClickListener {
                PairingStore.forgetAll(this@MainActivity)
                android.widget.Toast.makeText(this@MainActivity, "فهرست تلویزیون‌ها پاک شد", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        val full = LinearLayout.LayoutParams.MATCH_PARENT
        val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
        drawerContent.addView(toggle, LinearLayout.LayoutParams(full, wrap).apply { topMargin = top })
        drawerContent.addView(forget, LinearLayout.LayoutParams(full, wrap))
    }

    private fun updateGuide() {
        val card = findViewById<TextView>(R.id.tvMainGuide)
        card.setBackgroundResource(if (isLightTheme) R.drawable.bg_glass_card_light else R.drawable.bg_glass_card)
        card.setTextColor(Color.parseColor(if (isLightTheme) "#111113" else "#F4F4F5"))
        val addr = tvServerAddress.text
        card.text = when {
            !isServerRunning -> "۱) گوشی و تلویزیون را به یک وای‌فای وصل کنید\n۲) «شروع سرور» را بزنید\n۳) برنامه LocalCast TV را در تلویزیون باز کنید"
            RemoteCommandBus.isTvConnected() -> "● تلویزیون متصل است  ·  \u200E$addr"
            else -> "○ منتظر تلویزیون…\nآدرس: \u200E$addr  (برای کپی لمس کنید)"
        }
        card.setOnClickListener { if (isServerRunning) btnCopyIp.performClick() }
    }

    private fun updateServerUi(running: Boolean, streamingActive: Boolean) {
        isServerRunning = running
        updateGuide()
        if (running) {
            viewStatusDot.setBackgroundResource(R.drawable.bg_dot_green)
            pillStatus.setBackgroundResource(R.drawable.bg_pill_live)
            tvServerBadge.text = if (streamingActive) "در حال پخش" else "زنده"
            tvServerBadge.setTextColor(Color.parseColor("#34D399"))
            tvActiveLabel.text = if (streamingActive) "در حال استریم روی تلویزیون" else "سرور آماده است"
            tvServerSubStatus.text = if (streamingActive) "تلویزیون متصل است و در حال پخش زنده می‌باشد."
            else "سرور روشن است؛ آدرس بالا را در تلویزیون وارد کنید."
            btnToggleServer.text = "توقف"
            btnToggleServer.backgroundTintList = null
            btnToggleServer.setBackgroundResource(R.drawable.bg_pill_live)
            btnToggleServer.setTextColor(Color.parseColor("#34D399"))
        } else {
            viewStatusDot.setBackgroundResource(R.drawable.bg_dot_amber)
            pillStatus.setBackgroundResource(if (isLightTheme) R.drawable.bg_pill_cyan_light else R.drawable.bg_pill_cyan)
            tvServerBadge.text = "آماده"
            tvServerBadge.setTextColor(Color.parseColor(if (isLightTheme) "#5A5A64" else "#9B9BA4"))
            tvActiveLabel.text = "آماده برای ارسال به تلویزیون"
            tvServerSubStatus.text = "گوشی را با هات‌اسپات (وای‌فای) به تلویزیون متصل کنید و دکمه «شروع سرور» را بزنید."
            btnToggleServer.text = "شروع سرور"
            btnToggleServer.backgroundTintList = null
            btnToggleServer.setBackgroundResource(if (isLightTheme) R.drawable.bg_cta_pill_light else R.drawable.bg_cta_pill_dark)
            btnToggleServer.setTextColor(Color.parseColor(if (isLightTheme) "#FFFFFF" else "#09090B"))
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun tryTakePersistableReadPermission(uri: Uri) {
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
    }

    private fun queryFileInfo(uri: Uri): Pair<String, Long> {
        var name = "media"
        var size = 0L
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0 && !c.isNull(nIdx)) name = c.getString(nIdx)
                if (sIdx >= 0 && !c.isNull(sIdx)) size = c.getLong(sIdx)
            }
        }
        return Pair(name, size)
    }

    private fun guessMime(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "m4a", "aac" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            else -> "video/mp4"
        }
    }
}
