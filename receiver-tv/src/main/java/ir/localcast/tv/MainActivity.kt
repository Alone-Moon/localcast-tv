package ir.localcast.tv

import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var tvNetworkMeta: TextView
    private lateinit var tvStatusPill: TextView
    private lateinit var tvCacheSelected: TextView
    private lateinit var tvPlaylistHeading: TextView
    private lateinit var cardWaiting: LinearLayout
    private lateinit var rvTvPlaylist: RecyclerView
    private lateinit var etManualAddress: EditText
    private lateinit var btnAutoGateway: Button
    private lateinit var btnLoadPlaylist: Button
    private lateinit var cacheButtons: Map<Int, Button>
    private lateinit var adapter: TvPlaylistAdapter

    private var selectedCacheMb: Int = 100
    private var currentServerAddress: String = ""
    private val listening = AtomicBoolean(false)
    private var udpSocket: DatagramSocket? = null
    private var isFetchingPlaylist = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvNetworkMeta = findViewById(R.id.tvNetworkMeta)
        tvStatusPill = findViewById(R.id.tvStatusPill)
        tvCacheSelected = findViewById(R.id.tvCacheSelected)
        tvPlaylistHeading = findViewById(R.id.tvPlaylistHeading)
        cardWaiting = findViewById(R.id.cardWaiting)
        rvTvPlaylist = findViewById(R.id.rvTvPlaylist)
        etManualAddress = findViewById(R.id.etManualAddress)
        btnAutoGateway = findViewById(R.id.btnAutoGateway)
        btnLoadPlaylist = findViewById(R.id.btnLoadPlaylist)

        cacheButtons = mapOf(
            0 to findViewById(R.id.btnCache0),
            100 to findViewById(R.id.btnCache100),
            200 to findViewById(R.id.btnCache200),
            300 to findViewById(R.id.btnCache300)
        )

        val prefs = getSharedPreferences("localcast_tv", MODE_PRIVATE)
        selectedCacheMb = prefs.getInt("cache_mb", 100)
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

        attachFocusZoom(btnAutoGateway, 1.04f)
        attachFocusZoom(btnLoadPlaylist, 1.04f)

        adapter = TvPlaylistAdapter(mutableListOf()) { item ->
            openPlayer(currentServerAddress, item)
        }
        rvTvPlaylist.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        rvTvPlaylist.adapter = adapter

        btnAutoGateway.setOnClickListener {
            val gw = getHotspotGatewayIp()
            if (gw != null) {
                val addr = "$gw:8080"
                etManualAddress.setText(addr)
                currentServerAddress = addr
                fetchPlaylist(addr)
            } else {
                Toast.makeText(this, "دروازه شبکه پیدا نشد؛ IP را از اپ گوشی وارد کن", Toast.LENGTH_SHORT).show()
            }
        }

        btnLoadPlaylist.setOnClickListener {
            val raw = etManualAddress.text.toString().trim()
            if (raw.isEmpty()) {
                Toast.makeText(this, "آدرس IP گوشی را وارد کن", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val addr = if (raw.contains(":")) raw else "$raw:8080"
            currentServerAddress = addr
            getSharedPreferences("localcast_tv", MODE_PRIVATE).edit().putString("last_address", addr).apply()
            fetchPlaylist(addr)
        }

        btnLoadPlaylist.requestFocus()
        // Try fetching immediately from last known / gateway IP
        fetchPlaylist(initialAddr)
    }

    override fun onStart() {
        super.onStart()
        startDiscoveryListener()
    }

    override fun onStop() {
        super.onStop()
        stopDiscoveryListener()
    }

    private fun attachFocusZoom(view: View, scale: Float) {
        view.setOnFocusChangeListener { v, hasFocus ->
            val target = if (hasFocus) scale else 1.0f
            v.animate().scaleX(target).scaleY(target).setDuration(130).start()
            v.elevation = if (hasFocus) 12f else 0f
        }
    }

    private fun setCacheMb(mb: Int) {
        selectedCacheMb = mb
        getSharedPreferences("localcast_tv", MODE_PRIVATE).edit().putInt("cache_mb", mb).apply()
        updateCacheUi()
    }

    private fun updateCacheUi() {
        cacheButtons.forEach { (mb, btn) ->
            btn.isSelected = (mb == selectedCacheMb)
        }
        tvCacheSelected.text = if (selectedCacheMb == 0) {
            "کش چرخشی: فقط رم (حداکثر ۲۴ مگابایت)"
        } else {
            "کش چرخشی: $selectedCacheMb MB (حذف خودکار بخش دیده‌شده)"
        }
    }

    private fun fetchPlaylist(address: String) {
        if (isFetchingPlaylist) return
        val clean = address.removePrefix("http://").removePrefix("https://").trimEnd('/')
        isFetchingPlaylist = true
        Thread {
            val loaded = mutableListOf<TvMediaItem>()
            var success = false
            try {
                val url = URL("http://$clean/playlist")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                }
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    val arr = json.optJSONArray("items")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            loaded.add(
                                TvMediaItem(
                                    id = obj.optString("id"),
                                    title = obj.optString("title", "Media"),
                                    sizeBytes = obj.optLong("size", 0L),
                                    isAudio = obj.optBoolean("isAudio", false),
                                    hasSubtitle = obj.optBoolean("hasSubtitle", false),
                                    subtitleMimeType = obj.optString("subtitleMimeType", "application/x-subrip"),
                                    active = obj.optBoolean("active", false)
                                )
                            )
                        }
                    }
                    success = true
                }
                conn.disconnect()
            } catch (_: Exception) {}

            runOnUiThread {
                isFetchingPlaylist = false
                if (success) {
                    currentServerAddress = clean
                    tvStatusPill.text = "متصل ($clean)"
                    tvPlaylistHeading.text = "لیست فایل‌های گوشی (${loaded.size})"
                    if (loaded.isEmpty()) {
                        cardWaiting.visibility = View.VISIBLE
                        rvTvPlaylist.visibility = View.GONE
                    } else {
                        cardWaiting.visibility = View.GONE
                        rvTvPlaylist.visibility = View.VISIBLE
                        adapter.update(loaded)
                        rvTvPlaylist.post {
                            rvTvPlaylist.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus()
                        }
                    }
                }
            }
        }.start()
    }

    private fun openPlayer(address: String, item: TvMediaItem) {
        val clean = address.removePrefix("http://").removePrefix("https://").trimEnd('/')
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_SERVER_ADDRESS, clean)
            putExtra(PlayerActivity.EXTRA_CACHE_MB, selectedCacheMb)
            putExtra(PlayerActivity.EXTRA_VIDEO_ID, item.id)
            putExtra(PlayerActivity.EXTRA_TITLE, item.title)
            putExtra(PlayerActivity.EXTRA_IS_AUDIO, item.isAudio)
            putExtra(PlayerActivity.EXTRA_HAS_SUB, item.hasSubtitle)
            putExtra(PlayerActivity.EXTRA_SUB_MIME, item.subtitleMimeType)
        }
        startActivity(intent)
    }

    private fun startDiscoveryListener() {
        if (!listening.compareAndSet(false, true)) return
        Thread {
            try {
                udpSocket = DatagramSocket(45454).apply {
                    reuseAddress = true
                    broadcast = true
                }
                val buffer = ByteArray(4096)
                while (listening.get()) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    udpSocket?.receive(packet) ?: break
                    val text = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
                    val json = JSONObject(text)
                    if (json.optString("service") != "localcast") continue

                    val rawIp = json.optString("ip")
                    val ip = if (rawIp.isNotBlank()) rawIp else (packet.address.hostAddress ?: continue)
                    val port = json.optInt("port", 8080)
                    val addr = "$ip:$port"

                    runOnUiThread {
                        if (addr != currentServerAddress || rvTvPlaylist.visibility != View.VISIBLE) {
                            currentServerAddress = addr
                            etManualAddress.setText(addr)
                            fetchPlaylist(addr)
                        }
                    }
                }
            } catch (_: Exception) {}
        }.start()
    }

    private fun stopDiscoveryListener() {
        listening.set(false)
        try {
            udpSocket?.close()
            udpSocket = null
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun getHotspotGatewayIp(): String? {
        return try {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            val gw = wm.dhcpInfo?.gateway ?: 0
            if (gw == 0) return null
            val ip = "${gw and 0xFF}.${gw shr 8 and 0xFF}.${gw shr 16 and 0xFF}.${gw shr 24 and 0xFF}"
            if (ip == "0.0.0.0") null else ip
        } catch (_: Exception) {
            null
        }
    }

    private fun getLocalIp(): String {
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return "—"
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress ?: "—"
                    }
                }
            }
        } catch (_: Exception) {}
        return "—"
    }
}
