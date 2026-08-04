package com.cypher.nexflock.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.ui.components.EvidenceBadge
import com.cypher.nexflock.ui.components.FamilyBadge
import com.cypher.nexflock.ui.components.MonoText
import com.cypher.nexflock.ui.components.SectionCard
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.Oui
import com.cypher.nexflock.ui.theme.CandidatePurple

/** Tap-only leaf overlay — shows full evidence for one Detection. */
@Composable
fun DetailScreen(det: Detection, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize()
        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.95f))
        .clickable(onClick = onClose)) {
        Column(
            Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(title = null) {
                // Header — family, name/ssid, tap to close hint.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FamilyBadge(det.family, det.candidate)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (det.ssid.isNotEmpty()) det.ssid
                        else if (det.name.isNotEmpty()) det.name
                        else "(no name)",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                Spacer(Modifier.height(4.dp))
                EvidenceBadge(det.evidence, det.confidenceLabel)
                Spacer(Modifier.height(12.dp))
                Field("MAC", det.mac, mono = true)
                Field("OUI", "${det.oui}${Oui.vendor(det.mac)?.let { " · $it" } ?: ""}")
                Field("Protocol", det.protocol)
                Field("Family", det.family.ifEmpty { "(unknown)" })
                if (det.protocol.contains("wifi")) {
                    Field("Channel", "${det.channel}")
                    Field("Frequency", "${det.frequency} MHz")
                    if (det.ssid.isNotEmpty()) Field("SSID", det.ssid)
                }
                Field("Signal", "${det.rssi} dBm")
                Field("Method", det.method, mono = true)
                Field("Signature ids", det.signatureIds, mono = true)
                Field("Confidence",
                    "${det.confidence} · ${det.confidenceLabel} · ${det.evidence}")
                if (det.candidate) Field(
                    "Status",
                    "CANDIDATE — investigate, do not act on this alone",
                    valueColor = CandidatePurple)
                Field("Hits", "${det.hits}")
                if (det.protocol.contains("bluetooth")) {
                    if (det.name.isNotEmpty()) Field("BLE name", det.name)
                    if (det.manufacturer.isNotEmpty()) Field(
                        "Manufacturer bytes", det.manufacturer, mono = true)
                    if (det.serviceUuids.isNotEmpty()) Field(
                        "Service UUIDs", det.serviceUuids, mono = true)
                }
                if (det.lat != null && det.lon != null) {
                    Field("Location", "%.5f, %.5f (±%.0f m)".format(
                        det.lat, det.lon, det.accuracy ?: -1f))
                } else {
                    Field("Location", "no fix at receipt time")
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onClose,
                    modifier = Modifier.fillMaxWidth()) { Text("Close") }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String,
                   mono: Boolean = false,
                   valueColor: androidx.compose.ui.graphics.Color =
                       MaterialTheme.colorScheme.onSurface) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (mono) MonoText(value, color = valueColor)
        else Text(value, style = MaterialTheme.typography.bodyMedium,
                    color = valueColor)
    }
}
