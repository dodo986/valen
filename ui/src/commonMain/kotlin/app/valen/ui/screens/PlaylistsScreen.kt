/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import app.valen.ui.components.bleed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import app.valen.ui.components.ChipRow
import app.valen.ui.components.FilterPill
import app.valen.core.arrangeSongs
import app.valen.core.ListOrder
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.HideImage
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.unit.Dp
import app.valen.ui.components.NameField
import app.valen.ui.components.PlaylistCover
import app.valen.ui.components.SearchField
import app.valen.ui.components.SkeletonRows
import app.valen.ui.components.coverOf
import app.valen.ui.components.taped
import app.valen.ui.components.tap
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import kotlinx.coroutines.delay
import androidx.compose.material.icons.rounded.Radio
import app.valen.ui.components.ScrollPage
import app.valen.ui.components.PageScrollbar
import app.valen.ui.components.pageScrollbar
import app.valen.ui.components.rememberPageList
import app.valen.ui.components.rememberPageValue
import app.valen.ui.components.rise
import app.valen.ui.components.arrive
import app.valen.ui.components.ItemArrival
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.valen.core.AccountPlaylists
import app.valen.core.ImportProgress
import app.valen.core.ImportResult
import app.valen.core.LIKED_PLAYLIST_ID
import app.valen.core.PlaybackCoordinator
import app.valen.core.Playlist
import app.valen.core.PlaylistManager
import app.valen.core.PlaylistRef
import app.valen.core.ProviderId
import app.valen.core.SessionState
import app.valen.core.SmartRuleEvaluator
import app.valen.core.Track
import app.valen.core.recordingKey
import app.valen.ui.LocalAppScope
import app.valen.ui.profile.PictureKind
import app.valen.ui.profile.encodeCoverJpeg
import app.valen.ui.profile.rememberPicturePicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.valen.ui.artwork.ArtworkPalette
import app.valen.ui.components.AmbientWash
import app.valen.ui.components.Artwork
import app.valen.ui.components.ArtworkSquare
import app.valen.ui.components.ContentColumn
import app.valen.ui.components.EmptyState
import app.valen.ui.components.IconTap
import app.valen.ui.components.InlineError
import app.valen.ui.components.PageBottom
import app.valen.ui.components.touchDragScroll
import app.valen.ui.components.PageTitle
import app.valen.ui.components.PageTop
import app.valen.ui.components.PlaylistCard
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.ProgressRail
import app.valen.ui.components.QuietButton
import app.valen.ui.components.ResultRow
import app.valen.ui.components.SectionHeader
import app.valen.ui.components.playlistDetail
import app.valen.ui.components.playlistRefDetail
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.TrackType
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The playlists Valen keeps: lists made here, playlists from signed-in accounts, and imported
 * lists. Account playlists appear automatically for signed-in services and open on demand without
 * needing an import; modifying or downloading one saves it into the library.
 *
 * A list's songs are the service copies Valen can play. The rows that no service could offer are
 * listed under the songs, not dropped: a playlist that quietly lost a third of itself is worse
 * than one that says so.
 */
@Composable
fun PlaylistsScreen(
    coordinator: PlaybackCoordinator,
    manager: PlaylistManager,
    onImport: () -> Unit,
    onMix: () -> Unit = {},
    onFolders: () -> Unit = {},
    onRadio: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val all by manager.library.playlists.collectAsState()
    val sessions by coordinator.sessions.collectAsState()
    val accounts by manager.accounts.collectAsState()
    val connected = remember(sessions) {
        sessions.filterValues { it is SessionState.Connected }.keys
    }
    val scope = LocalAppScope.current
    LaunchedEffect(connected) {
        scope.launch { manager.loadAccounts(connected) }
    }

    // Which list is open survives a trip to the player and back, like the scroll inside it.
    var openId by rememberPageValue<String?>("playlists.open", null)
    var openRef by rememberPageValue<PlaylistRef?>("playlists.openRef", null)
    val open = all.firstOrNull { it.id == openId }
    val promoted = openRef?.let { ref -> all.firstOrNull { it.source?.key == ref.sourceKey } }
    when {
        open != null -> PlaylistDetail(
            coordinator = coordinator,
            manager = manager,
            playlist = open,
            onBack = { openId = null },
            modifier = modifier,
        )
        promoted != null -> PlaylistDetail(
            coordinator = coordinator,
            manager = manager,
            playlist = promoted,
            onBack = { openRef = null },
            modifier = modifier,
        )
        openRef != null -> AccountPlaylistDetail(
            coordinator = coordinator,
            manager = manager,
            ref = openRef!!,
            onBack = { openRef = null },
            onSaved = { saved ->
                openId = saved.id
                openRef = null
            },
            modifier = modifier,
        )
        else -> PlaylistList(
            playlists = all,
            accounts = accounts,
            connected = connected,
            onImport = onImport,
            onMix = onMix,
            onFolders = onFolders,
            onRadio = onRadio,
            onOpen = { openId = it.id },
            onOpenRef = { openRef = it },
            onRefreshAccount = { provider -> scope.launch { manager.loadAccount(provider, force = true) } },
            onCreate = { name, destination ->
                scope.launch {
                    val result = manager.createPlaylist(name, destination)
                    coordinator.reportPlaylistCreation(result)
                    if (result is app.valen.core.PlaylistCreateResult.Created) {
                        openId = result.playlist.id
                    }
                }
            },
            modifier = modifier,
        )
    }
}

private enum class LibraryFilter(val label: String) {
    ALL("All"),
    YOURS("Yours"),
    MIXES("Mixes"),
    ACCOUNT("Account"),
    IMPORTED("Imported"),
}

private data class AccountSection(
    val provider: ProviderId,
    val loading: Boolean,
    val error: String?,
    val unsaved: List<PlaylistRef>,
    val filtered: List<PlaylistRef>,
)

@Composable
private fun PlaylistList(
    playlists: List<Playlist>,
    accounts: Map<ProviderId, AccountPlaylists>,
    connected: Set<ProviderId>,
    onImport: () -> Unit,
    onMix: () -> Unit = {},
    onFolders: () -> Unit = {},
    onRadio: () -> Unit = {},
    onOpen: (Playlist) -> Unit,
    onOpenRef: (PlaylistRef) -> Unit,
    onRefreshAccount: (ProviderId) -> Unit,
    onCreate: (String, ProviderId?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val chrome = LocalChrome.current
    val compact = chrome.compact
    // A sleeve being named stays on the shelf across a trip elsewhere, like the scroll.
    var creating by rememberPageValue("playlists.creating", false)
    var query by rememberPageValue("playlists.query", "")
    var filter by rememberPageValue("playlists.filter", LibraryFilter.ALL)
    val typed = query.trim()

    val savedKeys = remember(playlists) { playlists.mapNotNullTo(HashSet()) { it.source?.key } }
    val availableFilters = remember(playlists, accounts, connected, savedKeys) {
        buildList {
            add(LibraryFilter.ALL)
            if (playlists.any { it.isOwn || it.isLiked }) add(LibraryFilter.YOURS)
            if (playlists.any { it.smart != null || it.isRuleSmart }) add(LibraryFilter.MIXES)
            val hasAccount = ProviderId.services.any { p -> p in connected && accounts[p]?.playlists?.any { it.sourceKey !in savedKeys } == true }
            if (hasAccount) add(LibraryFilter.ACCOUNT)
            if (playlists.any { it.isSourced && it.smart == null && !it.isRuleSmart }) add(LibraryFilter.IMPORTED)
        }
    }
    val activeFilter = if (filter in availableFilters) filter else LibraryFilter.ALL
    LaunchedEffect(availableFilters, filter) {
        if (filter !in availableFilters) filter = LibraryFilter.ALL
    }

    val filteredLibrary = remember(playlists, typed, activeFilter) {
        val byCategory = when (activeFilter) {
            LibraryFilter.ALL -> playlists
            LibraryFilter.YOURS -> playlists.filter { it.isOwn || it.isLiked }
            LibraryFilter.MIXES -> playlists.filter { it.smart != null || it.isRuleSmart }
            LibraryFilter.ACCOUNT -> emptyList()
            LibraryFilter.IMPORTED -> playlists.filter { it.isSourced && it.smart == null && !it.isRuleSmart }
        }
        if (typed.isEmpty()) byCategory else byCategory.filter { it.name.contains(typed, ignoreCase = true) }
    }
    val showAccountSections = activeFilter == LibraryFilter.ALL || activeFilter == LibraryFilter.ACCOUNT
    val accountSections = remember(accounts, connected, savedKeys, typed, showAccountSections) {
        if (!showAccountSections) return@remember emptyList()
        ProviderId.services.mapNotNull { provider ->
            if (provider !in connected) return@mapNotNull null
            val acct = accounts[provider] ?: return@mapNotNull null
            val unsaved = acct.playlists.filterNot { it.sourceKey in savedKeys }
            val filtered = if (typed.isEmpty()) unsaved else unsaved.filter { listMatches(it, typed) }
            AccountSection(
                provider = provider,
                loading = acct.loading,
                error = acct.error,
                unsaved = unsaved,
                filtered = filtered,
            )
        }
    }
    val totalCount = playlists.size + accountSections.sumOf { it.unsaved.size }
    val hasAccountActivity = accountSections.any { it.loading || it.error != null || it.unsaved.isNotEmpty() }

    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val actions: @Composable () -> Unit = {
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            verticalArrangement = Arrangement.spacedBy(Space.step2),
        ) {
            PrimaryButton(label = "New playlist", icon = Icons.Rounded.Add, onClick = { creating = true }, enabled = !creating, small = true)
            QuietButton(label = "New mix", icon = Icons.Rounded.Radio, onClick = onMix, small = true)
            QuietButton(label = "Folders", icon = Icons.Rounded.Folder, onClick = onFolders, small = true)
            QuietButton(label = "Radio", icon = Icons.Rounded.CellTower, onClick = onRadio, small = true)
            QuietButton(label = "Import", onClick = onImport, small = true)
        }
    }

    val listState = rememberPageList("playlists")
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val gap = Space.step4
        val contentWidth = (maxWidth - chrome.start - chrome.gutter * 2).coerceAtLeast(0.dp)
        val columns = (contentWidth / 280.dp).toInt().coerceIn(2, 7)
        val cardSize = ((contentWidth - gap * (columns - 1)) / columns).coerceAtLeast(80.dp)
        val libraryCells: List<Playlist?> = remember(filteredLibrary, creating) {
            (if (creating) listOf(null) else emptyList<Playlist?>()) + filteredLibrary
        }
        val libraryRows = remember(libraryCells, columns) { libraryCells.chunked(columns) }
        val accountRows = remember(accountSections, columns) {
            accountSections.associate { it.provider to it.filtered.chunked(columns) }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .touchDragScroll(listState, Orientation.Vertical),
        ) {
            item(key = "header", contentType = "header") {
                ContentColumn {
                    PageTop()
                    PageTitle(title = "Playlists", trailing = if (compact) null else actions)
                    Spacer(Modifier.height(Space.step2))
                    Text(
                        text = "Lists you make, playlists from your signed-in accounts, and the ones you import. Their songs play from whichever service has them.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ValenColors.Text2,
                        modifier = Modifier.widthIn(max = 560.dp),
                    )
                    if (compact) {
                        Spacer(Modifier.height(Space.step4))
                        actions()
                    }
                    if (totalCount >= 6 || query.isNotBlank()) {
                        Spacer(Modifier.height(Space.step6))
                        SearchField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = "Search playlists",
                            onClear = { query = "" },
                            modifier = Modifier.widthIn(max = 520.dp),
                        )
                    }
                    if (availableFilters.size > 2) {
                        Spacer(Modifier.height(Space.step3))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                            modifier = Modifier
                                .fillMaxWidth()
                                .bleed(chrome.gutter)
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = chrome.gutter),
                        ) {
                            availableFilters.forEach { tab ->
                                FilterPill(
                                    label = tab.label,
                                    selected = activeFilter == tab,
                                    onClick = { filter = tab },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(Space.step6))
                }
            }

            if (playlists.isEmpty() && !creating && !hasAccountActivity) {
                item(key = "empty") {
                    ContentColumn {
                        EmptyState(
                            title = "No playlists yet",
                            body = "Make one and add songs to it from anywhere, sign in to a service, or import a link or file.",
                            actionLabel = "New playlist",
                            onAction = { creating = true },
                        )
                    }
                }
            } else {
                if (libraryRows.isNotEmpty()) {
                    itemsIndexed(libraryRows, key = { r, _ -> "lib:$r" }, contentType = { _, _ -> "grid-row" }) { r, row ->
                        ContentColumn {
                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                row.forEachIndexed { c, playlist ->
                                    if (playlist == null) {
                                        NewPlaylistCard(
                                            size = cardSize,
                                            connected = connected,
                                            onCreate = { name, destination ->
                                                creating = false
                                                onCreate(name, destination)
                                            },
                                            onCancel = { creating = false },
                                        )
                                    } else {
                                        key(playlist.id) {
                                            PlaylistCard(
                                                modifier = Modifier.arrive(r * columns + c, ItemArrival.Slap),
                                                playlist = playlist,
                                                size = cardSize,
                                                onClick = { onOpen(playlist) },
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(Space.step8))
                        }
                    }
                } else if (typed.isNotEmpty() && accountSections.all { it.filtered.isEmpty() && !it.loading }) {
                    item(key = "no-match") {
                        ContentColumn {
                            Text(
                                text = "No playlists match “$typed”.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = ValenColors.Text3,
                            )
                        }
                    }
                }

                accountSections.forEach { section ->
                    if (!section.loading && section.error == null && section.filtered.isEmpty()) return@forEach
                    val pid = section.provider.name
                    item(key = "sec:$pid:hdr") {
                        ContentColumn {
                            SectionHeader(
                                title = section.provider.label,
                                trailing = {
                                    IconTap(
                                        icon = Icons.Rounded.Refresh,
                                        label = "Refresh ${section.provider.label} playlists",
                                        onClick = { onRefreshAccount(section.provider) },
                                        tint = ValenColors.Text2,
                                    )
                                },
                            )
                            Spacer(Modifier.height(Space.step3))
                        }
                    }
                    when {
                        section.loading && section.filtered.isEmpty() -> {
                            item(key = "sec:$pid:skel") {
                                ContentColumn {
                                    SkeletonRows(count = 3)
                                    Spacer(Modifier.height(Space.step8))
                                }
                            }
                        }
                        section.error != null && section.filtered.isEmpty() -> {
                            item(key = "sec:$pid:err") {
                                ContentColumn {
                                    InlineError(section.error)
                                    Spacer(Modifier.height(Space.step2))
                                    QuietButton(label = "Try again", small = true, onClick = { onRefreshAccount(section.provider) })
                                    Spacer(Modifier.height(Space.step8))
                                }
                            }
                        }
                        else -> {
                            val rows = accountRows[section.provider].orEmpty()
                            itemsIndexed(rows, key = { r, _ -> "acc:$pid:$r" }, contentType = { _, _ -> "acc-row" }) { r, row ->
                                ContentColumn {
                                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                        row.forEachIndexed { c, ref ->
                                            key(ref.sourceKey) {
                                                PlaylistCard(
                                                    modifier = Modifier.arrive(r * columns + c, ItemArrival.Slap),
                                                    ref = ref,
                                                    size = cardSize,
                                                    onClick = { onOpenRef(ref) },
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(Space.step8))
                                }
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

/** A list is found by its name or by whose it is, whichever part of it a person remembers. */
internal fun listMatches(ref: PlaylistRef, query: String): Boolean =
    ref.name.contains(query, ignoreCase = true) ||
        ref.owner?.contains(query, ignoreCase = true) == true

/**
 * A new list, made on the shelf itself: a blank sleeve in the container tone is slapped down and
 * taped up where the first cover was, the name is typed under it and shows on the sleeve as it is
 * typed, and Enter (or Create) keeps it. Escape, or Cancel, takes the sleeve away again.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun NewPlaylistCard(
    size: Dp,
    connected: Set<ProviderId>,
    onCreate: (String, ProviderId?) -> Unit,
    onCancel: () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    var name by remember { mutableStateOf("") }
    val targets = remember(connected) { listOf<ProviderId?>(null) + ProviderId.services.filter { it in connected } }
    var destination by remember(connected) { mutableStateOf<ProviderId?>(null) }
    val slap = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!reduced) slap.animateTo(1f, tween(Motion.KineticMs, easing = Motion.Kinetic))
    }
    Column(
        modifier = Modifier
            .width(size)
            .graphicsLayer {
                val p = slap.value
                alpha = (p * 2.5f).coerceIn(0f, 1f)
                val s = 1.25f - 0.25f * p
                scaleX = s
                scaleY = s
                rotationZ = -5f * (1f - p)
            },
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .taped("new-playlist")
                .clip(Radii.cardShape)
                .background(ValenColors.Container),
        ) {
            Text(
                text = name.ifBlank { "New playlist" },
                style = MaterialTheme.typography.headlineMedium,
                color = if (name.isBlank()) ValenColors.OnContainer.copy(alpha = 0.5f) else ValenColors.OnContainer,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(Space.step5),
            )
        }
        Spacer(Modifier.height(Space.step3))
        NameField(
            value = name,
            onValue = { name = it },
            onDone = { onCreate(name, destination) },
            onCancel = onCancel,
            style = MaterialTheme.typography.titleMedium,
            label = "Playlist name",
            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.step1),
        )
        if (targets.size > 1) {
            Spacer(Modifier.height(Space.step2))
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.step1),
                verticalArrangement = Arrangement.spacedBy(Space.step1),
            ) {
                targets.forEach { target ->
                    app.valen.ui.components.FilterPill(
                        label = target?.label ?: "Valen",
                        selected = destination == target,
                        onClick = { destination = target },
                    )
                }
            }
        }
        Spacer(Modifier.height(Space.step2))
        Row(verticalAlignment = Alignment.CenterVertically) {
            QuietButton(label = "Create", icon = Icons.Rounded.Check, small = true, onClick = { onCreate(name, destination) })
            Spacer(Modifier.width(Space.step1))
            IconTap(icon = Icons.Rounded.Close, label = "Cancel", onClick = onCancel)
        }
    }
}

/**
 * Opens a signed-in account's playlist on demand, showing its header and skeleton rows while its
 * tracks are read, then handing off to [PlaylistDetail]. Any local edit, rename, or download saves
 * it into the library via [onSaved].
 */
@Composable
private fun AccountPlaylistDetail(
    coordinator: PlaybackCoordinator,
    manager: PlaylistManager,
    ref: PlaylistRef,
    onBack: () -> Unit,
    onSaved: (Playlist) -> Unit,
    modifier: Modifier = Modifier,
) {
    var reload by remember(ref.sourceKey) { mutableIntStateOf(0) }
    var loaded by remember(ref.sourceKey) {
        mutableStateOf(manager.cachedAccountPlaylist("account:${ref.sourceKey}"))
    }
    var loading by remember(ref.sourceKey) { mutableStateOf(loaded == null) }
    var error by remember(ref.sourceKey) { mutableStateOf<String?>(null) }

    LaunchedEffect(ref.sourceKey, reload) {
        if (loaded != null && reload == 0) return@LaunchedEffect
        loading = true
        error = null
        when (val result = manager.openAccountPlaylist(ref, force = reload > 0)) {
            is ImportResult.Imported -> {
                loaded = result.playlist
                loading = false
            }
            is ImportResult.Failed -> {
                error = result.reason
                loading = false
            }
        }
    }

    val ready = loaded
    if (ready != null) {
        PlaylistDetail(
            coordinator = coordinator,
            manager = manager,
            playlist = ready,
            onBack = onBack,
            isAccountOnly = true,
            onRefreshAccount = { onProgress ->
                manager.openAccountPlaylist(ref, force = true, onProgress = onProgress).also { res ->
                    if (res is ImportResult.Imported) loaded = res.playlist
                }
            },
            onEnsureSaved = {
                manager.ensureSaved(ready).also(onSaved)
            },
            modifier = modifier,
        )
        return
    }

    val chrome = LocalChrome.current
    val coverTones = ArtworkPalette.measured(ref.artworkUrl) ?: ArtworkPalette.Neutral
    ScrollPage(key = "account-playlist:${ref.sourceKey}", modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            AmbientWash(tones = coverTones, strength = 0.62f, modifier = Modifier.matchParentSize())
            ContentColumn {
                Spacer(Modifier.height(if (chrome.compact) Space.step4 else Space.step6))
                IconTap(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    label = "Back to playlists",
                    onClick = onBack,
                    tint = ValenColors.Text,
                )
                Spacer(Modifier.height(Space.step4))
                Row(verticalAlignment = Alignment.Bottom) {
                    Artwork(
                        url = ref.artworkUrl,
                        shape = Radii.artworkShape,
                        contentDescription = null,
                        iconSize = 40.dp,
                        measure = true,
                        decodeSize = if (chrome.compact) 112.dp else 200.dp,
                        modifier = Modifier.size(if (chrome.compact) 112.dp else 200.dp),
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = Space.step6),
                    ) {
                        Text(
                            text = ref.name,
                            style = if (chrome.compact) TrackType.headline else TrackType.title,
                            color = ValenColors.Text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(Space.step2))
                        Text(
                            text = playlistRefDetail(ref),
                            style = MaterialTheme.typography.bodyLarge,
                            color = ValenColors.Text2,
                        )
                    }
                }
                Spacer(Modifier.height(Space.step6))
            }
        }
        ContentColumn {
            when {
                loading -> SkeletonRows(count = 6)
                error != null -> {
                    InlineError(error!!)
                    Spacer(Modifier.height(Space.step3))
                    QuietButton(label = "Try again", small = true, onClick = { reload++ })
                }
            }
        }
        PageBottom()
    }
}

/**
 * One playlist: its cover and name over its songs, with refresh and removal beside Play. A list
 * read from a service can be read again in place; a list made here has nothing to refresh, so the
 * action is not offered rather than shown disabled.
 */
@Composable
private fun PlaylistDetail(
    coordinator: PlaybackCoordinator,
    manager: PlaylistManager,
    playlist: Playlist,
    onBack: () -> Unit,
    isAccountOnly: Boolean = false,
    onRefreshAccount: (suspend ((ImportProgress) -> Unit) -> ImportResult)? = null,
    onEnsureSaved: (suspend () -> Playlist)? = null,
    modifier: Modifier = Modifier,
) {
    val chrome = LocalChrome.current
    val scope = LocalAppScope.current
    val nowPlayingSlice by remember(coordinator) {
        coordinator.nowPlaying.map { Triple(it?.track?.key, it?.track?.artworkUrl, it?.isPlaying == true) }.distinctUntilChanged()
    }.collectAsState(
        coordinator.nowPlaying.value.let { Triple(it?.track?.key, it?.track?.artworkUrl, it?.isPlaying == true) },
    )
    val playingKey = nowPlayingSlice.first
    val isCurrentlyPlaying = nowPlayingSlice.third
    val accent = ArtworkPalette.tones(nowPlayingSlice.second).bright
    // The playlist's backdrop belongs to its cover, even when the app uses black and pink.
    val coverTones = ArtworkPalette.measured(coverOf(playlist)) ?: ArtworkPalette.Neutral

    var progress by remember(playlist.id) { mutableStateOf<ImportProgress?>(null) }
    var failure by remember(playlist.id) { mutableStateOf<String?>(null) }
    var confirming by remember(playlist.id) { mutableStateOf(false) }
    var renaming by remember(playlist.id) { mutableStateOf(false) }
    var newName by remember(playlist.id) { mutableStateOf(playlist.name) }
    var topFinderOpen by remember(playlist.id) { mutableStateOf(false) }
    // A new list arrives empty, ready for its first songs.
    val adding = remember(playlist.id) { SongFinder() }

    // How the songs are shown: found by name, sorted, and optionally filtered by service.
    var order by rememberPageValue("playlist-order:${playlist.id}", ListOrder.Own)
    var reversed by rememberPageValue("playlist-reversed:${playlist.id}", false)
    var find by remember(playlist.id) { mutableStateOf("") }
    var providerFilter by rememberPageValue<ProviderId?>("playlist-provider:${playlist.id}", null)
    var playThrough by rememberPageValue<ProviderId?>("playlist-via:${playlist.id}", null)
    val statsLog by coordinator.stats.log.collectAsState()
    val sorted = remember(playlist.tracks, order, reversed, providerFilter, statsLog) {
        arrangeSongs(
            tracks = playlist.tracks,
            order = order,
            reversed = reversed,
            stats = coordinator.stats,
            providerFilter = providerFilter,
        )
    }
    val shown = remember(sorted, find) {
        if (find.isBlank()) sorted
        else arrangeSongs(sorted.map { it.value }, ListOrder.Own, find = find).map { sorted[it.index] }
    }

    val singleProvider = remember(playlist.tracks) { playlist.tracks.map { it.provider }.distinct().singleOrNull() }
    val effectiveTarget = playThrough?.takeIf { it != singleProvider && coordinator.canUseProvider(it) }
    val playable = remember(sorted, effectiveTarget, manager) {
        if (effectiveTarget != null) {
            sorted.map { it.value }
        } else {
            sorted.map { it.value }.filter { manager.canPlay(it) }
        }
    }
    val source = playlist.source?.link()

    // Kept on this device: narrow to this playlist's download slice so unrelated downloads never recompose all rows.
    val shelf = coordinator.offline
    val offlineSlice by remember(shelf, playlist.id) {
        (shelf?.state ?: kotlinx.coroutines.flow.MutableStateFlow(app.valen.core.OfflineState()))
            .map { it.playlists[playlist.id] to it.resting }
            .distinctUntilChanged()
    }.collectAsState(shelf?.state?.value?.let { it.playlists[playlist.id] to it.resting } ?: (null to null))
    val download = offlineSlice.first
    val offlineResting = offlineSlice.second
    val downloadable = remember(shelf, playlist.tracks) {
        shelf != null && playlist.tracks.any { it.provider != app.valen.core.ProviderId.LOCAL }
    }
    var unkeeping by remember(playlist.id) { mutableStateOf(false) }

    // The song Shuffle will start with is picked when the page opens, so it can be looked up ahead
    // like Play's first song: both buttons then start at once.
    val shuffleFirst = remember(playlist.id, playable.size) { playable.randomOrNull() }
    LaunchedEffect(playlist.id, effectiveTarget) {
        if (effectiveTarget != null) {
            playable.firstOrNull()?.let { coordinator.warmVia(it, effectiveTarget) }
            shuffleFirst?.let { coordinator.warmVia(it, effectiveTarget) }
        } else {
            playable.firstOrNull()?.let(coordinator::warm)
            shuffleFirst?.let(coordinator::warm)
        }
    }

    fun play() {
        val first = playable.firstOrNull() ?: return
        // A saved mix is a list Valen made: its listening counts as offered, not chosen.
        scope.launch {
            val target = effectiveTarget
            if (target != null) {
                coordinator.playVia(target, first, playable, from = playlist.name, generated = playlist.smart != null)
            } else {
                coordinator.play(first, playable, from = playlist.name, generated = playlist.smart != null)
            }
        }
    }

    /** Shuffle on, from a song picked at random. */
    fun shuffle() {
        val first = shuffleFirst ?: playable.randomOrNull() ?: return
        coordinator.setShuffle(true)
        scope.launch {
            val target = effectiveTarget
            if (target != null) {
                coordinator.playVia(target, first, playable, from = playlist.name, generated = playlist.smart != null)
            } else {
                coordinator.play(first, playable, from = playlist.name, generated = playlist.smart != null)
            }
        }
    }

    fun rename() {
        renaming = false
        val wanted = newName.trim()
        if (wanted.isNotEmpty() && wanted != playlist.name) {
            scope.launch {
                val result = manager.renamePlaylist(playlist, wanted)
                if (result is app.valen.core.PlaylistRenameResult.Renamed) {
                    onEnsureSaved?.invoke()
                    newName = result.playlist.name
                } else {
                    newName = playlist.name
                }
                coordinator.reportPlaylistRename(result)
            }
        } else {
            newName = playlist.name
        }
    }

    fun refresh() {
        if (progress != null) return
        failure = null
        scope.launch {
            progress = ImportProgress(label = "Reading the playlist…")
            val result = if (onRefreshAccount != null) {
                onRefreshAccount { progress = it }
            } else {
                manager.refresh(playlist.id) { progress = it }
            }
            when (result) {
                is ImportResult.Failed -> failure = result.reason
                is ImportResult.Imported -> Unit
            }
            progress = null
        }
    }

    fun remove() {
        scope.launch {
            manager.library.remove(playlist.id)
            onBack()
        }
    }

    fun updateCover(uri: String?) {
        scope.launch {
            val provider = playlist.source?.provider?.takeIf { it != ProviderId.LOCAL }
            val jpeg = if (uri != null && provider != null) {
                withContext(Dispatchers.IO) { encodeCoverJpeg(uri) }
            } else {
                null
            }
            val result = manager.setCover(playlist, uri, jpeg)
            if (result is app.valen.core.PlaylistCoverResult.Updated) {
                onEnsureSaved?.invoke()
            }
            coordinator.reportPlaylistCover(result)
        }
    }
    val pickCover = rememberPicturePicker(PictureKind.Cover) { updateCover(it) }

    if (playlist.takesSongs) {
        LaunchedEffect(adding.query) {
            val q = adding.query.trim()
            if (q.isEmpty()) {
                adding.results = emptyList()
                adding.failure = null
                adding.searching = false
                return@LaunchedEffect
            }
            adding.searching = true
            delay(FindDebounceMs)
            val found = runCatching { coordinator.unifiedSearch(q) }
            adding.results = found.getOrNull()?.tracks?.take(20).orEmpty()
            adding.failure = found.exceptionOrNull()?.message
                ?: found.getOrNull()?.takeIf { it.hits.isEmpty() && it.errors.isNotEmpty() }?.errors?.values?.firstOrNull()
            adding.searching = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ValenColors.Background),
    ) {
        val listState = rememberPageList("playlist:${playlist.id}")
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = chrome.bottom + Space.step12),
            modifier = Modifier
                .fillMaxSize()
                .touchDragScroll(listState, Orientation.Vertical),
        ) {
            item(key = "header", contentType = "header") {
                Box(modifier = Modifier.fillMaxWidth()) {
                    AmbientWash(tones = coverTones, strength = 0.62f, modifier = Modifier.matchParentSize())
                    ContentColumn {
                        Spacer(Modifier.height(chrome.top + if (chrome.compact) Space.step4 else Space.step6))
                        // Back on the left, the one destructive action in the corner it belongs
                        // in: away from Play, and away from the songs.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconTap(
                                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                                label = "Back to playlists",
                                onClick = onBack,
                                tint = ValenColors.Text,
                            )
                            Spacer(Modifier.weight(1f))
                            if (playlist.takesSongs && !confirming) {
                                IconTap(
                                    icon = Icons.Rounded.Image,
                                    label = "Change cover",
                                    onClick = pickCover,
                                    tint = ValenColors.Text2,
                                )
                                if (playlist.customArtwork || playlist.artworkUrl != null) {
                                    IconTap(
                                        icon = Icons.Rounded.HideImage,
                                        label = "Remove cover",
                                        onClick = { updateCover(null) },
                                        tint = ValenColors.Text2,
                                    )
                                }
                                IconTap(
                                    icon = Icons.Rounded.Edit,
                                    label = "Rename",
                                    onClick = { newName = playlist.name; renaming = true },
                                    tint = ValenColors.Text2,
                                )
                            }
                            if (confirming) {
                                QuietButton(
                                    label = "Remove",
                                    small = true,
                                    contentColor = ValenColors.Danger,
                                    onClick = { remove() },
                                )
                                Spacer(Modifier.width(Space.step2))
                                QuietButton(label = "Keep", small = true, onClick = { confirming = false })
                            } else if (!playlist.isOffline && !isAccountOnly) {
                                // Offline is Valen's to fill; account playlists stay on their service.
                                IconTap(
                                    icon = Icons.Rounded.DeleteOutline,
                                    label = "Remove this playlist",
                                    onClick = { confirming = true },
                                    tint = ValenColors.Text2,
                                )
                            }
                        }
                        Spacer(Modifier.height(Space.step4))
                        Row(verticalAlignment = Alignment.Bottom) {
                            val coverInteraction = remember { MutableInteractionSource() }
                            val coverHovered by coverInteraction.collectIsHoveredAsState()
                            Box(
                                modifier = Modifier
                                    .clip(Radii.artworkShape)
                                    .then(
                                        if (playlist.takesSongs) {
                                            Modifier.tap(onClick = pickCover, shape = Radii.artworkShape, source = coverInteraction)
                                        } else {
                                            Modifier
                                        },
                                    ),
                            ) {
                                PlaylistCover(
                                    playlist = playlist,
                                    size = if (chrome.compact) 112.dp else 200.dp,
                                    shape = Radii.artworkShape,
                                    iconSize = 40.dp,
                                    measure = true,
                                )
                                if (playlist.takesSongs && coverHovered) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .matchParentSize()
                                            .background(Color.Black.copy(alpha = 0.45f)),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Image,
                                            contentDescription = "Change cover",
                                            tint = Color.White,
                                            modifier = Modifier.size(32.dp),
                                        )
                                    }
                                }
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = Space.step6),
                            ) {
                                // The name is renamed where it stands: typed over in its own size.
                                if (renaming) {
                                    NameField(
                                        value = newName,
                                        onValue = { newName = it },
                                        onDone = { rename() },
                                        onCancel = { renaming = false; newName = playlist.name },
                                        style = if (chrome.compact) TrackType.headline else TrackType.title,
                                        label = "Playlist name",
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    Text(
                                        text = playlist.name,
                                        style = if (chrome.compact) TrackType.headline else TrackType.title,
                                        color = ValenColors.Text,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.height(Space.step2))
                                Text(
                                    text = playlistDetail(playlist),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = ValenColors.Text2,
                                )
                                playlist.note?.let { note ->
                                    Text(
                                        text = note,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ValenColors.Text3,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(Space.step6))
                        // Four buttons do not fit a phone's width: the row wraps rather than
                        // pushing the last one off the page.
                        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                        androidx.compose.foundation.layout.FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                            verticalArrangement = Arrangement.spacedBy(Space.step2),
                        ) {
                            PrimaryButton(
                                label = "Play",
                                icon = Icons.Rounded.PlayArrow,
                                enabled = playable.isNotEmpty(),
                                onClick = { play() },
                            )
                            if (playable.size > 1) {
                                QuietButton(label = "Shuffle", icon = Icons.Rounded.Shuffle, onClick = { shuffle() })
                            }
                            val spec = playlist.smart
                            if (spec != null) {
                                var remaking by remember(playlist.id) { mutableStateOf(false) }
                                QuietButton(
                                    label = if (remaking) "Making…" else "Make again",
                                    icon = Icons.Rounded.Refresh,
                                    enabled = !remaking,
                                    onClick = {
                                        remaking = true
                                        scope.launch {
                                            val songs = runCatching { coordinator.mixer().build(spec, coordinator.taste()) }.getOrDefault(emptyList())
                                            if (songs.isNotEmpty()) {
                                                manager.library.add(playlist.name, songs, artworkUrl = playlist.artworkUrl, smart = spec, replacing = playlist.id)
                                            }
                                            remaking = false
                                        }
                                    },
                                )
                            }
                            val ruleSet = playlist.rules
                            if (ruleSet != null) {
                                var refreshingRules by remember(playlist.id) { mutableStateOf(false) }
                                QuietButton(
                                    label = if (refreshingRules) "Refreshing…" else "Refresh rules",
                                    icon = Icons.Rounded.Refresh,
                                    enabled = !refreshingRules,
                                    onClick = {
                                        refreshingRules = true
                                        scope.launch {
                                            val logTracks = coordinator.stats.log.value.songs.mapNotNull { (k, v) -> v.track(k) }
                                            val offlineSingles = coordinator.offline?.singleTracks().orEmpty()
                                            val candidates = manager.library.allKnownTracks() + logTracks + offlineSingles
                                            val likedKeys = manager.library.get(LIKED_PLAYLIST_ID)?.tracks
                                                ?.mapTo(HashSet()) { recordingKey(it.title, it.artist) }
                                                .orEmpty()
                                            val offlineKeys = coordinator.offline?.state?.value?.kept.orEmpty()
                                            val matched = SmartRuleEvaluator.evaluate(
                                                ruleSet = ruleSet,
                                                candidates = candidates,
                                                stats = coordinator.stats,
                                                likedRecordingKeys = likedKeys,
                                                offlineKeys = offlineKeys,
                                            )
                                            manager.library.add(
                                                name = playlist.name,
                                                tracks = matched,
                                                artworkUrl = playlist.artworkUrl,
                                                rules = ruleSet,
                                                replacing = playlist.id,
                                            )
                                            coordinator.confirm("Updated ${matched.size} songs")
                                            refreshingRules = false
                                        }
                                    },
                                )
                            }
                            if (source != null) {
                                QuietButton(
                                    label = if (progress != null) "Refreshing" else "Refresh",
                                    icon = Icons.Rounded.Refresh,
                                    enabled = progress == null,
                                    onClick = { refresh() },
                                )
                            }
                            if (downloadable && shelf != null && !unkeeping) {
                                QuietButton(
                                    label = when {
                                        download == null -> "Download"
                                        download.complete -> "Downloaded"
                                        else -> "Downloading"
                                    },
                                    icon = when {
                                        download == null -> Icons.Rounded.Download
                                        download.complete -> Icons.Rounded.DownloadDone
                                        else -> Icons.Rounded.Downloading
                                    },
                                    onClick = {
                                        if (download == null) {
                                            scope.launch {
                                                val target = onEnsureSaved?.invoke() ?: playlist
                                                shelf.keep(target)
                                            }
                                        } else {
                                            unkeeping = true
                                        }
                                    },
                                )
                            }
                            if (unkeeping && shelf != null) {
                                QuietButton(
                                    label = "Remove download",
                                    small = true,
                                    contentColor = ValenColors.Danger,
                                    onClick = {
                                        unkeeping = false
                                        scope.launch { shelf.forget(playlist.id) }
                                    },
                                )
                                QuietButton(label = "Keep", small = true, onClick = { unkeeping = false })
                            }
                            if (playlist.takesSongs && playlist.tracks.isNotEmpty()) {
                                QuietButton(
                                    label = if (topFinderOpen) "Done adding" else "Add songs",
                                    icon = if (topFinderOpen) Icons.Rounded.Close else Icons.Rounded.Add,
                                    onClick = {
                                        topFinderOpen = !topFinderOpen
                                        if (!topFinderOpen) adding.query = ""
                                    },
                                )
                            }
                            if (playlist.tracks.isNotEmpty()) {
                                app.valen.ui.menu.PlayThroughDropdown(
                                    key = "playlist:${playlist.id}",
                                    selected = effectiveTarget,
                                    originalProvider = singleProvider,
                                    coordinator = coordinator,
                                    onSelect = { playThrough = it },
                                )
                            }
                        }
                        if (download != null && shelf != null) {
                            DownloadProgress(download, offlineResting, shelf.folder, onRetry = { shelf.keep(playlist) })
                        }
                        progress?.let { running ->
                            Spacer(Modifier.height(Space.step4))
                            Text(
                                text = if (running.total > 0) {
                                    "Matching ${running.processed} of ${running.total} songs"
                                } else {
                                    "Reading the playlist…"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = ValenColors.Text2,
                            )
                            Spacer(Modifier.height(Space.step2))
                            ProgressRail(
                                fraction = if (running.total > 0) {
                                    running.processed.toFloat() / running.total
                                } else {
                                    0f
                                },
                            )
                            if (running.label.isNotEmpty()) {
                                Spacer(Modifier.height(Space.step2))
                                Text(
                                    text = running.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ValenColors.Text3,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        failure?.let { reason ->
                            Spacer(Modifier.height(Space.step3))
                            InlineError(reason)
                        }
                        Spacer(Modifier.height(Space.step6))
                    }
                }
            }

            // An empty list of your own is not a dead end: its empty state leads into the search below.
            if (playlist.tracks.isEmpty() && playlist.isSourced) {
                item(key = "empty") {
                    PageRow {
                        EmptyState(
                            title = "This playlist has no songs Valen can play",
                            body = "Sign in to the service that has them, then refresh the list.",
                        )
                    }
                }
            }

            if (playlist.takesSongs && topFinderOpen && playlist.tracks.isNotEmpty()) {
                item(key = "top-add-field") {
                    PageRow {
                        Column(modifier = Modifier.padding(bottom = Space.step3)) {
                            SearchField(
                                value = adding.query,
                                onValueChange = { adding.query = it },
                                placeholder = "Search for songs to add",
                                onClear = { adding.query = "" },
                                modifier = Modifier.widthIn(max = 520.dp),
                            )
                        }
                    }
                }
                if (adding.searching && adding.results.isEmpty()) {
                    item(key = "top-add-wait") { PageRow { SkeletonRows(3) } }
                }
                adding.failure?.let { reason ->
                    item(key = "top-add-failure") { PageRow { InlineError(reason) } }
                }
                itemsIndexed(adding.results, key = { i, found -> "top-add:${found.key}#$i" }, contentType = { _, _ -> "add-song" }) { _, found ->
                    val inside = manager.trackIn(playlist, found) != null
                    PageRow(Modifier.animateItem()) {
                        AddSongRow(
                            track = found,
                            inside = inside,
                            listName = playlist.name,
                            busy = found.key in adding.pending,
                            onPlay = { scope.launch { coordinator.play(found) } },
                            onAdd = {
                                if (found.key !in adding.pending) {
                                    adding.pending = adding.pending + found.key
                                    scope.launch {
                                        try {
                                            val result = manager.addTrack(playlist, found)
                                            if (result is app.valen.core.PlaylistAddResult.Added) onEnsureSaved?.invoke()
                                            coordinator.reportPlaylistAddition(result)
                                        } finally { adding.pending = adding.pending - found.key }
                                    }
                                }
                            },
                        )
                    }
                }
            }

            // Long enough to look through: a field to find a song by title/artist/album/service, sort orders, and service filter.
            if (playlist.tracks.size >= ToolsFrom || find.isNotBlank() || providerFilter != null) {
                item(key = "tools") {
                    PageRow {
                        Column {
                            SearchField(
                                value = find,
                                onValueChange = { find = it },
                                placeholder = "Find by title, artist, album, or service",
                                onClear = { find = "" },
                                modifier = Modifier.widthIn(max = 520.dp),
                            )
                            Spacer(Modifier.height(Space.step1))
                            // Single-choice order chips with unified liquid droplet motion.
                            ChipRow(
                                options = ListOrder.entries,
                                selected = order,
                                onSelect = { way ->
                                    if (way == order) {
                                        reversed = !reversed
                                    } else {
                                        order = way
                                        reversed = way == ListOrder.PlayCount || way == ListOrder.Recent || way == ListOrder.DateAdded
                                    }
                                },
                                label = { way -> way.label(way == order, reversed) },
                                horizontalPadding = chrome.gutter,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .bleed(chrome.gutter),
                            )
                            val providerOptions: List<ProviderId?> = remember { listOf<ProviderId?>(null) + ProviderId.entries }
                            ChipRow(
                                options = providerOptions,
                                selected = providerFilter,
                                onSelect = { picked ->
                                    providerFilter = if (picked != null && providerFilter == picked) null else picked
                                },
                                label = { it?.short ?: "All" },
                                horizontalPadding = chrome.gutter,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .bleed(chrome.gutter),
                            )
                            Spacer(Modifier.height(Space.step2))
                        }
                    }
                }
                if (shown.isEmpty() && (find.isNotBlank() || providerFilter != null)) {
                    item(key = "no-match") {
                        PageRow {
                            Text(
                                text = when {
                                    find.isNotBlank() && providerFilter != null -> "No ${providerFilter!!.short} song here matches “${find.trim()}”."
                                    find.isNotBlank() -> "No song here matches “${find.trim()}”."
                                    else -> "No songs from ${providerFilter!!.short} in this playlist."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = ValenColors.Text2,
                                modifier = Modifier.padding(vertical = Space.step4),
                            )
                        }
                    }
                }
            }

            // Keyed by each song's place in the list, so a new sort slides the rows to theirs.
            val sortingActive = order != ListOrder.Own || reversed || find.isNotBlank() || providerFilter != null
            itemsIndexed(shown, key = { _, entry -> "${entry.index}:${entry.value.key}" }, contentType = { _, _ -> "song" }) { i, entry ->
                val track = entry.value
                val rowMod = if (sortingActive) Modifier.animateItem(placementSpec = Motion.QueueReorder) else Modifier
                PageRow(rowMod) {
                    if (effectiveTarget != null || manager.canPlay(track)) {
                        ResultRow(
                            modifier = Modifier.rise(i + 2),
                            menu = MenuOrigin.InPlaylist(playlist.id),
                            track = track,
                            current = track.key == playingKey,
                            playing = track.key == playingKey && isCurrentlyPlaying,
                            accent = accent,
                            onPlay = {
                                val start = playable.firstOrNull { it.key == track.key } ?: track
                                scope.launch {
                                    val target = effectiveTarget
                                    if (target != null) {
                                        coordinator.playVia(target, start, playable.ifEmpty { listOf(track) }, from = playlist.name, generated = playlist.smart != null)
                                    } else {
                                        coordinator.play(start, playable.ifEmpty { listOf(track) }, from = playlist.name, generated = playlist.smart != null)
                                    }
                                }
                            },
                            onEnqueue = { coordinator.enqueue(track) },
                        )
                    } else {
                        UnavailableRow(
                            track = track,
                            onSignIn = { scope.launch { coordinator.connect(track.provider) } },
                        )
                    }
                }
            }

            // A list of your own can be filled from here: search, then + drops the song into it.
            if (playlist.takesSongs) {
                item(key = "add-title") {
                    PageRow {
                        Column {
                            if (playlist.tracks.isEmpty() && playlist.isOwn) {
                                SectionHeader("No songs yet")
                                Text(
                                    text = "Find some here, or add a song from its menu anywhere in Valen.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ValenColors.Text2,
                                    modifier = Modifier.padding(top = Space.step1),
                                )
                            } else {
                                Spacer(Modifier.height(Space.step10))
                                SectionHeader("Add songs")
                                if (playlist.isSourced) {
                                    // Service edits are confirmed remotely before changing the local copy.
                                    Text(
                                        text = if (playlist.source?.provider == app.valen.core.ProviderId.LOCAL) {
                                            "Songs added here stay when the list is read from its file again. They live in Valen, not in the file."
                                        } else if (playlist.source != null) {
                                            "Changes here sync with ${playlist.source?.provider?.label ?: "the service"}. Sign in with an account that can edit this playlist."
                                        } else {
                                            "Songs added here stay when the mix is made again."
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ValenColors.Text2,
                                        modifier = Modifier.padding(top = Space.step1).widthIn(max = 560.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(Space.step4))
                            SearchField(
                                value = adding.query,
                                onValueChange = { adding.query = it },
                                placeholder = "Search for songs to add",
                                onClear = { adding.query = "" },
                            )
                            Spacer(Modifier.height(Space.step2))
                        }
                    }
                }
                if (adding.searching && adding.results.isEmpty()) {
                    item(key = "add-wait") { PageRow { SkeletonRows(3) } }
                }
                adding.failure?.let { reason ->
                    item(key = "add-failure") { PageRow { InlineError(reason) } }
                }
                itemsIndexed(adding.results, key = { i, found -> "add:${found.key}#$i" }, contentType = { _, _ -> "add-song" }) { _, found ->
                    val inside = manager.trackIn(playlist, found) != null
                    PageRow(Modifier.animateItem()) {
                        AddSongRow(
                            track = found,
                            inside = inside,
                            listName = playlist.name,
                            busy = found.key in adding.pending,
                            onPlay = { scope.launch { coordinator.play(found) } },
                            onAdd = {
                                if (found.key !in adding.pending) {
                                    adding.pending = adding.pending + found.key
                                    scope.launch {
                                        try {
                                            val result = manager.addTrack(playlist, found)
                                            if (result is app.valen.core.PlaylistAddResult.Added) onEnsureSaved?.invoke()
                                            coordinator.reportPlaylistAddition(result)
                                        } finally { adding.pending = adding.pending - found.key }
                                    }
                                }
                            },
                        )
                    }
                }
            }

            if (playlist.unmatched.isNotEmpty()) {
                item(key = "unmatched-title") {
                    PageRow {
                        Spacer(Modifier.height(Space.step8))
                        SectionHeader("Not on your services")
                    }
                }
                item(key = "unmatched-note") {
                    PageRow {
                        Text(
                            text = "These songs were in the source list, but no service Valen can play had them. They stay listed so the playlist does not look shorter than it is.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ValenColors.Text2,
                            modifier = Modifier
                                .widthIn(max = 560.dp)
                                .padding(bottom = Space.step2),
                        )
                    }
                }
                itemsIndexed(playlist.unmatched, key = { i, entry -> "${entry.title}|${entry.artist}#$i" }, contentType = { _, _ -> "unmatched" }) { _, entry ->
                    PageRow {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = Layout.hitTarget)
                                .padding(vertical = Space.step2),
                        ) {
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = ValenColors.Text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = entry.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = ValenColors.Text2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        PageScrollbar(listState, Modifier.align(Alignment.CenterEnd).pageScrollbar())
    }
}

/**
 * A kept list's downloads, said plainly under its buttons: how many songs are on this device, the
 * one on its way, a service's request to slow down, and the songs no copy could be found for.
 */
@Composable
private fun DownloadProgress(
    download: app.valen.core.PlaylistDownload,
    resting: app.valen.core.OfflineState.Rest?,
    folder: String,
    onRetry: () -> Unit,
) {
    val missing = download.missing.size
    if (download.complete && missing == 0) {
        Spacer(Modifier.height(Space.step3))
        Text(
            text = "On this device, in ${app.valen.ui.shortFolder(folder)}",
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text3,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        return
    }
    Spacer(Modifier.height(Space.step4))
    Text(
        text = when {
            download.complete -> "${download.done} of ${download.total} songs on this device"
            resting != null -> "${resting.reason}. Waiting a moment…"
            else -> "Downloading ${download.done + 1} of ${download.total}"
        },
        style = MaterialTheme.typography.bodyMedium,
        color = ValenColors.Text2,
    )
    if (!download.complete) {
        Spacer(Modifier.height(Space.step2))
        ProgressRail(
            fraction = if (download.total > 0) {
                ((download.done + download.missing.size + download.currentFraction) / download.total).coerceIn(0f, 1f)
            } else {
                0f
            },
        )
        download.current?.takeIf { it != "Waiting" }?.let { label ->
            Spacer(Modifier.height(Space.step2))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (missing > 0 && download.complete) {
        Spacer(Modifier.height(Space.step2))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (missing == 1) "1 song could not be downloaded: ${download.missing.values.first()}." else "$missing songs could not be downloaded.",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text3,
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(Space.step2))
            QuietButton(label = "Try again", small = true, onClick = onRetry)
        }
    }
}

/** A song its own service cannot play right now: dimmed, with the one action that changes that. */
@Composable
private fun UnavailableRow(track: Track, onSignIn: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Layout.rowHeight)
            .padding(start = Space.step2),
    ) {
        ArtworkSquare(
            url = track.artworkUrl,
            size = 48.dp,
            modifier = Modifier.graphicsLayer { alpha = 0.45f },
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Space.step3),
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${track.artist}  ·  ${track.provider.short} is signed out",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        QuietButton(
            label = "Sign in",
            small = true,
            onClick = onSignIn,
            modifier = Modifier.padding(end = Space.step2),
        )
    }
}

/** One row of a full-width list, clear of the side panel and inside the gutters. */
/** A list this long gets the field to find a song in it, and the sorts. */
private const val ToolsFrom = 2

@Composable
private fun PageRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val chrome = LocalChrome.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = chrome.start + chrome.gutter, end = chrome.gutter),
    ) {
        content()
    }
}

/** How long typing must pause before the playlist's search runs. */
private const val FindDebounceMs = 350L

/** The playlist page's own search for songs to add: what was typed, and what came back. */
@Stable
private class SongFinder {
    var pending by mutableStateOf<Set<String>>(emptySet())
    var query by mutableStateOf("")
    var results by mutableStateOf<List<Track>>(emptyList())
    var searching by mutableStateOf(false)
    var failure by mutableStateOf<String?>(null)
}

/**
 * A song the search found, for a list of your own: a press plays it, + drops it into the list.
 * Once it is in, the plus turns over into a tick.
 */
@Composable
private fun AddSongRow(track: Track, inside: Boolean, listName: String, busy: Boolean = false, onPlay: () -> Unit, onAdd: () -> Unit) {
    val reduced = LocalReducedMotion.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(Layout.rowHeight)
            .tap(onClick = onPlay, shape = Radii.rowShape)
            .padding(start = Space.step2),
    ) {
        ArtworkSquare(url = track.artworkUrl, size = 48.dp)
        Column(Modifier.weight(1f).padding(horizontal = Space.step3)) {
            Text(track.title, style = MaterialTheme.typography.titleMedium, color = ValenColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${track.artist}  ·  ${track.provider.short}",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // Avoid AnimatedContent inside LazyColumn rows (causes RectList crash on teardown; see AGENTS.md §5).
        val seenInside = remember { booleanArrayOf(inside) }
        val popState = remember { mutableStateOf<Animatable<Float, *>?>(null) }
        if (seenInside[0] != inside) {
            seenInside[0] = inside
            if (!reduced && popState.value == null) popState.value = Animatable(0.4f)
        }
        val activePop = popState.value
        if (activePop != null) {
            LaunchedEffect(inside) {
                if (!reduced) {
                    activePop.snapTo(0.4f)
                    activePop.animateTo(1f, Motion.squish())
                }
            }
        }
        IconTap(
            icon = if (inside) Icons.Rounded.Check else Icons.Rounded.Add,
            label = if (busy) "Adding to $listName" else if (inside) "In $listName" else "Add to $listName",
            onClick = onAdd,
            enabled = !inside && !busy,
            tint = if (inside) ValenColors.Primary else ValenColors.Text,
            modifier = Modifier
                .padding(end = Space.step1)
                .then(
                    if (activePop != null) {
                        Modifier.graphicsLayer {
                            val s = activePop.value
                            scaleX = s
                            scaleY = s
                        }
                    } else {
                        Modifier
                    },
                ),
        )
    }
}
