package com.cypher.nexflock.ui.state

/**
 * Small local OUI → vendor lookup for the app's Detection Detail screen and
 * for "friendly" list rows. Only carries a handful of common consumer brands
 * plus the shared vendors present in flock-cube's catalog — enough that the
 * user sees a familiar name next to an unfamiliar MAC.
 */
object Oui {
    private val vendors: Map<String, String> = mapOf(
        // Flock-adjacent (from catalog.json wifi_ouis)
        "b4:1e:52" to "Flock Safety",
        "e0:4f:43" to "USI",
        "94:08:53" to "Liteon",
        "a4:cf:12" to "Espressif",
        // Common consumer WLAN vendors
        "00:0c:29" to "VMware",
        "00:50:56" to "VMware",
        "3c:5a:b4" to "Google",
        "f4:f5:d8" to "Google",
        "a4:c3:61" to "Google",
        "ac:1f:6b" to "Apple",
        "3c:15:c2" to "Apple",
        "d4:9a:20" to "Apple",
        "60:f8:1d" to "Apple",
        "34:e7:0b" to "Apple",
        "b8:27:eb" to "Raspberry Pi",
        "dc:a6:32" to "Raspberry Pi",
    )

    /** Returns vendor name if the first three MAC octets match, else null. */
    fun vendor(mac: String): String? {
        if (mac.length < 8) return null
        return vendors[mac.substring(0, 8).lowercase()]
    }
}

/** 2.4 GHz channel → frequency in MHz (channel 1 = 2412, then 5 MHz steps). */
fun channelToMhz(channel: Int): Int =
    if (channel in 1..13) 2407 + channel * 5 else 0
