package com.cypher.nexflock.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.ui.components.DetectionRow
import com.cypher.nexflock.ui.state.Detection
import com.cypher.nexflock.ui.state.DetectionFilter
import com.cypher.nexflock.ui.state.UiState
import com.cypher.nexflock.ui.state.distanceLabel
import com.cypher.nexflock.ui.state.feed
import com.cypher.nexflock.ui.theme.Orange
import com.cypher.nexflock.ui.theme.TextMuted

/** Everything found in this scan (or the past run being viewed), newest first. */
@Composable
fun DetectionsScreen(
    state: UiState,
    onFilterChange: (DetectionFilter) -> Unit,
    onOpenDetail: (Detection) -> Unit,
) {
    val list = state.feed()
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (f in DetectionFilter.entries) {
                FilterChip(
                    selected = state.filter == f,
                    onClick = { onFilterChange(f) },
                    label = { Text(f.name, maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Orange.copy(alpha = 0.2f),
                        selectedLabelColor = Orange),
                )
            }
        }
        Text("${list.size} of ${state.detections.size}",
            style = MaterialTheme.typography.labelSmall, color = TextMuted)
        if (list.isEmpty()) {
            Text("Nothing here yet.", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { it.key }) { det ->
                    DetectionRow(det, det.key in state.following, state.distanceLabel(det)) {
                        onOpenDetail(det)
                    }
                }
            }
        }
    }
}
