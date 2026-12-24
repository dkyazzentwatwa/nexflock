package com.cypher.nexflock

import com.cypher.nexflock.ui.state.GpsFix
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerWatchTest {

    private val minute = 60_000L
    private fun at(metersNorth: Double) =
        GpsFix(lat = 37.0 + metersNorth / 111_320.0, lon = -122.0, accuracy = 5f, time = 0L)

    @Test
    fun `a tag that travels with you for ten minutes is following`() {
        val w = TrackerWatch()
        assertFalse(w.observe("a", 0L, at(0.0)))
        assertFalse(w.observe("a", 5 * minute, at(200.0)))
        assertTrue(w.observe("a", 11 * minute, at(500.0)))
    }

    @Test
    fun `a neighbour's tag stays quiet however long you sit`() {
        val w = TrackerWatch()
        w.observe("a", 0L, at(0.0))
        for (i in 1..60) assertFalse(w.observe("a", i * minute, at(10.0)))
    }

    @Test
    fun `a quick drive past is not following`() {
        val w = TrackerWatch()
        w.observe("a", 0L, at(0.0))
        assertFalse(w.observe("a", 2 * minute, at(2_000.0)))
    }

    @Test
    fun `a long gap starts over`() {
        val w = TrackerWatch()
        w.observe("a", 0L, at(0.0))
        assertFalse(w.observe("a", 40 * minute, at(5_000.0)))
    }

    @Test
    fun `without a position nothing is claimed`() {
        val w = TrackerWatch()
        w.observe("a", 0L, null)
        assertFalse(w.observe("a", 20 * minute, null))
    }
}
