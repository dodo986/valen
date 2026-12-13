/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.menu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import app.valen.core.PlaybackCoordinator
import app.valen.core.Track
import app.valen.core.TrackInfo
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors

/**
 * Displays aggregated keyless song facts, credits, album editorial notes, and external links.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreditsSheet(
    track: Track,
    coordinator: PlaybackCoordinator,
    onClose: () -> Unit,
) {
    val info by produceState<TrackInfo?>(initialValue = null, track.key) {
        value = coordinator.trackInfo?.infoFor(track)
    }
    val uriHandler = LocalUriHandler.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Space.step2),
    ) {
        Text(track.title, style = MaterialTheme.typography.titleLarge, color = ValenColors.Text)
        Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = ValenColors.Text2)
        Spacer(Modifier.height(Space.step5))

        val loaded = info
        if (loaded == null) {
            Text(
                if (coordinator.trackInfo == null) "Credits are not available here." else "Looking up credits and notes…",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
            )
        } else {
            loaded.about?.let {
                Text("About", style = MaterialTheme.typography.titleSmall, color = ValenColors.Text)
                Spacer(Modifier.height(Space.step1))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = ValenColors.Text2)
                Spacer(Modifier.height(Space.step4))
            }
            loaded.albumNote?.let {
                Text("Album notes", style = MaterialTheme.typography.titleSmall, color = ValenColors.Text)
                Spacer(Modifier.height(Space.step1))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = ValenColors.Text2)
                Spacer(Modifier.height(Space.step4))
            }
            if (loaded.writers.isNotEmpty()) CreditRow("Written by", loaded.writers.joinToString(", "))
            if (loaded.producers.isNotEmpty()) CreditRow("Produced by", loaded.producers.joinToString(", "))
            loaded.label?.let { CreditRow("Label", it) }
            loaded.releaseDate?.let { CreditRow("Released", it) }
            if (loaded.genres.isNotEmpty()) CreditRow("Genres", loaded.genres.joinToString(" · "))

            if (loaded.links.isNotEmpty()) {
                Spacer(Modifier.height(Space.step4))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                    verticalArrangement = Arrangement.spacedBy(Space.step2),
                ) {
                    loaded.links.forEach { link ->
                        QuietButton(label = link.label, small = true, onClick = { uriHandler.openUri(link.url) })
                    }
                }
            }
        }

        Spacer(Modifier.height(Space.step5))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            PrimaryButton(label = "Close", onClick = onClose)
        }
    }
}

@Composable
private fun CreditRow(label: String, value: String) {
    Column(Modifier.padding(bottom = Space.step3)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = ValenColors.Text3)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = ValenColors.Text)
    }
}
