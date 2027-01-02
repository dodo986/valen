/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.valen.core.PlaybackCoordinator
import app.valen.core.PodcastDetector
import app.valen.core.Track
import app.valen.ui.LocalAppScope
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import app.valen.ui.util.formatTime
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Compact podcast control strip for Now Playing: skip-back/forward intervals, per-show speed
 * selector, voice boost & trim silence toggles, and timestamped episode bookmarks.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PodcastControlsBar(
    coordinator: PlaybackCoordinator,
    track: Track,
    positionMs: () -> Long,
    modifier: Modifier = Modifier,
) {
    val scope = LocalAppScope.current
    val settings by coordinator.settings.collectAsState()
    val prefs = settings.podcasts
    if (!PodcastDetector.isPodcast(track, prefs)) return

    val currentSpeed = prefs.speedFor(track)
    val bookmarks = prefs.bookmarks[track.key].orEmpty()
    var speedPickerOpen by remember(track.key) { mutableStateOf(false) }
    var bookmarksOpen by remember(track.key) { mutableStateOf(false) }

    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = modifier
            .fillMaxWidth()
            .clip(Radii.cardShape)
            .background(ValenColors.Fill)
            .padding(horizontal = Space.step3, vertical = Space.step2),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            verticalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier.fillMaxWidth(),
        ) {
            PodcastPill(
                label = "-${prefs.skipBackSec}s",
                icon = Icons.Rounded.FastRewind,
                tabular = true,
                onClick = { coordinator.skipBySeconds(-prefs.skipBackSec) },
            )
            PodcastPill(
                label = "+${prefs.skipForwardSec}s",
                icon = Icons.Rounded.FastForward,
                tabular = true,
                onClick = { coordinator.skipBySeconds(prefs.skipForwardSec) },
            )
            PodcastPill(
                label = formatPodcastSpeed(currentSpeed),
                active = abs(currentSpeed - 1f) > 0.01f || speedPickerOpen,
                tabular = true,
                onClick = { speedPickerOpen = !speedPickerOpen },
            )
            PodcastPill(
                label = "Voice boost",
                icon = Icons.Rounded.RecordVoiceOver,
                active = prefs.voiceBoost,
                onClick = { coordinator.setPodcasts { it.copy(voiceBoost = !it.voiceBoost) } },
            )
            PodcastPill(
                label = "Trim silence",
                icon = Icons.Rounded.GraphicEq,
                active = prefs.trimSilence,
                onClick = { coordinator.setPodcasts { it.copy(trimSilence = !it.trimSilence) } },
            )
            PodcastPill(
                label = "Bookmark",
                icon = Icons.Rounded.BookmarkAdd,
                onClick = { coordinator.addPodcastBookmark(track, positionMs()) },
            )
            if (bookmarks.isNotEmpty()) {
                PodcastPill(
                    label = "${bookmarks.size}",
                    icon = Icons.Rounded.Bookmarks,
                    active = bookmarksOpen,
                    tabular = true,
                    onClick = { bookmarksOpen = !bookmarksOpen },
                )
            }
        }

        AnimatedVisibility(
            visible = speedPickerOpen,
            enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
            exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                verticalArrangement = Arrangement.spacedBy(Space.step1),
                modifier = Modifier.fillMaxWidth().padding(top = Space.step1),
            ) {
                PodcastDetector.SPEED_PRESETS.forEach { preset ->
                    val chosen = abs(currentSpeed - preset) < 0.02f
                    PodcastPill(
                        label = formatPodcastSpeed(preset),
                        active = chosen,
                        tabular = true,
                        onClick = {
                            coordinator.setPodcastSpeed(track, preset)
                            speedPickerOpen = false
                        },
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = bookmarksOpen && bookmarks.isNotEmpty(),
            enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
            exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.step1),
                modifier = Modifier.fillMaxWidth().padding(top = Space.step1),
            ) {
                bookmarks.forEach { bm ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 40.dp)
                            .tap(
                                onClick = { scope.launch { runCatching { coordinator.seek(bm.positionMs) } } },
                                shape = Radii.rowShape,
                                rest = ValenColors.Surface,
                            )
                            .padding(start = Space.step3, end = Space.step1),
                    ) {
                        Text(
                            text = formatTime(bm.positionMs),
                            style = timeStyle(),
                            color = ValenColors.Primary,
                        )
                        Text(
                            text = bm.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = ValenColors.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconTap(
                            icon = Icons.Rounded.Close,
                            label = "Remove bookmark",
                            onClick = { coordinator.removePodcastBookmark(track, bm.id) },
                            tint = ValenColors.Text3,
                            iconSize = 16.dp,
                            size = 34.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PodcastPill(
    label: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    active: Boolean = false,
    tabular: Boolean = false,
) {
    val bg = if (active) ValenColors.Primary else ValenColors.Surface2
    val ink = if (active) ValenColors.OnPrimary else ValenColors.Text
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step1),
        modifier = Modifier
            .heightIn(min = 36.dp)
            .tap(onClick = onClick, shape = Radii.pillShape, rest = bg)
            .padding(horizontal = Space.step3, vertical = 6.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = ink,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = label,
            style = if (tabular) timeStyle() else MaterialTheme.typography.labelMedium,
            color = ink,
            maxLines = 1,
        )
    }
}

private fun formatPodcastSpeed(speed: Float): String {
    val hundredths = (speed * 100f).toInt()
    return when {
        hundredths % 100 == 0 -> "${hundredths / 100}.0×"
        hundredths % 10 == 0 -> "${hundredths / 100}.${(hundredths / 10) % 10}×"
        else -> "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}×"
    }
}
