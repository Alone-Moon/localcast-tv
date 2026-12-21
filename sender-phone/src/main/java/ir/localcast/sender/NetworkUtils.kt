package ir.localcast.sender

import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {
    /**
     * Prefers Wi-Fi hotspot / AP interfaces (ap0, swlan0, wlan0, rndis0) and falls back to any
     * non-loopback private IPv4 address.
     */
    fun getBestLocalIpv4(): String {
        val candidates = mutableListOf<Pair<Int, String>>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "192.168.43.1"
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                val priority = when {
                    name.startsWith("ap") || name.startsWith("swlan") || name.contains("softap") -> 1
                    name.startsWith("wlan") -> 2
                    else -> 3
                }
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        val adjustedPriority = if (ip.startsWith("192.168.43.") || ip.startsWith("192.168.137.")) 0 else priority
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
