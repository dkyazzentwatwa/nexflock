package com.cypher.nexflock.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cypher.nexflock.R
import com.cypher.nexflock.ui.components.SectionCard
import com.cypher.nexflock.ui.components.VerticalSpace
import com.cypher.nexflock.ui.components.Wordmark
import com.cypher.nexflock.ui.state.AppMode
import com.cypher.nexflock.ui.theme.TextMuted

/** Three cards shown once. The last one picks the mode on rooted phones. */
@Composable
fun IntroScreen(rootAvailable: Boolean, onDone: (AppMode) -> Unit) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val cards = listOf(
        "See what is watching" to
            "Cameras, police gear, drones, trackers and smart glasses often announce " +
            "themselves over Wi-Fi and Bluetooth. Press Start and nexflock listens for them.",
        "How sure is it?" to
            "Strong and Likely matches chirp. Possible matches are weak hints that show " +
            "quietly. Walk around and the radar shows where each signal was loudest. " +
            "Finding nothing does not mean nothing is there.",
        "Listen only" to stringResource(R.string.authorized_warning),
    )
    val last = page == cards.lastIndex

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding()
                .verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Wordmark("nexflock", "${page + 1} of ${cards.size}")
            VerticalSpace(24.dp)
            SectionCard {
                Text(cards[page].first, style = MaterialTheme.typography.headlineSmall)
                VerticalSpace(10.dp)
                Text(cards[page].second, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.weight(1f, fill = false))
            when {
                !last -> Button(onClick = { page++ }, modifier = Modifier.fillMaxWidth()) {
                    Text("Next")
                }
                rootAvailable -> {
                    Text("This phone looks rooted. Rooted mode needs NetHunter and will ask " +
                        "for root. You can change this later in Settings.",
                        style = MaterialTheme.typography.bodySmall, color = TextMuted)
                    Button(onClick = { onDone(AppMode.STANDARD) },
                        modifier = Modifier.fillMaxWidth()) { Text("Use Standard") }
                    OutlinedButton(onClick = { onDone(AppMode.ROOTED) },
                        modifier = Modifier.fillMaxWidth()) { Text("Use Rooted (NetHunter)") }
                }
                else -> Button(onClick = { onDone(AppMode.STANDARD) },
                    modifier = Modifier.fillMaxWidth()) { Text("Get started") }
            }
        }
    }
}
