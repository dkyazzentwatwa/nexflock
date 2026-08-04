package com.cypher.nexflock.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.ui.components.AuthorizedUseBanner
import com.cypher.nexflock.ui.components.ErrorBanner
import com.cypher.nexflock.ui.components.EvidenceBadge
import com.cypher.nexflock.ui.components.FamilyBadge
import com.cypher.nexflock.ui.components.MonoText
import com.cypher.nexflock.ui.components.NexbaseSyncPill
import com.cypher.nexflock.ui.components.SectionCard
import com.cypher.nexflock.ui.components.StatPill
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.UiState
import com.cypher.nexflock.ui.state.feed
import com.cypher.nexflock.ui.theme.Amber
import com.cypher.nexflock.ui.theme.Cyan
import com.cypher.nexflock.ui.theme.ErrorRed

@Composable
fun LiveScreen(
    state: UiState,
    onStart: () -> Unit,
    onPark: (Int) -> Unit,
    onStop: () -> Unit,
    onPreflight: () -> Unit,
    onDismissError: () -> Unit,
    onOpenDetail: (Detection) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {

        AuthorizedUseBanner(
            "Passive receive only — logs publicly-broadcast identifiers of Wi-Fi and " +
            "BLE devices around you. For authorized surveys; respect local law and " +
            "privacy. Monitor mode interrupts this phone’s Wi-Fi while active. " +
            "Axon and other public-safety names are candidate signatures — investigate, " +
            "do not act on them alone."
        )

        if (state.lastError != null) {
            ErrorBanner("${state.lastError}  · ")
            OutlinedButton(onClick = onDismissError) { Text("Dismiss") }
        }

        SectionCard(title = "Radio") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.running) {
                    Button(onClick = onStop, enabled = !state.stopping,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ErrorRed)) {
                        Text(if (state.stopping) "Stopping…" else "Stop")
                    }
                } else {
                    Button(onClick = onStart, enabled = !state.busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = MaterialTheme.colorScheme.onPrimary)) {
                        Text(if (state.busy) "Working…" else "Start scan (1/6/11)")
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = onPreflight, enabled = !state.busy) {
                        Text("Preflight")
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            // Equal-weight row so all three park buttons fit on the narrow
            // Nexus 5 viewport without the "Park ch11" label wrapping.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (ch in listOf(1, 6, 11)) {
                    OutlinedButton(
                        onClick = { onPark(ch) },
                        enabled = !state.running,
                        modifier = Modifier.weight(1f),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 4.dp, vertical = 8.dp),
                    ) {
                        Text(
                            "Park ch$ch",
                            maxLines = 1,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(state.statusLine, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.catalogVersion.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                MonoText("catalog ${state.catalogVersion} · ${state.catalogHash}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            Row {
                StatPill("elapsed", "${state.elapsed}s", Cyan)
                StatPill("channel", "${state.channel}", Cyan)
                StatPill("APs", "${state.apsSeen}", Cyan)
                StatPill("hits", "${state.hits}", Amber)
                StatPill("pcap", humanBytes(state.pcapBytes), Cyan)
            }
            Spacer(Modifier.height(8.dp))
            NexbaseSyncPill(state.nexbase)
        }

        SectionCard(title = "Latest detections") {
            if (state.detections.isEmpty()) {
                Text("None yet. Ambient RF matches nothing in the catalog.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.feed().take(10)) { det ->
                        DetectionRow(det, onClick = { onOpenDetail(det) })
                    }
                }
            }
        }
    }
}

@Composable
private fun DetectionRow(det: Detection, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FamilyBadge(det.family, det.candidate)
                Spacer(Modifier.width(8.dp))
                Text(if (det.ssid.isNotEmpty()) det.ssid
                     else if (det.name.isNotEmpty()) det.name
                     else "(no name)",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text("hits ${det.hits}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                MonoText(det.mac,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(12.dp))
                Text("ch ${det.channel} · ${det.rssi} dBm",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(6.dp))
            Row {
                EvidenceBadge(det.evidence, det.confidenceLabel)
                Spacer(Modifier.width(8.dp))
                MonoText(det.method,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun humanBytes(bytes: Long): String = when {
    bytes < 1024 -> "${bytes}B"
    bytes < 1024 * 1024 -> "${bytes / 1024}K"
    else -> "%.1fM".format(bytes / (1024.0 * 1024.0))
}
