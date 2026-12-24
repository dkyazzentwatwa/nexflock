package com.cypher.nexflock

import com.cypher.nexflock.ui.state.GpsFix

/**
 * Decides whether a tracker tag is moving with you: the same address seen for
 * [minMillis] or more while you travelled [minMeters] or more. Sitting next to
 * a neighbour's tag never qualifies.
 */
class TrackerWatch(
    private val minMillis: Long = 10 * 60_000L,
    private val minMeters: Double = 300.0,
    private val gapMillis: Long = 15 * 60_000L,
) {
    private class Seen(val firstMs: Long, val origin: GpsFix, var lastMs: Long)

    private val seen = HashMap<String, Seen>()

    @Synchronized
    fun observe(address: String, nowMs: Long, fix: GpsFix?): Boolean {
        if (fix == null) return false
        val entry = seen[address]
        if (entry == null || nowMs - entry.lastMs > gapMillis) {
            seen[address] = Seen(nowMs, fix, nowMs)
            return false
        }
        entry.lastMs = nowMs
        return nowMs - entry.firstMs >= minMillis &&
            RadarGeometry.distanceMeters(entry.origin.lat, entry.origin.lon, fix.lat, fix.lon) >= minMeters
    }

    @Synchronized
    fun clear() = seen.clear()
}
