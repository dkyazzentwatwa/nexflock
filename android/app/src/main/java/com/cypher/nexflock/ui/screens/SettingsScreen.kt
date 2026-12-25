package com.cypher.nexflock.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.R
import com.cypher.nexflock.ui.components.MonoText
import com.cypher.nexflock.ui.components.SectionCard
import com.cypher.nexflock.ui.components.VerticalSpace
import com.cypher.nexflock.ui.state.AppMode
import com.cypher.nexflock.ui.state.UiState
import com.cypher.nexflock.ui.theme.Danger
import com.cypher.nexflock.ui.theme.Ok
import com.cypher.nexflock.ui.theme.TextMuted

@Composable
fun SettingsScreen(
    state: UiState,
    onMode: (AppMode) -> Unit,
    onParkChannel: (Int?) -> Unit,
    onPreflight: () -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionCard("Mode") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((mode, name) in listOf(
                    AppMode.STANDARD to "Standard", AppMode.ROOTED to "Rooted")) {
                    FilterChip(
                        selected = state.mode == mode,
                        enabled = !state.running,
                        onClick = { onMode(mode) },
                        label = { Text(name, maxLines = 1) },
                    )
                }
            }
            Text(
                if (state.mode == AppMode.ROOTED)
                    "NetHunter monitor mode: hears more Wi-Fi, saves packet captures and " +
                        "feeds nexbase. Turns this phone's Wi-Fi off while scanning."
                else "Works on any Android phone. Bluetooth, plus the Wi-Fi networks " +
                    "Android can see.",
                style = MaterialTheme.typography.bodySmall)
            if (!state.rootAvailable) {
                Text("No root found on this phone.",
                    style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
        }
        if (state.mode == AppMode.ROOTED) SectionCard("Wi-Fi channels") {
            Text("Hop across 1, 6 and 11, or stay on one.",
                style = MaterialTheme.typography.bodySmall, color = TextMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (channel in listOf(null, 1, 6, 11)) {
                    FilterChip(
                        selected = state.parkChannel == channel,
                        enabled = !state.running,
                        onClick = { onParkChannel(channel) },
                        label = { Text(channel?.let { "ch $it" } ?: "Hop", maxLines = 1) },
                    )
                }
            }
        }
        if (state.mode == AppMode.ROOTED) SectionCard("Device check") {
            OutlinedButton(onClick = onPreflight, enabled = !state.busy && !state.running,
                modifier = Modifier.fillMaxWidth()) { Text("Run preflight") }
            for (check in state.checks) {
                VerticalSpace(6.dp)
                Text("${if (check.ok) "OK" else "Failed"}  ${check.name}",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (check.ok) Ok else Danger)
                if (check.detail.isNotEmpty()) MonoText(check.detail, color = TextMuted)
            }
        }
        SectionCard("Use it responsibly") {
            Text(stringResource(R.string.authorized_warning),
                style = MaterialTheme.typography.bodySmall)
        }
        MonoText("${state.catalogVersion} · ${state.catalogHash}", color = TextMuted)
    }
}
