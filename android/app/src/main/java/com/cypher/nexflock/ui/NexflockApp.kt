package com.cypher.nexflock.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List as ListIcon
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cypher.nexflock.NexflockViewModel
import com.cypher.nexflock.ui.components.Wordmark
import com.cypher.nexflock.ui.screens.CatalogScreen
import com.cypher.nexflock.ui.screens.DetailScreen
import com.cypher.nexflock.ui.screens.DetectionsScreen
import com.cypher.nexflock.ui.screens.ExportScreen
import com.cypher.nexflock.ui.screens.IntroScreen
import com.cypher.nexflock.ui.screens.LearnScreen
import com.cypher.nexflock.ui.screens.MoreScreen
import com.cypher.nexflock.ui.screens.RadarScreen
import com.cypher.nexflock.ui.screens.SessionsScreen
import com.cypher.nexflock.ui.screens.SettingsScreen
import com.cypher.nexflock.ui.screens.morePageTitle
import com.cypher.nexflock.ui.state.Destination
import com.cypher.nexflock.ui.state.MorePage
import com.cypher.nexflock.ui.state.distanceLabel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NexflockApp(vm: NexflockViewModel) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    val page = state.morePage.takeIf { state.destination == Destination.MORE }

    BackHandler(enabled = page != null) { vm.openMorePage(null) }

    // Sensors stop reporting with the screen off, so hold it on while scanning.
    val view = LocalView.current
    DisposableEffect(state.running) {
        view.keepScreenOn = state.running
        onDispose { view.keepScreenOn = false }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Wordmark(page?.let(::morePageTitle) ?: "nexflock", state.statusLine)
                    },
                    navigationIcon = {
                        if (page != null) IconButton(onClick = { vm.openMorePage(null) }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background),
                )
            },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    Tab(state.destination, Destination.RADAR, Icons.Filled.Radar,
                        "Radar", vm::setDestination)
                    Tab(state.destination, Destination.FEED, Icons.AutoMirrored.Filled.ListIcon,
                        "Feed", vm::setDestination)
                    Tab(state.destination, Destination.LEARN, Icons.AutoMirrored.Filled.MenuBook,
                        "Learn", vm::setDestination)
                    Tab(state.destination, Destination.MORE, Icons.Filled.Menu,
                        "More", vm::setDestination)
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (state.destination) {
                    Destination.RADAR -> RadarScreen(
                        state = state,
                        onStart = { vm.startDetect() },
                        onStop = vm::stopDetect,
                        onToggleMute = vm::toggleMute,
                        onToggleNorthUp = vm::toggleNorthUp,
                        onStopHoming = vm::stopHoming,
                        onDismissError = vm::dismissError,
                        onOpenDetail = vm::openDetail,
                    )
                    Destination.FEED -> DetectionsScreen(
                        state = state,
                        onFilterChange = vm::setFilter,
                        onOpenDetail = vm::openDetail,
                    )
                    Destination.LEARN -> LearnScreen(vm.catalog)
                    Destination.MORE -> when (page) {
                        null -> MoreScreen(onOpen = vm::openMorePage)
                        MorePage.RUNS -> SessionsScreen(
                            state = state,
                            onView = vm::viewSession,
                            onDelete = vm::deleteSession,
                            onCloseViewing = vm::closeSession,
                            onResync = vm::resyncToNexbase,
                        )
                        MorePage.EXPORT -> ExportScreen(
                            state = state,
                            onKml = vm::exportKml,
                            onGpx = vm::exportGpx,
                            onJsonl = vm::exportJsonl,
                            onCsv = vm::exportCsv,
                            onPcap = vm::exportPcap,
                            onResync = vm::resyncToNexbase,
                            onDismiss = vm::dismissExport,
                        )
                        MorePage.SETTINGS -> SettingsScreen(
                            state = state,
                            onMode = vm::setMode,
                            onParkChannel = vm::setParkChannel,
                            onPreflight = vm::runPreflight,
                        )
                        MorePage.SIGNATURES -> CatalogScreen(vm.catalog)
                    }
                }
            }
        }
        // Detail overlay: reached by tapping a row anywhere, closed with Back.
        state.selectedDetection?.let { selected ->
            // Follow the live record so signal and distance keep updating.
            val det = state.detections.firstOrNull { it.key == selected.key } ?: selected
            DetailScreen(det, vm.catalog, state.distanceLabel(det),
                onHomeIn = if (state.running) ({ vm.homeIn(det.key) }) else null,
                onClose = vm::closeDetail)
        }
        if (state.showIntro) IntroScreen(state.rootAvailable, onDone = vm::finishIntro)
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
        colors = NavigationBarItemDefaults.colors(
            indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
            selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    )
}
