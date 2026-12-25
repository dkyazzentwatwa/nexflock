package com.cypher.nexflock

import com.cypher.nexflock.ui.state.AppMode
import com.cypher.nexflock.ui.state.Detection

/** When to make noise, how fast to beep, and which position to believe. */
object AlertLogic {
    private const val SLOW_MS = 1500L
    private const val FAST_MS = 150L
    private const val FAR_DBM = -90
    private const val NEAR_DBM = -40

    /** One chirp per target. Weak matches stay silent; a tracker tag only
     *  matters once it is moving with you. */
    fun shouldChirp(det: Detection, alreadyAlerted: Set<String>, following: Boolean): Boolean =
        det.key !in alreadyAlerted &&
            if (det.category == "tracker") following else det.strength != "Possible"

    fun beepIntervalMs(rssi: Int): Long {
        val closeness = (rssi.coerceIn(FAR_DBM, NEAR_DBM) - FAR_DBM).toFloat() / (NEAR_DBM - FAR_DBM)
        return SLOW_MS - ((SLOW_MS - FAST_MS) * closeness).toLong()
    }

    /** Bluetooth devices advertise constantly; a Wi-Fi channel hop takes a few
     *  seconds; Android's own Wi-Fi scan is throttled to about one per 30 s. */
    fun isLost(det: Detection, nowMs: Long, mode: AppMode): Boolean {
        val wait = when {
            det.protocol.startsWith("bluetooth") -> 8_000L
            mode == AppMode.ROOTED -> 15_000L
            else -> 45_000L
        }
        return nowMs - det.lastSeenMs > wait
    }

    /** Cell and Wi-Fi positions are coarse; don't let them move the radar while
     *  GPS reported within the last 10 seconds. */
    fun acceptFix(fromGps: Boolean, lastGpsMs: Long?, nowMs: Long): Boolean =
        fromGps || lastGpsMs == null || nowMs - lastGpsMs > 10_000L
}
