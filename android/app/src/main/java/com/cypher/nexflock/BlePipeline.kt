package com.cypher.nexflock

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * BluetoothLeScanner wrapper. Passive-only in spirit — the API doesn't offer
 * a passive-scan flag, but we don't send scan-request payloads (no filters +
 * SCAN_MODE_LOW_LATENCY is the standard passive-listen recipe on Android).
 *
 * Silently degrades to a no-op when permissions are denied or the adapter
 * is off — the caller (ViewModel) is not gated on this succeeding.
 */
class BlePipeline(
    private val context: Context,
    private val onResult: (ScanResult) -> Unit,
) {
    private val manager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = manager?.adapter
    private val scanner: BluetoothLeScanner? get() = adapter?.bluetoothLeScanner

    @Volatile
    private var scanning = false

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            try { onResult(result) } catch (e: Exception) { Log.w(TAG, "onScanResult", e) }
        }
        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { r ->
                try { onResult(r) } catch (e: Exception) { Log.w(TAG, "onBatch", e) }
            }
        }
        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "onScanFailed errorCode=$errorCode")
            scanning = false
        }
    }

    /** Start scanning. Idempotent — a second call is a no-op. Returns true if
     *  the scan is now running (or was already), false if permission or
     *  adapter blocked us. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (scanning) return true
        if (!hasScanPermission()) {
            Log.w(TAG, "BLE scan permission not granted; skipping")
            return false
        }
        val s = scanner ?: run {
            Log.w(TAG, "no BluetoothLeScanner (adapter off?)"); return false
        }
        return try {
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                        setMatchMode(ScanSettings.MATCH_MODE_STICKY)
                    }
                }
                .build()
            s.startScan(null, settings, callback)
            scanning = true
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "BLE start blocked", e); false
        } catch (e: Exception) {
            Log.w(TAG, "BLE start failed", e); false
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (!scanning) return
        try { scanner?.stopScan(callback) } catch (_: Exception) { }
        scanning = false
    }

    private fun hasScanPermission(): Boolean {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            Manifest.permission.BLUETOOTH_SCAN
        else Manifest.permission.ACCESS_FINE_LOCATION
        return ContextCompat.checkSelfPermission(context, needed) ==
            PackageManager.PERMISSION_GRANTED
    }

    companion object { private const val TAG = "BlePipeline" }
}
