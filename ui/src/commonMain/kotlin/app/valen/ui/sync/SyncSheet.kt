/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.sync

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SouthWest
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.core.PairedPeer
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlaylistManager
import app.valen.core.RemoteCommand
import app.valen.core.RemotePlaybackState
import app.valen.core.SyncConnectionState
import app.valen.core.SyncController
import app.valen.core.SyncPlatform
import app.valen.ui.LocalAppScope
import app.valen.ui.SystemBack
import app.valen.ui.components.ArtworkSquare
import app.valen.ui.components.IconTap
import app.valen.ui.components.KineticText
import app.valen.ui.components.LocalPageEntrance
import app.valen.ui.components.PlayModes
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.SeekBar
import app.valen.ui.components.TransportBar
import app.valen.ui.components.VolumeSlider
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.rememberPageEntrance
import app.valen.ui.components.rise
import app.valen.ui.components.tap
import app.valen.ui.menu.LiquidHeart
import app.valen.ui.menu.PouredPanel
import app.valen.ui.menu.PouredSheet
import app.valen.ui.menu.stepFill
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Global open/close state for the synced-device remote control panel/sheet. */
@Stable
class SyncRemoteSheetState {
    var open by mutableStateOf(false)
        private set
    var key by mutableIntStateOf(0)
        private set
    var preferredPeerId by mutableStateOf<String?>(null)
        private set

    fun show(peerId: String? = null) {
        preferredPeerId = peerId
        key++
        open = true
    }

    fun close() {
        open = false
    }

    fun toggle() {
        if (open) close() else show()
    }
}

val LocalSyncRemoteSheet = staticCompositionLocalOf { SyncRemoteSheetState() }

private val RemotePanelWidth: Dp = 440.dp

/**
 * Sibling chrome overlay (under [LocalBackdrop], beside [SongMenuHost] and [UpdateSheetHost])
 * for live remote playback control, volume, queue jumping, playback handoff, and instant sync.
 */
@Composable
fun SyncRemoteSheetHost(
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    compact: Boolean,
    onOpenSyncSettings: () -> Unit,
    modifier: Modifier = Modifier,
    start: Dp = 0.dp,
    bottom: Dp = 0.dp,
) {
    val sync = coordinator.sync ?: return
    val sheet = LocalSyncRemoteSheet.current
    var mounted by remember { mutableStateOf(false) }
    if (sheet.open) mounted = true
    if (!mounted) return

    val close = { sheet.close() }
    val gone = { if (!sheet.open) mounted = false }
    SystemBack(enabled = sheet.open) { close() }

    Box(modifier = modifier) {
        if (compact) {
            PouredSheet(key = sheet.key, open = sheet.open, onDismiss = close, onGone = gone, closeLabel = "Close") {
                SyncRemoteBody(
                    sync = sync,
                    coordinator = coordinator,
                    playlists = playlists,
                    preferredPeerId = sheet.preferredPeerId,
                    glass = false,
                    opening = sheet.key,
                    onOpenSettings = {
                        close()
                        onOpenSyncSettings()
                    },
                    onClose = close,
                )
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
                onDismiss = close,
                onGone = gone,
                width = RemotePanelWidth,
                closeLabel = "Close",
                scrim = true,
            ) {
                SyncRemoteBody(
                    sync = sync,
                    coordinator = coordinator,
                    playlists = playlists,
                    preferredPeerId = sheet.preferredPeerId,
                    glass = true,
                    opening = sheet.key,
                    onOpenSettings = {
                        close()
                        onOpenSyncSettings()
                    },
                    onClose = close,
                )
            }
        }
    }
}

@Composable
private fun SyncRemoteBody(
    sync: SyncController,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    preferredPeerId: String?,
    glass: Boolean,
    opening: Int,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val scope = LocalAppScope.current
    val peers by sync.peers.collectAsState()
    val state by sync.state.collectAsState()
    val remoteMap by sync.remotePlayback.collectAsState()
    val lastSync by sync.lastSyncAtMs.collectAsState()
    val localSnap by coordinator.nowPlaying.collectAsState()
    val allPlaylists by playlists.library.playlists.collectAsState()

    val connectedPeers = remember(peers) { peers.filter { it.connected } }
    var selectedId by remember(preferredPeerId, connectedPeers) {
        mutableStateOf(
            preferredPeerId?.takeIf { id -> connectedPeers.any { it.deviceId == id } }
                ?: connectedPeers.firstOrNull { remoteMap[it.deviceId]?.isPlaying == true }?.deviceId
                ?: connectedPeers.firstOrNull()?.deviceId,
        )
    }
    val selectedPeer = connectedPeers.firstOrNull { it.deviceId == selectedId } ?: connectedPeers.firstOrNull()
    val remote = selectedPeer?.let { remoteMap[it.deviceId] }

    val fill = stepFill(glass)
    val entrance = rememberPageEntrance(opening)
    val scroll = rememberScrollState()

    CompositionLocalProvider(LocalPageEntrance provides entrance) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step4),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scroll)
                .padding(start = Space.step5, end = Space.step5, top = if (glass) Space.step5 else Space.step3, bottom = Space.step5),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().rise(0),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    KineticText(
                        text = "Synced devices",
                        style = MaterialTheme.typography.headlineSmall,
                        color = ValenColors.Text,
                    )
                    if (selectedPeer != null && connectedPeers.size == 1) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = platformIcon(selectedPeer.platform),
                                contentDescription = null,
                                tint = ValenColors.Primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = buildAnnotatedString {
                                    withStyle(SpanStyle(color = ValenColors.Text, fontWeight = FontWeight.SemiBold)) {
                                        append(selectedPeer.name)
                                    }
                                    append(" · ")
                                    append(
                                        when {
                                            remote?.isPlaying == true -> "Playing on ${selectedPeer.platform.label}"
                                            remote?.track != null -> "Paused on ${selectedPeer.platform.label}"
                                            else -> "Connected on ${selectedPeer.platform.label}"
                                        },
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = ValenColors.Text2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            text = syncStatusSubtitle(state, connectedPeers, lastSync),
                            style = MaterialTheme.typography.bodySmall,
                            color = ValenColors.Text2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconTap(
                    icon = Icons.Rounded.Sync,
                    label = "Sync now",
                    tint = ValenColors.Text2,
                    onClick = {
                        scope.launch {
                            sync.syncNow().onSuccess { coordinator.confirm("Synced over Wi-Fi") }
                                .onFailure { err -> coordinator.confirm(err.message ?: "Not connected") }
                        }
                    },
                )
                IconTap(
                    icon = Icons.Rounded.Settings,
                    label = "Sync settings",
                    tint = ValenColors.Text2,
                    onClick = onOpenSettings,
                )
            }

            // Peer switcher chips if multiple devices are connected simultaneously
            if (connectedPeers.size > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                    modifier = Modifier.fillMaxWidth().rise(1),
                ) {
                    connectedPeers.forEach { peer ->
                        val chosen = peer.deviceId == selectedPeer?.deviceId
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                            modifier = Modifier
                                .clip(Radii.pillShape)
                                .background(if (chosen) ValenColors.Container else fill)
                                .tap(onClick = { selectedId = peer.deviceId }, shape = Radii.pillShape)
                                .padding(horizontal = Space.step3, vertical = Space.step2),
                        ) {
                            Icon(
                                imageVector = platformIcon(peer.platform),
                                contentDescription = null,
                                tint = if (chosen) ValenColors.Primary else ValenColors.Text2,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = peer.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (chosen) ValenColors.OnContainer else ValenColors.Text,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            if (selectedPeer == null) {
                // Paired offline or unpaired empty state
                Column(
                    verticalArrangement = Arrangement.spacedBy(Space.step3),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Radii.rowShape)
                        .background(fill)
                        .padding(Space.step4)
                        .rise(2),
                ) {
                    Text(
                        text = if (peers.isEmpty()) "No paired device yet" else "Waiting for ${peers.first().name}",
                        style = MaterialTheme.typography.titleMedium,
                        color = ValenColors.Text,
                    )
                    Text(
                        text = if (peers.isEmpty()) {
                            "Pair desktop and Android over Wi-Fi to control music and keep your playlists, taste, and profile together."
                        } else {
                            "Open Valen on ${peers.first().name} on the same Wi-Fi to connect automatically."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text2,
                    )
                    PrimaryButton(
                        label = if (peers.isEmpty()) "Pair a device" else "Open Sync settings",
                        small = true,
                        onClick = onOpenSettings,
                    )
                }
            } else {
                RemotePeerControlCard(
                    peer = selectedPeer,
                    remote = remote,
                    localTrackTitle = localSnap?.track?.title,
                    likedKeys = remember(allPlaylists) {
                        allPlaylists.firstOrNull { it.isLiked }?.tracks?.mapTo(HashSet()) { it.key }.orEmpty()
                    },
                    fill = fill,
                    onCommand = { cmd ->
                        scope.launch {
                            sync.sendCommand(selectedPeer.deviceId, cmd).onFailure { err ->
                                coordinator.confirm(err.message ?: "Could not reach ${selectedPeer.name}")
                            }
                        }
                    },
                    onToggleLike = { track ->
                        scope.launch { playlists.library.toggleLiked(track) }
                    },
                    onHandoffToHere = {
                        scope.launch {
                            sync.handoffToHere(selectedPeer.deviceId).onSuccess { onClose() }
                                .onFailure { err -> coordinator.confirm(err.message ?: "Could not continue here") }
                        }
                    },
                    onHandoffToPeer = {
                        scope.launch {
                            sync.handoffToPeer(selectedPeer.deviceId).onFailure { err ->
                                coordinator.confirm(err.message ?: "Could not send to ${selectedPeer.name}")
                            }
                        }
                    },
                    modifier = Modifier.rise(2),
                )
            }
        }
    }
}

@Composable
private fun RemotePeerControlCard(
    peer: PairedPeer,
    remote: RemotePlaybackState?,
    localTrackTitle: String?,
    likedKeys: Set<String>,
    fill: Color,
    onCommand: (RemoteCommand) -> Unit,
    onToggleLike: (app.valen.core.Track) -> Unit,
    onHandoffToHere: () -> Unit,
    onHandoffToPeer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Interpolate live remote position every 250ms ONLY while this sheet is open and peer is playing.
    var livePosMs by remember(remote?.track?.key, remote?.positionMs, remote?.receivedAtLocalMs, remote?.isPlaying) {
        mutableLongStateOf(remote?.interpolatedPositionMs() ?: 0L)
    }
    LaunchedEffect(remote?.track?.key, remote?.positionMs, remote?.receivedAtLocalMs, remote?.isPlaying, remote?.isBuffering) {
        val current = remote ?: return@LaunchedEffect
        livePosMs = current.interpolatedPositionMs()
        if (!current.isPlaying || current.isBuffering) return@LaunchedEffect
        while (true) {
            delay(250L)
            livePosMs = current.interpolatedPositionMs()
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = modifier.fillMaxWidth(),
    ) {
        val track = remote?.track
        if (track == null) {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.step3),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radii.rowShape)
                    .background(fill)
                    .padding(Space.step4),
            ) {
                Text("Nothing playing on ${peer.name}", style = MaterialTheme.typography.titleMedium, color = ValenColors.Text)
                Text(
                    text = "Start a song on ${peer.name}, or send what is playing here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                )
                if (localTrackTitle != null) {
                    HandoffTile(
                        title = "Send queue",
                        subtitle = "To ${peer.name}",
                        icon = Icons.Rounded.NorthEast,
                        primary = true,
                        fill = fill,
                        onClick = onHandoffToPeer,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.step3),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radii.rowShape)
                    .background(fill)
                    .padding(Space.step4),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step3),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ArtworkSquare(url = track.artworkUrl, size = 68.dp, shape = Radii.coverShape)
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = ValenColors.Text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${track.artist} · ${track.provider.short}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ValenColors.Text2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    LiquidHeart(
                        liked = track.key in likedKeys,
                        onToggle = { onToggleLike(track) },
                        iconSize = 22.dp,
                    )
                }

                SeekBar(
                    positionMs = { livePosMs },
                    durationMs = remote.durationMs.takeIf { it > 0L } ?: track.durationMs,
                    onSeek = { targetMs ->
                        livePosMs = targetMs
                        onCommand(RemoteCommand.Seek(targetMs))
                    },
                )

                TransportBar(
                    isPlaying = remote.isPlaying,
                    isBuffering = remote.isBuffering,
                    canSkipPrevious = remote.canSkipPrevious,
                    canSkipNext = remote.canSkipNext,
                    onPrevious = { onCommand(RemoteCommand.Previous) },
                    onToggle = { onCommand(RemoteCommand.Toggle) },
                    onNext = { onCommand(RemoteCommand.Next) },
                    modes = PlayModes(
                        shuffle = remote.shuffle,
                        repeat = remote.repeat,
                        onShuffle = { onCommand(RemoteCommand.SetShuffle(!remote.shuffle)) },
                        onRepeat = { onCommand(RemoteCommand.CycleRepeat) },
                    ),
                    playSize = 42.dp,
                    skipSize = 26.dp,
                    gap = Space.step4,
                    modifier = Modifier.fillMaxWidth(),
                )

                Box(Modifier.fillMaxWidth().height(1.dp).background(ValenColors.Hairline))

                VolumeSlider(
                    volume = remote.volume,
                    onVolume = { v -> onCommand(RemoteCommand.SetVolume(v)) },
                    railWidth = null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (localTrackTitle != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    HandoffTile(
                        title = "Continue here",
                        subtitle = "Move playback here",
                        icon = Icons.Rounded.SouthWest,
                        primary = true,
                        fill = fill,
                        onClick = onHandoffToHere,
                        modifier = Modifier.weight(1f),
                    )
                    HandoffTile(
                        title = "Send queue",
                        subtitle = "To ${peer.name}",
                        icon = Icons.Rounded.NorthEast,
                        primary = false,
                        fill = fill,
                        onClick = onHandoffToPeer,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                HandoffTile(
                    title = "Continue here",
                    subtitle = "Move playback to this device",
                    icon = Icons.Rounded.SouthWest,
                    primary = true,
                    fill = fill,
                    onClick = onHandoffToHere,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            val start = (remote.queueIndex + 1).coerceAtLeast(0)
            val remaining = (remote.queue.size - start).coerceAtLeast(0)
            val upcoming = remember(remote.queue, remote.queueIndex) {
                if (start < remote.queue.size) {
                    remote.queue.drop(start).take(5).mapIndexed { i, t -> (start + i) to t }
                } else {
                    emptyList()
                }
            }
            if (upcoming.isNotEmpty()) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(Space.step2),
                    modifier = Modifier.fillMaxWidth().padding(top = Space.step1),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.step1),
                    ) {
                        Text(
                            text = "Up next",
                            style = MaterialTheme.typography.titleSmall,
                            color = ValenColors.Text2,
                        )
                        Text(
                            text = if (remaining == 1) "1 ahead" else "$remaining ahead",
                            style = timeStyle(),
                            color = ValenColors.Text3,
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(Radii.rowShape)
                            .background(fill),
                    ) {
                        upcoming.forEachIndexed { rowIdx, (idx, upTrack) ->
                            if (rowIdx > 0) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = Space.step3)
                                        .height(1.dp)
                                        .background(ValenColors.Hairline),
                                )
                            }
                            RemoteUpNextRow(
                                track = upTrack,
                                onClick = { onCommand(RemoteCommand.SkipTo(idx)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HandoffTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    primary: Boolean,
    fill: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val hovered by source.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = when {
            primary && hovered -> ValenColors.Primary.copy(alpha = 0.88f)
            primary -> ValenColors.Primary
            hovered -> ValenColors.FillStrong
            else -> fill
        },
        animationSpec = Motion.press(),
        label = "handoffTileBg",
    )
    val titleInk = if (primary) ValenColors.OnPrimary else ValenColors.Text
    val subInk = if (primary) ValenColors.OnPrimary.copy(alpha = 0.72f) else ValenColors.Text2
    val iconTint = if (primary) ValenColors.OnPrimary else ValenColors.Primary

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = modifier
            .heightIn(min = 56.dp)
            .pressScale(source)
            .tap(
                onClick = onClick,
                shape = Radii.rowShape,
                rest = bg,
                role = Role.Button,
                source = source,
            )
            .padding(horizontal = Space.step3, vertical = Space.step2),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(18.dp),
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(1.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = titleInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = subInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RemoteUpNextRow(
    track: app.valen.core.Track,
    onClick: () -> Unit,
) {
    val source = rememberInteraction()
    val hovered by source.collectIsHoveredAsState()
    val playTint by animateColorAsState(
        targetValue = if (hovered) ValenColors.Primary else ValenColors.Text3,
        animationSpec = Motion.press(),
        label = "remoteUpNextPlay",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .tap(onClick = onClick, shape = Radii.rowShape, source = source)
            .padding(horizontal = Space.step3, vertical = Space.step2),
    ) {
        ArtworkSquare(url = track.artworkUrl, size = 38.dp, shape = Radii.coverShape)
        Column(Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = "Play next",
            tint = playTint,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * Unified playback model powering both Phone's `BottomIsland` and Desktop's `PlayerBar` so both
 * devices' bottom bars automatically mirror whichever device is actively playing (and stay on a
 * freshly paused peer so 1 tap resumes it without jumping away).
 */
data class UnifiedBarState(
    val track: app.valen.core.Track?,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val canSkipPrevious: Boolean,
    val canSkipNext: Boolean,
    val durationMs: Long,
    /** Non-null when the bar is currently mirroring & controlling a connected paired peer. */
    val remote: RemotePlaybackState?,
    /**
     * Live interpolated position State for [remote]. Read inside draw/progress lambdas so ticking
     * remote playback never forces 4 Hz recompositions of `BottomIsland`/`PlayerBar`.
     */
    val remotePositionState: androidx.compose.runtime.State<Long>,
) {
    val isRemote: Boolean get() = remote != null
    val remotePositionMs: Long get() = remotePositionState.value
}

@Composable
fun rememberUnifiedBarState(coordinator: PlaybackCoordinator): UnifiedBarState {
    val localSnap by coordinator.nowPlaying.collectAsState()
    val sync = coordinator.sync
    val peersFlow = remember(sync) { sync?.peers ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
    val remoteFlow = remember(sync) { sync?.activeRemote ?: kotlinx.coroutines.flow.flowOf(null) }
    val peers by peersFlow.collectAsState(initial = sync?.peers?.value ?: emptyList())
    val remoteRaw by remoteFlow.collectAsState(initial = sync?.activeRemote?.value)

    val connectedIds = remember(peers) { peers.filter { it.connected }.mapTo(HashSet()) { it.deviceId } }
    val remote = remoteRaw?.takeIf { it.track != null && it.deviceId in connectedIds }

    // Track whichever side most recently played or changed track so pausing the peer from this
    // device's bottom island keeps the peer in the island (1 tap to resume!) instead of snapping away.
    var localActiveAt by remember { mutableLongStateOf(0L) }
    var remoteActiveAt by remember { mutableLongStateOf(0L) }
    val localKey = localSnap?.track?.key
    val localPlaying = localSnap?.isPlaying == true
    val remoteKey = remote?.track?.key
    val remotePlaying = remote?.isPlaying == true

    LaunchedEffect(localKey, localPlaying) {
        if (localPlaying || (localKey != null && localActiveAt == 0L)) {
            localActiveAt = System.currentTimeMillis()
        }
    }
    LaunchedEffect(remoteKey, remotePlaying) {
        if (remotePlaying || (remoteKey != null && remoteActiveAt == 0L)) {
            remoteActiveAt = System.currentTimeMillis()
        }
    }

    val useRemote = when {
        localPlaying -> false
        remote != null && remote.isPlaying -> true
        remote != null && (localSnap?.track == null || remoteActiveAt >= localActiveAt) -> true
        else -> false
    }

    val activeRemote = if (useRemote) remote else null
    val liveRemotePos = remember(activeRemote?.track?.key, activeRemote?.positionMs, activeRemote?.receivedAtLocalMs, activeRemote?.isPlaying) {
        mutableLongStateOf(activeRemote?.interpolatedPositionMs() ?: 0L)
    }
    LaunchedEffect(activeRemote?.track?.key, activeRemote?.positionMs, activeRemote?.receivedAtLocalMs, activeRemote?.isPlaying, activeRemote?.isBuffering) {
        val current = activeRemote ?: return@LaunchedEffect
        liveRemotePos.longValue = current.interpolatedPositionMs()
        if (!current.isPlaying || current.isBuffering) return@LaunchedEffect
        while (true) {
            delay(250L)
            liveRemotePos.longValue = current.interpolatedPositionMs()
        }
    }

    return if (activeRemote != null && activeRemote.track != null) {
        val t = activeRemote.track!!
        UnifiedBarState(
            track = t,
            isPlaying = activeRemote.isPlaying,
            isBuffering = activeRemote.isBuffering,
            canSkipPrevious = activeRemote.canSkipPrevious,
            canSkipNext = activeRemote.canSkipNext,
            durationMs = activeRemote.durationMs.takeIf { it > 0L } ?: t.durationMs,
            remote = activeRemote,
            remotePositionState = liveRemotePos,
        )
    } else {
        val t = localSnap?.track
        UnifiedBarState(
            track = t,
            isPlaying = localSnap?.isPlaying == true,
            isBuffering = localSnap?.isBuffering == true,
            canSkipPrevious = localSnap?.canSkip != false,
            canSkipNext = localSnap?.canSkip != false,
            durationMs = localSnap?.durationMs ?: t?.durationMs ?: 0L,
            remote = null,
            remotePositionState = liveRemotePos,
        )
    }
}

/**
 * Clean 1-tap synced-devices button integrated directly into native chrome (Phone Home top bar,
 * Now Playing top bar, Desktop Sidebar & PlayerBar). Always available whenever a peer is paired —
 * even when both devices have their own queues — with a tiny status dot when connected/playing.
 */
@Composable
fun SyncDevicesIconButton(
    coordinator: PlaybackCoordinator,
    modifier: Modifier = Modifier,
    iconSize: Dp = 22.dp,
    tint: Color = ValenColors.Text,
) {
    val sync = coordinator.sync ?: return
    val peers by sync.peers.collectAsState()
    if (peers.isEmpty()) return
    val remote by sync.activeRemote.collectAsState()
    val remoteSheet = LocalSyncRemoteSheet.current
    val connected = peers.any { it.connected }
    val playing = connected && remote?.isPlaying == true

    Box(modifier = modifier) {
        IconTap(
            icon = Icons.Rounded.Devices,
            label = "Synced devices",
            tint = if (playing) ValenColors.Primary else tint,
            iconSize = iconSize,
            onClick = { remoteSheet.show() },
        )
        if (connected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 10.dp, end = 9.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (playing) ValenColors.Primary else ValenColors.Success),
            )
        }
    }
}

internal fun platformIcon(platform: SyncPlatform) = when (platform) {
    SyncPlatform.DESKTOP -> Icons.Rounded.Computer
    SyncPlatform.ANDROID -> Icons.Rounded.Smartphone
}

internal fun syncStatusSubtitle(
    state: SyncConnectionState,
    connectedPeers: List<PairedPeer>,
    lastSyncAtMs: Long,
): String = when (state) {
    is SyncConnectionState.Connected -> {
        val names = connectedPeers.joinToString(", ") { it.name }.ifEmpty { state.peerNames.joinToString(", ") }
        if (lastSyncAtMs > 0L) "Connected to $names · up to date" else "Connected to $names"
    }
    is SyncConnectionState.Syncing -> "Syncing with ${state.peerName}…"
    is SyncConnectionState.Pairing -> "Pairing${state.peerName?.let { " with $it" }.orEmpty()}…"
    is SyncConnectionState.Connecting -> "Connecting${state.peerName?.let { " to $it" }.orEmpty()}…"
    is SyncConnectionState.Offline -> state.reason ?: "Waiting for Wi-Fi"
    is SyncConnectionState.Failed -> state.message
    SyncConnectionState.Waiting -> "Waiting for a scan over Wi-Fi"
    SyncConnectionState.Idle -> "Pair desktop and Android over Wi-Fi"
}
