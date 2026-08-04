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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.ui.components.MonoText
import com.cypher.nexflock.ui.components.NexbaseSyncPill
import com.cypher.nexflock.ui.components.SectionCard
import com.cypher.nexflock.ui.state.UiState
import com.cypher.nexflock.ui.theme.ErrorRed
import com.cypher.nexflock.ui.theme.OkGreen

@Composable
fun ExportScreen(
    state: UiState,
    onKml: () -> Unit,
    onGpx: () -> Unit,
    onJsonl: () -> Unit,
    onCsv: () -> Unit,
    onPcap: () -> Unit,
    onResync: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {

        SectionCard(title = "Session snapshot") {
            Text(
                "Exports the CURRENT set of scored detections + GPS track — " +
                "the live session, or whichever past run you've opened from " +
                "the Runs tab. Files land in /sdcard/nexflock/exports/ " +
                "(root-write via su; the Nexus 5's WRITE_EXTERNAL_STORAGE " +
                "doesn't grant sdcard_rw to app processes). Grab via `adb " +
                "pull` or the Files app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text("${state.detections.size} detections · ${state.track.size} track fixes",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface)
        }

        SectionCard(title = "Export") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ExportButton("KML — Google Earth (waypoints + track)",
                    enabled = state.detections.any { it.located } || state.track.size >= 2,
                    onClick = onKml)
                ExportButton("GPX 1.1 — waypoints + trkseg",
                    enabled = state.detections.any { it.located } || state.track.size >= 2,
                    onClick = onGpx)
                ExportButton("JSONL — full-schema detections",
                    enabled = state.detections.isNotEmpty(), onClick = onJsonl)
                ExportButton("WiGLE CSV — round-trips through nexbase",
                    enabled = state.detections.isNotEmpty(), onClick = onCsv)
                ExportButton("PCAP — raw capture from the chroot",
                    enabled = state.pcap != null ||
                        state.viewingSession?.pcap != null ||
                        state.savedSessions.firstOrNull()?.pcap != null,
                    onClick = onPcap)
            }
        }

        SectionCard(title = "Nexbase") {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                NexbaseSyncPill(state.nexbase)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Live detections are already appended to " +
                "/sdcard/sandbox/feeds/nexflock-<phone>.ndjson as they " +
                "happen, and the app fires `nexbase --json index` on a 60s " +
                "debounce + one final run at scan end. Re-sync now if you " +
                "want to force a fresh index without waiting for the debounce.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onResync,
                modifier = Modifier.fillMaxWidth()) {
                Text("Re-sync to nexbase now")
            }
        }

        state.lastExport?.let { r ->
            SectionCard(title = "Last export") {
                val color = if (r.ok) OkGreen else ErrorRed
                Text(if (r.ok) "OK" else "Failed",
                    style = MaterialTheme.typography.labelLarge,
                    color = color)
                Spacer(Modifier.height(4.dp))
                MonoText(r.path)
                if (r.ok) {
                    Spacer(Modifier.height(2.dp))
                    Text("${r.bytes} bytes",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (r.message.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(r.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = ErrorRed)
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    }
}

@Composable
private fun ExportButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}
