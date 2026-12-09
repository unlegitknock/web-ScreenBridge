package com.screenbridge.app.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap

enum class LanKind { HOTSPOT, WIFI, USB, OTHER }

data class LanAddress(val iface: String, val ip: String, val kind: LanKind)

/**
 * Finds the addresses other devices can reach this phone on.
 *
 * Android has no public API that reports "hotspot on" to ordinary apps, and the hotspot
 * subnet is randomised on modern Android, so nothing is hard-coded. Instead we list the
 * phone's network interfaces: an interface that has a private IPv4 address but is NOT the
 * phone's own Wi-Fi client connection (tracked via ConnectivityManager) is the hotspot.
 * Samsung names it "swlan0"; other vendors use "ap0", "wlan1", "softap0" …
 * Mobile-data (rmnet/ccmni), VPN and 464xlat interfaces are ignored, so traffic never
 * goes over mobile data.
 */
object NetworkScanner {
    private val wifiClientIfaces = ConcurrentHashMap.newKeySet<String>()
    private val netToIface = ConcurrentHashMap<Network, String>()

    fun init(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        try {
            cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
                    val name = lp.interfaceName ?: return
                    netToIface.put(network, name)?.let { old -> if (old != name) wifiClientIfaces.remove(old) }
                    wifiClientIfaces.add(name)
                }

                override fun onLost(network: Network) {
                    netToIface.remove(network)?.let { wifiClientIfaces.remove(it) }
                }
            })
        } catch (_: Exception) {
            // Not fatal: classification falls back to interface names only.
        }
    }

    fun scan(): List<LanAddress> {
        val result = mutableListOf<LanAddress>()
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (ni in ifaces.toList()) {
                val up = try { ni.isUp && !ni.isLoopback } catch (_: Exception) { false }
                if (!up) continue
                val kind = classify(ni.name) ?: continue
                for (addr in ni.inetAddresses.toList()) {
                    if (addr is Inet4Address && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        result += LanAddress(ni.name, ip, kind)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return result.sortedBy { it.kind.ordinal }
    }

    /** Best address to show in the URL: hotspot first, then Wi-Fi, then USB tethering. */
    fun primary(list: List<LanAddress> = scan()): LanAddress? = list.firstOrNull()

    fun hotspotDetected(list: List<LanAddress> = scan()): Boolean = list.any { it.kind == LanKind.HOTSPOT }

    private fun classify(name: String): LanKind? {
        val n = name.lowercase()
        val ignored = listOf("rmnet", "ccmni", "v4-", "clat", "tun", "ppp", "ipsec", "dummy", "ifb", "p2p", "aware", "nan", "lo")
        if (ignored.any { n.startsWith(it) }) return null
        if (name in wifiClientIfaces) return LanKind.WIFI
        return when {
            n.startsWith("swlan") || n.startsWith("ap") || n.startsWith("softap") -> LanKind.HOTSPOT
            // wlan0 carrying an address while the phone is NOT a Wi-Fi client means the radio
            // is serving the hotspot on wlan0 (some devices do this). wlan1/wlan2 are hotspot.
            n.startsWith("wlan") -> LanKind.HOTSPOT
            n.startsWith("rndis") || n.startsWith("usb") || n.startsWith("ncm") -> LanKind.USB
            n.startsWith("eth") -> LanKind.OTHER
            else -> LanKind.OTHER
        }
    }

}
