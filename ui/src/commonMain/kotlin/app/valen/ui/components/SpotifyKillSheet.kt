/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.valen.core.PlaybackCoordinator
import app.valen.core.ProviderId
import app.valen.ui.LocalAppScope
import app.valen.ui.SystemBack
import app.valen.ui.menu.PouredPanel
import app.valen.ui.menu.PouredSheet
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.launch

internal const val SPOTIFY_KILL_COPY =
    "killing spotify will save resources, it wont log you out of your account or do anything destructive. you'll keep your playlists and other data, and you can revive it later. just not the playback so no frii spotify :("

@Stable
class SpotifyKillSheetState {
    var open by mutableStateOf(false)
        private set
    var key by mutableIntStateOf(0)
        private set

    fun show() {
        key++
        open = true
    }

    fun close() {
        open = false
    }
}

val LocalSpotifyKillSheet = staticCompositionLocalOf { SpotifyKillSheetState() }

/**
 * Confirmation popout for killing Spotify's background browser. Mounted as a sibling under
 * `LocalBackdrop` in `ValenApp` so glass never stacks inside glass. Unmounted completely when
 * closed so no resting glass drop ever remains on screen.
 */
@Composable
fun SpotifyKillSheetHost(
    coordinator: PlaybackCoordinator,
    compact: Boolean,
    modifier: Modifier = Modifier,
    start: Dp = 0.dp,
    bottom: Dp = 0.dp,
) {
    val sheet = LocalSpotifyKillSheet.current
    val scope = LocalAppScope.current
    var mounted by remember { mutableStateOf(sheet.open) }
    LaunchedEffect(sheet.open) {
        if (sheet.open) mounted = true
    }
    if (!mounted) return

    val dismiss = { sheet.close() }
    val gone = { if (!sheet.open) mounted = false }
    val confirmKill = {
        sheet.close()
        scope.launch { coordinator.killProvider(ProviderId.SPOTIFY) }
        Unit
    }
    SystemBack(enabled = sheet.open) { dismiss() }

    Box(modifier = modifier) {
        if (compact) {
            PouredSheet(
                key = sheet.key,
                open = sheet.open,
                onDismiss = dismiss,
                onGone = gone,
                closeLabel = "Cancel",
            ) {
                SpotifyKillContent(onCancel = dismiss, onConfirm = confirmKill)
            }
        } else {
            PouredPanel(
                key = sheet.key,
                open = sheet.open,
                anchor = null,
                alignEnd = false,
                sweepKey = sheet.key,
                start = start,
                bottom = bottom,
                onDismiss = dismiss,
                onGone = gone,
                width = 396.dp,
                closeLabel = "Cancel",
                scrim = true,
            ) {
                SpotifyKillContent(onCancel = dismiss, onConfirm = confirmKill)
            }
        }
    }
}

@Composable
private fun SpotifyKillContent(
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step4),
        modifier = Modifier
            .fillMaxWidth()
            .padding(Space.step6),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "Kill Spotify?",
                style = MaterialTheme.typography.headlineSmall,
                color = ValenColors.Text,
                modifier = Modifier.weight(1f),
            )
            IconTap(
                icon = Icons.Rounded.Close,
                label = "Close",
                onClick = onCancel,
                tint = ValenColors.Text3,
            )
        }

        Text(
            text = SPOTIFY_KILL_COPY,
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
            color = ValenColors.Text2,
        )

        Spacer(Modifier.height(Space.step1))

        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.step2, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            QuietButton(
                label = "Cancel",
                onClick = onCancel,
            )
            DangerButton(
                label = "Ew, kill it",
                onClick = onConfirm,
            )
        }
    }
}
