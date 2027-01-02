/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.modes

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PictureInPictureAlt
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.valen.core.PlaybackCoordinator
import app.valen.core.ProviderId
import app.valen.core.RadioStation
import app.valen.core.Track
import app.valen.core.artistKey
import app.valen.core.artistsIn
import app.valen.ui.LocalAppScope
import app.valen.ui.artist.BrowsePage
import app.valen.ui.artist.LocalBrowser
import app.valen.ui.components.GlassSurface
import app.valen.ui.components.IconTap
import app.valen.ui.components.LocalMiniPlayer
import app.valen.ui.components.glyph
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import app.valen.ui.menu.AutoSkipButton
import app.valen.ui.menu.LocalProviderPicker
import app.valen.ui.menu.LocalSongMenu
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.menu.MenuPage
import app.valen.ui.menu.ProviderPickerOption
import app.valen.ui.sync.SyncDevicesIconButton
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.launch

internal enum class SourceSkin {
    /** Borderless two-tone vinyl liner-note pressing stamp ("Spinning on · Service"). */
    DeckEditorial,

    /** Large 44dp borderless glance-readable pill for Drive mode. */
    DriveGlancePill,

    /** Whisper-quiet OLED hairline caption tucked under the Bedside song line. */
    BedsideWhisper,
}

/**
 * Shared playback-source switcher wired to [LocalProviderPicker] and
 * [PlaybackCoordinator.switchPlaybackSource], rendered in each stage's native physical style.
 */
@Composable
internal fun StageSourceSwitcher(
    coordinator: PlaybackCoordinator,
    track: Track,
    isPlaying: Boolean,
    isLive: Boolean,
    skin: SourceSkin,
    onInteract: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val picker = LocalProviderPicker.current
    val scope = LocalAppScope.current
    val interaction = rememberInteraction()
    val hovered by interaction.collectIsHoveredAsState()
    var anchor by remember { mutableStateOf<Rect?>(null) }
    val pickerKey = "now-playing-source-${skin.name}"
    val open = picker.isOpen(pickerKey)
    val chevronTurn by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = Motion.lean(),
        label = "stageSourceChevron",
    )

    val providers = remember(coordinator) {
        buildList {
            addAll(coordinator.services)
            if (coordinator.provider(ProviderId.LOCAL) != null) add(ProviderId.LOCAL)
        }
    }

    val liveNow = isLive || RadioStation.isLiveRadio(track)

    fun togglePicker() {
        onInteract?.invoke()
        if (open) {
            picker.close()
        } else {
            val options = providers.map { id ->
                val usable = if (id == ProviderId.LOCAL) coordinator.provider(id) != null else coordinator.canUseProvider(id)
                ProviderPickerOption(
                    provider = id,
                    label = id.label,
                    subtitle = when {
                        id == track.provider -> "Currently playing"
                        !usable -> "Sign in to ${id.label} to switch"
                        else -> "Switch playback to ${id.label}"
                    },
                    enabled = usable,
                    selected = id == track.provider,
                )
            }
            picker.open(
                key = pickerKey,
                title = "Play from",
                options = options,
                anchor = anchor,
            ) { chosen ->
                if (chosen != null && chosen != track.provider) {
                    scope.launch { coordinator.switchPlaybackSource(chosen) }
                }
            }
        }
    }

    when (skin) {
        SourceSkin.DeckEditorial -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = modifier
                    .onGloballyPositioned { anchor = it.boundsInRoot() }
                    .heightIn(min = 34.dp)
                    .hoverable(interaction)
                    .pressScale(interaction)
                    .clip(Radii.pillShape)
                    .background(if (hovered || open) ValenColors.Fill else Color.Transparent)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClick = ::togglePicker,
                    )
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = "Playback source ${track.provider.label}. Tap to switch"
                    }
                    .padding(horizontal = if (hovered || open) Space.step2 else 2.dp, vertical = 4.dp),
            ) {
                Icon(
                    imageVector = track.provider.glyph(),
                    contentDescription = null,
                    tint = ValenColors.Primary,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = ValenColors.Text3)) {
                            append(if (isPlaying) "Spinning on " else "Cued on ")
                        }
                        append(track.provider.label)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = ValenColors.Text,
                    maxLines = 1,
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = ValenColors.Text2,
                    modifier = Modifier
                        .size(16.dp)
                        .graphicsLayer { rotationZ = chevronTurn },
                )
                if (liveNow) {
                    StageLiveDot()
                }
            }
        }

        SourceSkin.DriveGlancePill -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = modifier
                    .onGloballyPositioned { anchor = it.boundsInRoot() }
                    .height(44.dp)
                    .hoverable(interaction)
                    .pressScale(interaction)
                    .tap(
                        onClick = ::togglePicker,
                        shape = Radii.pillShape,
                        source = interaction,
                        rest = if (open) ValenColors.Surface2 else ValenColors.Fill,
                    )
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = "Playback source ${track.provider.label}. Tap to switch"
                    }
                    .padding(horizontal = Space.step4),
            ) {
                Icon(
                    imageVector = track.provider.glyph(),
                    contentDescription = null,
                    tint = ValenColors.Primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = track.provider.label,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = ValenColors.Text,
                    maxLines = 1,
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = ValenColors.Text2,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = chevronTurn },
                )
                if (liveNow) {
                    StageLiveDot()
                }
            }
        }

        SourceSkin.BedsideWhisper -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = modifier
                    .onGloballyPositioned { anchor = it.boundsInRoot() }
                    .heightIn(min = 32.dp)
                    .hoverable(interaction)
                    .pressScale(interaction)
                    .clip(Radii.pillShape)
                    .background(if (hovered || open) Color.White.copy(alpha = 0.07f) else Color.Transparent)
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClick = ::togglePicker,
                    )
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = "Playback source ${track.provider.label}. Tap to switch"
                    }
                    .padding(horizontal = if (hovered || open) 8.dp else 0.dp, vertical = 2.dp),
            ) {
                Icon(
                    imageVector = track.provider.glyph(),
                    contentDescription = null,
                    tint = ValenColors.Primary.copy(alpha = 0.78f),
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = track.provider.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (hovered || open) ValenColors.Text2 else ValenColors.Text3,
                    maxLines = 1,
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = ValenColors.Text3,
                    modifier = Modifier
                        .size(14.dp)
                        .graphicsLayer { rotationZ = chevronTurn },
                )
                if (liveNow) {
                    StageLiveDot()
                }
            }
        }
    }
}

@Composable
private fun StageLiveDot() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier.padding(start = 4.dp),
    ) {
        Box(Modifier.size(6.dp).clip(Radii.pillShape).background(ValenColors.Primary))
        Text("Live", style = MaterialTheme.typography.labelSmall, color = ValenColors.Text2, maxLines = 1)
    }
}

/**
 * Clickable artist names and optional `· Album` link matching [app.valen.ui.screens.StageWords]
 * navigation semantics through [LocalBrowser].
 */
@Composable
internal fun StageArtistCredits(
    coordinator: PlaybackCoordinator,
    track: Track,
    style: TextStyle,
    includeAlbum: Boolean = true,
    color: Color = ValenColors.Text2,
    textAlign: TextAlign? = null,
    onInteract: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val browser = LocalBrowser.current
    val scope = LocalAppScope.current
    val names = remember(track.artist) { artistsIn(track.artist).ifEmpty { listOf(track.artist) } }
    val link = TextLinkStyles(
        style = SpanStyle(color = color),
        hoveredStyle = SpanStyle(color = ValenColors.Text, textDecoration = TextDecoration.Underline),
        pressedStyle = SpanStyle(color = ValenColors.Text),
    )
    val text = remember(track.key, track.artist, track.album, includeAlbum, color) {
        buildAnnotatedString {
            names.forEachIndexed { i, name ->
                if (i > 0) append(", ")
                withLink(
                    LinkAnnotation.Clickable(tag = name, styles = link) {
                        onInteract?.invoke()
                        browser.open(BrowsePage.Artist(name))
                    },
                ) { append(name) }
            }
            if (includeAlbum) {
                track.album?.takeIf { it.isNotBlank() && it != track.title }?.let { album ->
                    append("  ·  ")
                    withLink(
                        LinkAnnotation.Clickable(tag = "album:$album", styles = link) {
                            onInteract?.invoke()
                            scope.launch {
                                val wantedArtists = artistsIn(track.artist).map(::artistKey).toSet()
                                val release = coordinator.artists.searchReleases("$album ${track.artist}", limit = 12)
                                    .firstOrNull { candidate ->
                                        candidate.title.equals(album, ignoreCase = true) &&
                                            artistsIn(candidate.artist).any { artistKey(it) in wantedArtists }
                                    }
                                if (release != null) browser.open(BrowsePage.Album(release))
                            }
                        },
                    ) { append(album) }
                }
            }
        }
    }
    Text(
        text = text,
        style = if (textAlign != null) style.copy(textAlign = textAlign) else style,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/**
 * Compact expandable pill holding secondary stage utilities (Lyric poster, Auto-skip, Synced
 * devices, Cast, Mini player, Bedside) for compact phones and Drive's glance-clean header.
 * Uses [GlassSurface] on desktop and an opaque [ValenColors.Surface] pill on phones (never glass
 * over glass on `FullScreenSheet`).
 */
@Composable
internal fun StageOverflowDrawer(
    visible: Boolean,
    compact: Boolean,
    coordinator: PlaybackCoordinator,
    track: Track,
    showAutoSkip: Boolean,
    showCast: Boolean,
    castConnected: Boolean,
    showSync: Boolean,
    showMiniPlayer: Boolean,
    showBedside: Boolean,
    onDismiss: () -> Unit,
    onCast: () -> Unit,
    onBedside: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val songMenu = LocalSongMenu.current
    val miniPlayer = LocalMiniPlayer.current
    val sync = coordinator.sync
    val syncPeersFlow = remember(sync) { sync?.peers ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
    val syncPeers by syncPeersFlow.collectAsState(initial = sync?.peers?.value ?: emptyList())
    val hasSyncedPeer = showSync && syncPeers.any { it.connected }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(Motion.enter()) + expandVertically(Motion.enter()),
        exit = fadeOut(Motion.exit()) + shrinkVertically(Motion.exit()),
        modifier = modifier,
    ) {
        val rowContent: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step1),
                modifier = Modifier.padding(horizontal = Space.step2, vertical = 2.dp),
            ) {
                IconTap(
                    icon = Icons.Rounded.Image,
                    label = "Lyric poster",
                    onClick = {
                        onDismiss()
                        songMenu.open(
                            track = track,
                            origin = MenuOrigin.Player,
                            page = MenuPage.ShareLyric,
                        )
                    },
                    tint = ValenColors.Text,
                    iconSize = 20.dp,
                    size = 40.dp,
                )
                if (showAutoSkip) {
                    AutoSkipButton(
                        coordinator = coordinator,
                        currentTrack = track,
                        iconSize = 20.dp,
                        inactiveTint = ValenColors.Text,
                    )
                }
                if (hasSyncedPeer) {
                    SyncDevicesIconButton(
                        coordinator = coordinator,
                        iconSize = 20.dp,
                        tint = ValenColors.Text,
                    )
                }
                if (showCast && coordinator.cast != null) {
                    IconTap(
                        icon = Icons.Rounded.Cast,
                        label = "Devices & Cast",
                        onClick = {
                            onDismiss()
                            onCast()
                        },
                        tint = if (castConnected) ValenColors.Primary else ValenColors.Text,
                        iconSize = 20.dp,
                        size = 40.dp,
                    )
                }
                if (showMiniPlayer && miniPlayer != null) {
                    IconTap(
                        icon = Icons.Rounded.PictureInPictureAlt,
                        label = if (miniPlayer.open) "Close mini player" else "Mini player",
                        onClick = {
                            onDismiss()
                            miniPlayer.toggle()
                        },
                        tint = if (miniPlayer.open) ValenColors.Primary else ValenColors.Text,
                        iconSize = 20.dp,
                        size = 40.dp,
                    )
                }
                if (showBedside) {
                    IconTap(
                        icon = Icons.Rounded.Bedtime,
                        label = "Bedside mode",
                        onClick = {
                            onDismiss()
                            onBedside()
                        },
                        tint = ValenColors.Text2,
                        iconSize = 20.dp,
                        size = 40.dp,
                    )
                }
            }
        }

        if (compact) {
            Box(
                modifier = Modifier
                    .padding(top = Space.step1)
                    .clip(Radii.pillShape)
                    .background(ValenColors.Surface.copy(alpha = 0.94f))
                    .border(1.dp, ValenColors.GlassEdge, Radii.pillShape),
            ) {
                rowContent()
            }
        } else {
            Box(modifier = Modifier.padding(top = Space.step1)) {
                GlassSurface(
                    shape = Radii.pillShape,
                    corner = 24.dp,
                ) {
                    rowContent()
                }
            }
        }
    }
}
