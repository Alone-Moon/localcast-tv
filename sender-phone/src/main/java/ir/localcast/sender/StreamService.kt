package ir.localcast.sender

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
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

class StreamService : Service() {

    companion object {
        const val ACTION_START = "ir.localcast.sender.START"
        const val ACTION_STOP = "ir.localcast.sender.STOP"
        const val ACTION_STATUS_UPDATE = "ir.localcast.sender.STATUS_UPDATE"

        const val EXTRA_RUNNING = "running"
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_STREAMING_ACTIVE = "streaming_active"

        const val HTTP_PORT = 8080
        const val DISCOVERY_PORT = 45454
        private const val CHANNEL_ID = "localcast_stream_min_v2"
        private const val NOTIF_ID = 1001

        @Volatile
        var isRunning: Boolean = false
        @Volatile
        var currentAddress: String = ""
        @Volatile
        var isStreamingActive: Boolean = false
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
            }
            ACTION_START -> {
                startStreaming()
            }
        }
        return START_NOT_STICKY
    }

    private fun startStreaming() {
        if (isRunning) {
            broadcastStatus()
            return
        }

        val ip = NetworkUtils.getBestLocalIpv4()
        val address = "$ip:$HTTP_PORT"
        currentAddress = address
        isRunning = true
        isStreamingActive = false

        acquireLocks()
        startForeground(NOTIF_ID, buildNotification("سرور روی $address فعال است"))

        server = StreamingServer(
            context = applicationContext,
            port = HTTP_PORT,
            onActivityChanged = { active ->
                if (isStreamingActive != active) {
                    isStreamingActive = active
                    broadcastStatus()
                }
            }
        ).also { it.start() }

        startUdpDiscovery()
        broadcastStatus()
    }

    private fun startUdpDiscovery() {
        broadcaster = Executors.newSingleThreadScheduledExecutor()
        broadcaster?.scheduleAtFixedRate({
            try {
                val active = server?.isRecentlyActive(5_000L) == true
                if (isStreamingActive != active) {
                    isStreamingActive = active
                    broadcastStatus()
                }

                val ip = NetworkUtils.getBestLocalIpv4()
                currentAddress = "$ip:$HTTP_PORT"

                val items = PlaylistStore.loadItems(applicationContext)
                val entry = PlaylistStore.findById(applicationContext, null)
                val payload = JSONObject().apply {
                    put("service", "localcast")
                    put("videoId", entry?.id ?: "")
                    put("ip", ip)
                    put("port", HTTP_PORT)
                    put("title", entry?.title ?: "لیست پخش آماده")
                    put("hasSubtitle", !(entry?.subtitleUri.isNullOrBlank()))
                    put("playlistCount", items.size)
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
        isStreamingActive = false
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
            putExtra(EXTRA_STREAMING_ACTIVE, isStreamingActive)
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
            val nm = getSystemService(NotificationManager::class.java)
            try { nm.deleteNotificationChannel("localcast_stream_channel") } catch (_: Exception) {}
            val channel = NotificationChannel(
                CHANNEL_ID,
                "LocalCast Stream",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, StreamService::class.java).apply { action = ACTION_STOP }
        val pendingStop = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("LocalCast فعال است")
            .setContentText(text)
            .setContentIntent(pendingOpen)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setSilent(true)
            .setShowWhen(false)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "توقف", pendingStop)
            .build()
    }

    override fun onDestroy() {
        stopEverything()
        super.onDestroy()
    }
}
