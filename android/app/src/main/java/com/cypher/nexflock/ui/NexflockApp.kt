package com.cypher.nexflock.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cypher.nexflock.NexflockViewModel
import com.cypher.nexflock.ui.screens.CatalogScreen
import com.cypher.nexflock.ui.screens.DetailScreen
import com.cypher.nexflock.ui.screens.DetectionsScreen
import com.cypher.nexflock.ui.screens.ExportScreen
import com.cypher.nexflock.ui.screens.LiveScreen
import com.cypher.nexflock.ui.screens.MapScreen
import com.cypher.nexflock.ui.screens.SessionsScreen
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
        Box(Modifier.fillMaxSize().padding(padding)) {
            Surface(Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background) {
                when (state.destination) {
                    Destination.LIVE -> LiveScreen(
                        state = state,
                        onStart = { vm.startDetect() },
                        onPark = vm::startPark,
                        onStop = vm::stopDetect,
                        onPreflight = vm::runPreflight,
                        onDismissError = vm::dismissError,
                        onOpenDetail = vm::openDetail,
                    )
                    Destination.DETECTIONS -> DetectionsScreen(
                        state = state,
                        onFilterChange = vm::setFilter,
                        onOpenDetail = vm::openDetail,
                    )
                    Destination.MAP -> MapScreen(state)
                    Destination.SESSIONS -> SessionsScreen(
                        state = state,
                        onView = vm::viewSession,
                        onDelete = vm::deleteSession,
                        onCloseViewing = vm::closeSession,
                        onResync = vm::resyncToNexbase,
                    )
                    Destination.CATALOG -> CatalogScreen(vm.catalog)
                    Destination.EXPORT -> ExportScreen(
                        state = state,
                        onKml = vm::exportKml,
                        onGpx = vm::exportGpx,
                        onJsonl = vm::exportJsonl,
                        onCsv = vm::exportCsv,
                        onPcap = vm::exportPcap,
                        onResync = vm::resyncToNexbase,
                        onDismiss = vm::dismissExport,
                    )
                }
            }
            // Detail overlay — sits on top of any screen, reached by tapping
            // a Detection row anywhere. BackHandler in DetailScreen closes.
            state.selectedDetection?.let { det ->
                DetailScreen(det, onClose = vm::closeDetail)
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
