package com.cypher.nexflock.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.Catalog
import com.cypher.nexflock.ui.components.MonoText
import com.cypher.nexflock.ui.components.SectionCard
import com.cypher.nexflock.ui.components.StrengthTag
import com.cypher.nexflock.ui.components.VerticalSpace
import com.cypher.nexflock.ui.components.categoryIcon
import com.cypher.nexflock.ui.components.categoryName
import com.cypher.nexflock.ui.components.strengthColor
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.Oui
import com.cypher.nexflock.ui.state.hasSignal
import com.cypher.nexflock.ui.theme.TextMuted

/** One target: what it is in plain words first, the radio evidence below. */
@Composable
fun DetailScreen(
    det: Detection, catalog: Catalog, distance: String?,
    onHomeIn: (() -> Unit)?,             // null when not scanning
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding()
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(categoryIcon(det.category), null,
                        tint = strengthColor(det.strength), modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(det.label.ifEmpty { categoryName(det.category) },
                            style = MaterialTheme.typography.titleLarge)
                        Text(categoryName(det.category),
                            style = MaterialTheme.typography.bodySmall, color = TextMuted)
                    }
                    StrengthTag(det.strength)
                }
                catalog.ruleFor(det.signatureIds)?.let { rule ->
                    VerticalSpace(10.dp)
                    Text(rule.explain, style = MaterialTheme.typography.bodyMedium)
                }
                distance?.let {
                    VerticalSpace(8.dp)
                    Text(if (it == "right here") "Right here" else "About $it from you",
                        style = MaterialTheme.typography.titleMedium)
                }
            }
            if (det.category == "drone") {
                SectionCard("What the drone reports") {
                    Field("Id", det.droneId ?: "not received yet")
                    Field("Drone position", position(det.droneLat, det.droneLon))
                    Field("Operator position", position(det.operatorLat, det.operatorLon))
                }
            }
            SectionCard("Radio details") {
                if (det.ssid.isNotEmpty()) Field("Network name", det.ssid)
                if (det.name.isNotEmpty()) Field("Bluetooth name", det.name)
                Field("Address", det.mac)
                Oui.vendor(det.mac)?.let { Field("Hardware maker", it) }
                Field("Heard over", if (det.protocol.contains("wifi"))
                    "Wi-Fi channel ${det.channel}" else "Bluetooth LE")
                Field("Signal now / loudest", if (det.hasSignal)
                    "${det.lastRssi} / ${det.rssi} dBm" else "not reported")
                Field("Times heard", "${det.hits}")
                Field(if (det.hasSignal) "Heard loudest at" else "First heard at",
                    position(det.lat, det.lon))
                Field("Matched rules", det.signatureIds)
                if (det.manufacturer.isNotEmpty()) Field("Manufacturer bytes", det.manufacturer)
                if (det.serviceUuids.isNotEmpty()) Field("Service UUIDs", det.serviceUuids)
            }
            if (!det.hasSignal) {
                Text("This phone's Rooted mode gives no signal strength for Wi-Fi, so " +
                    "homing in can't work on this one. Standard mode can.",
                    style = MaterialTheme.typography.bodySmall, color = TextMuted)
            } else onHomeIn?.let {
                Button(onClick = it, modifier = Modifier.fillMaxWidth()) { Text("Home in") }
            }
            OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Close") }
        }
    }
}

private fun position(lat: Double?, lon: Double?): String =
    if (lat != null && lon != null) "%.5f, %.5f".format(lat, lon) else "unknown"

@Composable
private fun Field(label: String, value: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = TextMuted)
        MonoText(value)
    }
}
