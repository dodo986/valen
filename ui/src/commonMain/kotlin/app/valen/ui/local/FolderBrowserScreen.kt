/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.local

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.valen.core.FolderFilterMode
import app.valen.core.FolderFilterPrefs
import app.valen.core.FolderListing
import app.valen.core.FolderSummary
import app.valen.core.PlaybackCoordinator
import app.valen.core.Track
import app.valen.ui.LocalAppScope
import app.valen.ui.SystemBack
import app.valen.ui.artwork.ArtworkPalette
import app.valen.ui.components.ArtworkSquare
import app.valen.ui.components.ContentColumn
import app.valen.ui.components.EmptyState
import app.valen.ui.components.Group
import app.valen.ui.components.IconTap
import app.valen.ui.components.InlineError
import app.valen.ui.components.ItemArrival
import app.valen.ui.components.PageBottom
import app.valen.ui.components.PageScrollbar
import app.valen.ui.components.PageTitle
import app.valen.ui.components.PageTop
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.ResultRow
import app.valen.ui.components.SectionHeader
import app.valen.ui.components.SegmentedFilter
import app.valen.ui.components.SkeletonRows
import app.valen.ui.components.Toggle
import app.valen.ui.components.arrive
import app.valen.ui.components.pageScrollbar
import app.valen.ui.components.rememberPageList
import app.valen.ui.components.rememberPageValue
import app.valen.ui.components.rise
import app.valen.ui.components.tap
import app.valen.ui.components.touchDragScroll
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import app.valen.ui.util.trackCount
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private data class FolderCrumb(val path: String, val name: String)

/**
 * True nested folder-tree browser for local audio files, rolled on like Playlists:
 * - Folder sleeves in [ValenColors.Container] with up to three fanned covers peeking out the top.
 * - Opening a folder slides the directory in from a third of the width while the new breadcrumb
 *   rises into place; going up slides it cleanly back.
 * - Each folder row carries Valen's [Toggle] for "Scanned": turning it off strikes the folder name
 *   through with the marker (260ms, slightly uphill) and dims the row; turning it on unwrites it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FolderBrowserScreen(
    coordinator: PlaybackCoordinator,
    onBack: (() -> Unit)? = null,
    onEditTags: ((Track) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val chrome = LocalChrome.current
    val scope = LocalAppScope.current
    val reduced = LocalReducedMotion.current
    val settings by coordinator.settings.collectAsState()
    val filter = settings.localFolders
    val catalog = coordinator.folders

    val nowPlayingSlice by remember(coordinator) {
        coordinator.nowPlaying
            .map { Triple(it?.track?.key, it?.track?.artworkUrl, it?.isPlaying == true) }
            .distinctUntilChanged()
    }.collectAsState(
        coordinator.nowPlaying.value.let { Triple(it?.track?.key, it?.track?.artworkUrl, it?.isPlaying == true) },
    )
    val playingKey = nowPlayingSlice.first
    val isCurrentlyPlaying = nowPlayingSlice.third
    val accent = ArtworkPalette.tones(nowPlayingSlice.second).bright

    var currentPath by rememberPageValue<String?>("folders.currentPath", null)
    var navDirection by remember { mutableIntStateOf(1) } // +1 deeper, -1 up
    var trail by remember { mutableStateOf<List<FolderCrumb>>(emptyList()) }
    var roots by remember { mutableStateOf<List<FolderSummary>>(emptyList()) }
    var listing by remember { mutableStateOf<FolderListing?>(null) }
    var loading by remember { mutableStateOf(catalog != null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun navigateTo(path: String?, name: String? = null) {
        if (path == null) {
            navDirection = -1
            currentPath = null
            trail = emptyList()
            return
        }
        val existingIdx = trail.indexOfFirst { it.path == path }
        if (existingIdx >= 0) {
            navDirection = -1
            trail = trail.take(existingIdx + 1)
        } else {
            navDirection = 1
            trail = trail + FolderCrumb(path, name ?: path.substringAfterLast('/').substringAfterLast('\\'))
        }
        currentPath = path
    }

    fun navigateUp() {
        navDirection = -1
        val cur = listing
        if (trail.size > 1) {
            val nextTrail = trail.dropLast(1)
            trail = nextTrail
            currentPath = nextTrail.last().path
        } else if (cur?.parentPath != null && trail.isEmpty()) {
            currentPath = cur.parentPath
        } else {
            currentPath = null
            trail = emptyList()
        }
    }

    SystemBack(enabled = currentPath != null) { navigateUp() }

    LaunchedEffect(catalog, currentPath, filter) {
        if (catalog == null) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        val path = currentPath
        if (path == null) {
            runCatching { catalog.rootFolders(filter) }
                .onSuccess {
                    roots = it
                    listing = null
                    loading = false
                }
                .onFailure {
                    error = it.message ?: "Could not read local music folders."
                    loading = false
                }
        } else {
            runCatching { catalog.listFolder(path, filter) }
                .onSuccess { loaded ->
                    listing = loaded
                    if (trail.isEmpty()) {
                        trail = listOf(FolderCrumb(loaded.path, loaded.name))
                    }
                    loading = false
                }
                .onFailure {
                    error = it.message ?: "Could not open folder."
                    loading = false
                }
        }
    }

    fun setFolderScanned(path: String, folderName: String, scanned: Boolean) {
        coordinator.setLocalFolders { cur ->
            val normPath = normalizePath(path)
            val normName = folderName.lowercase()
            fun matches(rule: String): Boolean {
                val r = normalizePath(rule)
                return r == normPath || r == normName
            }
            when (cur.mode) {
                FolderFilterMode.BLACKLIST -> {
                    val cleaned = cur.excludedFolders.filterNot(::matches)
                    cur.copy(excludedFolders = if (scanned) cleaned else cleaned + path)
                }
                FolderFilterMode.WHITELIST -> {
                    val cleaned = cur.includedFolders.filterNot(::matches)
                    cur.copy(includedFolders = if (scanned) cleaned + path else cleaned)
                }
            }
        }
    }

    val filterSummary = remember(filter) {
        when (filter.mode) {
            FolderFilterMode.BLACKLIST -> when (val n = filter.excludedFolders.size) {
                0 -> "Scanning every folder"
                1 -> "1 folder skipped"
                else -> "$n folders skipped"
            }
            FolderFilterMode.WHITELIST -> when (val n = filter.includedFolders.size) {
                0 -> "No whitelist folders picked yet, scanning all"
                1 -> "Only scanning 1 folder"
                else -> "Only scanning $n folders"
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ValenColors.Background),
    ) {
        ContentColumn(maxWidth = 760.dp) {
            PageTop()
            PageTitle(
                title = "Folders",
                leading = onBack?.let { back ->
                    {
                        IconTap(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            label = "Back",
                            onClick = back,
                            tint = ValenColors.Text,
                        )
                    }
                },
            )
            Spacer(Modifier.height(Space.step4))
            SegmentedFilter(
                options = FolderFilterMode.entries,
                selected = filter.mode,
                onSelect = { mode -> coordinator.setLocalFolders { it.copy(mode = mode) } },
                label = { it.label },
            )
            Spacer(Modifier.height(Space.step2))
            Text(
                text = filterSummary,
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
            )
            Spacer(Modifier.height(Space.step4))

            BreadcrumbBar(
                crumbs = trail,
                atRoot = currentPath == null,
                onRoot = { navigateTo(null) },
                onCrumb = { idx ->
                    val picked = trail.getOrNull(idx) ?: return@BreadcrumbBar
                    navDirection = -1
                    trail = trail.take(idx + 1)
                    currentPath = picked.path
                },
                onUp = ::navigateUp,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Space.step3))
        }

        AnimatedContent(
            targetState = currentPath,
            transitionSpec = {
                if (reduced) {
                    fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                } else {
                    val dir = navDirection
                    (slideInHorizontally(Motion.enter()) { dir * (it / 3) } + fadeIn(Motion.enter())) togetherWith
                        (slideOutHorizontally(Motion.exit()) { -dir * (it / 3) } + fadeOut(Motion.exit()))
                }
            },
            label = "folder-level",
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) { shownPath ->
            val listState = rememberPageList("folders:${shownPath ?: "root"}")
            Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(bottom = chrome.bottom + Space.step12),
                    modifier = Modifier
                        .fillMaxSize()
                        .touchDragScroll(listState, Orientation.Vertical),
                ) {
                    if (catalog == null) {
                        item(key = "unavailable") {
                            ContentColumn(maxWidth = 760.dp) {
                                EmptyState(
                                    title = "Local folder browser unavailable",
                                    body = "This device does not expose a local music folder catalog here.",
                                )
                            }
                        }
                    } else if (loading && listing == null && roots.isEmpty()) {
                        item(key = "loading") {
                            ContentColumn(maxWidth = 760.dp) { SkeletonRows(count = 6) }
                        }
                    } else if (error != null) {
                        item(key = "error") {
                            ContentColumn(maxWidth = 760.dp) { InlineError(error!!) }
                        }
                    } else if (shownPath == null) {
                        if (roots.isEmpty()) {
                            item(key = "empty-root") {
                                ContentColumn(maxWidth = 760.dp) {
                                    EmptyState(
                                        title = "No music folders found",
                                        body = "Add audio files to your Music folder or switch your folder filter mode above.",
                                    )
                                }
                            }
                        } else {
                            itemsIndexed(
                                roots,
                                key = { _, folder -> "root:${folder.path}" },
                                contentType = { _, _ -> "folder-row" },
                            ) { i, folder ->
                                ContentColumn(maxWidth = 760.dp) {
                                    FolderGroupCardRow(
                                        index = i,
                                        total = roots.size,
                                    ) {
                                        FolderSummaryRow(
                                            folder = folder,
                                            filter = filter,
                                            onOpen = { navigateTo(folder.path, folder.name) },
                                            onToggleScanned = { scanned ->
                                                setFolderScanned(folder.path, folder.name, scanned)
                                            },
                                            modifier = Modifier.rise(i.coerceAtMost(12)),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        val activeListing = listing?.takeIf { it.path == shownPath } ?: listing
                        if (activeListing != null) {
                            item(key = "folder-actions") {
                                ContentColumn(maxWidth = 760.dp) {
                                    val isScanned = filter.allows(activeListing.path, activeListing.name)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(Space.step3),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                                            verticalArrangement = Arrangement.spacedBy(Space.step2),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            PrimaryButton(
                                                label = "Play folder",
                                                icon = Icons.Rounded.PlayArrow,
                                                enabled = activeListing.tracks.isNotEmpty(),
                                                onClick = {
                                                    val first = activeListing.tracks.firstOrNull() ?: return@PrimaryButton
                                                    scope.launch {
                                                        coordinator.play(first, activeListing.tracks, from = activeListing.name)
                                                    }
                                                },
                                            )
                                            QuietButton(
                                                label = "Play all",
                                                icon = Icons.Rounded.PlaylistPlay,
                                                onClick = {
                                                    scope.launch {
                                                        val all = runCatching {
                                                            catalog.collectTracks(activeListing.path, recursive = true, filter = filter)
                                                        }.getOrDefault(emptyList())
                                                        val first = all.firstOrNull() ?: return@launch
                                                        coordinator.play(first, all, from = activeListing.name)
                                                    }
                                                },
                                            )
                                            QuietButton(
                                                label = "Shuffle",
                                                icon = Icons.Rounded.Shuffle,
                                                onClick = {
                                                    scope.launch {
                                                        val all = runCatching {
                                                            catalog.collectTracks(activeListing.path, recursive = true, filter = filter)
                                                        }.getOrDefault(emptyList())
                                                        val first = all.randomOrNull() ?: return@launch
                                                        coordinator.setShuffle(true)
                                                        coordinator.play(first, all, from = activeListing.name)
                                                    }
                                                },
                                            )
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                                        ) {
                                            Text(
                                                text = "Scanned",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = if (isScanned) ValenColors.Text else ValenColors.Text3,
                                            )
                                            Toggle(
                                                checked = isScanned,
                                                onChange = { checked ->
                                                    setFolderScanned(activeListing.path, activeListing.name, checked)
                                                },
                                                label = "Scanned",
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(Space.step5))
                                }
                            }

                            if (activeListing.subfolders.isNotEmpty()) {
                                item(key = "subfolders-hdr") {
                                    ContentColumn(maxWidth = 760.dp) {
                                        SectionHeader(title = "Folders", modifier = Modifier.arrive(0, ItemArrival.Swing))
                                        Spacer(Modifier.height(Space.step2))
                                    }
                                }
                                itemsIndexed(
                                    activeListing.subfolders,
                                    key = { _, sub -> "sub:${sub.path}" },
                                    contentType = { _, _ -> "folder-row" },
                                ) { i, sub ->
                                    ContentColumn(maxWidth = 760.dp) {
                                        FolderGroupCardRow(
                                            index = i,
                                            total = activeListing.subfolders.size,
                                        ) {
                                            FolderSummaryRow(
                                                folder = sub,
                                                filter = filter,
                                                onOpen = { navigateTo(sub.path, sub.name) },
                                                onToggleScanned = { scanned ->
                                                    setFolderScanned(sub.path, sub.name, scanned)
                                                },
                                                modifier = Modifier.rise(i.coerceAtMost(12)),
                                            )
                                        }
                                    }
                                }
                            }

                            if (activeListing.tracks.isNotEmpty()) {
                                item(key = "tracks-hdr") {
                                    ContentColumn(maxWidth = 760.dp) {
                                        if (activeListing.subfolders.isNotEmpty()) Spacer(Modifier.height(Space.step6))
                                        SectionHeader(title = "Songs", modifier = Modifier.arrive(0, ItemArrival.Swing))
                                        Spacer(Modifier.height(Space.step2))
                                    }
                                }
                                itemsIndexed(
                                    activeListing.tracks,
                                    key = { i, track -> "trk:${track.key}#$i" },
                                    contentType = { _, _ -> "track" },
                                ) { i, track ->
                                    ContentColumn(maxWidth = 760.dp) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            ResultRow(
                                                track = track,
                                                onPlay = {
                                                    scope.launch {
                                                        coordinator.play(track, activeListing.tracks, from = activeListing.name)
                                                    }
                                                },
                                                onEnqueue = { coordinator.enqueue(track) },
                                                current = track.key == playingKey,
                                                playing = track.key == playingKey && isCurrentlyPlaying,
                                                accent = accent,
                                                menu = MenuOrigin.Song,
                                                modifier = Modifier.weight(1f).rise(i),
                                            )
                                            if (onEditTags != null) {
                                                IconTap(
                                                    icon = Icons.Rounded.Edit,
                                                    label = "Edit tags for ${track.title}",
                                                    onClick = { onEditTags(track) },
                                                    tint = ValenColors.Text2,
                                                    iconSize = 19.dp,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (activeListing.subfolders.isEmpty() && activeListing.tracks.isEmpty()) {
                                item(key = "empty-dir") {
                                    ContentColumn(maxWidth = 760.dp) {
                                        EmptyState(
                                            title = "Empty folder",
                                            body = "No audio files or subfolders match your current folder filter here.",
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item(key = "bottom") { PageBottom() }
                }
                PageScrollbar(listState, Modifier.align(Alignment.CenterEnd).pageScrollbar())
            }
        }
    }
}

@Composable
private fun BreadcrumbBar(
    crumbs: List<FolderCrumb>,
    atRoot: Boolean,
    onRoot: () -> Unit,
    onCrumb: (Int) -> Unit,
    onUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step1),
        modifier = modifier.horizontalScroll(rememberScrollState()),
    ) {
        if (!atRoot) {
            IconTap(
                icon = Icons.Rounded.ArrowUpward,
                label = "Up one folder",
                onClick = onUp,
                tint = ValenColors.Text,
                iconSize = 18.dp,
                size = 38.dp,
            )
        }
        CrumbChip(label = "Root", active = atRoot, onClick = onRoot)
        crumbs.forEachIndexed { idx, crumb ->
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = ValenColors.Text3,
                modifier = Modifier.size(16.dp),
            )
            val isLast = idx == crumbs.lastIndex
            RisingCrumbChip(
                crumbKey = crumb.path,
                label = crumb.name,
                active = isLast,
                onClick = { if (!isLast) onCrumb(idx) },
            )
        }
    }
}

@Composable
private fun RisingCrumbChip(
    crumbKey: String,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val rise = remember(crumbKey) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(crumbKey, reduced) {
        if (reduced) rise.snapTo(1f)
        else rise.animateTo(1f, tween(Motion.EnterMs, easing = Motion.Enter))
    }
    Box(
        modifier = Modifier.graphicsLayer {
            alpha = rise.value.coerceIn(0f, 1f)
            translationY = (1f - rise.value) * 10.dp.toPx()
        },
    ) {
        CrumbChip(label = label, active = active, onClick = onClick)
    }
}

@Composable
private fun CrumbChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 36.dp)
            .tap(
                onClick = onClick,
                shape = Radii.pillShape,
                rest = if (active) ValenColors.Container else ValenColors.Fill,
            )
            .padding(horizontal = Space.step3, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) ValenColors.OnContainer else ValenColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Folder sleeve in [ValenColors.Container] with up to three album covers fanned out of its top.
 */
@Composable
private fun FolderCoverSleeve(
    covers: List<String>,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
) {
    val fan = remember(covers) { covers.filter { it.isNotBlank() }.take(3) }
    val sleeveShape = RoundedCornerShape(10.dp)
    val peekShape = RoundedCornerShape(6.dp)
    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier
            .size(width = 52.dp, height = 52.dp)
            .graphicsLayer { alpha = if (dimmed) 0.52f else 1f },
    ) {
        if (fan.isNotEmpty()) {
            val specs = when (fan.size) {
                1 -> listOf(Triple(fan[0], 0f, 0.dp))
                2 -> listOf(Triple(fan[0], -10f, (-6).dp), Triple(fan[1], 9f, 6.dp))
                else -> listOf(
                    Triple(fan[0], -14f, (-10).dp),
                    Triple(fan[2], 14f, 10.dp),
                    Triple(fan[1], 0f, 0.dp),
                )
            }
            specs.forEach { (url, angle, xOff) ->
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(x = xOff, y = 2.dp)
                        .size(28.dp)
                        .graphicsLayer { rotationZ = angle }
                        .clip(peekShape)
                        .background(ValenColors.Surface2),
                ) {
                    ArtworkSquare(url = url, size = 28.dp)
                }
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(sleeveShape)
                .background(ValenColors.Container),
        ) {
            if (fan.isEmpty()) {
                Icon(
                    imageVector = Icons.Rounded.Folder,
                    contentDescription = null,
                    tint = ValenColors.OnContainer.copy(alpha = 0.78f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun FolderSummaryRow(
    folder: FolderSummary,
    filter: FolderFilterPrefs,
    onOpen: () -> Unit,
    onToggleScanned: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val isExcluded = folder.excluded || !filter.allows(folder.path, folder.name)
    val scanned = !isExcluded
    val strike = remember { Animatable(if (isExcluded) 1f else 0f) }
    LaunchedEffect(isExcluded, reduced) {
        val target = if (isExcluded) 1f else 0f
        if (reduced) strike.snapTo(target)
        else strike.animateTo(target, tween(Motion.StrikeMs, easing = Motion.Standard))
    }
    val rowAlphaState = animateFloatAsState(
        targetValue = if (isExcluded) 0.56f else 1f,
        animationSpec = tween(Motion.StrikeMs, easing = Motion.Standard),
        label = "folderDim",
    )
    val primary = ValenColors.Primary
    val strikePath = remember { Path() }

    val countLabel = remember(folder) {
        buildList {
            if (folder.directTrackCount > 0) {
                add(trackCount(folder.directTrackCount))
                if (folder.totalTrackCount > folder.directTrackCount) {
                    add("${folder.totalTrackCount} total")
                }
            } else if (folder.totalTrackCount > 0) {
                add(trackCount(folder.totalTrackCount))
            }
            if (folder.subfolderCount > 0) {
                add(if (folder.subfolderCount == 1) "1 folder" else "${folder.subfolderCount} folders")
            }
        }.joinToString(" · ").ifEmpty { "Empty" }
    }

    val covers = remember(folder.coverUrls, folder.coverUrl) {
        if (folder.coverUrls.isNotEmpty()) folder.coverUrls else listOfNotNull(folder.coverUrl)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Layout.rowHeight)
            .tap(onClick = onOpen, shape = androidx.compose.ui.graphics.RectangleShape)
            .padding(horizontal = Space.step4, vertical = Space.step2),
    ) {
        FolderCoverSleeve(covers = covers, dimmed = isExcluded)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Space.step3)
                .graphicsLayer { alpha = rowAlphaState.value },
        ) {
            // same 260ms uphill strike as Notes.kt
            Text(
                text = folder.name,
                style = MaterialTheme.typography.titleMedium,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.drawWithContent {
                    drawContent()
                    val s = strike.value
                    if (s > 0.005f) {
                        val endX = size.width * s
                        val y0 = size.height * 0.58f
                        val y1 = size.height * 0.44f
                        val endY = y0 + (y1 - y0) * s
                        val midX = endX * 0.52f
                        val midY = (y0 + endY) * 0.5f - 1.2.dp.toPx() * s
                        strikePath.reset()
                        strikePath.moveTo(0f, y0)
                        strikePath.quadraticTo(midX, midY, endX, endY)
                        drawPath(
                            path = strikePath,
                            color = primary,
                            style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
                        )
                    }
                },
            )
            Text(
                text = if (isExcluded) "$countLabel · Skipped" else countLabel,
                style = timeStyle().copy(color = ValenColors.Text2),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
        ) {
            Text(
                text = if (scanned) "Scanned" else "Skipped",
                style = MaterialTheme.typography.labelSmall,
                color = if (scanned) ValenColors.Text2 else ValenColors.Text3,
                maxLines = 1,
            )
            Toggle(
                checked = scanned,
                onChange = onToggleScanned,
                label = "Scanned ${folder.name}",
            )
        }
        Spacer(Modifier.width(Space.step2))
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = ValenColors.Text3,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Virtualized single-row slice of a Valen [Group] card so `LazyColumn` recycles large folder trees
 * while preserving the exact rounded surface card and hairline dividers of [Group].
 */
@Composable
private fun FolderGroupCardRow(
    index: Int,
    total: Int,
    content: @Composable () -> Unit,
) {
    val first = index == 0
    val last = index == total - 1
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(
        topStart = if (first) Radii.card else 0.dp,
        topEnd = if (first) Radii.card else 0.dp,
        bottomStart = if (last) Radii.card else 0.dp,
        bottomEnd = if (last) Radii.card else 0.dp,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ValenColors.Surface)
            .padding(
                top = if (first) Space.step1 else 0.dp,
                bottom = if (last) Space.step1 else 0.dp,
            ),
    ) {
        if (!first) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Space.step4)
                    .height(1.dp)
                    .background(ValenColors.Hairline),
            )
        }
        content()
    }
}

private fun normalizePath(p: String): String =
    p.replace('\\', '/').trimEnd('/').lowercase()
