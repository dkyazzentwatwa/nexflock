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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.ui.components.EvidenceBadge
import com.cypher.nexflock.ui.components.FamilyBadge
import com.cypher.nexflock.ui.components.MonoText
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.DetectionFilter
import com.cypher.nexflock.ui.state.UiState
import com.cypher.nexflock.ui.state.feed
import com.cypher.nexflock.ui.theme.Amber

@Composable
fun DetectionsScreen(
    state: UiState,
    onFilterChange: (DetectionFilter) -> Unit,
    onOpenDetail: (Detection) -> Unit,
) {
    val list = state.feed()
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 7 filter chips — the DetectionFilter enum, one per member. Wrap in
        // a horizontally-scrollable Row so all 7 fit on the Nexus 5's
        // narrow viewport regardless of orientation.
        Text("Filter", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (f in DetectionFilter.entries) {
                FilterChip(
                    selected = state.filter == f,
                    onClick = { onFilterChange(f) },
                    label = {
                        Text(f.name.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1)
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Amber.copy(alpha = 0.2f),
                        selectedLabelColor = Amber,
                    ),
                )
            }
        }
        Row {
            Text("${list.size} of ${state.detections.size}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (list.isEmpty()) {
            Text("Nothing matches this filter.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { "${it.mac}|${it.protocol}|${it.family}" }) { det ->
                    DetectionRow(det, onClick = { onOpenDetail(det) })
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
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FamilyBadge(det.family, det.candidate)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (det.ssid.isNotEmpty()) det.ssid
                    else if (det.name.isNotEmpty()) det.name
                    else "(no name)",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
                Spacer(Modifier.width(8.dp))
                Text("hits ${det.hits}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(4.dp))
            MonoText(det.mac,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                EvidenceBadge(det.evidence, det.confidenceLabel)
                Spacer(Modifier.width(8.dp))
                Text("${det.rssi} dBm · ${
                    if (det.protocol.contains("wifi")) "ch ${det.channel}" else "BLE"
                }",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
