package ir.localcast.sender

import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {
    /**
     * Prefers Wi-Fi hotspot / AP interfaces (ap0, swlan0, wlan0) and falls back to any
     * non-loopback site-local IPv4 address.
     */
    fun getBestLocalIpv4(): String {
        val candidates = mutableListOf<Pair<Int, String>>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "192.168.43.1"
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                // Skip obvious VPN tunnel interfaces when possible
                val priority = when {
                    name.startsWith("ap") || name.startsWith("swlan") || name.contains("softap") -> 1
                    name.startsWith("wlan") -> 2
                    name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("wg") -> 9
                    else -> 4
                }
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        val adjustedPriority = if (priority == 9) 9 else if (ip.startsWith("192.168.")) priority else priority + 1
                        candidates.add(adjustedPriority to ip)
                    }
                }
            }
        } catch (_: Exception) {}

        return candidates.minByOrNull { it.first }?.second ?: "192.168.43.1"
    }

    fun getBroadcastAddresses(): List<String> {
        val list = mutableSetOf("255.255.255.255")
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return list.toList()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (ia in iface.interfaceAddresses) {
                    val bcast = ia.broadcast
                    if (bcast is Inet4Address) {
                        bcast.hostAddress?.let { list.add(it) }
                    }
                }
            }
        } catch (_: Exception) {}
        return list.toList()
    }
}
