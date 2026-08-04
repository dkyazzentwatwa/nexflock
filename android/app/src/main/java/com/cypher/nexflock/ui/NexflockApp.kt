package com.cypher.nexflock.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List as ListIcon
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cypher.nexflock.NexflockViewModel
import com.cypher.nexflock.ui.screens.LiveScreen
import com.cypher.nexflock.ui.state.Destination

@Composable
fun NexflockApp(vm: NexflockViewModel) {
    val state by vm.uiState.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                // Nav labels stay ≤7 chars so they fit one line on the
                // Nexus 5 (6-tab bar is tight). "Sessions" → "Runs";
                // "Catalog" → "Sigs" (short for signatures).
                Tab(state.destination, Destination.LIVE, Icons.Filled.Sensors,
                    "Live", vm::setDestination)
                Tab(state.destination, Destination.DETECTIONS, Icons.AutoMirrored.Filled.ListIcon,
                    "Feed", vm::setDestination)
                Tab(state.destination, Destination.MAP, Icons.Filled.Map,
                    "Map", vm::setDestination)
                Tab(state.destination, Destination.SESSIONS, Icons.Filled.Folder,
                    "Runs", vm::setDestination)
                Tab(state.destination, Destination.CATALOG, Icons.Filled.Fingerprint,
                    "Sigs", vm::setDestination)
                Tab(state.destination, Destination.EXPORT, Icons.Filled.IosShare,
                    "Export", vm::setDestination)
            }
        },
    ) { padding: PaddingValues ->
        Surface(Modifier.padding(padding), color = MaterialTheme.colorScheme.background) {
            when (state.destination) {
                Destination.LIVE -> LiveScreen(
                    state = state,
                    onStart = vm::startDetect,
                    onPark = vm::startPark,
                    onStop = vm::stopDetect,
                    onPreflight = vm::runPreflight,
                    onDismissError = vm::dismissError,
                    onOpenDetail = { /* Detail screen lands in Phase 6 */ },
                )
                Destination.DETECTIONS -> PlaceholderScreen("Detections list · Phase 6")
                Destination.MAP -> PlaceholderScreen("Offline map · Phase 6")
                Destination.SESSIONS -> PlaceholderScreen("Session history · Phase 6")
                Destination.CATALOG -> PlaceholderScreen(
                    "Signature catalog · ${state.catalogVersion}\nhash: ${state.catalogHash}")
                Destination.EXPORT -> PlaceholderScreen("Exports · Phase 6")
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Tab(
    current: Destination, target: Destination, icon: ImageVector, label: String,
    onSelect: (Destination) -> Unit,
) {
    NavigationBarItem(
        selected = current == target,
        onClick = { onSelect(target) },
        icon = { Icon(icon, contentDescription = label) },
        label = { Text(label, maxLines = 1, softWrap = false) },
    )
}

@Composable
private fun PlaceholderScreen(text: String) {
    Surface(Modifier.padding(24.dp), color = MaterialTheme.colorScheme.background) {
        Text(text, style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

