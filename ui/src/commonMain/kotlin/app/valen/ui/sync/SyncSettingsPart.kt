/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.sync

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Sync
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.valen.core.PairedPeer
import app.valen.core.PlaybackCoordinator
import app.valen.core.SyncConnectionState
import app.valen.core.SyncPlatform
import app.valen.ui.LocalAppScope
import app.valen.ui.components.DangerButton
import app.valen.ui.components.Group
import app.valen.ui.components.ItemArrival
import app.valen.ui.components.LinkField
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.SectionHeader
import app.valen.ui.components.arrive
import app.valen.ui.screens.Note
import app.valen.ui.screens.SwitchRow
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.launch

/**
 * Settings → Sync: for users updating from existing installs (and managing paired devices anytime).
 * Offers Desktop's themed QR code, Android's built-in QR scanner, paired-device management,
 * live remote playback trigger, and granular sync preferences.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SyncSettingsPart(coordinator: PlaybackCoordinator) {
    val sync = coordinator.sync ?: return
    val scope = LocalAppScope.current
    val remoteSheet = LocalSyncRemoteSheet.current
    val scanner = LocalSyncScanner.current
    val settings by coordinator.settings.collectAsState()
    val prefs = settings.sync
    val state by sync.state.collectAsState()
    val peers by sync.peers.collectAsState()
    val remoteMap by sync.remotePlayback.collectAsState()
    val lastSync by sync.lastSyncAtMs.collectAsState()
    val currentDeviceName by sync.localDeviceName.collectAsState()

    var showQr by remember(peers.isEmpty()) { mutableStateOf(peers.isEmpty() && !supportsQrScanner) }
    var confirmingUnpairId by remember { mutableStateOf<String?>(null) }
    var deviceNameDraft by remember(prefs.deviceName) { mutableStateOf(prefs.deviceName) }

    Note(
        "Sync your profile, playlists, taste, and live playback between desktop and Android directly over your local Wi-Fi — encrypted end to end, with no cloud account.",
        Modifier.arrive(1),
    )

    // Paired devices group
    if (peers.isNotEmpty()) {
        SectionHeader(title = "Paired devices", modifier = Modifier.arrive(2, ItemArrival.Swing))
        Note(
            syncStatusSubtitle(state, peers.filter { it.connected }, lastSync),
            Modifier.arrive(3),
        )
        Group(
            peers.map { peer ->
                {
                    PairedPeerRow(
                        peer = peer,
                        nowPlayingTitle = remoteMap[peer.deviceId]?.track?.let { t ->
                            val prefix = if (remoteMap[peer.deviceId]?.isPlaying == true) "Playing" else "Paused"
                            "$prefix · ${t.title} — ${t.artist}"
                        },
                        confirmingUnpair = confirmingUnpairId == peer.deviceId,
                        onControl = { remoteSheet.show(peer.deviceId) },
                        onAskUnpair = { confirmingUnpairId = peer.deviceId },
                        onCancelUnpair = { confirmingUnpairId = null },
                        onConfirmUnpair = {
                            confirmingUnpairId = null
                            scope.launch {
                                sync.unpair(peer.deviceId)
                                coordinator.confirm("Unpaired ${peer.name}")
                            }
                        },
                    )
                }
            },
            modifier = Modifier.arrive(4),
        )
        Spacer(Modifier.height(Space.step3))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            verticalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier.fillMaxWidth().arrive(5),
        ) {
            if (peers.any { it.connected }) {
                PrimaryButton(
                    label = "Sync now",
                    icon = Icons.Rounded.Sync,
                    small = true,
                    onClick = {
                        scope.launch {
                            sync.syncNow().onSuccess { coordinator.confirm("Synced over Wi-Fi") }
                                .onFailure { err -> coordinator.confirm(err.message ?: "Not connected") }
                        }
                    },
                )
                QuietButton(
                    label = "Remote control",
                    icon = Icons.Rounded.PlayCircleOutline,
                    small = true,
                    onClick = { remoteSheet.show() },
                )
            }
            if (supportsQrScanner) {
                QuietButton(
                    label = "Pair another",
                    icon = Icons.Rounded.QrCodeScanner,
                    small = true,
                    onClick = { scanner.show() },
                )
            } else {
                QuietButton(
                    label = if (showQr) "Hide QR code" else "Pair a phone",
                    icon = Icons.Rounded.QrCode2,
                    small = true,
                    onClick = { showQr = !showQr },
                )
            }
        }
        Spacer(Modifier.height(Space.step8))
    }

    // Pairing card: Desktop shows themed QR code, Android launches built-in scanner
    if (prefs.enabled) {
        if (!supportsQrScanner && (peers.isEmpty() || showQr)) {
            SectionHeader(title = "Pair with Android", modifier = Modifier.arrive(6, ItemArrival.Swing))
            Note(
                "Open Valen on your Android phone (on the welcome screen or Settings → Sync) and scan this code over the same Wi-Fi.",
                Modifier.arrive(7),
            )
            DesktopQrPairingCard(
                sync = sync,
                coordinator = coordinator,
                autoStart = true,
                onManualOpen = { scanner.show() },
                modifier = Modifier.arrive(8),
            )
            Spacer(Modifier.height(Space.step8))
        } else if (supportsQrScanner && peers.isEmpty()) {
            SectionHeader(title = "Pair with desktop", modifier = Modifier.arrive(6, ItemArrival.Swing))
            AndroidPairLaunchCard(
                sync = sync,
                onOpenScanner = { scanner.show() },
                modifier = Modifier.arrive(7),
            )
            Spacer(Modifier.height(Space.step8))
        }
    }

    // Sync preferences
    SectionHeader(title = "Sync preferences", modifier = Modifier.arrive(9, ItemArrival.Swing))
    Note(
        "Playlists, Liked songs, listening history, taste, and your profile always sync when connected. Local downloads and device volume stay on each device.",
        Modifier.arrive(10),
    )
    Group(
        listOf(
            {
                SwitchRow(
                    title = "Enable Wi-Fi Sync",
                    body = "Keep paired devices connected automatically when on the same Wi-Fi.",
                    checked = prefs.enabled,
                    onChange = { on -> coordinator.updateSyncPrefs { it.copy(enabled = on) } },
                )
            },
            {
                SwitchRow(
                    title = "Pause other device when playing here",
                    body = "Starting music on this device pauses active playback on your paired device.",
                    checked = prefs.autoPausePeer,
                    onChange = { on -> coordinator.updateSyncPrefs { it.copy(autoPausePeer = on) } },
                )
            },
            {
                SwitchRow(
                    title = "Sync appearance",
                    body = "Share colour preset, cover colour, and Now Playing stage style.",
                    checked = prefs.syncAppearance,
                    onChange = { on -> coordinator.updateSyncPrefs { it.copy(syncAppearance = on) } },
                )
            },
            {
                SwitchRow(
                    title = "Sync playback preferences",
                    body = "Share crossfade, lyrics, Auto Skip rules, and source order.",
                    checked = prefs.syncPlaybackPrefs,
                    onChange = { on -> coordinator.updateSyncPrefs { it.copy(syncPlaybackPrefs = on) } },
                )
            },
        ),
        modifier = Modifier.arrive(11),
    )

    Spacer(Modifier.height(Space.step8))
    SectionHeader(title = "This device", modifier = Modifier.arrive(12, ItemArrival.Swing))
    Note(
        "Shown to your other device while syncing or controlling playback.",
        Modifier.arrive(13),
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = Modifier.fillMaxWidth().arrive(14),
    ) {
        LinkField(
            value = deviceNameDraft,
            onValueChange = { deviceNameDraft = it.take(24) },
            placeholder = currentDeviceName,
            icon = Icons.Rounded.Devices,
            modifier = Modifier.weight(1f),
        )
        QuietButton(
            label = "Save",
            small = true,
            enabled = deviceNameDraft.trim() != prefs.deviceName.trim(),
            onClick = {
                coordinator.updateSyncPrefs { it.copy(deviceName = deviceNameDraft.trim().take(24)) }
                coordinator.confirm("Device name updated")
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PairedPeerRow(
    peer: PairedPeer,
    nowPlayingTitle: String?,
    confirmingUnpair: Boolean,
    onControl: () -> Unit,
    onAskUnpair: () -> Unit,
    onCancelUnpair: () -> Unit,
    onConfirmUnpair: () -> Unit,
) {
    val compact = LocalChrome.current.compact
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(horizontal = Space.step4, vertical = Space.step3),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(Radii.coverShape)
                    .background(if (peer.connected) ValenColors.Container else ValenColors.Surface2),
            ) {
                Icon(
                    imageVector = platformIcon(peer.platform),
                    contentDescription = null,
                    tint = if (peer.connected) ValenColors.Primary else ValenColors.Text2,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                ) {
                    Text(
                        text = peer.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = ValenColors.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (peer.connected) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(ValenColors.Success))
                    }
                }
                Text(
                    text = nowPlayingTitle ?: if (peer.connected) {
                        "Connected · ${peer.platform.label}"
                    } else {
                        "Offline · waiting for Wi-Fi"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!confirmingUnpair && !compact) {
                if (peer.connected) {
                    QuietButton(label = "Control", small = true, onClick = onControl)
                }
                QuietButton(
                    label = "Unpair",
                    icon = Icons.Rounded.LinkOff,
                    small = true,
                    onClick = onAskUnpair,
                )
            }
        }
        if (!confirmingUnpair && compact) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                verticalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (peer.connected) {
                    QuietButton(label = "Control", small = true, onClick = onControl)
                }
                QuietButton(
                    label = "Unpair",
                    icon = Icons.Rounded.LinkOff,
                    small = true,
                    onClick = onAskUnpair,
                )
            }
        }
        if (confirmingUnpair) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                verticalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Stop syncing with ${peer.name}? Your local playlists and history stay.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    modifier = Modifier.fillMaxWidth(),
                )
                QuietButton(label = "Cancel", small = true, onClick = onCancelUnpair)
                DangerButton(label = "Unpair", small = true, onClick = onConfirmUnpair)
            }
        }
    }
}

/** One-line state summary shown under "Sync" in the Settings index. */
@Composable
internal fun syncPartSummary(coordinator: PlaybackCoordinator): String {
    val sync = coordinator.sync ?: return "Unavailable"
    val settings by coordinator.settings.collectAsState()
    val peers by sync.peers.collectAsState()
    val state by sync.state.collectAsState()
    if (!settings.sync.enabled) return "Off"
    val connected = peers.filter { it.connected }
    return when {
        connected.size == 1 -> "Connected to ${connected.first().name}"
        connected.size > 1 -> "${connected.size} devices connected"
        state is SyncConnectionState.Syncing -> "Syncing…"
        peers.size == 1 -> "Paired with ${peers.first().name} · offline"
        peers.size > 1 -> "${peers.size} devices paired · offline"
        else -> "Pair desktop and Android"
    }
}
