package com.cypher.nexflock.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cypher.nexflock.RadarGeometry
import com.cypher.nexflock.ui.state.Blip
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.GpsFix
import com.cypher.nexflock.ui.theme.BgDeep
import com.cypher.nexflock.ui.theme.Orange
import com.cypher.nexflock.ui.theme.Outline
import com.cypher.nexflock.ui.theme.Surface
import com.cypher.nexflock.ui.theme.TextMuted
import com.cypher.nexflock.ui.theme.TextPrimary
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val HERE_METERS = 5.0
private val CATEGORIES = listOf("police", "camera", "drone", "tracker", "glasses")

/** Where each blip lands on a radar [width] pixels across. */
private data class RadarView(val blips: List<Blip>, val headingDeg: Float, val range: Int) {
    fun positions(width: Float): List<Pair<Blip, Offset>> {
        val center = Offset(width / 2, width / 2)
        val radius = width / 2 * 0.9f
        var nearby = 0
        return blips.map { blip ->
            val offset = if (blip.meters < HERE_METERS) {
                // Spread targets on top of you around a small inner ring.
                val angle = nearby++ * 1.1
                Offset((sin(angle) * radius * 0.16).toFloat(), (-cos(angle) * radius * 0.16).toFloat())
            } else {
                val (x, y) = RadarGeometry.place(blip.bearing, blip.meters, headingDeg, range, radius)
                Offset(x, y)
            }
            blip to center + offset
        }
    }
}

/**
 * You are in the middle. Each blip is where that target was heard loudest (or,
 * for a drone, where it says it is). [headingDeg] is what is at the top.
 */
@Composable
fun Radar(
    blips: List<Blip>,
    here: GpsFix?,
    track: List<GpsFix>,
    headingDeg: Float,
    facingDeg: Float?,
    homingKey: String?,
    onOpen: (Detection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val range = RadarGeometry.autoRange(blips.map { it.meters })
    val painters = CATEGORIES.associateWith { rememberVectorPainter(categoryIcon(it)) }

    // A data class, so the tap handler below always sees the current values.
    // (A reference to a local function would compare equal and go stale.)
    val view by rememberUpdatedState(RadarView(blips, headingDeg, range))
    val open by rememberUpdatedState(onOpen)

    Canvas(
        modifier.fillMaxWidth().aspectRatio(1f)
            .semantics { contentDescription = "Radar, ${blips.size} targets within $range metres" }
            .pointerInput(Unit) {
                detectTapGestures { tap ->
                    view.positions(size.width.toFloat())
                        .minByOrNull { (_, at) -> hypot(at.x - tap.x, at.y - tap.y) }
                        ?.takeIf { (_, at) -> hypot(at.x - tap.x, at.y - tap.y) < 28.dp.toPx() }
                        ?.let { (blip, _) -> open(blip.det) }
                }
            },
    ) {
        val radius = size.width / 2 * 0.9f
        drawCircle(Surface, radius, center)
        for (i in 1..4) {
            drawCircle(Outline, radius * i / 4, center, style = Stroke(1.dp.toPx()))
        }
        drawLine(Outline, center - Offset(radius, 0f), center + Offset(radius, 0f))
        drawLine(Outline, center - Offset(0f, radius), center + Offset(0f, radius))
        label("${range / 2} m", center + Offset(4.dp.toPx(), -radius / 2 - 4.dp.toPx()))
        label("$range m", center + Offset(4.dp.toPx(), -radius + 14.dp.toPx()))

        val north = Math.toRadians(-headingDeg.toDouble())
        label("N", center + Offset(
            (sin(north) * (radius + 9.dp.toPx())).toFloat() - 4.dp.toPx(),
            (-cos(north) * (radius + 9.dp.toPx())).toFloat() + 4.dp.toPx()), TextPrimary)

        if (here != null) drawTrack(here, track, headingDeg, range, radius)

        for ((blip, at) in RadarView(blips, headingDeg, range).positions(size.width)) {
            val color = strengthColor(blip.det.strength)
            if (blip.det.key == homingKey) {
                drawCircle(Orange, 18.dp.toPx(), at, style = Stroke(2.dp.toPx()))
            }
            drawCircle(BgDeep, 13.dp.toPx(), at)
            drawCircle(color, 13.dp.toPx(), at,
                style = Stroke(if (blip.isOperator) 1.dp.toPx() else 2.dp.toPx()))
            val icon = 15.dp.toPx()
            val painter = painters[blip.det.category] ?: painters.getValue("camera")
            translate(at.x - icon / 2, at.y - icon / 2) {
                with(painter) {
                    draw(Size(icon, icon), alpha = if (blip.isOperator) 0.55f else 1f,
                        colorFilter = ColorFilter.tint(color))
                }
            }
            if (blip.isOperator) {
                label("pilot", at + Offset(-11.dp.toPx(), 24.dp.toPx()))
            }
        }

        // You: an arrow pointing the way the phone faces.
        rotate((facingDeg ?: headingDeg) - headingDeg, center) {
            val s = 8.dp.toPx()
            drawPath(Path().apply {
                moveTo(center.x, center.y - s * 1.3f)
                lineTo(center.x + s, center.y + s)
                lineTo(center.x, center.y + s * 0.4f)
                lineTo(center.x - s, center.y + s)
                close()
            }, Orange)
        }
    }
}

/** Where you have walked, so you can see which ground you covered. */
private fun DrawScope.drawTrack(
    here: GpsFix, track: List<GpsFix>, headingDeg: Float, range: Int, radius: Float,
) {
    var previous: Offset? = null
    for (fix in track.takeLast(600)) {
        val meters = RadarGeometry.distanceMeters(here.lat, here.lon, fix.lat, fix.lon)
        if (meters > range) { previous = null; continue }
        val (x, y) = RadarGeometry.place(
            RadarGeometry.bearingDegrees(here.lat, here.lon, fix.lat, fix.lon),
            meters, headingDeg, range, radius)
        val next = center + Offset(x, y)
        previous?.let { drawLine(Orange.copy(alpha = 0.35f), it, next, 2.dp.toPx()) }
        previous = next
    }
}

private fun DrawScope.label(text: String, at: Offset, color: androidx.compose.ui.graphics.Color = TextMuted) {
    drawContext.canvas.nativeCanvas.drawText(text, at.x, at.y, android.graphics.Paint().apply {
        this.color = color.toArgb()
        textSize = 11.sp.toPx()
        typeface = android.graphics.Typeface.MONOSPACE
        isAntiAlias = true
    })
}
