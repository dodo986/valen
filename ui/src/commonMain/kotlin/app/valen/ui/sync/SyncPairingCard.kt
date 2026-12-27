/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.sync

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.valen.core.PlaybackCoordinator
import app.valen.core.SyncConnectionState
import app.valen.core.SyncController
import app.valen.core.SyncOnboardingResult
import app.valen.core.SyncPairingOffer
import app.valen.core.SyncPlatform
import app.valen.ui.LocalAppScope
import app.valen.ui.components.LiquidWait
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.profile.CrtTv
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Reusable desktop QR code card shown in both Welcome (first-start pairing) and Settings → Sync.
 * Automatically manages the 5-minute ephemeral pairing offer lifecycle and rotates on expiry.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopQrPairingCard(
    sync: SyncController,
    coordinator: PlaybackCoordinator,
    modifier: Modifier = Modifier,
    autoStart: Boolean = true,
    onManualOpen: (() -> Unit)? = null,
) {
    val offer by sync.pairingOffer.collectAsState()
    val state by sync.state.collectAsState()
    val clipboard = LocalClipboardManager.current

    DisposableEffect(sync, autoStart) {
        if (autoStart && sync.pairingOffer.value == null) {
            sync.startPairingOffer()
        }
        onDispose {
            if (autoStart) sync.stopPairingOffer()
        }
    }

    var remainingSec by remember(offer?.expiresAtMs) {
        mutableLongStateOf(remainingSeconds(offer))
    }
    LaunchedEffect(offer?.expiresAtMs) {
        val target = offer ?: return@LaunchedEffect
        while (true) {
            val left = ((target.expiresAtMs - System.currentTimeMillis()) / 1_000L).coerceAtLeast(0L)
            remainingSec = left
            if (left <= 0L) {
                sync.startPairingOffer()
                break
            }
            delay(1_000L)
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.step4),
        modifier = modifier
            .fillMaxWidth()
            .clip(Radii.cardShape)
            .background(ValenColors.Surface)
            .border(1.dp, ValenColors.Hairline, Radii.cardShape)
            .padding(Space.step6),
    ) {
        val activeOffer = offer
        if (activeOffer == null) {
            LiquidWait(modifier = Modifier.size(28.dp), color = ValenColors.Primary)
            Text(
                text = "Preparing pairing code…",
                style = MaterialTheme.typography.bodyMedium,
                color = ValenColors.Text2,
            )
            QuietButton(label = "Show QR code", onClick = { sync.startPairingOffer() })
        } else {
            ValenQrCode(payload = activeOffer.code, size = 248.dp)

            if (activeOffer.hosts.isEmpty()) {
                Text(
                    text = "No Wi-Fi address found yet. Connect this computer to Wi-Fi and tap New code.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Danger,
                    textAlign = TextAlign.Center,
                )
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.step1)) {
                    Text(
                        text = "Scan from Valen on Android",
                        style = MaterialTheme.typography.titleMedium,
                        color = ValenColors.Text,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                    ) {
                        Icon(Icons.Rounded.Wifi, contentDescription = null, tint = ValenColors.Text3, modifier = Modifier.size(15.dp))
                        Text(
                            text = "${activeOffer.hosts.first()} · refreshes in ${formatCountdown(remainingSec)}",
                            style = timeStyle(),
                            color = ValenColors.Text3,
                        )
                    }
                }
            }

            if (state is SyncConnectionState.Failed) {
                Text(
                    text = (state as SyncConnectionState.Failed).message,
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Danger,
                    textAlign = TextAlign.Center,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.step2, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier.fillMaxWidth(),
            ) {
                QuietButton(
                    label = "New code",
                    icon = Icons.Rounded.Refresh,
                    small = true,
                    onClick = { sync.startPairingOffer() },
                )
                QuietButton(
                    label = "Copy code",
                    icon = Icons.Rounded.ContentCopy,
                    small = true,
                    onClick = {
                        clipboard.setText(AnnotatedString(activeOffer.code))
                        coordinator.confirm("Sync code copied")
                    },
                )
                if (onManualOpen != null) {
                    QuietButton(
                        label = "Enter code",
                        icon = Icons.Rounded.Keyboard,
                        small = true,
                        onClick = onManualOpen,
                    )
                }
            }
        }
    }
}

/**
 * Mobile pairing card for Android (Welcome and Settings → Sync): opens the built-in CameraX QR
 * scanner or falls back to manual code entry.
 */
@Composable
fun AndroidPairLaunchCard(
    sync: SyncController,
    onOpenScanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by sync.state.collectAsState()
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.step4),
        modifier = modifier
            .fillMaxWidth()
            .clip(Radii.cardShape)
            .background(ValenColors.Surface)
            .border(1.dp, ValenColors.Hairline, Radii.cardShape)
            .padding(Space.step6),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(64.dp)
                .clip(Radii.rowShape)
                .background(ValenColors.Container),
        ) {
            Icon(
                imageVector = Icons.Rounded.QrCodeScanner,
                contentDescription = null,
                tint = ValenColors.Primary,
                modifier = Modifier.size(32.dp),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.step1)) {
            Text(
                text = "Scan your desktop's QR code",
                style = MaterialTheme.typography.titleMedium,
                color = ValenColors.Text,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "Open Valen on desktop (Welcome or Settings → Sync) on the same Wi-Fi, then scan.",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                textAlign = TextAlign.Center,
            )
        }
        when (val st = state) {
            is SyncConnectionState.Pairing, is SyncConnectionState.Connecting, is SyncConnectionState.Syncing -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                ) {
                    LiquidWait(modifier = Modifier.size(18.dp), color = ValenColors.Primary)
                    val label = when (st) {
                        is SyncConnectionState.Pairing -> "Pairing${st.peerName?.let { " with $it" }.orEmpty()}…"
                        is SyncConnectionState.Connecting -> "Connecting${st.peerName?.let { " to $it" }.orEmpty()}…"
                        is SyncConnectionState.Syncing -> "Syncing with ${st.peerName}…"
                    }
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = ValenColors.Primary)
                }
            }
            is SyncConnectionState.Failed -> {
                Text(
                    text = st.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Danger,
                    textAlign = TextAlign.Center,
                )
            }
            else -> Unit
        }
        PrimaryButton(
            label = "Scan QR code",
            icon = Icons.Rounded.QrCodeScanner,
            onClick = onOpenScanner,
        )
    }
}

/**
 * Confirmation card shown inside Welcome right after a fresh device pairs and receives its peer's
 * profile, playlists, and taste — letting the person jump straight into Home or review setup.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingSyncedCard(
    result: SyncOnboardingResult,
    avatarUri: String?,
    onJumpIn: () -> Unit,
    onContinueSetup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.step4),
        modifier = modifier
            .fillMaxWidth()
            .clip(Radii.cardShape)
            .background(ValenColors.Surface)
            .border(1.dp, ValenColors.Hairline, Radii.cardShape)
            .padding(Space.step6),
    ) {
        if (avatarUri != null) {
            CrtTv(picture = avatarUri, onTune = {}, modifier = Modifier.width(240.dp))
        } else {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = ValenColors.Success,
                modifier = Modifier.size(48.dp),
            )
        }
        Text(
            text = if (result.profileName.isNotBlank()) "Welcome back, ${result.profileName}" else "Synced with ${result.peerName}",
            style = MaterialTheme.typography.headlineSmall,
            color = ValenColors.Text,
            textAlign = TextAlign.Center,
        )
        val summary = if (result.hadPeerProfile) {
            buildList {
                if (result.playlistsCount > 0) add("${result.playlistsCount} ${if (result.playlistsCount == 1) "playlist" else "playlists"}")
                if (result.artistsCount > 0) add("${result.artistsCount} artists")
                if (result.songsHeardCount > 0) add("${result.songsHeardCount} songs heard")
            }.joinToString(" · ").ifEmpty { "Profile and taste brought over from ${result.peerName}." }
        } else {
            "Paired with ${result.peerName}. Anything you set up here will sync over Wi-Fi."
        }
        Text(
            text = summary,
            style = MaterialTheme.typography.bodyMedium,
            color = ValenColors.Text2,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(Space.step1))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Space.step2, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (result.hadPeerProfile) {
                PrimaryButton(label = "Open Valen", onClick = onJumpIn)
                QuietButton(label = "Review setup", onClick = onContinueSetup)
            } else {
                PrimaryButton(label = "Continue setup", onClick = onContinueSetup)
            }
        }
    }
}

/** Global open/close state for the fullscreen QR scanner / manual sync code overlay. */
@Stable
class SyncScannerState {
    var open by mutableStateOf(false)
        private set

    fun show() {
        open = true
    }

    fun close() {
        open = false
    }
}

val LocalSyncScanner = staticCompositionLocalOf { SyncScannerState() }

/**
 * Shared scanner modal controller helper used by Welcome and root [ValenApp] so scanning a QR code
 * always renders fullscreen above scrolling pages, updates connection status, closes on success,
 * and keeps errors visible for immediate retry.
 */
@Composable
fun SyncScannerHost(
    sync: SyncController,
    visible: Boolean,
    onDismiss: () -> Unit,
    onPaired: (() -> Unit)? = null,
) {
    val scope = LocalAppScope.current
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(visible) {
        if (visible) {
            busy = false
            status = null
            error = null
        }
    }

    fun submit(raw: String) {
        if (busy) return
        busy = true
        error = null
        status = "Connecting over Wi-Fi…"
        scope.launch {
            val res = sync.pairWithCode(raw)
            busy = false
            res.fold(
                onSuccess = {
                    status = null
                    error = null
                    onDismiss()
                    onPaired?.invoke()
                },
                onFailure = { err ->
                    status = null
                    error = err.message ?: "Could not connect over Wi-Fi."
                },
            )
        }
    }

    QrScannerOverlay(
        visible = visible,
        statusText = status,
        errorText = error,
        busy = busy,
        onScanned = ::submit,
        onManualCode = ::submit,
        onDismiss = onDismiss,
    )
}

private fun remainingSeconds(offer: SyncPairingOffer?): Long =
    if (offer == null) 0L else ((offer.expiresAtMs - System.currentTimeMillis()) / 1_000L).coerceAtLeast(0L)

private fun formatCountdown(totalSec: Long): String {
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "$min:${sec.toString().padStart(2, '0')}"
}
