/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.menu

import androidx.compose.material.icons.rounded.Person
import app.valen.ui.artist.LocalBrowser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlaylistManager
import app.valen.core.ProviderId
import app.valen.core.SleepTimer
import app.valen.core.SoundPresets
import app.valen.core.TranslationLanguages
import app.valen.ui.components.FilterPill
import app.valen.core.Track
import app.valen.core.webLink
import app.valen.ui.LocalAppScope
import app.valen.ui.canKeepScreenOn
import app.valen.ui.components.Artwork
import app.valen.ui.components.Group
import app.valen.ui.components.IconTap
import app.valen.ui.components.NameField
import app.valen.ui.components.PlaylistCover
import app.valen.ui.components.QuietButton
import app.valen.ui.components.Toggle
import app.valen.ui.components.VolumeSlider
import app.valen.ui.components.playlistDetail
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.rise
import app.valen.ui.components.tap
import app.valen.ui.rememberSystemShare
import app.valen.ui.screens.openLink
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.TrackType
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import app.valen.ui.util.formatTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One thing the menu can do: as a tile at the top, or as a row under them. */
private class Action(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
    val chevron: Boolean = false,
)

/** The quick tiles: a component's own measurement. */
private val TileHeight = 96.dp
private val RowHeight = 52.dp

/** The step a tile or a group stands on: a white veil on glass, the next surface on the sheet. */
internal fun stepFill(glass: Boolean): Color = if (glass) ValenColors.Fill else ValenColors.Surface2

/**
 * The song, its heart, four quick things as tiles (the most likely first), then the rest as rows.
 * From a list: play next, add to queue, radio, add to playlist. From the player, where the song is
 * already playing: radio, add to playlist, share, open — and the player's own settings below.
 */
@Composable
internal fun MainPage(
    request: MenuRequest,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    glass: Boolean,
    onPage: (MenuPage) -> Unit,
    onClose: () -> Unit,
    onSound: () -> Unit = {},
) {
    val track = request.track
    val origin = request.origin
    val scope = LocalAppScope.current
    val all by playlists.library.playlists.collectAsState()
    val snapshot by coordinator.nowPlaying.collectAsState()
    val settings by coordinator.settings.collectAsState()
    val sleep by coordinator.sleep.collectAsState()
    val liked = all.firstOrNull { it.isLiked }?.tracks?.any { it.key == track.key } == true
    val isCurrent = snapshot?.track?.key == track.key
    val link = track.webLink()
    val share = rememberSystemShare()
    val clipboard = LocalClipboardManager.current
    val uri = LocalUriHandler.current
    val fill = stepFill(glass)
    val browser = LocalBrowser.current
    val openSignalPath = app.valen.ui.LocalSignalPathOpener.current
    val loopTapeHost = app.valen.ui.LocalLoopTapeHost.current
    val openTagEditor = app.valen.ui.LocalTagEditorOpener.current
    val abLoop by coordinator.abLoop.collectAsState()

    val candidates = buildList {
        if (origin != MenuOrigin.Player && !isCurrent) {
            add(Action(Icons.Rounded.QueuePlayNext, "Play next", { coordinator.playNext(track); onClose() }))
            if (origin !is MenuOrigin.Queue) add(Action(Icons.AutoMirrored.Rounded.QueueMusic, "Add to queue", { coordinator.enqueue(track); onClose() }))
        }
        add(Action(Icons.Rounded.Sensors, "Start radio", { scope.launch { coordinator.startRadio(track) }; onClose() }))
        add(Action(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist", { onPage(MenuPage.AddToPlaylist) }, chevron = true))
        add(Action(Icons.Rounded.Person, "Go to artist", { browser.openArtistOf(track.artist); onClose() }))
        add(
            Action(Icons.Rounded.Share, "Share", {
                val text = link ?: "${track.title} · ${track.artist}"
                if (!share(track.title, text)) {
                    clipboard.setText(AnnotatedString(text))
                    coordinator.confirm(if (link != null) "Link copied" else "Copied")
                }
                onClose()
            }),
        )
        if (link != null) {
            add(Action(Icons.AutoMirrored.Rounded.OpenInNew, "Open on ${track.provider.short}", { openLink(uri, link); onClose() }))
        }
    }
    val tiles = candidates.take(4)
    val overflow = candidates.drop(4)

    MenuHeader(track = track, liked = liked, onLike = { scope.launch { playlists.library.toggleLiked(track) } }, modifier = Modifier.rise(0))
    Spacer(Modifier.height(Space.step4))
    Column(verticalArrangement = Arrangement.spacedBy(Space.step2)) {
        tiles.chunked(2).forEachIndexed { r, pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.step2), modifier = Modifier.rise(1 + r)) {
                pair.forEach { MenuTile(it, fill, Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }

    val rows = buildList<@Composable () -> Unit> {
        if (origin == MenuOrigin.Lyrics) {
            add {
                val offsetMs = coordinator.lyricsOffsetFor(track)
                MenuRow(Icons.Rounded.Schedule, "Lyrics timing", onClick = { onPage(MenuPage.LyricsOffset) }) {
                    Text(
                        text = if (offsetMs == 0L) "0 ms" else "${if (offsetMs > 0) "+" else ""}$offsetMs ms",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (offsetMs != 0L) ValenColors.Primary else ValenColors.Text2,
                    )
                    Chevron()
                }
            }
            add {
                val translateSummary = translateRowSummary(settings.lyricsTranslateLang, settings.lyricsRomanize)
                val active = settings.lyricsTranslateLang != null || settings.lyricsRomanize
                MenuRow(
                    Icons.Rounded.Translate,
                    "Translate lyrics",
                    onClick = { onPage(MenuPage.TranslateLang) },
                ) {
                    Text(
                        text = translateSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (active) ValenColors.Primary else ValenColors.Text2,
                        maxLines = 1,
                    )
                    Chevron()
                }
            }
            add {
                MenuRow(Icons.Rounded.Share, "Share lyric poster", onClick = { onPage(MenuPage.ShareLyric) }) {
                    Chevron()
                }
            }
        }
        if (origin == MenuOrigin.Player) {
            if (!glass) {
                add {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(horizontal = Space.step4),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = ValenColors.Text, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(Space.step3))
                        VolumeSlider(
                            volume = settings.volume,
                            onVolume = { v -> scope.launch { coordinator.setVolume(v) } },
                            railWidth = null,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            add {
                val signalInfo = snapshot?.signal
                val shortSignal = signalInfo?.sampleRateHz?.takeIf { it > 0 }?.let {
                    app.valen.core.AudioSignalInfo.formatSampleRate(it)
                } ?: signalInfo?.codec?.substringBefore('/')?.trim()?.takeIf { it.isNotBlank() } ?: "Inspect"
                MenuRow(Icons.Rounded.Tune, "Signal path", onClick = { onClose(); openSignalPath() }) {
                    Text(
                        text = shortSignal,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ValenColors.Text2,
                        maxLines = 1,
                    )
                    Chevron()
                }
            }
            if (snapshot?.isLive != true) {
                add {
                    val loopForThis = abLoop?.takeIf { it.trackKey == track.key }
                    val loopLabel = when {
                        loopForThis?.isActive == true -> "${formatTime(loopForThis.startMs ?: 0L)} – ${formatTime(loopForThis.endMs ?: 0L)}"
                        loopForThis?.hasStart == true -> "A at ${formatTime(loopForThis.startMs ?: 0L)}"
                        else -> "Off"
                    }
                    MenuRow(
                        Icons.Rounded.Repeat,
                        "A–B loop",
                        onClick = {
                            onClose()
                            loopTapeHost.open()
                        },
                    ) {
                        Text(
                            text = loopLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (loopForThis?.isActive == true) ValenColors.Primary else ValenColors.Text2,
                            maxLines = 1,
                        )
                        Chevron()
                    }
                }
            }
            add {
                val isPod = coordinator.isPodcast(track)
                val podSpeed = settings.podcasts.speedFor(track)
                val podSummary = when {
                    !isPod -> "Off"
                    kotlin.math.abs(podSpeed - 1f) >= 0.02f -> "${((podSpeed * 100).toInt() / 100f).toString().trimEnd('0').trimEnd('.')}×"
                    else -> "On"
                }
                MenuRow(Icons.Rounded.Podcasts, "Podcast", onClick = { onPage(MenuPage.Podcast) }) {
                    Text(
                        text = podSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isPod) ValenColors.Primary else ValenColors.Text2,
                        maxLines = 1,
                    )
                    Chevron()
                }
            }
            add {
                MenuRow(Icons.Rounded.Bedtime, "Sleep timer", onClick = { onPage(MenuPage.Sleep) }) {
                    Text(
                        text = sleepLabel(sleep),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (sleep != null) ValenColors.Primary else ValenColors.Text2,
                    )
                    Chevron()
                }
            }
            if (canKeepScreenOn) {
                add {
                    MenuRow(Icons.Rounded.BrightnessHigh, "Keep screen on", onClick = { coordinator.setKeepScreenOn(!settings.keepScreenOn) }) {
                        Toggle(checked = settings.keepScreenOn, onChange = coordinator::setKeepScreenOn, label = "Keep screen on")
                    }
                }
            }
            add {
                val offsetMs = coordinator.lyricsOffsetFor(track)
                MenuRow(Icons.Rounded.Schedule, "Lyrics timing", onClick = { onPage(MenuPage.LyricsOffset) }) {
                    Text(
                        text = if (offsetMs == 0L) "0 ms" else "${if (offsetMs > 0) "+" else ""}$offsetMs ms",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (offsetMs != 0L) ValenColors.Primary else ValenColors.Text2,
                    )
                    Chevron()
                }
            }
            add {
                val translateSummary = translateRowSummary(settings.lyricsTranslateLang, settings.lyricsRomanize)
                val active = settings.lyricsTranslateLang != null || settings.lyricsRomanize
                MenuRow(
                    Icons.Rounded.Translate,
                    "Translate lyrics",
                    onClick = { onPage(MenuPage.TranslateLang) },
                ) {
                    Text(
                        text = translateSummary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (active) ValenColors.Primary else ValenColors.Text2,
                        maxLines = 1,
                    )
                    Chevron()
                }
            }
            add {
                MenuRow(Icons.Rounded.Share, "Share lyric poster", onClick = { onPage(MenuPage.ShareLyric) }) {
                    Chevron()
                }
            }
        }
        val editableLocalPath = when {
            track.provider == ProviderId.LOCAL && !app.valen.core.RadioStation.isLiveRadio(track) -> track.id
            coordinator.isKept(track) -> coordinator.offline?.fileFor(track)
            else -> null
        }
        if (editableLocalPath != null && coordinator.tagEditor != null) {
            add {
                val editTarget = if (track.provider == ProviderId.LOCAL) track else track.copy(id = editableLocalPath, provider = ProviderId.LOCAL)
                MenuRow(Icons.Rounded.Edit, "Edit tags", onClick = { onClose(); openTagEditor(editTarget) }) {
                    Chevron()
                }
            }
        }
        add {
            MenuRow(Icons.Rounded.Info, "Credits & about", onClick = { onPage(MenuPage.Credits) }) {
                Chevron()
            }
        }
        val shelf = coordinator.offline
        if (shelf != null && track.provider != app.valen.core.ProviderId.LOCAL) {
            add { DownloadRow(track, shelf, coordinator) }
        }
        val syncController = coordinator.sync
        val connectedPeers by (syncController?.peers?.collectAsState() ?: remember { mutableStateOf(emptyList()) })
        val firstConnectedPeer = connectedPeers.firstOrNull { it.connected }
        if (syncController != null && firstConnectedPeer != null && track.provider != ProviderId.LOCAL) {
            add {
                MenuRow(
                    icon = Icons.Rounded.Devices,
                    label = "Play on ${firstConnectedPeer.name}",
                    onClick = {
                        scope.launch {
                            syncController.sendCommand(firstConnectedPeer.deviceId, app.valen.core.RemoteCommand.PlayTrack(track))
                                .onSuccess { coordinator.confirm("Playing on ${firstConnectedPeer.name}") }
                                .onFailure { err -> coordinator.confirm(err.message ?: "Could not reach ${firstConnectedPeer.name}") }
                        }
                        onClose()
                    },
                )
            }
            add {
                MenuRow(
                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                    label = "Queue on ${firstConnectedPeer.name}",
                    onClick = {
                        scope.launch {
                            syncController.sendCommand(firstConnectedPeer.deviceId, app.valen.core.RemoteCommand.Enqueue(track))
                                .onSuccess { coordinator.confirm("Queued on ${firstConnectedPeer.name}") }
                                .onFailure { err -> coordinator.confirm(err.message ?: "Could not reach ${firstConnectedPeer.name}") }
                        }
                        onClose()
                    },
                )
            }
        }
        overflow.forEach { action ->
            add { MenuRow(action.icon, action.label, onClick = action.onClick) { if (action.chevron) Chevron() } }
        }
        // The engine's memory: leave this artist, or this very upload, out of what Valen makes.
        // Pressed again the same row puts them back, so a slip is undone where it was made.
        add {
            val disliked = coordinator.isDisliked(track)
            MenuRow(
                icon = Icons.Rounded.ThumbDown,
                label = if (disliked) "More like this" else "Less like this",
                onClick = { coordinator.toggleDisliked(track); onClose() },
            ) {
                Text(
                    text = if (disliked) "Left out of mixes" else track.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (disliked) ValenColors.Primary else ValenColors.Text3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        add {
            val hidden = coordinator.isHiddenFromMixes(track)
            MenuRow(
                icon = Icons.Rounded.VisibilityOff,
                label = if (hidden) "Recommend this song again" else "Don't recommend this song",
                onClick = { coordinator.toggleHiddenFromMixes(track); onClose() },
            ) {
                if (hidden) {
                    Text(
                        text = "Left out of mixes",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ValenColors.Primary,
                        maxLines = 1,
                    )
                }
            }
        }
        when (origin) {
            is MenuOrigin.InPlaylist -> {
                val list = all.firstOrNull { it.id == origin.playlistId }
                    ?: playlists.cachedAccountPlaylist(origin.playlistId)
                if (list != null) {
                    add {
                        MenuRow(
                            icon = Icons.Rounded.RemoveCircleOutline,
                            label = if (list.isLiked) "Remove from Liked songs" else "Remove from this playlist",
                            danger = true,
                            onClick = {
                                scope.launch {
                                    coordinator.reportPlaylistRemoval(playlists.removeTrack(list, track))
                                }
                                onClose()
                            },
                        )
                    }
                }
            }
            is MenuOrigin.Queue -> add {
                MenuRow(
                    icon = Icons.Rounded.RemoveCircleOutline,
                    label = "Remove from queue",
                    danger = true,
                    onClick = {
                        val queue = coordinator.queue.value
                        val at = origin.index.takeIf { queue.getOrNull(it)?.key == track.key } ?: queue.indexOfFirst { it.key == track.key }
                        if (at >= 0) coordinator.removeAt(at)
                        onClose()
                    },
                )
            }
            else -> Unit
        }
    }
    if (rows.isNotEmpty()) {
        Spacer(Modifier.height(Space.step3))
        Group(rows = rows, fill = fill, shape = Radii.rowShape, modifier = Modifier.rise(4))
    }
}

/**
 * The song on this device: Download, then its progress in place ("Waiting", "40 %"), then
 * Remove download. A song kept because a downloaded playlist has it says so and is left to the
 * list; one no service could offer says why, and a press tries again.
 */
@Composable
private fun DownloadRow(track: Track, shelf: app.valen.core.OfflineShelf, coordinator: PlaybackCoordinator) {
    val scope = LocalAppScope.current
    val state by shelf.state.collectAsState()
    val key = track.key
    val fraction = state.fetching[key]
    when {
        fraction != null || key in state.waiting -> MenuRow(Icons.Rounded.Downloading, "Downloading", onClick = null) {
            Text(
                text = if (fraction == null) "Waiting" else "${(fraction * 100).toInt()} %",
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = ValenColors.Primary,
                maxLines = 1,
            )
        }
        key in state.kept && key in state.singles -> MenuRow(
            Icons.Rounded.DownloadDone,
            "Remove download",
            onClick = {
                scope.launch { shelf.forgetSong(track) }
                coordinator.confirm("Removed from this device")
            },
        ) {
            Text("On this device", style = MaterialTheme.typography.bodyMedium, color = ValenColors.Text2, maxLines = 1)
        }
        key in state.kept -> MenuRow(Icons.Rounded.DownloadDone, "Downloaded", onClick = null) {
            Text("With a playlist", style = MaterialTheme.typography.bodyMedium, color = ValenColors.Text2, maxLines = 1)
        }
        else -> MenuRow(Icons.Rounded.Download, "Download", onClick = { shelf.keepSong(track) }) {
            state.unavailable[key]?.let {
                Text("Not found", style = MaterialTheme.typography.bodyMedium, color = ValenColors.Text3, maxLines = 1)
            }
        }
    }
}

/** "Off", "23 min", "End of song": the timer as the row beside it says it. */
private fun sleepLabel(sleep: SleepTimer?): String = when (sleep) {
    null -> "Off"
    SleepTimer.EndOfSong -> "End of song"
    is SleepTimer.At -> {
        val left = ((sleep.endsAt - System.currentTimeMillis()).coerceAtLeast(0) + 59_999) / 60_000
        "$left min"
    }
}

/**
 * Every playlist but Liked songs — your own, saved service lists and mixes — each with a mark that
 * says whether the song is in it; a press puts it in or takes it out. "New playlist" opens a name typed straight into the row, and the new list is made
 * with the song already in it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddToPlaylistPage(
    track: Track,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    glass: Boolean,
    onBack: () -> Unit,
) {
    val scope = LocalAppScope.current
    val all by playlists.library.playlists.collectAsState()
    val accounts by playlists.accounts.collectAsState()
    val sessions by coordinator.sessions.collectAsState()
    val connected = remember(sessions) { sessions.filterValues { it is app.valen.core.SessionState.Connected }.keys }
    LaunchedEffect(connected) { scope.launch { playlists.loadAccounts(connected) } }
    val savedSources = all.mapNotNull { it.source?.key }.toSet()
    val live = ProviderId.services.filter { it in connected }.flatMap { accounts[it]?.playlists.orEmpty() }.filter { it.sourceKey !in savedSources }.distinctBy { it.sourceKey }
    val targets = remember(connected) { listOf<ProviderId?>(null) + ProviderId.services.filter { it in connected } }
    var adding by remember { mutableStateOf<String?>(null) }
    // Every list but Liked songs: your own, saved service lists and mixes (their additions are kept).
    val own = all.filter { it.takesSongs }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var destination by remember { mutableStateOf<ProviderId?>(null) }

    fun create() {
        val wanted = name
        val target = destination
        naming = false
        name = ""
        destination = null
        scope.launch {
            when (val created = playlists.createPlaylist(wanted, target)) {
                is app.valen.core.PlaylistCreateResult.Created ->
                    coordinator.reportPlaylistAddition(playlists.addTrack(created.playlist, track))
                is app.valen.core.PlaylistCreateResult.Failed ->
                    coordinator.reportPlaylistCreation(created)
            }
        }
    }

    PageHead("Add to playlist", onBack, Modifier.rise(0))
    Spacer(Modifier.height(Space.step3))
    val rows = buildList<@Composable () -> Unit> {
        add {
            if (naming) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(start = Space.step3, end = Space.step2, top = Space.step2, bottom = Space.step2),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        AddMark()
                        Spacer(Modifier.width(Space.step3))
                        NameField(
                            value = name,
                            onValue = { name = it },
                            onDone = { create() },
                            onCancel = { naming = false; name = ""; destination = null },
                            style = MaterialTheme.typography.titleMedium,
                            label = "Playlist name",
                            modifier = Modifier.weight(1f),
                        )
                        QuietButton(label = "Create", small = true, onClick = { create() })
                    }
                    if (targets.size > 1) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                            verticalArrangement = Arrangement.spacedBy(Space.step1),
                            modifier = Modifier.padding(top = Space.step1, start = Space.step1),
                        ) {
                            targets.forEach { target ->
                                FilterPill(
                                    label = target?.label ?: "Valen",
                                    selected = destination == target,
                                    onClick = { destination = target },
                                )
                            }
                        }
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .tap(onClick = { naming = true })
                        .padding(horizontal = Space.step3),
                ) {
                    AddMark()
                    Spacer(Modifier.width(Space.step3))
                    Text("New playlist", style = MaterialTheme.typography.titleMedium, color = ValenColors.Text)
                }
            }
        }
        own.forEach { list ->
            add {
                val contained = playlists.trackIn(list, track)
                val inside = contained != null
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .semantics { contentDescription = if (inside) "In ${list.name}" else "Add to ${list.name}" }
                        .tap(onClick = {
                            if (adding == null) {
                                adding = list.id
                                scope.launch {
                                    try {
                                        if (inside) {
                                            coordinator.reportPlaylistRemoval(playlists.removeTrack(list, contained!!))
                                        } else {
                                            coordinator.reportPlaylistAddition(playlists.addTrack(list, track))
                                        }
                                    } finally { adding = null }
                                }
                            }
                        })
                        .padding(start = Space.step3, end = Space.step4),
                ) {
                    PlaylistCover(playlist = list, size = 40.dp, shape = Radii.coverShape, iconSize = 18.dp)
                    Column(Modifier.weight(1f).padding(horizontal = Space.step3)) {
                        Text(list.name, style = MaterialTheme.typography.titleMedium, color = ValenColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (adding == list.id) (if (inside) "Removing…" else "Adding…") else playlistDetail(list),
                            style = MaterialTheme.typography.bodySmall,
                            color = ValenColors.Text2,
                            maxLines = 1,
                        )
                    }
                    CheckMark(inside)
                }
            }
        }
        live.forEach { ref ->
            add {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)
                        .semantics { contentDescription = "Add to ${ref.name}" }
                        .tap(onClick = {
                            if (adding == null) {
                                adding = ref.sourceKey
                                scope.launch {
                                    try {
                                        coordinator.reportPlaylistAddition(playlists.addTrack(ref, track))
                                    } finally { adding = null }
                                }
                            }
                        }).padding(start = Space.step3, end = Space.step4),
                ) {
                    AddMark()
                    Column(Modifier.weight(1f).padding(horizontal = Space.step3)) {
                        Text(ref.name, style = MaterialTheme.typography.titleMedium, color = ValenColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (adding == ref.sourceKey) "Adding…" else ref.provider.label, style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
                    }
                }
            }
        }
    }
    Group(rows = rows, fill = stepFill(glass), shape = Radii.rowShape, modifier = Modifier.rise(1))
    connected.forEach { provider ->
        val account = accounts[provider]
        if (account?.loading == true) Text("Loading ${provider.label} playlists…", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
        account?.error?.let { reason ->
            Text(reason, style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
            QuietButton(label = "Retry ${provider.label}", small = true, onClick = { scope.launch { playlists.loadAccount(provider, force = true) } })
        }
    }
    if (own.isEmpty() && live.isEmpty() && !naming && accounts.values.none { it.loading }) {
        Text(
            text = "Your playlists show here.",
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text2,
            modifier = Modifier.padding(top = Space.step3, start = Space.step1).rise(2),
        )
    }
}

/**
 * The sleep timer: how long, or to the end of the song. While one runs, a ring drains with the
 * time left (or with the song, for "End of song") beside the countdown.
 */
@Composable
internal fun SleepPage(coordinator: PlaybackCoordinator, glass: Boolean, onBack: () -> Unit) {
    val sleep by coordinator.sleep.collectAsState()
    val snapshot by coordinator.nowPlaying.collectAsState()
    val position = app.valen.ui.components.rememberPosition(coordinator)
    // A second's tick only while a wall-clock sleep timer is active.
    val second by produceState(System.currentTimeMillis(), sleep is SleepTimer.At) {
        if (sleep !is SleepTimer.At) return@produceState
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    PageHead("Sleep timer", onBack, Modifier.rise(0))
    Spacer(Modifier.height(Space.step3))
    AnimatedVisibility(
        visible = sleep != null,
        enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
        exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
    ) {
        val timer = sleep
        val (left, whole) = when (timer) {
            is SleepTimer.At -> (timer.endsAt - second).coerceAtLeast(0L) to timer.minutes * 60_000L
            else -> {
                val d = snapshot?.durationMs?.takeIf { it > 0 } ?: 1L
                (d - position.value).coerceAtLeast(0) to d
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = Space.step1, bottom = Space.step4),
        ) {
            DrainRing(fraction = (left.toFloat() / whole).coerceIn(0f, 1f))
            Spacer(Modifier.width(Space.step4))
            Column(Modifier.weight(1f)) {
                Text(formatTime(left), style = TrackType.headline.copy(fontFeatureSettings = "tnum"), color = ValenColors.Text)
                Text(
                    text = if (timer is SleepTimer.At) "until the music stops" else "Stops when this song ends",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                )
            }
            if (timer is SleepTimer.At) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.step1)) {
                    QuietButton(label = "-1m", small = true, onClick = { coordinator.nudgeSleep(-60_000L) })
                    QuietButton(label = "+1m", small = true, onClick = { coordinator.nudgeSleep(60_000L) })
                }
            }
        }
    }
    val chosen = (sleep as? SleepTimer.At)?.minutes
    val options = listOf(15 to "15 min", 30 to "30 min", 45 to "45 min", 60 to "1 hour")
    val rows = buildList<@Composable () -> Unit> {
        options.forEach { (minutes, label) ->
            add {
                MenuRow(null, label, onClick = { coordinator.sleepIn(minutes) }) { CheckMark(chosen == minutes, quiet = true) }
            }
        }
        add {
            MenuRow(null, "End of song", onClick = { coordinator.sleepAtEndOfSong() }) {
                CheckMark(sleep == SleepTimer.EndOfSong, quiet = true)
            }
        }
        if (sleep != null) {
            add { MenuRow(null, "Turn off", danger = true, onClick = { coordinator.cancelSleep() }) }
        }
    }
    Group(rows = rows, fill = stepFill(glass), shape = Radii.rowShape, modifier = Modifier.rise(1))
}

/** The song at the top of the menu: its cover, its two lines, and its heart. */
@Composable
private fun MenuHeader(track: Track, liked: Boolean, onLike: () -> Unit, modifier: Modifier = Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth()) {
        Artwork(url = track.artworkUrl, shape = Radii.coverShape, contentDescription = null, iconSize = 22.dp, modifier = Modifier.size(52.dp))
        Column(Modifier.weight(1f).padding(horizontal = Space.step3)) {
            Text(track.title, style = MaterialTheme.typography.titleLarge, color = ValenColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${track.artist}  ·  ${track.provider.short}",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LiquidHeart(liked = liked, onToggle = onLike)
    }
}

/** A quick thing: its glyph in the top corner, its name at the foot, on one raised step. */
@Composable
private fun MenuTile(action: Action, fill: Color, modifier: Modifier = Modifier) {
    MenuTile(
        icon = action.icon,
        label = action.label,
        fill = fill,
        onClick = action.onClick,
        modifier = modifier,
    )
}

/** A quick menu tile: its glyph at the top, its name at the foot, on one raised step. */
@Composable
internal fun MenuTile(
    icon: ImageVector,
    label: String,
    fill: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val source = rememberInteraction()
    val ink = if (enabled) ValenColors.Text else ValenColors.Text3
    Column(
        modifier = modifier
            .height(TileHeight)
            .then(if (enabled) Modifier.pressScale(source) else Modifier)
            .tap(onClick = onClick, enabled = enabled, shape = Radii.rowShape, source = source, rest = fill)
            .padding(Space.step4),
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
        Spacer(Modifier.weight(1f))
        Text(label, style = MaterialTheme.typography.titleMedium, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A row of a menu group: a glyph, a name, and whatever it shows at its end. */
@Composable
internal fun MenuRow(
    icon: ImageVector?,
    label: String,
    onClick: (() -> Unit)?,
    danger: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val ink = if (danger) ValenColors.Danger else ValenColors.Text
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowHeight)
            .then(if (onClick != null) Modifier.tap(onClick = onClick) else Modifier)
            .padding(start = Space.step4, end = Space.step3),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(Space.step3))
        }
        Text(label, style = MaterialTheme.typography.titleMedium, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
internal fun Chevron() {
    Icon(
        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = ValenColors.Text3,
        modifier = Modifier.padding(start = Space.step1).size(20.dp),
    )
}

/** A sub-page's head: back, and the page's name in the app's voice. */
@Composable
internal fun PageHead(title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth()) {
        IconTap(icon = Icons.AutoMirrored.Rounded.ArrowBack, label = "Back", onClick = onBack, tint = ValenColors.Text)
        Spacer(Modifier.width(Space.step1))
        Text(title, style = MaterialTheme.typography.headlineSmall, color = ValenColors.Text)
    }
}

/** The plus at the head of "New playlist", in a cover-sized well. */
@Composable
private fun AddMark() {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .clip(Radii.coverShape)
            .background(ValenColors.Fill),
    ) {
        Icon(Icons.Rounded.Add, contentDescription = null, tint = ValenColors.Text, modifier = Modifier.size(22.dp))
    }
}

/**
 * Whether the song is in a list (or an option is chosen): an empty ring, or a drop of the primary
 * tone with a tick that springs in. [quiet] leaves the empty ring out, for a list of options.
 */
@Composable
internal fun CheckMark(on: Boolean, quiet: Boolean = false) {
    val reduced = LocalReducedMotion.current
    val grow by animateFloatAsState(if (on) 1f else 0f, if (reduced) Motion.fade() else Motion.squish(), label = "check")
    val ring by animateColorAsState(if (on) ValenColors.Primary else ValenColors.Text3, Motion.standard(), label = "checkRing")
    val primary = ValenColors.Primary
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(28.dp)) {
        Canvas(Modifier.size(22.dp)) {
            val r = size.minDimension / 2f
            if (!quiet) drawCircle(ring, r - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
            if (grow > 0.01f) drawCircle(primary, r * grow.coerceAtMost(1.15f))
        }
        if (grow > 0.01f) {
            Icon(
                Icons.Rounded.Check,
                contentDescription = null,
                tint = ValenColors.OnPrimary,
                modifier = Modifier.size(16.dp).graphicsLayer { scaleX = grow; scaleY = grow },
            )
        }
    }
}

/** A ring of the primary tone that empties as the time runs out, from the top, clockwise. */
@Composable
private fun DrainRing(fraction: Float) {
    val shown by animateFloatAsState(fraction, Motion.standard(), label = "drain")
    val track = ValenColors.Fill
    val primary = ValenColors.Primary
    Canvas(Modifier.size(56.dp)) {
        val stroke = 5.dp.toPx()
        val inset = stroke / 2f
        val box = Size(size.width - stroke, size.height - stroke)
        drawArc(track, 0f, 360f, useCenter = false, topLeft = Offset(inset, inset), size = box, style = Stroke(stroke))
        drawArc(primary, -90f, 360f * shown, useCenter = false, topLeft = Offset(inset, inset), size = box, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

private fun translateRowSummary(lang: String?, romanize: Boolean): String = when {
    lang != null && romanize -> "${TranslationLanguages.labelFor(lang)} · Romanize"
    lang != null -> TranslationLanguages.labelFor(lang)
    romanize -> "Romanize"
    else -> "Off"
}

@Composable
internal fun TranslateLanguagePage(
    coordinator: PlaybackCoordinator,
    glass: Boolean,
    onBack: () -> Unit,
) {
    val settings by coordinator.settings.collectAsState()
    val current = settings.lyricsTranslateLang
    var custom by remember(current) { mutableStateOf(current.orEmpty()) }
    val fill = stepFill(glass)

    PageHead("Translate lyrics", onBack, Modifier.rise(0))
    Spacer(Modifier.height(Space.step3))

    Group(
        rows = listOf {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = RowHeight)
                    .tap(onClick = { coordinator.setLyricsRomanize(!settings.lyricsRomanize) })
                    .padding(horizontal = Space.step4, vertical = Space.step2),
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = Space.step3)) {
                    Text(
                        text = "Romanize lyrics",
                        style = MaterialTheme.typography.titleMedium,
                        color = ValenColors.Text,
                        maxLines = 1,
                    )
                    Text(
                        text = "Show how the words sound, under each line",
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text2,
                        maxLines = 2,
                    )
                }
                Toggle(
                    checked = settings.lyricsRomanize,
                    onChange = coordinator::setLyricsRomanize,
                    label = "Romanize lyrics",
                )
            }
        },
        fill = fill,
        shape = Radii.rowShape,
        modifier = Modifier.rise(1),
    )

    Spacer(Modifier.height(Space.step3))

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = Modifier.fillMaxWidth().rise(2),
    ) {
        androidx.compose.material3.OutlinedTextField(
            value = custom,
            onValueChange = { custom = it },
            placeholder = { Text("Language code (e.g. en, tr, ja)") },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        QuietButton(
            label = "Use",
            small = true,
            onClick = {
                val code = custom.trim().takeIf { it.isNotEmpty() }
                coordinator.setLyricsTranslateLang(code)
                onBack()
            },
        )
    }

    Spacer(Modifier.height(Space.step4))
    val rows = buildList<@Composable () -> Unit> {
        add {
            MenuRow(null, "Off", onClick = { coordinator.setLyricsTranslateLang(null); onBack() }) {
                CheckMark(current == null, quiet = true)
            }
        }
        TranslationLanguages.all.forEach { lang ->
            add {
                MenuRow(
                    null,
                    "${lang.label} (${lang.code})",
                    onClick = { coordinator.setLyricsTranslateLang(lang.code); onBack() },
                ) {
                    CheckMark(current.equals(lang.code, ignoreCase = true), quiet = true)
                }
            }
        }
    }
    Group(rows, fill = fill, modifier = Modifier.rise(3))
}

@Composable
internal fun PodcastPage(
    track: Track,
    coordinator: PlaybackCoordinator,
    glass: Boolean,
    onBack: () -> Unit,
) {
    val scope = LocalAppScope.current
    val settings by coordinator.settings.collectAsState()
    val livePos = app.valen.ui.components.rememberPosition(coordinator)
    val podcasts = settings.podcasts
    val isPod = coordinator.isPodcast(track)
    val speed = podcasts.speedFor(track)
    val bookmarks = podcasts.bookmarks[track.key].orEmpty()
    val posMs = livePos.value
    val fill = stepFill(glass)

    PageHead("Podcast", onBack, Modifier.rise(0))
    Spacer(Modifier.height(Space.step3))

    Group(
        rows = listOf {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = RowHeight)
                    .tap(onClick = { coordinator.toggleManualPodcast(track) })
                    .padding(horizontal = Space.step4, vertical = Space.step2),
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = Space.step3)) {
                    Text("Podcast mode", style = MaterialTheme.typography.titleMedium, color = ValenColors.Text, maxLines = 1)
                    Text(
                        text = "Replay 15s, forward 30s and remember your place",
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text2,
                        maxLines = 2,
                    )
                }
                Toggle(checked = isPod, onChange = { coordinator.toggleManualPodcast(track) }, label = "Podcast mode")
            }
        },
        fill = fill,
        shape = Radii.rowShape,
        modifier = Modifier.rise(1),
    )

    Spacer(Modifier.height(Space.step4))

    // Speed measuring tape: reuses the Sound Notebook's tactile Ruler (0.5× – 3.0×, catches at 1×)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth().rise(2),
    ) {
        val speedText = remember(speed) {
            val hundredths = kotlin.math.round(speed * 100f).toInt()
            val whole = hundredths / 100
            val frac = hundredths % 100
            if (frac == 0) "${whole}×" else "$whole.${frac.toString().padStart(2, '0').trimEnd('0')}×"
        }
        val mood = when {
            speed < 0.98f -> "slower"
            speed > 1.02f -> "faster"
            else -> "normal speed"
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
        ) {
            Text(
                text = speedText,
                style = TrackType.headline.copy(fontFeatureSettings = "tnum"),
                color = if (kotlin.math.abs(speed - 1f) >= 0.02f) ValenColors.Primary else ValenColors.Text,
            )
            Text(
                text = mood,
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
            )
        }
        Spacer(Modifier.height(Space.step1))
        app.valen.ui.sound.Ruler(
            value = speed,
            onValue = { coordinator.setPodcastSpeed(track, it) },
            range = 0.5f..3.0f,
            step = 0.05f,
            mid = 5,
            major = 10,
            tick = { v ->
                val tenths = kotlin.math.round(v * 10f).toInt()
                if (tenths % 10 == 0) "${tenths / 10}×" else "${tenths / 10}.${tenths % 10}×"
            },
            label = "Podcast speed",
            display = { speedText },
            rest = 1.0f,
            spacing = 7.dp,
            enabled = true,
        )
    }

    Spacer(Modifier.height(Space.step3))

    Group(
        rows = listOf(
            {
                MenuRow(
                    icon = null,
                    label = "Voice boost",
                    onClick = { coordinator.setPodcasts { it.copy(voiceBoost = !it.voiceBoost) } },
                ) {
                    Toggle(
                        checked = podcasts.voiceBoost,
                        onChange = { on -> coordinator.setPodcasts { it.copy(voiceBoost = on) } },
                        label = "Voice boost",
                    )
                }
            },
            {
                MenuRow(
                    icon = null,
                    label = "Trim silence",
                    onClick = { coordinator.setPodcasts { it.copy(trimSilence = !it.trimSilence) } },
                ) {
                    Toggle(
                        checked = podcasts.trimSilence,
                        onChange = { on -> coordinator.setPodcasts { it.copy(trimSilence = on) } },
                        label = "Trim silence",
                    )
                }
            },
        ),
        fill = fill,
        shape = Radii.rowShape,
        modifier = Modifier.rise(3),
    )

    Spacer(Modifier.height(Space.step4))

    val bmRows = buildList<@Composable () -> Unit> {
        add {
            MenuRow(
                icon = Icons.Rounded.BookmarkAdd,
                label = "Bookmark at ${formatTime(posMs)}",
                onClick = { coordinator.addPodcastBookmark(track, posMs) },
            )
        }
        bookmarks.forEach { bm ->
            add {
                MenuRow(
                    icon = Icons.Rounded.Bookmark,
                    label = bm.label.ifBlank { formatTime(bm.positionMs) },
                    onClick = { scope.launch { coordinator.seek(bm.positionMs) } },
                ) {
                    if (bm.label.isNotBlank()) {
                        Text(
                            text = formatTime(bm.positionMs),
                            style = timeStyle(),
                            color = ValenColors.Text3,
                            modifier = Modifier.padding(end = Space.step1),
                        )
                    }
                    IconTap(
                        icon = Icons.Rounded.Close,
                        label = "Remove bookmark",
                        onClick = { coordinator.removePodcastBookmark(track, bm.id) },
                        tint = ValenColors.Text3,
                        iconSize = 16.dp,
                        size = 32.dp,
                    )
                }
            }
        }
    }
    Group(rows = bmRows, fill = fill, shape = Radii.rowShape, modifier = Modifier.rise(4))
}
