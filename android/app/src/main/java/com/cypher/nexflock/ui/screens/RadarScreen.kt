package com.cypher.nexflock.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.ui.components.DetectionRow
import com.cypher.nexflock.ui.components.ErrorBanner
import com.cypher.nexflock.ui.components.Radar
import com.cypher.nexflock.ui.components.categoryName
import com.cypher.nexflock.ui.components.SectionCard
import com.cypher.nexflock.ui.components.SectionHeader
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.UiState
import com.cypher.nexflock.ui.state.hasSignal
import com.cypher.nexflock.ui.state.blips
import com.cypher.nexflock.ui.state.distanceLabel
import com.cypher.nexflock.ui.state.feed
import com.cypher.nexflock.ui.theme.Danger
import com.cypher.nexflock.ui.theme.DataStyle
import com.cypher.nexflock.ui.theme.OnDanger
import com.cypher.nexflock.ui.theme.TextMuted

/** The home screen: one button to start, and what is around you. */
@Composable
fun RadarScreen(
    state: UiState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleNorthUp: () -> Unit,
    onStopHoming: () -> Unit,
    onDismissError: () -> Unit,
    onOpenDetail: (Detection) -> Unit,
) {
    val found = state.feed(com.cypher.nexflock.ui.state.DetectionFilter.All)
    // Leave room under the radar for the switches and the first targets.
    val radarSide = maxOf(200, (LocalConfiguration.current.screenHeightDp * 0.4f).toInt()).dp
    val list = rememberLazyListState()
    // The homing card is at the top; bring it into view.
    LaunchedEffect(state.homingKey) {
        if (state.homingKey != null) list.scrollToItem(0)
    }
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        state.lastError?.let { error ->
            item { ErrorBanner(error, onDismissError) }
        }
        item {
            val running = state.running || state.stopping
            Button(
                onClick = if (running) onStop else onStart,
                enabled = if (running) !state.stopping else !state.busy,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = if (running) ButtonDefaults.buttonColors(
                    containerColor = Danger, contentColor = OnDanger)
                else ButtonDefaults.buttonColors(),
            ) {
                Text(
                    when {
                        state.stopping -> "Stopping…"
                        running -> "Stop"
                        state.busy -> "Working…"
                        else -> "Start scanning"
                    },
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        }
        state.wifiNote?.takeIf { state.running }?.let { note ->
            item { Text(note, style = MaterialTheme.typography.bodySmall, color = TextMuted) }
        }
        state.detections.firstOrNull { it.key == state.homingKey }?.let { target ->
            item {
                SectionCard("Homing in") {
                    Text(target.label.ifEmpty { categoryName(target.category) },
                        style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (state.homingLost) "Signal lost. Go back the way you came."
                        else "${target.lastRssi} dBm. Faster beeps mean closer.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (state.homingLost) Danger else TextMuted)
                    TextButton(onClick = onStopHoming) { Text("Stop homing") }
                }
            }
        }
        item {
            val here = state.gps
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
              Radar(
                modifier = Modifier.widthIn(max = radarSide),
                blips = state.blips(),
                here = here,
                track = state.track,
                headingDeg = if (state.northUp) 0f else state.heading ?: here?.course ?: 0f,
                facingDeg = state.heading ?: here?.course,
                homingKey = state.homingKey,
                onOpen = onOpenDetail,
              )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()) {
                FilterChip(selected = state.northUp, onClick = onToggleNorthUp,
                    label = { Text("North up", maxLines = 1) })
                FilterChip(selected = !state.muted, onClick = onToggleMute,
                    label = { Text(if (state.muted) "Sound off" else "Sound on", maxLines = 1) })
            }
            if (state.running && state.gps == null) {
                Text("Waiting for GPS. Targets are listed below until it locks.",
                    style = MaterialTheme.typography.bodySmall, color = TextMuted)
            } else if (found.isNotEmpty()) {
                Text(if (state.detections.all { it.hasSignal })
                    "Blips mark where each signal was loudest. Walk around to sharpen them."
                else "This phone's Rooted mode gives no Wi-Fi signal strength, so Wi-Fi " +
                    "blips mark where each was first heard.",
                    style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
        }
        if (state.running) {
            item {
                Text(
                    "${found.size} found · ${state.elapsed / 60}:${"%02d".format(state.elapsed % 60)}",
                    style = DataStyle, color = TextMuted,
                )
            }
        }
        if (found.isEmpty()) {
            item {
                SectionCard {
                    Text(
                        if (state.running) "Listening. Nothing recognised so far."
                        else "Press Start to listen for cameras, police gear, drones, " +
                            "trackers and smart glasses nearby.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        } else {
            item { SectionHeader("Nearby") }
            items(found, key = { it.key }) { det ->
                DetectionRow(det, det.key in state.following, state.distanceLabel(det)) {
                    onOpenDetail(det)
                }
            }
        }
    }
}
