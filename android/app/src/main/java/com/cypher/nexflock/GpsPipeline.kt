package com.cypher.nexflock

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.cypher.nexflock.ui.state.GpsFix

/**
 * Platform LocationManager wrapper — GPS + NETWORK providers, 1 s min
 * interval, 0 m min distance. Mirrors wardriver's approach (no Play
 * Services, so it works on any NetHunter ROM).
 *
 * Silently degrades to a no-op if location permission is denied.
 */
class GpsPipeline(
    private val context: Context,
    private val onLocation: (GpsFix) -> Unit,
) {
    private val manager: LocationManager? =
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private var lastGpsMs: Long? = null

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val now = System.currentTimeMillis()
            val fromGps = location.provider == LocationManager.GPS_PROVIDER
            if (!AlertLogic.acceptFix(fromGps, lastGpsMs, now)) return
            if (fromGps) lastGpsMs = now
            onLocation(GpsFix(
                lat = location.latitude,
                lon = location.longitude,
                accuracy = if (location.hasAccuracy()) location.accuracy else -1f,
                time = location.time,
                course = if (location.hasBearing() && location.speed > 1f) location.bearing else null,
            ))
        }
        // API 23 requires the deprecated stubs.
        @Suppress("DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    @Volatile
    private var running = false

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        if (!hasPermission()) {
            Log.w(TAG, "location permission not granted; skipping"); return false
        }
        val lm = manager ?: return false
        return try {
            for (provider in listOf(LocationManager.GPS_PROVIDER,
                                     LocationManager.NETWORK_PROVIDER)) {
                if (lm.isProviderEnabled(provider)) {
                    lm.requestLocationUpdates(
                        provider, 1000L, 0f, listener, Looper.getMainLooper())
                }
            }
            // Warm-start the state with the last-known fix if any provider has one.
            // An old position would put blips in the wrong place.
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .firstNotNullOfOrNull { lm.getLastKnownLocation(it) }
                ?.takeIf { System.currentTimeMillis() - it.time < 2 * 60_000L }
                ?.let { onLocation(GpsFix(it.latitude, it.longitude, it.accuracy, it.time)) }
            running = true
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "GPS start blocked", e); false
        } catch (e: Exception) {
            Log.w(TAG, "GPS start failed", e); false
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (!running) return
        try { manager?.removeUpdates(listener) } catch (_: Exception) { }
        running = false
    }

    private fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    companion object { private const val TAG = "GpsPipeline" }
}
