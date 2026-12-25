package com.cypher.nexflock

import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.GpsFix

/** Pure mapping from an Android Wi-Fi scan entry to a detection. */
object WifiScan {
    fun channelOf(mhz: Int): Int = when {
        mhz == 2484 -> 14
        mhz in 2412..2472 -> (mhz - 2407) / 5
        mhz in 5000..5895 -> (mhz - 5000) / 5
        mhz in 5955..7115 -> (mhz - 5950) / 5
        else -> 0
    }

    fun cleanSsid(ssid: String?): String =
        ssid?.takeUnless { it == "<unknown ssid>" }.orEmpty()

    /** [vendorIes] are hex: OUI, type, payload. Android 11+ exposes them. */
    fun detect(
        catalog: Catalog, bssid: String, ssid: String?, rssi: Int, mhz: Int,
        vendorIes: List<String>, nowMs: Long, fix: GpsFix?,
    ): Detection? {
        val sighting = Sighting(transport = "wifi", mac = bssid.lowercase(),
            ssid = cleanSsid(ssid), vendorIes = vendorIes, rssi = rssi)
        val match = catalog.evaluate(sighting) ?: return null
        val remote = if (match.category == "drone")
            vendorIes.firstNotNullOfOrNull { RemoteId.fromWifiVendorIe(it) } else null
        return BleScoring.detectionOf(match, sighting, nowMs, fix, remote).copy(
            protocol = if (mhz >= 5000) "wifi_5ghz" else "wifi_2_4ghz",
            channel = channelOf(mhz),
            frequency = mhz,
        )
    }
}

/** Android hands back cached scan results; keep only beacons not seen yet. */
class FreshResults {
    private var since = 0L
    private val last = HashMap<String, Long>()

    fun reset(sinceMicros: Long) {
        since = sinceMicros
        last.clear()
    }

    fun isNew(bssid: String, timestampMicros: Long): Boolean {
        if (timestampMicros < since || timestampMicros <= (last[bssid] ?: -1L)) return false
        last[bssid] = timestampMicros
        return true
    }
}
