/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.menu

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.core.AutoSkipRule
import app.valen.core.GenreCatalog
import app.valen.core.PlaybackCoordinator
import app.valen.core.Track
import app.valen.core.recordingKey
import app.valen.ui.SystemBack
import app.valen.ui.components.Group
import app.valen.ui.components.IconTap
import app.valen.ui.components.LocalPageEntrance
import app.valen.ui.components.NameField
import app.valen.ui.components.QuietButton
import app.valen.ui.components.Toggle
import app.valen.ui.components.rememberPageEntrance
import app.valen.ui.components.rise
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private enum class AutoSkipPage { Main, Genres, Songs }

@Immutable
data class AutoSkipRequest(
    val currentTrack: Track?,
    val anchor: Rect?,
    val id: Long,
)

/** Shared state for the poured-glass Auto Skip menu, hosted beside chrome in [ValenApp]. */
@Stable
class AutoSkipMenuState {
    var request by mutableStateOf<AutoSkipRequest?>(null)
        private set
    private var opened = 0L

    fun open(currentTrack: Track?, anchor: Rect? = null) {
        request = AutoSkipRequest(currentTrack, anchor, ++opened)
    }

    fun close() {
        request = null
    }
}

val LocalAutoSkipMenu = staticCompositionLocalOf { AutoSkipMenuState() }

private val AutoSkipPanelWidth = 320.dp

private fun AutoSkipRule.shortLabel(): String = when (this) {
    AutoSkipRule.ACOUSTIC -> "Acoustic"
    AutoSkipRule.ACAPELLA -> "Acapella"
    AutoSkipRule.COVERS -> "Covers"
    AutoSkipRule.INSTRUMENTAL -> "Instrumental"
    AutoSkipRule.REMIXES -> "Remixes"
    AutoSkipRule.LIVE -> "Live"
    AutoSkipRule.SPED_UP -> "Sped up"
    AutoSkipRule.SLOWED_DOWN -> "Slowed down"
    AutoSkipRule.RADIO_CENSORED -> "Radio / Clean"
    AutoSkipRule.CHRISTMAS -> "Christmas"
    AutoSkipRule.LIKED -> "Liked songs"
    AutoSkipRule.NOT_LIKED -> "Not liked songs"
}

/**
 * Trigger button for Auto Skip — matches [MoreButton] and opens Valen's poured-glass
 * [AutoSkipMenuHost] anchored directly to this button on desktop, or as a [PouredSheet] on phone.
 */
@Composable
fun AutoSkipButton(
    coordinator: PlaybackCoordinator,
    currentTrack: Track?,
    modifier: Modifier = Modifier,
    iconSize: Dp = 20.dp,
    inactiveTint: Color = ValenColors.Text2,
) {
    val menu = LocalAutoSkipMenu.current
    val compact = LocalChrome.current.compact
    val config by remember(coordinator) {
        coordinator.settings.map { it.autoSkip }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.autoSkip)
    val active = config.enabled && config.activeCount > 0
    val placed = if (compact) null else remember { arrayOfNulls<LayoutCoordinates>(1) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = if (placed != null) modifier.onPlaced { placed[0] = it } else modifier,
    ) {
        IconTap(
            icon = Icons.Rounded.FastForward,
            label = if (active) "Auto Skip (${config.activeCount} active)" else "Auto Skip",
            onClick = {
                val anchor = placed?.get(0)?.takeIf { it.isAttached }?.boundsInRoot()
                menu.open(currentTrack, anchor = anchor)
            },
            tint = if (active) ValenColors.Primary else inactiveTint,
            iconSize = iconSize,
        )
        if (active) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 5.dp)
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(ValenColors.Primary),
            )
        }
    }
}

/**
 * Draws the open Auto Skip menu using Valen's native [PouredPanel] (frosted liquid glass anchored
 * to the trigger button on desktop) and [PouredSheet] on phone — identical in surface, motion,
 * row rhythm, and sub-page transitions to [SongMenuHost] and [ProviderPickerHost].
 */
@Composable
fun AutoSkipMenuHost(
    coordinator: PlaybackCoordinator,
    compact: Boolean,
    modifier: Modifier = Modifier,
    start: Dp = 0.dp,
    bottom: Dp = 0.dp,
) {
    val state = LocalAutoSkipMenu.current
    val songMenu = LocalSongMenu.current
    val playlistMenu = LocalPlaylistMenu.current
    val picker = LocalProviderPicker.current
    val request = state.request
    LaunchedEffect(request?.id) {
        if (request != null) {
            songMenu.close()
            playlistMenu.close()
            picker.close()
        }
    }
    var shown by remember { mutableStateOf<AutoSkipRequest?>(null) }
    if (request != null && request.id != shown?.id) shown = request
    val current = shown ?: return
    val open = request?.id == current.id
    var page by remember(current.id) { mutableStateOf(AutoSkipPage.Main) }
    val reduced = LocalReducedMotion.current

    SystemBack(enabled = open) {
        if (page != AutoSkipPage.Main) page = AutoSkipPage.Main else state.close()
    }
    val gone = { if (state.request == null) shown = null }

    val body: @Composable (Boolean) -> Unit = { glass ->
        val entrance = rememberPageEntrance("auto-skip:${current.id}")
        CompositionLocalProvider(LocalPageEntrance provides entrance) {
            AnimatedContent(
                targetState = page,
                transitionSpec = {
                    if (reduced) {
                        fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                    } else {
                        val forward = targetState != AutoSkipPage.Main
                        val dir = if (forward) 1 else -1
                        (fadeIn(Motion.enter()) + slideInHorizontally(Motion.enter()) { it / 6 * dir }) togetherWith
                            (fadeOut(Motion.exit()) + slideOutHorizontally(Motion.exit()) { -it / 6 * dir })
                    }
                },
                label = "autoSkipPage",
            ) { shownPage ->
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(Space.step4),
                ) {
                    when (shownPage) {
                        AutoSkipPage.Main -> AutoSkipMainPage(
                            coordinator = coordinator,
                            currentTrack = current.currentTrack,
                            glass = glass,
                            onGenres = { page = AutoSkipPage.Genres },
                            onSongs = { page = AutoSkipPage.Songs },
                            onClose = state::close,
                        )
                        AutoSkipPage.Genres -> AutoSkipGenresPage(
                            coordinator = coordinator,
                            glass = glass,
                            onBack = { page = AutoSkipPage.Main },
                        )
                        AutoSkipPage.Songs -> AutoSkipSongsPage(
                            coordinator = coordinator,
                            glass = glass,
                            onBack = { page = AutoSkipPage.Main },
                        )
                    }
                }
            }
        }
    }

    Box(modifier = modifier) {
        if (compact) {
            PouredSheet(
                key = current.id,
                open = open,
                onDismiss = state::close,
                onGone = gone,
                closeLabel = "Close Auto Skip menu",
            ) { body(false) }
        } else {
            PouredPanel(
                key = current.id,
                open = open,
                anchor = current.anchor,
                alignEnd = true,
                sweepKey = null,
                start = start,
                bottom = bottom,
                width = AutoSkipPanelWidth,
                closeLabel = "Close Auto Skip menu",
                onDismiss = state::close,
                onGone = gone,
            ) { body(true) }
        }
    }
}

@Composable
private fun AutoSkipMainPage(
    coordinator: PlaybackCoordinator,
    currentTrack: Track?,
    glass: Boolean,
    onGenres: () -> Unit,
    onSongs: () -> Unit,
    onClose: () -> Unit,
) {
    val settings by coordinator.settings.collectAsState()
    val config = settings.autoSkip
    val fill = stepFill(glass)
    val hasAny = config.rules.isNotEmpty() || config.skippedGenres.isNotEmpty() || config.skippedSongs.isNotEmpty()

    Text(
        text = "Auto Skip",
        style = MaterialTheme.typography.labelLarge,
        color = ValenColors.Text2,
        maxLines = 1,
        modifier = Modifier.padding(horizontal = Space.step2, vertical = Space.step1).rise(0),
    )
    Spacer(Modifier.height(Space.step2))

    val topRows = buildList<@Composable () -> Unit> {
        add {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .padding(horizontal = Space.step4, vertical = Space.step2),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (config.enabled) "Active" else "Off",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (config.enabled && config.activeCount > 0) ValenColors.Primary else ValenColors.Text,
                        maxLines = 1,
                    )
                    Text(
                        text = if (config.activeCount > 0) {
                            "${config.activeCount} rule${if (config.activeCount == 1) "" else "s"} on"
                        } else {
                            "Toggle rules below"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text3,
                        maxLines = 1,
                    )
                }
                Toggle(
                    checked = config.enabled,
                    onChange = coordinator::setAutoSkipEnabled,
                    label = "Enable Auto Skip",
                )
            }
        }
        if (currentTrack != null) {
            val currentRec = recordingKey(currentTrack.title, currentTrack.artist)
            val alreadySkipped = config.skippedSongs.any { it.recordingKey == currentRec }
            add {
                MenuRow(
                    icon = Icons.Rounded.Block,
                    label = if (alreadySkipped) "Allow this song" else "Skip this song",
                    onClick = {
                        if (alreadySkipped) {
                            coordinator.removeAutoSkipSong(currentRec)
                        } else {
                            coordinator.addAutoSkipSong(currentTrack)
                            onClose()
                        }
                    },
                ) {
                    Text(
                        text = currentTrack.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (alreadySkipped) ValenColors.Primary else ValenColors.Text3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = Space.step2).width(88.dp),
                    )
                }
            }
        }
        add {
            MenuRow(
                icon = Icons.Rounded.GraphicEq,
                label = "Skip genres",
                onClick = onGenres,
            ) {
                Text(
                    text = when {
                        config.skippedGenres.isEmpty() -> "None"
                        config.skippedGenres.size == 1 -> config.skippedGenres.first()
                        else -> "${config.skippedGenres.size}"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (config.skippedGenres.isNotEmpty()) ValenColors.Primary else ValenColors.Text3,
                    maxLines = 1,
                )
                Chevron()
            }
        }
        add {
            MenuRow(
                icon = Icons.Rounded.VisibilityOff,
                label = "Skipped songs",
                onClick = onSongs,
            ) {
                Text(
                    text = if (config.skippedSongs.isEmpty()) "None" else "${config.skippedSongs.size}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (config.skippedSongs.isNotEmpty()) ValenColors.Primary else ValenColors.Text3,
                    maxLines = 1,
                )
                Chevron()
            }
        }
        if (hasAny) {
            add {
                MenuRow(
                    icon = Icons.Rounded.DeleteSweep,
                    label = "Clear all rules",
                    onClick = { coordinator.clearAutoSkip() },
                )
            }
        }
    }
    Group(rows = topRows, fill = fill, shape = Radii.rowShape, modifier = Modifier.rise(1))

    Spacer(Modifier.height(Space.step4))
    Text(
        text = "Skip types",
        style = MaterialTheme.typography.labelLarge,
        color = ValenColors.Text2,
        maxLines = 1,
        modifier = Modifier.padding(horizontal = Space.step2, vertical = Space.step1).rise(2),
    )
    Spacer(Modifier.height(Space.step2))

    Group(
        rows = AutoSkipRule.entries.map { rule ->
            {
                val checked = rule in config.rules
                MenuRow(
                    icon = null,
                    label = rule.shortLabel(),
                    onClick = { coordinator.toggleAutoSkipRule(rule) },
                ) {
                    CheckMark(on = checked, quiet = true)
                }
            }
        },
        fill = fill,
        shape = Radii.rowShape,
        modifier = Modifier.rise(3),
    )
}

@Composable
private fun AutoSkipGenresPage(
    coordinator: PlaybackCoordinator,
    glass: Boolean,
    onBack: () -> Unit,
) {
    val settings by coordinator.settings.collectAsState()
    val skipped = settings.autoSkip.skippedGenres
    var custom by remember { mutableStateOf("") }
    val fill = stepFill(glass)

    PageHead("Skip genres", onBack, Modifier.rise(0))
    Spacer(Modifier.height(Space.step3))

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radii.rowShape)
            .background(fill)
            .padding(start = Space.step4, end = Space.step2, top = Space.step2, bottom = Space.step2)
            .rise(1),
    ) {
        NameField(
            value = custom,
            onValue = { custom = it.take(32) },
            onDone = {
                if (custom.isNotBlank()) {
                    coordinator.toggleAutoSkipGenre(custom)
                    custom = ""
                }
            },
            style = MaterialTheme.typography.titleMedium,
            label = "Genre to skip",
            placeholder = "Add a genre to skip",
            autoFocus = false,
            modifier = Modifier.weight(1f),
        )
        QuietButton(
            label = "Add",
            small = true,
            enabled = custom.isNotBlank(),
            onClick = {
                coordinator.toggleAutoSkipGenre(custom)
                custom = ""
            },
        )
    }

    Spacer(Modifier.height(Space.step4))
    val allGenres = remember(skipped) {
        (skipped + GenreCatalog.QuickSkipGenres).distinctBy { it.lowercase() }
    }
    Group(
        rows = allGenres.map { genre ->
            {
                val selected = skipped.any { it.equals(genre, ignoreCase = true) }
                MenuRow(
                    icon = null,
                    label = genre,
                    onClick = { coordinator.toggleAutoSkipGenre(genre) },
                ) {
                    CheckMark(on = selected, quiet = true)
                }
            }
        },
        fill = fill,
        shape = Radii.rowShape,
        modifier = Modifier.rise(2),
    )
}

@Composable
private fun AutoSkipSongsPage(
    coordinator: PlaybackCoordinator,
    glass: Boolean,
    onBack: () -> Unit,
) {
    val settings by coordinator.settings.collectAsState()
    val songs = settings.autoSkip.skippedSongs
    val fill = stepFill(glass)

    PageHead("Skipped songs", onBack, Modifier.rise(0))
    Spacer(Modifier.height(Space.step3))

    if (songs.isEmpty()) {
        Text(
            text = "No songs on your skip list yet. Use \"Skip this song\" on the main Auto Skip page while a track is playing.",
            style = MaterialTheme.typography.bodyMedium,
            color = ValenColors.Text3,
            modifier = Modifier.padding(horizontal = Space.step2, vertical = Space.step2).rise(1),
        )
    } else {
        Group(
            rows = songs.map { song ->
                {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(start = Space.step4, end = Space.step2, top = Space.step2, bottom = Space.step2),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = ValenColors.Text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = song.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = ValenColors.Text3,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconTap(
                            icon = Icons.Rounded.Close,
                            label = "Remove ${song.title}",
                            onClick = { coordinator.removeAutoSkipSong(song.recordingKey) },
                            tint = ValenColors.Text2,
                            iconSize = 18.dp,
                            size = 38.dp,
                        )
                    }
                }
            },
            fill = fill,
            shape = Radii.rowShape,
            modifier = Modifier.rise(1),
        )
    }
}
