package com.cypher.nexflock.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.Catalog
import com.cypher.nexflock.ui.components.MonoText
import com.cypher.nexflock.ui.components.SectionCard

@Composable
fun CatalogScreen(catalog: Catalog) {
    Column(Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard(title = "Catalog") {
            Text("Version",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            MonoText(catalog.version)
            Spacer(Modifier.height(4.dp))
            Text("Hash",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            MonoText(catalog.hash)
            Spacer(Modifier.height(8.dp))
            Text(
                "Sources: " + catalog.sources.joinToString("; ") + ".",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionCard(title = "Signatures (${catalog.rules.size})") {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(catalog.rules, key = { it.id }) { rule ->
                    RuleRow(rule)
                }
            }
        }
    }
}

@Composable
private fun RuleRow(rule: Catalog.Rule) {
    Column {
        Text(rule.label, style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface)
        MonoText("${rule.strength} · ${rule.id}",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        Text(rule.explain,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
