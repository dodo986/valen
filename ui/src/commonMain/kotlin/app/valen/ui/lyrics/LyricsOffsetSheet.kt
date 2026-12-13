/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.valen.core.PlaybackCoordinator
import app.valen.core.Track
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.theme.Space
import app.valen.ui.theme.TrackType
import app.valen.ui.theme.ValenColors
import kotlin.math.roundToLong

/**
 * Live lyrics timing offset editor: ±50 ms nudges, 10 ms-snapped ±10 s slider, and Undo.
 */
@Composable
fun LyricsOffsetSheet(
    track: Track,
    coordinator: PlaybackCoordinator,
    onClose: () -> Unit,
) {
    val initial = remember(track.key) { coordinator.lyricsOffsetFor(track) }
    var current by remember(track.key) { mutableLongStateOf(initial) }

    fun apply(ms: Long) {
        val snapped = ((ms / 10.0).roundToLong() * 10L).coerceIn(-10_000L, 10_000L)
        current = snapped
        coordinator.setLyricsOffset(track, snapped)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Space.step5),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Lyrics timing", style = MaterialTheme.typography.titleMedium, color = ValenColors.Text)
        Spacer(Modifier.height(Space.step1))
        Text(track.title, style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
        Spacer(Modifier.height(Space.step5))
        Text(
            text = "${if (current > 0) "+" else ""}$current ms",
            style = TrackType.headline.copy(fontFeatureSettings = "tnum"),
            color = ValenColors.Text,
        )
        Spacer(Modifier.height(Space.step4))
        Slider(
            value = current.toFloat(),
            onValueChange = { apply(it.toLong()) },
            valueRange = -10_000f..10_000f,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Space.step3))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.step2)) {
            QuietButton(label = "−50 ms", small = true, onClick = { apply(current - 50L) })
            QuietButton(label = "Reset", small = true, enabled = current != 0L, onClick = { apply(0L) })
            QuietButton(label = "+50 ms", small = true, onClick = { apply(current + 50L) })
        }
        Spacer(Modifier.height(Space.step5))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.step3)) {
            if (current != initial) {
                QuietButton(label = "Undo", onClick = { apply(initial) })
            }
            PrimaryButton(label = "Done", onClick = onClose)
        }
    }
}
