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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.SavedSession
import com.cypher.nexflock.ui.components.ConfirmDialog
import com.cypher.nexflock.ui.components.MonoText
import com.cypher.nexflock.ui.components.NexbaseSyncPill
import com.cypher.nexflock.ui.state.UiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SessionsScreen(
    state: UiState,
    onView: (SavedSession) -> Unit,
    onDelete: (Long) -> Unit,
    onCloseViewing: () -> Unit,
    onResync: () -> Unit,
) {
    // Confirm-before-delete: no undo path once the session's out of the list.
    var pendingDelete: SavedSession? by remember { mutableStateOf(null) }
    pendingDelete?.let { target ->
        ConfirmDialog(
            title = "Delete run?",
            message = "Deletes the saved run from ${dateFor(target.startedAt)} " +
                "(${target.hitsTotal} hits). This can't be undone.",
            confirmLabel = "Delete",
            onConfirm = { onDelete(target.id) },
            onDismiss = { pendingDelete = null },
        )
    }

    Column(Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {

        if (state.viewingSession != null) {
            Card(colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Viewing past run",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(dateFor(state.viewingSession.id),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onCloseViewing) { Text("Close") }
                }
            }
        }

        if (state.mode == com.cypher.nexflock.ui.state.AppMode.ROOTED) Row(
            verticalAlignment = Alignment.CenterVertically) {
            Text("Nexbase", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            NexbaseSyncPill(state.nexbase)
            Spacer(Modifier.width(12.dp))
            OutlinedButton(onClick = onResync) { Text("Re-sync now") }
        }

        Text("Past runs (${state.savedSessions.size})",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface)
        if (state.savedSessions.isEmpty()) {
            Text("None yet. Scans get saved here when they finish.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.savedSessions, key = { it.id }) { session ->
                    SessionRow(session, onView = { onView(session) },
                        onDelete = { pendingDelete = session })
                }
            }
        }
    }
}

@Composable
private fun SessionRow(session: SavedSession, onView: () -> Unit, onDelete: () -> Unit) {
    Card(colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(dateFor(session.startedAt),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            val what = if (session.parkChannel != null)
                "Park ch${session.parkChannel}"
            else "Hop ${session.channels.joinToString(",")}"
            val ms = session.endedAt - session.startedAt
            Text("$what · ${(ms / 1000)}s",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text("${session.hitsTotal} hits · ${session.confirmedCount} confirmed · " +
                    "${session.candidateCount} candidate · ${session.locatedDetections} geotagged",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface)
            if (session.pcap != null) {
                Spacer(Modifier.height(2.dp))
                MonoText("pcap: ${session.pcap}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Row {
                OutlinedButton(onClick = onView) { Text("View") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

private fun dateFor(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(epochMs))
