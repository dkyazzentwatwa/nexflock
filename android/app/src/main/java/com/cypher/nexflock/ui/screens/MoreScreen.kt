package com.cypher.nexflock.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.ui.components.SectionCard
import com.cypher.nexflock.ui.state.MorePage
import com.cypher.nexflock.ui.theme.TextMuted

fun morePageTitle(page: MorePage): String = when (page) {
    MorePage.RUNS -> "Past runs"
    MorePage.EXPORT -> "Export"
    MorePage.SETTINGS -> "Settings"
    MorePage.SIGNATURES -> "Signatures"
}

@Composable
fun MoreScreen(onOpen: (MorePage) -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for ((page, about) in listOf(
            MorePage.RUNS to "Scans you have saved",
            MorePage.EXPORT to "Save or share what you found",
            MorePage.SETTINGS to "Standard or Rooted, sound, permissions",
            MorePage.SIGNATURES to "Every rule the app matches, and its sources",
        )) {
            SectionCard(onClick = { onOpen(page) }) {
                Text(morePageTitle(page), style = MaterialTheme.typography.titleMedium)
                Text(about, style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
        }
    }
}
