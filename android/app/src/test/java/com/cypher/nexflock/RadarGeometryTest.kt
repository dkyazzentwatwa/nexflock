package com.cypher.nexflock

import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.GpsFix
import com.cypher.nexflock.ui.state.UiState
import com.cypher.nexflock.ui.state.blips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarGeometryTest {

    private fun assertPoint(x: Float, y: Float, actual: Pair<Float, Float>) {
        assertEquals(x, actual.first, 0.5f)
        assertEquals(y, actual.second, 0.5f)
    }

    @Test
    fun `north is up and east is right when north-up`() {
        assertPoint(0f, -50f, RadarGeometry.place(0.0, 50.0, 0f, 100, 100f))
        assertPoint(50f, 0f, RadarGeometry.place(90.0, 50.0, 0f, 100, 100f))
    }

    @Test
    fun `heading-up puts what you face at the top`() {
        assertPoint(0f, -50f, RadarGeometry.place(90.0, 50.0, 90f, 100, 100f))
        assertPoint(-50f, 0f, RadarGeometry.place(0.0, 50.0, 90f, 100, 100f))
    }

    @Test
    fun `targets past the range sit on the rim`() {
        assertPoint(0f, -100f, RadarGeometry.place(0.0, 5_000.0, 0f, 100, 100f))
    }

    @Test
    fun `range zooms to fit the farthest target`() {
        assertEquals(100, RadarGeometry.autoRange(emptyList()))
        assertEquals(25, RadarGeometry.autoRange(listOf(10.0)))
        assertEquals(100, RadarGeometry.autoRange(listOf(10.0, 60.0)))
        assertEquals(1600, RadarGeometry.autoRange(listOf(9_000.0)))
    }

    private fun det(mac: String, lat: Double?, droneLat: Double? = null, operatorLat: Double? = null) =
        Detection(mac = mac, protocol = "bluetooth_le", family = "axon", method = "m",
            signatureIds = "s", lat = lat, lon = lat?.let { -105.0 },
            droneLat = droneLat, droneLon = droneLat?.let { -105.0 },
            operatorLat = operatorLat, operatorLon = operatorLat?.let { -105.0 })

    private val here = GpsFix(40.0, -105.0, 5f, 0L)

    @Test
    fun `blips carry distance and bearing from you`() {
        val state = UiState(gps = here, detections = listOf(det("a", 40.001), det("b", null)))
        val blip = state.blips().single()
        assertEquals("a", blip.det.mac)
        assertEquals(111.0, blip.meters, 1.0)
        assertEquals(0.0, blip.bearing, 0.5)
    }

    @Test
    fun `a drone is drawn where it says it is, with its operator`() {
        val state = UiState(gps = here,
            detections = listOf(det("d", 40.0, droneLat = 40.002, operatorLat = 39.999)))
        val blips = state.blips()
        assertEquals(2, blips.size)
        assertEquals(222.0, blips.first { !it.isOperator }.meters, 2.0)
        assertEquals(180.0, blips.first { it.isOperator }.bearing, 0.5)
    }

    @Test
    fun `no position for you means an empty radar`() {
        assertTrue(UiState(detections = listOf(det("a", 40.0))).blips().isEmpty())
    }
}
