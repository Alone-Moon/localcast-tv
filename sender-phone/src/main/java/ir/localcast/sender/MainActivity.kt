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
        val baseTopPad = topContainer.paddingTop
        val baseBottomPad = bottomBarWrap.paddingBottom
        val baseDrawerTop = drawerContent.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topContainer.setPadding(topContainer.paddingLeft, baseTopPad + bars.top, topContainer.paddingRight, topContainer.paddingBottom)
            bottomBarWrap.setPadding(bottomBarWrap.paddingLeft, bottomBarWrap.paddingTop, bottomBarWrap.paddingRight, baseBottomPad + bars.bottom)
            drawerContent.setPadding(drawerContent.paddingLeft, baseDrawerTop + bars.top, drawerContent.paddingRight, drawerContent.paddingBottom + bars.bottom)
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
            setHintTextColor(Color.parseColor(if (isLightTheme) "#8A8A95" else "#64646D"))
            setPadding(40, 28, 40, 28)
        }
        AlertDialog.Builder(this, dialogTheme())
            .setTitle("ساخت پوشه جدید")
            .setView(input)
            .setPositiveButton("افزودن") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotBlank() && !folders.contains(name)) {
                    folders.add(name)
                    PlaylistStore.saveFolders(this, folders)
                    selectedFolderFilter = name
                    rebuildFolderChips()
                    rebuildDrawerFolders()
                    refreshPlaylistUi()
                }
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun showRenameFolderDialog(oldName: String) {
        val input = EditText(this).apply {
            setText(oldName)
            setSelection(oldName.length)
            setTextColor(Color.parseColor(if (isLightTheme) "#111113" else "#F4F4F5"))
            setPadding(40, 28, 40, 28)
        }
        AlertDialog.Builder(this, dialogTheme())
            .setTitle("تغییر نام پوشه")
            .setView(input)
            .setPositiveButton("ذخیره") { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isBlank()) return@setPositiveButton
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
            .show()
    }

    private fun confirmDeleteFolder(name: String) {
        AlertDialog.Builder(this, dialogTheme())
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
            .show()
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
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
        }

        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val transportButtons = listOf(
            "⏮" to "prev",
            "⏪" to "seek_back",
            "⏯" to "toggle",
            "⏩" to "seek_fwd",
            "⏭" to "next"
        )
        for ((label, cmd) in transportButtons) {
            val b = Button(this).apply {
                text = label
                textSize = 18f
                setOnClickListener { RemoteCommandBus.push(cmd) }
            }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(4, 0, 4, 0)
            transportRow.addView(b, lp)
        }
        root.addView(transportRow)

        val extraRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (12 * density).toInt(), 0, 0)
        }
        val btnSubBg = Button(this).apply {
            text = "زیرنویس: ${subBgLabels[localSubBgIdx]}"
            textSize = 12f
            isAllCaps = false
            setOnClickListener {
                localSubBgIdx = (localSubBgIdx + 1) % subBgLabels.size
                text = "زیرنویس: ${subBgLabels[localSubBgIdx]}"
                RemoteCommandBus.push("sub_bg:cycle")
            }
        }
        val btnAudio = Button(this).apply {
            text = "تغییر صدا"
            textSize = 12f
            isAllCaps = false
            setOnClickListener {
                RemoteCommandBus.push("audio:cycle")
                Toast.makeText(this@MainActivity, "درخواست تغییر صدا ارسال شد", Toast.LENGTH_SHORT).show()
            }
        }
        extraRow.addView(btnSubBg, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 6 })
        extraRow.addView(btnAudio, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = 6 })
        root.addView(extraRow)

        val btnEq = Button(this).apply {
            text = "اکولایزر صدا: ${eqLabels[localEqIdx]}"
            textSize = 12.5f
            isAllCaps = false
            setOnClickListener {
                localEqIdx = (localEqIdx + 1) % eqLabels.size
                text = "اکولایزر صدا: ${eqLabels[localEqIdx]}"
                RemoteCommandBus.push("eq:cycle")
            }
        }
        root.addView(btnEq, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = (8 * density).toInt()
        })

        AlertDialog.Builder(this, dialogTheme())
            .setTitle("کنترل از راه دور تلویزیون")
            .setView(root)
            .setPositiveButton("بستن", null)
            .show()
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

    private fun updateVpnBanner() {
        val vpnOn = NetworkUtils.isVpnActive(this)
        tvVpnBanner.visibility = if (vpnOn) View.VISIBLE else View.GONE
        tvVpnBanner.setTextColor(Color.parseColor(if (isLightTheme) "#9A6700" else "#E5A93C"))
    }

    private fun refreshDisplayedIp() {
        val ip = NetworkUtils.getBestLocalIpv4()
        tvServerAddress.text = "$ip:${StreamService.HTTP_PORT}"
    }

    private fun addMediaUris(uris: List<Uri>) {
        val targetFolder = if (selectedFolderFilter == "همه") DEFAULT_FOLDER else selectedFolderFilter
        var added = 0
        for (uri in uris) {
            val uriStr = uri.toString()
            if (playlist.any { it.uri == uriStr }) continue
            tryTakePersistableReadPermission(uri)
            val info = queryFileInfo(uri)
            val name = info.first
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
        if (added > 0) Toast.makeText(this, "$added فایل به پوشه «$targetFolder» اضافه شد", Toast.LENGTH_SHORT).show()
    }

    private fun attachSubtitlesByName(uris: List<Uri>) {
        var matched = 0
        for (uri in uris) {
            tryTakePersistableReadPermission(uri)
            val subName = queryFileInfo(uri).first
            val subBase = subName.substringBeforeLast('.').lowercase(Locale.ROOT).trim()
            val idx = playlist.indexOfFirst { entry ->
                !entry.isAudio && entry.title.substringBeforeLast('.').lowercase(Locale.ROOT).trim() == subBase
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
        tvActiveName.text = active?.title ?: "فایلی انتخاب نشده"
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

    private fun updateServerUi(running: Boolean, streamingActive: Boolean) {
        if (running) {
            viewStatusDot.setBackgroundResource(R.drawable.bg_dot_green)
            pillStatus.setBackgroundResource(R.drawable.bg_pill_live)
            tvServerBadge.text = if (streamingActive) "در حال پخش" else "زنده"
            tvServerBadge.setTextColor(Color.parseColor("#34D399"))
            tvActiveLabel.text = if (streamingActive) "در حال استریم روی تلویزیون" else "سرور آماده است"
            tvServerSubStatus.text = if (streamingActive) "تلویزیون متصل است و در حال پخش زنده می‌باشد."
            else "سرور روشن است؛ آدرس بالا را در تلویزیون وارد کنید."
            btnToggleServer.text = "توقف"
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
