package ir.localcast.sender;

import java.net.*;
import java.util.*;

public final class NetworkUtils {
    private static final String FALLBACK = "192.168.43.1";

    private static boolean isVpnOrCellular(String name) {
        if (name == null) return true;
        String n = name.toLowerCase(Locale.ROOT);
        return n.startsWith("tun") || n.startsWith("tap") || n.startsWith("ppp")
                || n.startsWith("wg") || n.startsWith("utun") || n.startsWith("ipsec")
                || n.contains("vpn") || n.contains("clash") || n.contains("sing")
                || n.contains("tailscale") || n.contains("warp")
                || n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("pdp");
    }

    public static String getBestLocalIpv4() {
        String best = FALLBACK;
        int bestPriority = Integer.MAX_VALUE;
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            if (en == null) return best;
            for (NetworkInterface i : Collections.list(en)) {
                if (!i.isUp() || i.isLoopback()) continue;
                String n = i.getName().toLowerCase(Locale.ROOT);
                // Strictly ignore VPN tunnels & mobile data interfaces so VPN never hijacks LAN IP
                if (isVpnOrCellular(n)) continue;
                int p = 5;
                if (n.startsWith("ap") || n.startsWith("swlan") || n.contains("softap")) p = 1;
                else if (n.startsWith("wlan")) p = 2;
                else if (n.startsWith("rndis") || n.startsWith("eth")) p = 3;
                for (InetAddress a : Collections.list(i.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress() || !a.isSiteLocalAddress()) continue;
                    String ip = a.getHostAddress();
                    if (ip == null) continue;
                    int adj = ip.startsWith("192.168.") ? p : p + 1;
                    if (adj < bestPriority) { bestPriority = adj; best = ip; }
                }
            }
        } catch (Exception ignored) {}
        return best;
    }

    public static List<String> getBroadcastAddresses() {
        Set<String> set = new LinkedHashSet<>();
        set.add("255.255.255.255");
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            if (en == null) return new ArrayList<>(set);
            for (NetworkInterface i : Collections.list(en)) {
                if (!i.isUp() || i.isLoopback()) continue;
                // Skip VPN/cellular so UDP discovery broadcasts stay on Wi-Fi / Hotspot LAN
                if (isVpnOrCellular(i.getName())) continue;
                for (InterfaceAddress ia : i.getInterfaceAddresses()) {
                    if (ia.getBroadcast() instanceof Inet4Address) {
                        String b = ia.getBroadcast().getHostAddress();
                        if (b != null) set.add(b);
                    }
                }
            }
        } catch (Exception ignored) {}
        return new ArrayList<>(set);
    }

    public static boolean isVpnActive(android.content.Context context) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                for (android.net.Network net : cm.getAllNetworks()) {
                    android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                    if (caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {}
        try {
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            if (en != null) {
                for (NetworkInterface i : Collections.list(en)) {
                    if (i.isUp() && !i.isLoopback()) {
                        String n = i.getName().toLowerCase(Locale.ROOT);
                        if (n.startsWith("tun") || n.startsWith("tap") || n.startsWith("ppp") || n.startsWith("wg")) {
                            return true;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return false;
    }
}
