package com.cypher.nexflock.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.Catalog
import com.cypher.nexflock.ui.components.SectionCard
import com.cypher.nexflock.ui.components.StrengthTag
import com.cypher.nexflock.ui.components.VerticalSpace
import com.cypher.nexflock.ui.components.categoryIcon
import com.cypher.nexflock.ui.theme.Orange
import com.cypher.nexflock.ui.theme.TextMuted

/** Plain-language guide: what each thing is, how sure the app is, and its limits. */
@Composable
fun LearnScreen(catalog: Catalog) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(catalog.categories, key = { it.id }) { category ->
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(categoryIcon(category.id), null, tint = Orange, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(category.title, style = MaterialTheme.typography.titleMedium)
                }
                VerticalSpace(8.dp)
                Text(category.what, style = MaterialTheme.typography.bodyMedium)
                VerticalSpace(6.dp)
                Text(category.not, style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
        }
        item {
            SectionCard("How sure is it?") {
                for ((word, meaning) in listOf(
                    "Strong" to "A signature that is specific to this kind of equipment.",
                    "Likely" to "A good match, such as the maker's hardware address. It beeps.",
                    "Possible" to "A weak hint that ordinary devices also match. Shown, never beeps.",
                )) {
                    VerticalSpace(6.dp)
                    StrengthTag(word)
                    VerticalSpace(4.dp)
                    Text(meaning, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            SectionCard("What it cannot do") {
                for (limit in listOf(
                    "It cannot hear police voice radio. That needs different hardware.",
                    "Equipment that is switched off or not transmitting cannot be found.",
                    "\"Nothing found\" does not mean nothing is there.",
                    "It only listens. It never connects to or interferes with anything.",
                )) {
                    Text("• $limit", style = MaterialTheme.typography.bodySmall)
                    VerticalSpace(4.dp)
                }
            }
        }
    }
}
