package com.cypher.nexflock

import com.cypher.nexflock.ui.state.AppMode
import com.cypher.nexflock.ui.state.Detection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertLogicTest {

    private fun det(evidence: String = "medium", category: String = "police",
                    protocol: String = "bluetooth_le", lastSeenMs: Long = 0L) =
        Detection(mac = "aa:bb", protocol = protocol, family = "axon", method = "m",
            signatureIds = "s", evidence = evidence, category = category, lastSeenMs = lastSeenMs)

    @Test
    fun `likely and strong targets chirp once`() {
        val d = det()
        assertTrue(AlertLogic.shouldChirp(d, emptySet(), following = false))
        assertTrue(AlertLogic.shouldChirp(det("high"), emptySet(), following = false))
        assertFalse(AlertLogic.shouldChirp(d, setOf(d.key), following = false))
    }

    @Test
    fun `possible matches never chirp`() {
        assertFalse(AlertLogic.shouldChirp(det("candidate"), emptySet(), following = false))
    }

    @Test
    fun `trackers chirp only when moving with you`() {
        val tag = det("high", category = "tracker")
        assertFalse(AlertLogic.shouldChirp(tag, emptySet(), following = false))
        assertTrue(AlertLogic.shouldChirp(tag, emptySet(), following = true))
        assertTrue(AlertLogic.shouldChirp(
            det("candidate", category = "tracker"), emptySet(), following = true))
    }

    @Test
    fun `beeps speed up as the signal gets stronger`() {
        assertEquals(1500L, AlertLogic.beepIntervalMs(-90))
        assertEquals(1500L, AlertLogic.beepIntervalMs(-110))
        assertEquals(150L, AlertLogic.beepIntervalMs(-40))
        assertEquals(150L, AlertLogic.beepIntervalMs(-10))
        val far = AlertLogic.beepIntervalMs(-75)
        val near = AlertLogic.beepIntervalMs(-55)
        assertTrue(near < far && near > 150L && far < 1500L)
    }

    @Test
    fun `a signal is lost after a wait that suits how often its radio reports`() {
        val ble = det(lastSeenMs = 100_000L)
        assertFalse(AlertLogic.isLost(ble, 107_000L, AppMode.STANDARD))
        assertTrue(AlertLogic.isLost(ble, 109_000L, AppMode.STANDARD))
        val wifi = det(protocol = "wifi_2_4ghz", lastSeenMs = 100_000L)
        assertFalse(AlertLogic.isLost(wifi, 114_000L, AppMode.ROOTED))
        assertTrue(AlertLogic.isLost(wifi, 116_000L, AppMode.ROOTED))
        assertFalse(AlertLogic.isLost(wifi, 140_000L, AppMode.STANDARD))
        assertTrue(AlertLogic.isLost(wifi, 146_000L, AppMode.STANDARD))
    }

    @Test
    fun `a coarse network fix is ignored while GPS is fresh`() {
        assertTrue(AlertLogic.acceptFix(fromGps = true, lastGpsMs = 0L, nowMs = 5_000L))
        assertTrue(AlertLogic.acceptFix(fromGps = false, lastGpsMs = null, nowMs = 5_000L))
        assertFalse(AlertLogic.acceptFix(fromGps = false, lastGpsMs = 1_000L, nowMs = 5_000L))
        assertTrue(AlertLogic.acceptFix(fromGps = false, lastGpsMs = 1_000L, nowMs = 20_000L))
    }
}
