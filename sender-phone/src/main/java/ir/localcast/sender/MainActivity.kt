package ir.localcast.sender

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import java.util.Locale
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var tvServerAddress: TextView
    private lateinit var tvServerBadge: TextView
    private lateinit var tvServerSubStatus: TextView
    private lateinit var viewStatusDot: View
    private lateinit var tvPlaylistTitle: TextView
    private lateinit var layoutEmpty: LinearLayout
    private lateinit var rvPlaylist: RecyclerView
    private lateinit var tvActiveName: TextView
    private lateinit var btnToggleServer: Button
    private lateinit var fabAddMedia: ExtendedFloatingActionButton
    private lateinit var btnCopyIp: ImageButton
    private lateinit var btnRefreshIp: ImageButton
    private lateinit var btnAddSubsBatch: TextView

    private lateinit var adapter: PlaylistAdapter
    private val playlist = mutableListOf<MediaEntry>()
    private var activeId: String? = null
    private var pendingSubtitleTargetId: String? = null
    private var isServerRunning: Boolean = false

    private val multiMediaPicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            addMediaUris(uris)
        }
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
                playlist[idx] = playlist[idx].copy(subtitleUri = uri.toString(), subtitleName = subName)
                saveAndRefreshPlaylist()
                Toast.makeText(this, "زیرنویس متصل شد: $subName", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val batchSubtitlePicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            attachSubtitlesByName(uris)
        }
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
                if (!addr.isNullOrBlank()) {
                    tvServerAddress.text = addr
                }
                updateServerUi(isServerRunning, streamingActive)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Android 15 forces edge-to-edge; pad top & bottom so bars never overlap system UI
        val topContainer = findViewById<View>(R.id.topContainer)
        val bottomBar = findViewById<View>(R.id.bottomBar)
        val baseTopPad = topContainer.paddingTop
        val baseBottomPad = bottomBar.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topContainer.setPadding(topContainer.paddingLeft, baseTopPad + bars.top, topContainer.paddingRight, topContainer.paddingBottom)
            bottomBar.setPadding(bottomBar.paddingLeft, bottomBar.paddingTop, bottomBar.paddingRight, baseBottomPad + bars.bottom)
            insets
        }

        tvServerAddress = findViewById(R.id.tvServerAddress)
        tvServerBadge = findViewById(R.id.tvServerBadge)
        tvServerSubStatus = findViewById(R.id.tvServerSubStatus)
        viewStatusDot = findViewById(R.id.viewStatusDot)
        tvPlaylistTitle = findViewById(R.id.tvPlaylistTitle)
        layoutEmpty = findViewById(R.id.layoutEmpty)
        rvPlaylist = findViewById(R.id.rvPlaylist)
        tvActiveName = findViewById(R.id.tvActiveName)
        btnToggleServer = findViewById(R.id.btnToggleServer)
        fabAddMedia = findViewById(R.id.fabAddMedia)
        btnCopyIp = findViewById(R.id.btnCopyIp)
        btnRefreshIp = findViewById(R.id.btnRefreshIp)
        btnAddSubsBatch = findViewById(R.id.btnAddSubsBatch)

        requestNotificationPermissionIfNeeded()

        // Always show detected local IP immediately on launch!
        refreshDisplayedIp()

        adapter = PlaylistAdapter(
            items = mutableListOf(),
            activeId = null,
            onSelect = { entry ->
                activeId = entry.id
                PlaylistStore.setActiveId(this, entry.id)
                refreshPlaylistUi()
                Toast.makeText(this, "فایل فعال: ${entry.title}", Toast.LENGTH_SHORT).show()
            },
            onPickSubtitle = { entry ->
                pendingSubtitleTargetId = entry.id
                singleSubtitlePicker.launch(arrayOf("*/*"))
            },
            onRemove = { entry ->
                playlist.removeAll { it.id == entry.id }
                if (activeId == entry.id) {
                    activeId = playlist.firstOrNull()?.id
                    PlaylistStore.setActiveId(this, activeId)
                }
                saveAndRefreshPlaylist()
            }
        )

        rvPlaylist.layoutManager = LinearLayoutManager(this)
        rvPlaylist.adapter = adapter

        // Load persistent playlist saved from previous sessions
        playlist.clear()
        playlist.addAll(PlaylistStore.loadItems(this))
        activeId = PlaylistStore.getActiveId(this) ?: playlist.firstOrNull()?.id
        if (activeId != null && playlist.none { it.id == activeId }) {
            activeId = playlist.firstOrNull()?.id
        }
        refreshPlaylistUi()

        fabAddMedia.setOnClickListener {
            multiMediaPicker.launch(arrayOf("video/*", "audio/*"))
        }

        btnAddSubsBatch.setOnClickListener {
            if (playlist.isEmpty()) {
                Toast.makeText(this, "اول حداقل یک ویدیو اضافه کن", Toast.LENGTH_SHORT).show()
            } else {
                batchSubtitlePicker.launch(arrayOf("*/*"))
            }
        }

        btnCopyIp.setOnClickListener {
            val text = tvServerAddress.text.toString()
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("LocalCast IP", text))
            Toast.makeText(this, "آدرس کپی شد: $text", Toast.LENGTH_SHORT).show()
        }

        btnRefreshIp.setOnClickListener {
            refreshDisplayedIp()
            Toast.makeText(this, "آدرس شبکه بروزرسانی شد", Toast.LENGTH_SHORT).show()
        }

        btnToggleServer.setOnClickListener {
            if (isServerRunning) {
                stopStreamService()
            } else {
                startStreamService()
            }
        }

        // Sync UI with running service or auto-start server if items exist
        isServerRunning = StreamService.isRunning
        updateServerUi(isServerRunning, StreamService.isStreamingActive)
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
        try {
            unregisterReceiver(statusReceiver)
        } catch (_: Exception) {}
    }

    private fun refreshDisplayedIp() {
        val ip = NetworkUtils.getBestLocalIpv4()
        tvServerAddress.text = "$ip:${StreamService.HTTP_PORT}"
    }

    private fun addMediaUris(uris: List<Uri>) {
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
                MediaEntry(
                    id = id,
                    uri = uriStr,
                    title = name,
                    mimeType = mime,
                    sizeBytes = size,
                    isAudio = isAudio
                )
            )
            added++
        }
        if (activeId == null) {
            activeId = playlist.firstOrNull()?.id
            PlaylistStore.setActiveId(this, activeId)
        }
        saveAndRefreshPlaylist()
        if (added > 0) {
            Toast.makeText(this, "$added فایل به لیست اضافه و ذخیره شد", Toast.LENGTH_SHORT).show()
        }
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
                playlist[idx] = playlist[idx].copy(subtitleUri = uri.toString(), subtitleName = subName)
                matched++
            }
        }
        saveAndRefreshPlaylist()
        if (matched > 0) {
            Toast.makeText(this, "$matched زیرنویس هم‌نام خودکار متصل شد", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "فایل هم‌نام پیدا نشد — می‌تونی روی دکمه «+ اتصال زیرنویس» هر فیلم بزنی", Toast.LENGTH_LONG).show()
        }
    }

    private fun saveAndRefreshPlaylist() {
        PlaylistStore.saveItems(this, playlist)
        refreshPlaylistUi()
    }

    private fun refreshPlaylistUi() {
        tvPlaylistTitle.text = "لیست پخش (${playlist.size})"
        if (playlist.isEmpty()) {
            layoutEmpty.visibility = View.VISIBLE
            rvPlaylist.visibility = View.GONE
            tvActiveName.text = "هنوز فایلی انتخاب نشده"
        } else {
            layoutEmpty.visibility = View.GONE
            rvPlaylist.visibility = View.VISIBLE
            val active = playlist.firstOrNull { it.id == activeId } ?: playlist.first()
            activeId = active.id
            tvActiveName.text = active.title
        }
        adapter.updateData(playlist, activeId)
    }

    private fun startStreamService() {
        val intent = Intent(this, StreamService::class.java).apply {
            action = StreamService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopStreamService() {
        val intent = Intent(this, StreamService::class.java).apply {
            action = StreamService.ACTION_STOP
        }
        startService(intent)
    }

    private fun updateServerUi(running: Boolean, streamingActive: Boolean) {
        if (running) {
            viewStatusDot.setBackgroundResource(R.drawable.bg_dot_green)
            tvServerBadge.text = if (streamingActive) "در حال پخش" else "سرور روشن"
            tvServerSubStatus.text = if (streamingActive) {
                "تلویزیون متصل است و در حال پخش زنده می‌باشد."
            } else {
                "سرور آماده است؛ آدرس بالا را در تلویزیون بزن یا صبر کن خودکار پیدا شود."
            }
            btnToggleServer.text = "توقف سرور"
            btnToggleServer.backgroundTintList = ContextCompat.getColorStateList(this, R.color.accent_red)
        } else {
            viewStatusDot.setBackgroundResource(R.drawable.bg_dot_amber)
            tvServerBadge.text = "متوقف"
            tvServerSubStatus.text = "هات‌اسپات 2.4GHz را روشن کن و دکمه «شروع سرور» را بزن."
            btnToggleServer.text = "شروع سرور"
            btnToggleServer.backgroundTintList = ContextCompat.getColorStateList(this, R.color.accent_green)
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
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {}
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
