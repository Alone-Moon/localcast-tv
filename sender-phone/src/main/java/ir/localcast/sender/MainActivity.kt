package ir.localcast.sender

import android.Manifest
import android.content.BroadcastReceiver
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
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvVideoName: TextView
    private lateinit var tvVideoMeta: TextView
    private lateinit var tvSubtitleName: TextView
    private lateinit var tvServerStatus: TextView
    private lateinit var tvServerAddress: TextView
    private lateinit var btnPickVideo: Button
    private lateinit var btnPickSubtitle: Button
    private lateinit var btnClearSubtitle: Button
    private lateinit var btnToggleServer: Button

    private var selectedVideoUri: Uri? = null
    private var selectedVideoName: String = ""
    private var selectedVideoSize: Long = 0L
    private var selectedVideoMime: String = "video/mp4"

    private var selectedSubtitleUri: Uri? = null
    private var selectedSubtitleName: String = ""

    private var isStreaming: Boolean = false

    private val videoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            tryTakePersistableReadPermission(uri)
            selectedVideoUri = uri
            val info = queryFileInfo(uri)
            selectedVideoName = info.first
            selectedVideoSize = info.second
            selectedVideoMime = contentResolver.getType(uri) ?: guessVideoMime(selectedVideoName)
            tvVideoName.text = selectedVideoName
            tvVideoMeta.text = formatSize(selectedVideoSize) + " • " + selectedVideoMime
        }
    }

    private val subtitlePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            tryTakePersistableReadPermission(uri)
            selectedSubtitleUri = uri
            selectedSubtitleName = queryFileInfo(uri).first
            tvSubtitleName.text = selectedSubtitleName
            btnClearSubtitle.visibility = View.VISIBLE
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Service works regardless, notification simply shows if granted */ }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == StreamService.ACTION_STATUS_UPDATE) {
                isStreaming = intent.getBooleanExtra(StreamService.EXTRA_RUNNING, false)
                val address = intent.getStringExtra(StreamService.EXTRA_ADDRESS) ?: "—"
                val clients = intent.getIntExtra(StreamService.EXTRA_CLIENTS, 0)
                updateServerUi(isStreaming, address, clients)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvVideoName = findViewById(R.id.tvVideoName)
        tvVideoMeta = findViewById(R.id.tvVideoMeta)
        tvSubtitleName = findViewById(R.id.tvSubtitleName)
        tvServerStatus = findViewById(R.id.tvServerStatus)
        tvServerAddress = findViewById(R.id.tvServerAddress)
        btnPickVideo = findViewById(R.id.btnPickVideo)
        btnPickSubtitle = findViewById(R.id.btnPickSubtitle)
        btnClearSubtitle = findViewById(R.id.btnClearSubtitle)
        btnToggleServer = findViewById(R.id.btnToggleServer)

        requestNotificationPermissionIfNeeded()

        btnPickVideo.setOnClickListener {
            videoPicker.launch(arrayOf("video/*", "audio/*"))
        }

        btnPickSubtitle.setOnClickListener {
            subtitlePicker.launch(arrayOf("*/*"))
        }

        btnClearSubtitle.setOnClickListener {
            selectedSubtitleUri = null
            selectedSubtitleName = ""
            tvSubtitleName.text = "بدون زیرنویس"
            btnClearSubtitle.visibility = View.GONE
        }

        btnToggleServer.setOnClickListener {
            if (isStreaming) {
                stopStreamService()
            } else {
                startStreamService()
            }
        }

        if (StreamService.isRunning) {
            isStreaming = true
            updateServerUi(true, StreamService.currentAddress, StreamService.activeClients)
        }
    }

    override fun onStart() {
        super.onStart()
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

    private fun startStreamService() {
        val videoUri = selectedVideoUri
        if (videoUri == null) {
            Toast.makeText(this, "لطفاً اول یک ویدیو انتخاب کن", Toast.LENGTH_SHORT).show()
            return
        }

        val intent = Intent(this, StreamService::class.java).apply {
            action = StreamService.ACTION_START
            putExtra(StreamService.EXTRA_VIDEO_URI, videoUri.toString())
            putExtra(StreamService.EXTRA_VIDEO_NAME, selectedVideoName)
            putExtra(StreamService.EXTRA_VIDEO_MIME, selectedVideoMime)
            putExtra(StreamService.EXTRA_VIDEO_SIZE, selectedVideoSize)
            selectedSubtitleUri?.let {
                putExtra(StreamService.EXTRA_SUB_URI, it.toString())
                putExtra(StreamService.EXTRA_SUB_NAME, selectedSubtitleName)
            }
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopStreamService() {
        val intent = Intent(this, StreamService::class.java).apply {
            action = StreamService.ACTION_STOP
        }
        startService(intent)
    }

    private fun updateServerUi(running: Boolean, address: String, clients: Int) {
        if (running) {
            tvServerStatus.text = if (clients > 0) "در حال استریم برای تلویزیون..." else "سرور آماده است — منتظر اتصال تلویزیون"
            tvServerStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
            tvServerAddress.text = address
            btnToggleServer.text = "توقف استریم"
            btnToggleServer.backgroundTintList = ContextCompat.getColorStateList(this, R.color.accent_red)
            btnPickVideo.isEnabled = false
            btnPickSubtitle.isEnabled = false
        } else {
            tvServerStatus.text = "سرور متوقف است"
            tvServerStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            tvServerAddress.text = "—"
            btnToggleServer.text = "شروع استریم برای تلویزیون"
            btnToggleServer.backgroundTintList = ContextCompat.getColorStateList(this, R.color.accent_green)
            btnPickVideo.isEnabled = true
            btnPickSubtitle.isEnabled = true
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
        } catch (_: Exception) {
            // Some providers don't support persistable permissions; transient read still works.
        }
    }

    private fun queryFileInfo(uri: Uri): Pair<String, Long> {
        var name = "video.mp4"
        var size = 0L
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
            }
        }
        return Pair(name, size)
    }

    private fun guessVideoMime(name: String): String {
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

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "حجم نامشخص"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }
}
