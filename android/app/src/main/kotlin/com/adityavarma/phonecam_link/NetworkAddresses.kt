package com.adityavarma.phonecam_link

import java.net.Inet4Address
import java.net.NetworkInterface

/** Manufacturer-independent network address discovery for supported transports. */
object NetworkAddresses {
    fun all(): Map<String, String> {
        val addresses = linkedMapOf(
            "adb" to "127.0.0.1",
        )
        val candidates = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { network ->
                    network.inetAddresses.toList()
                        .filterIsInstance<Inet4Address>()
                        .filter { !it.isLoopbackAddress && it.isSiteLocalAddress }
                        .map { network.name.lowercase() to it.hostAddress.orEmpty() }
                }
        }.getOrDefault(emptyList())

        candidates.firstOrNull { (name, _) -> isWifiDirect(name) }
            ?.second?.let { addresses["wifiDirect"] = it }
        candidates.firstOrNull { (name, _) -> isWifi(name) && !isWifiDirect(name) }
            ?.second?.let { addresses["wifi"] = it }
        if ("wifi" !in addresses) {
            candidates.firstOrNull()?.second?.let { addresses["wifi"] = it }
        }
        return addresses
    }

    fun forInterface(interfaceName: String): String? = runCatching {
        NetworkInterface.getByName(interfaceName)?.inetAddresses?.toList()
            ?.filterIsInstance<Inet4Address>()
            ?.firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()

    fun forMode(mode: String): String = all()[mode]
        ?: all()["wifi"]
        ?: "127.0.0.1"

    private fun isWifi(name: String): Boolean =
        name.contains("wlan") || name.contains("wifi") || name.startsWith("wl")

    private fun isWifiDirect(name: String): Boolean =
        name.contains("p2p") || name.contains("direct")
}
