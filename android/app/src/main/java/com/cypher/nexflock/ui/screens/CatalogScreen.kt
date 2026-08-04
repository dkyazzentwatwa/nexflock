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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.Catalog
import com.cypher.nexflock.ui.components.EvidenceBadge
import com.cypher.nexflock.ui.components.FamilyBadge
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
                "Data verbatim from flock-cube/src/catalog.cpp; scoring policy " +
                "ported from src/detector.cpp (processWifi + processBle, with " +
                "the Axon-always-candidate clobber preserved).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionCard(title = "Signatures (${catalog.entries.size})") {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(catalog.entries, key = { it.id }) { entry ->
                    EntryRow(entry)
                }
            }
        }
    }
}

@Composable
private fun EntryRow(entry: Catalog.Entry) {
    Column {
        androidx.compose.foundation.layout.Row(
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            FamilyBadge(entry.family, candidate = entry.tier == "candidate")
            Spacer(Modifier.padding(horizontal = 6.dp))
            MonoText(entry.id, color = MaterialTheme.colorScheme.onSurface)
        }
        Spacer(Modifier.height(4.dp))
        EvidenceBadge(evidence = entry.tier, confidenceLabel = "")
        Spacer(Modifier.height(2.dp))
        Text(entry.note,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
