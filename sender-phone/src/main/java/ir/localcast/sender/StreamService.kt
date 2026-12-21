package ir.localcast.sender

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class StreamService : Service() {

    companion object {
        const val ACTION_START = "ir.localcast.sender.START"
        const val ACTION_STOP = "ir.localcast.sender.STOP"
        const val ACTION_STATUS_UPDATE = "ir.localcast.sender.STATUS_UPDATE"

        const val EXTRA_VIDEO_URI = "video_uri"
        const val EXTRA_VIDEO_NAME = "video_name"
        const val EXTRA_VIDEO_MIME = "video_mime"
        const val EXTRA_VIDEO_SIZE = "video_size"
        const val EXTRA_SUB_URI = "sub_uri"
        const val EXTRA_SUB_NAME = "sub_name"

        const val EXTRA_RUNNING = "running"
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_CLIENTS = "clients"

        const val HTTP_PORT = 8080
        const val DISCOVERY_PORT = 45454
        private const val CHANNEL_ID = "localcast_stream_channel"
        private const val NOTIF_ID = 1001

        @Volatile
        var isRunning: Boolean = false
        @Volatile
        var currentAddress: String = "—"
        @Volatile
        var activeClients: Int = 0
    }

    private var server: StreamingServer? = null
    private var broadcaster: ScheduledExecutorService? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopEverything()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val videoUriStr = intent.getStringExtra(EXTRA_VIDEO_URI) ?: return START_NOT_STICKY
                val videoUri = Uri.parse(videoUriStr)
                val videoName = intent.getStringExtra(EXTRA_VIDEO_NAME) ?: "Video"
                val videoMime = intent.getStringExtra(EXTRA_VIDEO_MIME) ?: "video/mp4"
                val videoSize = intent.getLongExtra(EXTRA_VIDEO_SIZE, 0L)
                val subUriStr = intent.getStringExtra(EXTRA_SUB_URI)
                val subUri = subUriStr?.let { Uri.parse(it) }
                val subName = intent.getStringExtra(EXTRA_SUB_NAME)

                startStreaming(videoUri, videoName, videoMime, videoSize, subUri, subName)
            }
        }
        return START_NOT_STICKY
    }

    private fun startStreaming(
        videoUri: Uri,
        videoName: String,
        videoMime: String,
        videoSize: Long,
        subUri: Uri?,
        subName: String?
    ) {
        stopEverything()

        val videoId = "v_${abs((videoName + "_" + videoSize).hashCode())}"
        val ip = NetworkUtils.getBestLocalIpv4()
        val address = "$ip:$HTTP_PORT"
        currentAddress = address
        isRunning = true
        activeClients = 0

        acquireLocks()
        startForeground(NOTIF_ID, buildNotification("در حال استریم روی $address"))

        server = StreamingServer(
            contentResolver = contentResolver,
            port = HTTP_PORT,
            videoId = videoId,
            videoUri = videoUri,
            videoName = videoName,
            videoMime = videoMime,
            videoSizeHint = videoSize,
            subtitleUri = subUri,
            subtitleName = subName,
            onActivityChanged = { active ->
                val newState = if (active) 1 else 0
                if (activeClients != newState) {
                    activeClients = newState
                    broadcastStatus()
                }
            }
        ).also { it.start() }

        startUdpDiscovery(videoId, videoName, subUri != null)
        broadcastStatus()
    }

    private fun startUdpDiscovery(videoId: String, videoName: String, hasSubtitle: Boolean) {
        broadcaster = Executors.newSingleThreadScheduledExecutor()
        broadcaster?.scheduleAtFixedRate({
            try {
                // Smoothly update active status every 2 seconds instead of per HTTP range request
                val recentlyActive = server?.isRecentlyActive(5_000L) == true
                val targetState = if (recentlyActive) 1 else 0
                if (activeClients != targetState) {
                    activeClients = targetState
                    broadcastStatus()
                }

                val ip = NetworkUtils.getBestLocalIpv4()
                currentAddress = "$ip:$HTTP_PORT"
                val payload = JSONObject().apply {
                    put("service", "localcast")
                    put("videoId", videoId)
                    put("ip", ip)
                    put("port", HTTP_PORT)
                    put("title", videoName)
                    put("hasSubtitle", hasSubtitle)
                }.toString().toByteArray(StandardCharsets.UTF_8)

                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    for (bcast in NetworkUtils.getBroadcastAddresses()) {
                        try {
                            val packet = DatagramPacket(
                                payload,
                                payload.size,
                                InetAddress.getByName(bcast),
                                DISCOVERY_PORT
                            )
                            socket.send(packet)
                        } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {}
        }, 0, 2, TimeUnit.SECONDS)
    }

    private fun stopEverything() {
        isRunning = false
        activeClients = 0
        currentAddress = "—"
        try {
            broadcaster?.shutdownNow()
            broadcaster = null
        } catch (_: Exception) {}
        try {
            server?.stop()
            server = null
        } catch (_: Exception) {}
        releaseLocks()
        broadcastStatus()
    }

    private fun broadcastStatus() {
        val intent = Intent(ACTION_STATUS_UPDATE).apply {
            setPackage(packageName)
            putExtra(EXTRA_RUNNING, isRunning)
            putExtra(EXTRA_ADDRESS, currentAddress)
            putExtra(EXTRA_CLIENTS, activeClients)
        }
        sendBroadcast(intent)
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LocalCast::StreamWakeLock").apply {
            acquire(6 * 60 * 60 * 1000L)
        }

        val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = wm.createWifiLock(mode, "LocalCast::StreamWifiLock").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null

        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {}
        wifiLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "LocalCast Stream",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, StreamService::class.java).apply { action = ACTION_STOP }
        val pendingStop = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("LocalCast فعال است")
            .setContentText(text)
            .setContentIntent(pendingOpen)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "توقف", pendingStop)
            .build()
    }

    override fun onDestroy() {
        stopEverything()
        super.onDestroy()
    }
}
