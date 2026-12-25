package com.cypher.nexflock

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure distance, bearing and screen placement for the GPS radar. */
object RadarGeometry {
    private const val EARTH_M = 6_371_000.0

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * EARTH_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    /** Compass bearing from point 1 to point 2, 0..360, 0 = north. */
    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    private val RANGES = listOf(25, 50, 100, 200, 400, 800, 1600)

    /** Smallest ring size that shows the farthest target. */
    fun autoRange(distances: List<Double>): Int {
        val farthest = distances.maxOrNull() ?: return 100
        return RANGES.firstOrNull { farthest <= it } ?: RANGES.last()
    }

    /** Offset from the radar centre in pixels, y growing downwards. [headingDeg]
     *  is what is at the top of the screen (0 = north-up). */
    fun place(
        bearingDeg: Double, meters: Double, headingDeg: Float, rangeMeters: Int, radiusPx: Float,
    ): Pair<Float, Float> {
        val angle = Math.toRadians(bearingDeg - headingDeg)
        val r = (meters / rangeMeters).coerceAtMost(1.0) * radiusPx
        return (r * sin(angle)).toFloat() to (-r * cos(angle)).toFloat()
    }
}
