package ir.localcast.tv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.NetworkInterface
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var cardWaiting: LinearLayout
    private lateinit var cardDiscovered: LinearLayout
    private lateinit var tvStatusPill: TextView
    private lateinit var tvDiscoveredTitle: TextView
    private lateinit var tvDiscoveredAddress: TextView
    private lateinit var badgeSubtitle: LinearLayout
    private lateinit var tvCacheSelected: TextView
    private lateinit var tvDeviceIpHint: TextView
    private lateinit var etManualAddress: EditText
    private lateinit var btnConnectManual: Button

    private lateinit var cacheButtons: Map<Int, Button>

    private var discoveredAddress: String? = null
    private var selectedCacheMb: Int = 100
    private val listening = AtomicBoolean(false)
    private var udpSocket: DatagramSocket? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        cardWaiting = findViewById(R.id.cardWaiting)
        cardDiscovered = findViewById(R.id.cardDiscovered)
        tvStatusPill = findViewById(R.id.tvStatusPill)
        tvDiscoveredTitle = findViewById(R.id.tvDiscoveredTitle)
        tvDiscoveredAddress = findViewById(R.id.tvDiscoveredAddress)
        badgeSubtitle = findViewById(R.id.badgeSubtitle)
        tvCacheSelected = findViewById(R.id.tvCacheSelected)
        tvDeviceIpHint = findViewById(R.id.tvDeviceIpHint)
        etManualAddress = findViewById(R.id.etManualAddress)
        btnConnectManual = findViewById(R.id.btnConnectManual)

        cacheButtons = mapOf(
            0 to findViewById(R.id.btnCache0),
            100 to findViewById(R.id.btnCache100),
            200 to findViewById(R.id.btnCache200),
            300 to findViewById(R.id.btnCache300)
        )

        val prefs = getSharedPreferences("localcast_tv", MODE_PRIVATE)
        selectedCacheMb = prefs.getInt("cache_mb", 100)
        val lastAddr = prefs.getString("last_address", "192.168.43.1:8080") ?: "192.168.43.1:8080"
        etManualAddress.setText(lastAddr)
        tvDeviceIpHint.text = "IP تلویزیون: ${getLocalIp()}"

        cacheButtons.forEach { (mb, btn) ->
            btn.setOnClickListener { setCacheMb(mb) }
            attachFocusZoom(btn, 1.06f)
        }
        updateCacheUi()

        attachFocusZoom(cardDiscovered, 1.03f)
        attachFocusZoom(btnConnectManual, 1.04f)

        cardDiscovered.setOnClickListener {
            val addr = discoveredAddress ?: return@setOnClickListener
            openPlayer(addr)
        }

        btnConnectManual.setOnClickListener {
            val raw = etManualAddress.text.toString().trim()
            if (raw.isEmpty()) {
                Toast.makeText(this, "آدرس IP گوشی را وارد کن", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val addr = if (raw.contains(":")) raw else "$raw:8080"
            openPlayer(addr)
        }

        btnConnectManual.requestFocus()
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
            v.animate()
                .scaleX(target)
                .scaleY(target)
                .setDuration(140)
                .start()
            v.elevation = if (hasFocus) 14f else 0f
        }
    }

    private fun setCacheMb(mb: Int) {
        selectedCacheMb = mb
        getSharedPreferences("localcast_tv", MODE_PRIVATE)
            .edit()
            .putInt("cache_mb", mb)
            .apply()
        updateCacheUi()
    }

    private fun updateCacheUi() {
        cacheButtons.forEach { (mb, btn) ->
            btn.isSelected = (mb == selectedCacheMb)
        }
        tvCacheSelected.text = if (selectedCacheMb == 0) {
            "انتخاب فعلی: فقط رم (سقف ۲۴ مگابایت، صفر نوشتن روی حافظه)"
        } else {
            "انتخاب فعلی: $selectedCacheMb MB چرخشی (بخش‌های دیده‌شده خودکار پاک می‌شوند)"
        }
    }

    private fun openPlayer(address: String) {
        val clean = address.removePrefix("http://").removePrefix("https://").trimEnd('/')
        getSharedPreferences("localcast_tv", MODE_PRIVATE)
            .edit()
            .putString("last_address", clean)
            .apply()

        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_SERVER_ADDRESS, clean)
            putExtra(PlayerActivity.EXTRA_CACHE_MB, selectedCacheMb)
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
                    val title = json.optString("title", "ویدیوی آماده پخش")
                    val hasSub = json.optBoolean("hasSubtitle", false)
                    val addr = "$ip:$port"

                    runOnUiThread {
                        val wasHidden = cardDiscovered.visibility != View.VISIBLE
                        discoveredAddress = addr
                        tvDiscoveredTitle.text = title
                        tvDiscoveredAddress.text = addr
                        badgeSubtitle.visibility = if (hasSub) View.VISIBLE else View.GONE
                        tvStatusPill.text = "متصل به گوشی ($ip)"
                        cardWaiting.visibility = View.GONE
                        cardDiscovered.visibility = View.VISIBLE
                        if (wasHidden) {
                            cardDiscovered.requestFocus()
                        }
                    }
                }
            } catch (_: Exception) {
                // Socket closed on stop
            }
        }.start()
    }

    private fun stopDiscoveryListener() {
        listening.set(false)
        try {
            udpSocket?.close()
            udpSocket = null
        } catch (_: Exception) {}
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
