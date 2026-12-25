package com.cypher.nexflock.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.ui.components.MonoText
import com.cypher.nexflock.ui.components.NexbaseSyncPill
import com.cypher.nexflock.ui.components.SectionCard
import com.cypher.nexflock.ui.state.AppMode
import com.cypher.nexflock.ui.state.UiState
import java.io.File
import com.cypher.nexflock.ui.theme.Danger
import com.cypher.nexflock.ui.theme.Ok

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
    val rooted = state.mode == AppMode.ROOTED
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {

        SectionCard(title = "What you found") {
            Text(
                "Saves the current scan, or whichever past run you have open. " +
                    "Then share it from here." +
                    if (rooted) " Rooted mode also copies it to /sdcard/nexflock/exports/." else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text("${state.detections.size} targets · ${state.track.size} track ${if (state.track.size == 1) "point" else "points"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface)
        }

        SectionCard(title = "Export") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ExportButton("KML for Google Earth",
                    enabled = state.detections.any { it.located } || state.track.size >= 2,
                    onClick = onKml)
                ExportButton("GPX map track",
                    enabled = state.detections.any { it.located } || state.track.size >= 2,
                    onClick = onGpx)
                ExportButton("JSON, everything recorded",
                    enabled = state.detections.isNotEmpty(), onClick = onJsonl)
                ExportButton("WiGLE CSV",
                    enabled = state.detections.isNotEmpty(), onClick = onCsv)
                if (rooted) ExportButton("Packet capture (to /sdcard)",
                    enabled = state.pcap != null ||
                        state.viewingSession?.pcap != null ||
                        state.savedSessions.firstOrNull()?.pcap != null,
                    onClick = onPcap)
            }
        }

        if (rooted) SectionCard(title = "Nexbase") {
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
                val color = if (r.ok) Ok else Danger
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
                    r.sharePath?.let { path ->
                        Button(onClick = { share(context, path) },
                            modifier = Modifier.fillMaxWidth()) { Text("Share") }
                    }
                } else if (r.message.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(r.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = Danger)
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    }
}

private fun share(context: Context, path: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", File(path))
    val send = Intent(Intent.ACTION_SEND)
        .setType("application/octet-stream")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share export"))
}

@Composable
private fun ExportButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}
