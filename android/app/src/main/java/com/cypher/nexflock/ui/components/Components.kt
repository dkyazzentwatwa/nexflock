package com.cypher.nexflock.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AirplanemodeActive
import androidx.compose.material.icons.filled.LocalPolice
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.NexbaseSyncState
import com.cypher.nexflock.ui.theme.Danger
import com.cypher.nexflock.ui.theme.DataStyle
import com.cypher.nexflock.ui.theme.Ok
import com.cypher.nexflock.ui.theme.Orange
import com.cypher.nexflock.ui.theme.OrangeGlow
import com.cypher.nexflock.ui.theme.Outline
import com.cypher.nexflock.ui.theme.TextMuted
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Monospace text, reserved for machine data (MAC / channel / hex). */
@Composable
fun MonoText(text: String, modifier: Modifier = Modifier,
             color: Color = MaterialTheme.colorScheme.onSurface) {
    Text(text = text, modifier = modifier, style = DataStyle, color = color)
}

/** nexhunt's title lockup: orange prompt, screen name, live status line. */
@Composable
fun Wordmark(title: String, status: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("\u203A", style = DataStyle.copy(fontSize = 17.sp), color = Orange,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 6.dp))
            Text(title, style = DataStyle.copy(fontSize = 16.sp), fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        if (status.isNotBlank()) {
            Text(status, style = DataStyle.copy(fontSize = 11.sp), color = TextMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Surface card with the orange left spine. The spine is drawn, not laid out, so
 * lazy lists can live inside the card.
 */
@Composable
fun SectionCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val body: @Composable ColumnScope.() -> Unit = {
        Column(
            Modifier.fillMaxWidth()
                .drawBehind { drawRect(Orange, size = Size(2.dp.toPx(), size.height)) }
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            if (title != null) SectionHeader(title)
            content()
        }
    }
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    val border = BorderStroke(1.dp, Outline.copy(alpha = 0.7f))
    if (onClick == null) {
        Card(modifier = modifier.fillMaxWidth(), colors = colors, border = border,
            shape = shape, content = body)
    } else {
        Card(onClick = onClick, modifier = modifier.fillMaxWidth(), colors = colors,
            border = border, shape = shape, content = body)
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier) {
    Text(title.uppercase(), modifier = modifier.padding(bottom = 6.dp),
        style = DataStyle.copy(fontSize = 11.sp, letterSpacing = 1.sp), color = OrangeGlow)
}

fun categoryIcon(category: String): ImageVector = when (category) {
    "police" -> Icons.Filled.LocalPolice
    "drone" -> Icons.Filled.AirplanemodeActive
    "tracker" -> Icons.Filled.Sell
    "glasses" -> Icons.Filled.Visibility
    else -> Icons.Filled.Videocam
}

fun categoryName(category: String): String = when (category) {
    "police" -> "Police gear"
    "drone" -> "Drone"
    "tracker" -> "Tracker"
    "glasses" -> "Smart glasses"
    else -> "Camera / sensor"
}

/** One brand color: how sure we are is brightness plus a word. */
fun strengthColor(strength: String): Color = when (strength) {
    "Strong" -> Orange
    "Likely" -> OrangeGlow
    else -> TextMuted
}

@Composable
fun StrengthTag(strength: String) {
    val color = strengthColor(strength)
    Box(Modifier.clip(CircleShape)
        .border(1.dp, color.copy(alpha = 0.6f), CircleShape)
        .background(color.copy(alpha = if (strength == "Strong") 0.2f else 0.08f))
        .padding(horizontal = 9.dp, vertical = 3.dp)) {
        Text(strength, style = MaterialTheme.typography.labelSmall, color = color,
            fontWeight = FontWeight.SemiBold)
    }
}

/** What a target is, in words: the list row used by Radar and Feed. */
@Composable
fun DetectionRow(det: Detection, following: Boolean, distance: String?, onClick: () -> Unit) {
    SectionCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(categoryIcon(det.category), categoryName(det.category),
                tint = strengthColor(det.strength), modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(det.label.ifEmpty { categoryName(det.category) },
                    style = MaterialTheme.typography.titleMedium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface)
                Text(listOfNotNull(
                    det.ssid.ifEmpty { det.name }.ifEmpty { null },
                    distance,
                    if (det.protocol.contains("wifi")) "Wi-Fi" else "Bluetooth",
                ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = TextMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (following) Text("Moving with you",
                    style = MaterialTheme.typography.labelSmall, color = Danger)
            }
            Spacer(Modifier.width(8.dp))
            StrengthTag(det.strength)
        }
    }
}

@Composable
fun ErrorBanner(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth()
            .border(1.dp, Danger.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .background(Danger.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Filled.Warning, null, tint = Danger, modifier = Modifier.size(18.dp))
        Text(message, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f),
            maxLines = 3, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = onDismiss) { Text("Dismiss", color = Danger) }
    }
}

/** Nexbase sync status (Rooted mode). */
@Composable
fun NexbaseSyncPill(state: NexbaseSyncState) {
    val (label, color) = when (state) {
        is NexbaseSyncState.Idle -> "nexbase idle" to TextMuted
        is NexbaseSyncState.Running -> "nexbase syncing…" to OrangeGlow
        is NexbaseSyncState.OkAt -> {
            val at = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(state.time))
            "nexbase synced · ${state.networks} nets · ${state.alerts} alerts · $at" to Ok
        }
        is NexbaseSyncState.Failed -> "nexbase sync failed" to Danger
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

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
        icon = { Icon(Icons.Filled.Warning, null, tint = Orange) },
        title = { Text(title) },
        text = { Text(message, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) { Text(confirmLabel, color = Orange) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    )
}

@Composable
fun VerticalSpace(height: androidx.compose.ui.unit.Dp) = Spacer(Modifier.height(height))
