package com.cypher.nexflock.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.ui.components.MonoText
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.GpsFix
import com.cypher.nexflock.ui.state.UiState
import com.cypher.nexflock.ui.theme.Amber
import com.cypher.nexflock.ui.theme.CandidatePurple
import com.cypher.nexflock.ui.theme.Cyan
import com.cypher.nexflock.ui.theme.Divider

/**
 * Offline Canvas plot — equirectangular projection of every located
 * detection + the GPS track. No tiles, no zoom (Phase 6 keeps it simple);
 * pinch-zoom + map tiles are a Phase 7+ enhancement if we ever need them.
 */
@Composable
fun MapScreen(state: UiState) {
    val located = state.detections.filter { it.located }
    val track = state.track
    Column(Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("${located.size} of ${state.detections.size} detections geotagged · " +
                "${track.size} track fixes",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (located.isEmpty() && track.isEmpty()) {
            Text("No fixes yet. GPS attaches to each detection as it arrives.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val bounds = boundsOf(located, track)
            MapCanvas(located, track, bounds)
            Spacer(Modifier.height(4.dp))
            MonoText("bbox %.5f,%.5f → %.5f,%.5f".format(
                bounds.minLat, bounds.minLon, bounds.maxLat, bounds.maxLon),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Legend(color = Amber, label = "confirmed")
                Spacer(Modifier.width(12.dp))
                Legend(color = CandidatePurple, label = "candidate")
                Spacer(Modifier.width(12.dp))
                Legend(color = Cyan, label = "track")
            }
        }
    }
}

@Composable
private fun MapCanvas(det: List<Detection>, track: List<GpsFix>, b: Bounds) {
    Box(Modifier.fillMaxWidth().height(360.dp)
        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
        .padding(12.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            // Grid lines at boundary edges — subtle chrome.
            val grid = Color(0x22FFFFFF)
            drawLine(grid, Offset(0f, size.height / 2f),
                Offset(size.width, size.height / 2f))
            drawLine(grid, Offset(size.width / 2f, 0f),
                Offset(size.width / 2f, size.height))
            // Track — cyan polyline.
            if (track.size >= 2) {
                for (i in 1 until track.size) {
                    val a = project(track[i - 1].lat, track[i - 1].lon, b, size)
                    val c = project(track[i].lat, track[i].lon, b, size)
                    drawLine(Cyan, a, c, strokeWidth = 3f,
                        pathEffect = PathEffect.cornerPathEffect(4f))
                }
            }
            // Detections — amber for confirmed, purple for candidate.
            for (d in det) {
                val p = project(d.lat!!, d.lon!!, b, size)
                val color = if (d.candidate) CandidatePurple else Amber
                // ring
                drawCircle(color.copy(alpha = 0.35f), radius = 12f, center = p,
                    style = Stroke(width = 2f))
                drawCircle(color, radius = 5f, center = p)
            }
        }
    }
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Box(
            Modifier.width(10.dp).height(10.dp)
                .background(color, RoundedCornerShape(5.dp)))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private data class Bounds(val minLat: Double, val maxLat: Double,
                           val minLon: Double, val maxLon: Double)

private fun boundsOf(det: List<Detection>, track: List<GpsFix>): Bounds {
    val lats = det.mapNotNull { it.lat } + track.map { it.lat }
    val lons = det.mapNotNull { it.lon } + track.map { it.lon }
    val minLat = lats.min(); val maxLat = lats.max()
    val minLon = lons.min(); val maxLon = lons.max()
    // Pad so a single point isn't a divide-by-zero.
    val padLat = (maxLat - minLat).takeIf { it > 0 } ?: 0.001
    val padLon = (maxLon - minLon).takeIf { it > 0 } ?: 0.001
    return Bounds(minLat - padLat * 0.1, maxLat + padLat * 0.1,
        minLon - padLon * 0.1, maxLon + padLon * 0.1)
}

private fun project(lat: Double, lon: Double, b: Bounds, size: Size): Offset {
    val xFrac = ((lon - b.minLon) / (b.maxLon - b.minLon)).toFloat()
    val yFrac = 1f - ((lat - b.minLat) / (b.maxLat - b.minLat)).toFloat()
    return Offset(xFrac * size.width, yFrac * size.height)
}
