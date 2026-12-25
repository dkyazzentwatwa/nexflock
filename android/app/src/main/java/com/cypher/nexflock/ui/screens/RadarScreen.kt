package com.cypher.nexflock.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.ui.components.DetectionRow
import com.cypher.nexflock.ui.components.ErrorBanner
import com.cypher.nexflock.ui.components.SectionCard
import com.cypher.nexflock.ui.components.SectionHeader
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.UiState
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
    onDismissError: () -> Unit,
    onOpenDetail: (Detection) -> Unit,
) {
    val found = state.feed(com.cypher.nexflock.ui.state.DetectionFilter.All)
    LazyColumn(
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
