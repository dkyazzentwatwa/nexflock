package com.cypher.nexflock.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.ui.state.NexbaseSyncState
import com.cypher.nexflock.ui.theme.Amber
import com.cypher.nexflock.ui.theme.CandidatePurple
import com.cypher.nexflock.ui.theme.Cyan
import com.cypher.nexflock.ui.theme.DataStyle
import com.cypher.nexflock.ui.theme.ErrorRed
import com.cypher.nexflock.ui.theme.OkGreen
import com.cypher.nexflock.ui.theme.WarnAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Reserved for MAC / BSSID / hex / chroot paths so machine data is scannable. */
@Composable
fun MonoText(text: String, modifier: Modifier = Modifier,
              color: Color = MaterialTheme.colorScheme.onSurface) {
    Text(text = text, style = DataStyle, color = color, modifier = modifier)
}

/** Amber-outlined pill for a short key-value stat. */
@Composable
fun StatPill(label: String, value: String, accent: Color = Amber) {
    Surface(
        modifier = Modifier.padding(end = 8.dp, bottom = 8.dp),
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = androidx.compose.foundation.BorderStroke(1.dp, accent),
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text(value, style = MaterialTheme.typography.labelLarge,
                color = accent, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Family badge — amber for confirmed Flock/Raven, purple for candidate. */
@Composable
fun FamilyBadge(family: String, candidate: Boolean) {
    val (label, color) = when {
        family.isEmpty() -> "unknown" to MaterialTheme.colorScheme.onSurfaceVariant
        candidate -> family.uppercase() to CandidatePurple
        family == "raven" -> "RAVEN" to Cyan
        else -> family.uppercase() to Amber
    }
    Surface(shape = RoundedCornerShape(4.dp), color = color.copy(alpha = 0.15f),
        modifier = Modifier.border(1.dp, color, RoundedCornerShape(4.dp))) {
        Text(label, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall, color = color,
            fontWeight = FontWeight.Bold)
    }
}

/** Evidence tier + confidence label — small colored bar. */
@Composable
fun EvidenceBadge(evidence: String, confidenceLabel: String) {
    val color = when (evidence) {
        "high" -> OkGreen
        "medium" -> WarnAmber
        else -> CandidatePurple
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 8.dp, height = 12.dp).background(color, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(6.dp))
        Text("$confidenceLabel · $evidence".uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium)
    }
}

/** Rendered as a persistent banner at the top of LiveScreen. Amber border,
 *  slightly translucent surface. */
@Composable
fun AuthorizedUseBanner(text: String) {
    Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
            .border(1.dp, Amber.copy(alpha = 0.6f), RoundedCornerShape(6.dp))) {
        Text(text, modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ErrorBanner(message: String) {
    Surface(shape = RoundedCornerShape(6.dp), color = ErrorRed.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth()
            .border(1.dp, ErrorRed.copy(alpha = 0.7f), RoundedCornerShape(6.dp))) {
        Text(message, modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodyMedium, color = ErrorRed)
    }
}

/** Nexbase sync status pill — Idle/Running/OkAt/Failed with a colored dot. */
@Composable
fun NexbaseSyncPill(state: NexbaseSyncState) {
    val (label, color) = when (state) {
        is NexbaseSyncState.Idle -> "nexbase idle" to MaterialTheme.colorScheme.onSurfaceVariant
        is NexbaseSyncState.Running -> "nexbase syncing…" to Cyan
        is NexbaseSyncState.OkAt -> {
            val when_ = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(state.time))
            "nexbase synced · ${state.networks} nets · ${state.alerts} alerts · $when_" to OkGreen
        }
        is NexbaseSyncState.Failed -> "nexbase sync failed" to ErrorRed
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, RoundedCornerShape(4.dp)))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

/** Generic destructive-action confirmation. Modeled on nexhunt's ConfirmDialog. */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(confirmLabel, color = Amber)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
    )
}

@Composable
fun SectionCard(title: String? = null, padding: PaddingValues = PaddingValues(16.dp),
                 content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(padding)) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(12.dp))
            }
            content()
        }
    }
}
