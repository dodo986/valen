/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.menu

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.HideImage
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.core.ImportResult
import app.valen.core.PlaybackCoordinator
import app.valen.core.Playlist
import app.valen.core.PlaylistManager
import app.valen.core.PlaylistRef
import app.valen.core.ProviderId
import app.valen.core.webLink
import app.valen.ui.LocalAppScope
import app.valen.ui.SystemBack
import app.valen.ui.components.Artwork
import app.valen.ui.components.Group
import app.valen.ui.components.LocalPageEntrance
import app.valen.ui.components.NameField
import app.valen.ui.components.PlaylistCover
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.glyph
import app.valen.ui.components.onSecondaryClick
import app.valen.ui.components.playlistDetail
import app.valen.ui.components.playlistRefDetail
import app.valen.ui.components.rememberPageEntrance
import app.valen.ui.components.rise
import app.valen.ui.profile.PictureKind
import app.valen.ui.profile.encodeCoverJpeg
import app.valen.ui.profile.rememberPicturePicker
import app.valen.ui.rememberSystemShare
import app.valen.ui.screens.openLink
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What playlist was right-clicked or long-pressed: either saved in the library or live from an account. */
sealed interface PlaylistTarget {
    val key: String

    data class Saved(val playlist: Playlist) : PlaylistTarget {
        override val key: String get() = "saved:${playlist.id}"
    }

    data class Account(val ref: PlaylistRef) : PlaylistTarget {
        override val key: String get() = "account:${ref.sourceKey}"
    }
}

/** The playlist menu's pages: main actions, inline rename, or delete confirmation. */
enum class PlaylistMenuPage { Main, Rename, ConfirmDelete }

/** One opening of the playlist menu, anchored in root coordinates (or null for phone bottom sheet). */
@Immutable
data class PlaylistMenuRequest(
    val target: PlaylistTarget,
    val anchor: Rect?,
    val alignEnd: Boolean,
    val id: Long,
)

/** The one playlist context menu in the app, hosted beside chrome in [ValenApp]. */
@Stable
class PlaylistMenuState {
    var request by mutableStateOf<PlaylistMenuRequest?>(null)
        private set
    private var opened = 0L

    fun open(playlist: Playlist, anchor: Rect? = null, alignEnd: Boolean = false) {
        open(PlaylistTarget.Saved(playlist), anchor, alignEnd)
    }

    fun open(ref: PlaylistRef, anchor: Rect? = null, alignEnd: Boolean = false) {
        open(PlaylistTarget.Account(ref), anchor, alignEnd)
    }

    fun open(target: PlaylistTarget, anchor: Rect? = null, alignEnd: Boolean = false) {
        request = PlaylistMenuRequest(target, anchor, alignEnd, ++opened)
    }

    fun close() {
        request = null
    }
}

val LocalPlaylistMenu = staticCompositionLocalOf { PlaylistMenuState() }

/** Right-click on a saved playlist opens its poured glass menu at the pointer. */
@Composable
fun Modifier.playlistMenuOnRightClick(playlist: Playlist): Modifier {
    val menu = LocalPlaylistMenu.current
    return onSecondaryClick { at -> menu.open(playlist, anchor = Rect(at, Size(1f, 1f)), alignEnd = false) }
}

/** Right-click on a live account playlist opens its poured glass menu at the pointer. */
@Composable
fun Modifier.playlistMenuOnRightClick(ref: PlaylistRef): Modifier {
    val menu = LocalPlaylistMenu.current
    return onSecondaryClick { at -> menu.open(ref, anchor = Rect(at, Size(1f, 1f)), alignEnd = false) }
}

/** Long-press opener for touch targets on a saved playlist. */
@Composable
fun rememberPlaylistMenuOpener(playlist: Playlist): () -> Unit {
    val menu = LocalPlaylistMenu.current
    return remember(menu, playlist) { { menu.open(playlist) } }
}

/** Long-press opener for touch targets on a live account playlist. */
@Composable
fun rememberPlaylistMenuOpener(ref: PlaylistRef): () -> Unit {
    val menu = LocalPlaylistMenu.current
    return remember(menu, ref) { { menu.open(ref) } }
}

/**
 * Draws whichever playlist menu [LocalPlaylistMenu] has open: a poured glass panel beside the
 * pointer/sidebar on wide windows, or a bottom sheet on phones.
 */
@Composable
fun PlaylistMenuHost(
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    compact: Boolean,
    isOpen: (PlaylistTarget) -> Boolean,
    onOpenPlaylist: (PlaylistTarget) -> Unit,
    onDeleted: (String) -> Unit,
    modifier: Modifier = Modifier,
    start: Dp = 0.dp,
    bottom: Dp = 0.dp,
) {
    val state = LocalPlaylistMenu.current
    val songMenu = LocalSongMenu.current
    val providerPicker = LocalProviderPicker.current
    val scope = LocalAppScope.current
    var pendingCoverTarget by remember { mutableStateOf<PlaylistTarget?>(null) }
    val pickCover = rememberPicturePicker(PictureKind.Cover) { uri ->
        val target = pendingCoverTarget ?: return@rememberPicturePicker
        pendingCoverTarget = null
        scope.launch {
            val all = playlists.library.playlists.value
            val resolved = when (target) {
                is PlaylistTarget.Saved -> all.firstOrNull { it.id == target.playlist.id } ?: target.playlist
                is PlaylistTarget.Account -> all.firstOrNull { it.source?.key == target.ref.sourceKey }
                    ?: playlists.cachedAccountPlaylist("account:${target.ref.sourceKey}")
                    ?: when (val res = playlists.openAccountPlaylist(target.ref)) {
                        is ImportResult.Imported -> res.playlist
                        is ImportResult.Failed -> {
                            coordinator.say(res.reason)
                            null
                        }
                    }
            } ?: return@launch
            val provider = resolved.source?.provider?.takeIf { it != ProviderId.LOCAL }
            val jpeg = if (provider != null) {
                withContext(Dispatchers.IO) { encodeCoverJpeg(uri) }
            } else {
                null
            }
            coordinator.reportPlaylistCover(playlists.setCover(resolved, uri, jpeg))
        }
    }
    val request = state.request
    LaunchedEffect(request?.id) {
        if (request != null) {
            songMenu.close()
            providerPicker.close()
        }
    }
    var shown by remember { mutableStateOf<PlaylistMenuRequest?>(null) }
    if (request != null && request.id != shown?.id) shown = request
    val current = shown ?: return
    val open = request?.id == current.id
    var page by remember(current.id) { mutableStateOf(PlaylistMenuPage.Main) }
    SystemBack(enabled = open) {
        if (page != PlaylistMenuPage.Main) page = PlaylistMenuPage.Main else state.close()
    }
    val gone = { if (state.request == null) shown = null }
    val body: @Composable (Boolean) -> Unit = { glass ->
        PlaylistMenuBody(
            request = current,
            page = page,
            onPage = { page = it },
            coordinator = coordinator,
            playlists = playlists,
            glass = glass,
            isOpen = isOpen,
            onOpenPlaylist = onOpenPlaylist,
            onChangeCover = {
                pendingCoverTarget = current.target
                pickCover()
            },
            onDeleted = onDeleted,
            onClose = state::close,
        )
    }
    Box(modifier = modifier) {
        if (compact) {
            PouredSheet(key = current.id, open = open, onDismiss = state::close, onGone = gone) { body(false) }
        } else {
            PouredPanel(
                key = current.id,
                open = open,
                anchor = current.anchor,
                alignEnd = current.alignEnd,
                sweepKey = page,
                start = start,
                bottom = bottom,
                onDismiss = state::close,
                onGone = gone,
            ) { body(true) }
        }
    }
}

@Composable
private fun PlaylistMenuBody(
    request: PlaylistMenuRequest,
    page: PlaylistMenuPage,
    onPage: (PlaylistMenuPage) -> Unit,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    glass: Boolean,
    isOpen: (PlaylistTarget) -> Boolean,
    onOpenPlaylist: (PlaylistTarget) -> Unit,
    onChangeCover: () -> Unit,
    onDeleted: (String) -> Unit,
    onClose: () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            val forward = targetState != PlaylistMenuPage.Main
            if (reduced) {
                fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
            } else {
                (slideInHorizontally(Motion.enter()) { w -> if (forward) w / 3 else -w / 3 } + fadeIn(Motion.enter())) togetherWith
                    (slideOutHorizontally(Motion.exit()) { w -> if (forward) -w / 4 else w / 4 } + fadeOut(Motion.exit()))
            } using SizeTransform(clip = true) { _, _ -> Motion.liquid() }
        },
        label = "playlistMenuPage",
    ) { shownPage ->
        val entrance = rememberPageEntrance("playlist-menu:${request.id}:$shownPage")
        CompositionLocalProvider(LocalPageEntrance provides entrance) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(Space.step4),
            ) {
                when (shownPage) {
                    PlaylistMenuPage.Main -> PlaylistMainPage(
                        target = request.target,
                        coordinator = coordinator,
                        playlists = playlists,
                        glass = glass,
                        isCurrentlyOpen = isOpen(request.target),
                        onOpenPlaylist = { onOpenPlaylist(request.target); onClose() },
                        onChangeCover = onChangeCover,
                        onPage = onPage,
                        onClose = onClose,
                    )
                    PlaylistMenuPage.Rename -> PlaylistRenamePage(
                        target = request.target,
                        coordinator = coordinator,
                        playlists = playlists,
                        onBack = { onPage(PlaylistMenuPage.Main) },
                        onClose = onClose,
                    )
                    PlaylistMenuPage.ConfirmDelete -> PlaylistDeletePage(
                        target = request.target,
                        coordinator = coordinator,
                        playlists = playlists,
                        onBack = { onPage(PlaylistMenuPage.Main) },
                        onDeleted = onDeleted,
                        onClose = onClose,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistMainPage(
    target: PlaylistTarget,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    glass: Boolean,
    isCurrentlyOpen: Boolean,
    onOpenPlaylist: () -> Unit,
    onChangeCover: () -> Unit,
    onPage: (PlaylistMenuPage) -> Unit,
    onClose: () -> Unit,
) {
    val scope = LocalAppScope.current
    val all by playlists.library.playlists.collectAsState()
    val liveSaved = when (target) {
        is PlaylistTarget.Saved -> all.firstOrNull { it.id == target.playlist.id } ?: target.playlist
        is PlaylistTarget.Account -> all.firstOrNull { it.source?.key == target.ref.sourceKey }
    }
    val accountRef = (target as? PlaylistTarget.Account)?.ref
    val displayName = liveSaved?.name ?: accountRef?.name.orEmpty()
    val displayDetail = liveSaved?.let(::playlistDetail) ?: accountRef?.let(::playlistRefDetail).orEmpty()
    val webLink = liveSaved?.source?.webLink() ?: accountRef?.link?.webLink()
    val serviceProvider = liveSaved?.source?.provider ?: accountRef?.provider
    val fill = stepFill(glass)
    val share = rememberSystemShare()
    val clipboard = LocalClipboardManager.current
    val uri = LocalUriHandler.current

    fun withResolvedPlaylist(action: suspend (Playlist) -> Unit) {
        scope.launch {
            val resolved = liveSaved
                ?: accountRef?.let { ref ->
                    playlists.cachedAccountPlaylist("account:${ref.sourceKey}")
                        ?: when (val result = playlists.openAccountPlaylist(ref)) {
                            is ImportResult.Imported -> result.playlist
                            is ImportResult.Failed -> {
                                coordinator.say(result.reason)
                                null
                            }
                        }
                }
            if (resolved != null) action(resolved)
        }
    }

    // Header: cover, name, song count/service subtitle, and a quiet source glyph.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().rise(0),
    ) {
        if (liveSaved != null) {
            PlaylistCover(
                playlist = liveSaved,
                size = 52.dp,
                shape = Radii.coverShape,
                iconSize = 22.dp,
            )
        } else {
            Artwork(
                url = accountRef?.artworkUrl,
                shape = Radii.coverShape,
                contentDescription = null,
                iconSize = 22.dp,
                modifier = Modifier.size(52.dp),
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = Space.step3)) {
            Text(
                text = displayName,
                style = MaterialTheme.typography.titleLarge,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = displayDetail,
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val badge = when {
            liveSaved?.smart != null -> Icons.Rounded.Radio
            serviceProvider != null -> serviceProvider.glyph()
            else -> null
        }
        if (badge != null) {
            Icon(
                imageVector = badge,
                contentDescription = null,
                tint = ValenColors.Text3,
                modifier = Modifier.size(20.dp),
            )
        }
    }

    Spacer(Modifier.height(Space.step4))

    // 2×2 quick-action tile grid: Play, Shuffle, Play next, Add to queue.
    val canStartPlayback = liveSaved == null || liveSaved.tracks.any { playlists.canPlay(it) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.step2)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.step2), modifier = Modifier.rise(1)) {
            MenuTile(
                icon = Icons.Rounded.PlayArrow,
                label = "Play",
                fill = fill,
                enabled = canStartPlayback,
                onClick = {
                    withResolvedPlaylist { p ->
                        val playable = p.tracks.filter { playlists.canPlay(it) }
                        val first = playable.firstOrNull()
                        if (first == null) {
                            coordinator.say("No playable songs in ${p.name}")
                        } else {
                            coordinator.play(first, playable, from = p.name, generated = p.smart != null)
                        }
                    }
                    onClose()
                },
                modifier = Modifier.weight(1f),
            )
            MenuTile(
                icon = Icons.Rounded.Shuffle,
                label = "Shuffle",
                fill = fill,
                enabled = canStartPlayback,
                onClick = {
                    withResolvedPlaylist { p ->
                        val playable = p.tracks.filter { playlists.canPlay(it) }
                        val first = playable.randomOrNull()
                        if (first == null) {
                            coordinator.say("No playable songs in ${p.name}")
                        } else {
                            coordinator.setShuffle(true)
                            coordinator.play(first, playable, from = p.name, generated = p.smart != null)
                        }
                    }
                    onClose()
                },
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.step2), modifier = Modifier.rise(2)) {
            MenuTile(
                icon = Icons.Rounded.QueuePlayNext,
                label = "Play next",
                fill = fill,
                enabled = canStartPlayback,
                onClick = {
                    withResolvedPlaylist { p ->
                        val playable = p.tracks.filter { playlists.canPlay(it) }
                        if (playable.isEmpty()) {
                            coordinator.say("No playable songs in ${p.name}")
                        } else {
                            coordinator.playNext(playable, from = p.name)
                        }
                    }
                    onClose()
                },
                modifier = Modifier.weight(1f),
            )
            MenuTile(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                label = "Add to queue",
                fill = fill,
                enabled = canStartPlayback,
                onClick = {
                    withResolvedPlaylist { p ->
                        val playable = p.tracks.filter { playlists.canPlay(it) }
                        if (playable.isEmpty()) {
                            coordinator.say("No playable songs in ${p.name}")
                        } else {
                            coordinator.enqueue(playable, from = p.name)
                        }
                    }
                    onClose()
                },
                modifier = Modifier.weight(1f),
            )
        }
    }

    // Grouped utility rows matching the song menu rhythm.
    val rows = buildList<@Composable () -> Unit> {
        if (!isCurrentlyOpen) {
            add {
                MenuRow(Icons.AutoMirrored.Rounded.PlaylistPlay, "Open playlist", onClick = onOpenPlaylist)
            }
        }
        val shelf = coordinator.offline
        val downloadable = shelf != null && liveSaved?.isOffline != true &&
            (liveSaved == null || liveSaved.tracks.any { it.provider != ProviderId.LOCAL })
        if (downloadable && shelf != null) {
            add {
                val offlineState by shelf.state.collectAsState()
                val download = liveSaved?.let { offlineState.playlists[it.id] }
                when {
                    download == null -> MenuRow(Icons.Rounded.Download, "Download", onClick = {
                        withResolvedPlaylist { p ->
                            val saved = playlists.ensureSaved(p)
                            shelf.keep(saved)
                            coordinator.confirm("Downloading ${saved.name}")
                        }
                        onClose()
                    })
                    !download.complete -> MenuRow(Icons.Rounded.Downloading, "Downloading", onClick = null) {
                        Text(
                            text = "${download.done} / ${download.total}",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = ValenColors.Primary,
                            maxLines = 1,
                        )
                    }
                    else -> MenuRow(Icons.Rounded.DownloadDone, "Remove download", onClick = {
                        val id = liveSaved.id
                        scope.launch { shelf.forget(id) }
                        coordinator.confirm("Removed download")
                        onClose()
                    }) {
                        Text("On this device", style = MaterialTheme.typography.bodyMedium, color = ValenColors.Text2, maxLines = 1)
                    }
                }
            }
        }
        if (liveSaved == null && accountRef != null) {
            add {
                MenuRow(Icons.Rounded.LibraryAdd, "Save to library", onClick = {
                    withResolvedPlaylist { p ->
                        playlists.ensureSaved(p)
                        coordinator.confirm("Saved to library")
                    }
                    onClose()
                })
            }
        }
        val refreshable = liveSaved?.source?.link() != null || accountRef != null
        if (refreshable) {
            add {
                MenuRow(Icons.Rounded.Refresh, "Refresh", onClick = {
                    scope.launch {
                        val res = if (liveSaved != null && liveSaved.source?.link() != null) {
                            playlists.refresh(liveSaved.id)
                        } else if (accountRef != null) {
                            playlists.openAccountPlaylist(accountRef, force = true)
                        } else {
                            null
                        }
                        when (res) {
                            is ImportResult.Imported -> coordinator.confirm("Refreshed ${res.playlist.name}")
                            is ImportResult.Failed -> coordinator.say(res.reason)
                            null -> Unit
                        }
                    }
                    onClose()
                })
            }
        }
        val smartSpec = liveSaved?.smart
        if (smartSpec != null) {
            add {
                MenuRow(Icons.Rounded.Refresh, "Make again", onClick = {
                    scope.launch {
                        val songs = runCatching { coordinator.mixer().build(smartSpec, coordinator.taste()) }.getOrDefault(emptyList())
                        if (songs.isNotEmpty()) {
                            playlists.library.add(
                                name = liveSaved.name,
                                tracks = songs,
                                artworkUrl = liveSaved.artworkUrl,
                                smart = smartSpec,
                                replacing = liveSaved.id,
                            )
                            coordinator.confirm("Remade ${liveSaved.name}")
                        } else {
                            coordinator.say("Could not remake ${liveSaved.name}")
                        }
                    }
                    onClose()
                })
            }
        }
        if (liveSaved == null || liveSaved.takesSongs) {
            add {
                MenuRow(Icons.Rounded.Edit, "Rename", onClick = { onPage(PlaylistMenuPage.Rename) }) { Chevron() }
            }
            add {
                MenuRow(Icons.Rounded.Image, "Change cover", onClick = { onChangeCover(); onClose() })
            }
        }
        if (liveSaved != null && liveSaved.takesSongs && (liveSaved.customArtwork || liveSaved.artworkUrl != null)) {
            add {
                MenuRow(Icons.Rounded.HideImage, "Remove cover", onClick = {
                    scope.launch { coordinator.reportPlaylistCover(playlists.setCover(liveSaved, null, null)) }
                    onClose()
                })
            }
        }
        if (liveSaved?.isOffline != true) {
            add {
                MenuRow(Icons.Rounded.ContentCopy, "Duplicate", onClick = {
                    withResolvedPlaylist { p ->
                        playlists.library.add(
                            name = "${p.name} (copy)",
                            tracks = p.tracks,
                            artworkUrl = p.artworkUrl,
                        )
                        coordinator.confirm("Duplicated ${p.name}")
                    }
                    onClose()
                })
            }
        }
        if (webLink != null) {
            add {
                MenuRow(Icons.Rounded.Share, "Share", onClick = {
                    if (!share(displayName, webLink)) {
                        clipboard.setText(AnnotatedString(webLink))
                        coordinator.confirm("Link copied")
                    }
                    onClose()
                })
            }
            if (serviceProvider != null) {
                add {
                    MenuRow(Icons.AutoMirrored.Rounded.OpenInNew, "Open on ${serviceProvider.short}", onClick = {
                        openLink(uri, webLink)
                        onClose()
                    })
                }
            }
        } else if (liveSaved != null && liveSaved.tracks.isNotEmpty()) {
            add {
                MenuRow(Icons.Rounded.Share, "Copy tracklist", onClick = {
                    val text = buildString {
                        appendLine(liveSaved.name)
                        liveSaved.tracks.forEachIndexed { index, track ->
                            appendLine("${index + 1}. ${track.artist} - ${track.title}")
                        }
                    }.trimEnd()
                    clipboard.setText(AnnotatedString(text))
                    coordinator.confirm("Tracklist copied")
                    onClose()
                })
            }
        }
        if (liveSaved != null && !liveSaved.isOffline) {
            add {
                MenuRow(
                    icon = Icons.Rounded.DeleteOutline,
                    label = "Delete playlist",
                    danger = true,
                    onClick = { onPage(PlaylistMenuPage.ConfirmDelete) },
                ) { Chevron() }
            }
        }
    }

    if (rows.isNotEmpty()) {
        Spacer(Modifier.height(Space.step3))
        Group(rows = rows, fill = fill, shape = Radii.rowShape, modifier = Modifier.rise(3))
    }
}

@Composable
private fun PlaylistRenamePage(
    target: PlaylistTarget,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    onBack: () -> Unit,
    onClose: () -> Unit,
) {
    val scope = LocalAppScope.current
    val all by playlists.library.playlists.collectAsState()
    val liveSaved = when (target) {
        is PlaylistTarget.Saved -> all.firstOrNull { it.id == target.playlist.id } ?: target.playlist
        is PlaylistTarget.Account -> all.firstOrNull { it.source?.key == target.ref.sourceKey }
    }
    val accountRef = (target as? PlaylistTarget.Account)?.ref
    val initialName = liveSaved?.name ?: accountRef?.name.orEmpty()
    var name by remember(target.key) { mutableStateOf(initialName) }

    fun save() {
        val wanted = name.trim()
        if (wanted.isEmpty()) {
            onBack()
            return
        }
        scope.launch {
            val targetList = liveSaved ?: accountRef?.let { ref ->
                playlists.cachedAccountPlaylist("account:${ref.sourceKey}")
                    ?: (playlists.openAccountPlaylist(ref) as? ImportResult.Imported)?.playlist
            }
            if (targetList == null) {
                coordinator.say("Could not load playlist to rename")
                return@launch
            }
            coordinator.reportPlaylistRename(playlists.renamePlaylist(targetList, wanted))
        }
        onClose()
    }

    PageHead("Rename playlist", onBack, Modifier.rise(0))
    Spacer(Modifier.height(Space.step3))
    NameField(
        value = name,
        onValue = { name = it },
        onDone = { save() },
        onCancel = onBack,
        style = MaterialTheme.typography.titleLarge,
        label = "Playlist name",
        modifier = Modifier.fillMaxWidth().rise(1),
    )
    Spacer(Modifier.height(Space.step4))
    Row(horizontalArrangement = Arrangement.spacedBy(Space.step2), modifier = Modifier.rise(2)) {
        PrimaryButton(
            label = "Save",
            small = true,
            enabled = name.trim().isNotEmpty(),
            onClick = { save() },
        )
        QuietButton(label = "Cancel", small = true, onClick = onBack)
    }
}

@Composable
private fun PlaylistDeletePage(
    target: PlaylistTarget,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    onBack: () -> Unit,
    onDeleted: (String) -> Unit,
    onClose: () -> Unit,
) {
    val scope = LocalAppScope.current
    val all by playlists.library.playlists.collectAsState()
    val liveSaved = when (target) {
        is PlaylistTarget.Saved -> all.firstOrNull { it.id == target.playlist.id }
        is PlaylistTarget.Account -> all.firstOrNull { it.source?.key == target.ref.sourceKey }
    }
    if (liveSaved == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val provider = liveSaved.source?.provider?.takeIf { it != ProviderId.LOCAL }
    val message = if (provider != null) {
        "Remove “${liveSaved.name}” from Valen? Your playlist on ${provider.label} will not be changed."
    } else {
        "Delete “${liveSaved.name}” from Valen? This cannot be undone."
    }

    PageHead("Delete playlist", onBack, Modifier.rise(0))
    Spacer(Modifier.height(Space.step3))
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = ValenColors.Text2,
        modifier = Modifier.rise(1),
    )
    Spacer(Modifier.height(Space.step4))
    Row(horizontalArrangement = Arrangement.spacedBy(Space.step2), modifier = Modifier.rise(2)) {
        QuietButton(
            label = "Delete",
            small = true,
            contentColor = ValenColors.Danger,
            onClick = {
                val id = liveSaved.id
                val deletedName = liveSaved.name
                scope.launch {
                    coordinator.offline?.forget(id)
                    if (playlists.library.remove(id)) {
                        onDeleted(id)
                        coordinator.confirm("Removed $deletedName")
                    }
                }
                onClose()
            },
        )
        QuietButton(label = "Keep", small = true, onClick = onBack)
    }
}
