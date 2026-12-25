package com.cypher.nexflock

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Android's own Wi-Fi network scan: works on any phone, no root. It only
 * reports access points, and Android 9+ allows about four scans per two
 * minutes.
 */
class WifiScanPipeline(
    private val context: Context,
    private val onResult: (ScanResult, List<String>) -> Unit,   // entry, vendor elements in hex
) {
    private val wifi =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val handler = Handler(Looper.getMainLooper())
    private val fresh = FreshResults()
    private var running = false
    private val intervalMs =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) 30_000L else 5_000L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = deliver()
    }

    private val request = object : Runnable {
        @Suppress("DEPRECATION")
        override fun run() {
            try { wifi?.startScan() } catch (e: SecurityException) { Log.w(TAG, "scan blocked", e) }
            handler.postDelayed(this, intervalMs)
        }
    }

    /** Returns a sentence for the user when Wi-Fi results will be limited. */
    fun start(): String? {
        val manager = wifi ?: return "This phone has no Wi-Fi."
        if (!running) {
            running = true
            fresh.reset(SystemClock.elapsedRealtime() * 1000)
            ContextCompat.registerReceiver(context, receiver,
                IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED)
            handler.post(request)
        }
        return when {
            !manager.isWifiEnabled -> "Turn Wi-Fi on to find Wi-Fi targets."
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
                "Android limits Wi-Fi scans, so new Wi-Fi targets can take 30 seconds."
            else -> null
        }
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacks(request)
        try { context.unregisterReceiver(receiver) } catch (_: IllegalArgumentException) { }
    }

    @SuppressLint("MissingPermission")
    private fun deliver() {
        val results = try { wifi?.scanResults } catch (e: SecurityException) {
            Log.w(TAG, "results blocked", e); null
        } ?: return
        for (result in results) {
            val bssid = result.BSSID ?: continue
            if (fresh.isNew(bssid, result.timestamp)) onResult(result, vendorElements(result))
        }
    }

    private fun vendorElements(result: ScanResult): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return result.informationElements.filter { it.id == VENDOR_ELEMENT }.map { element ->
            val bytes = element.bytes
            buildString {
                while (bytes.hasRemaining()) append("%02x".format(bytes.get().toInt() and 0xff))
            }
        }
    }

    private companion object {
        const val TAG = "WifiScanPipeline"
        const val VENDOR_ELEMENT = 221
    }
}
