/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.core.ArtistResult
import app.valen.core.HomeEngine
import app.valen.core.MergedRelease
import app.valen.core.PlaybackCoordinator
import app.valen.core.ProviderId
import app.valen.core.ReleaseKind
import app.valen.core.SearchCatalog
import app.valen.core.SearchCategory
import app.valen.core.ServicePlaylist
import app.valen.core.Track
import app.valen.core.UnifiedSearch
import app.valen.core.recordingKey
import app.valen.ui.LocalAppScope
import app.valen.ui.SystemBack
import app.valen.ui.artist.BrowsePage
import app.valen.ui.artist.CoverCard
import app.valen.ui.artist.LocalBrowser
import app.valen.ui.artwork.ArtworkPalette
import app.valen.ui.components.ArtistBubble
import app.valen.ui.components.ContentColumn
import app.valen.ui.components.EmptyState
import app.valen.ui.components.FilterChips
import app.valen.ui.components.FilterPill
import app.valen.ui.components.IconTap
import app.valen.ui.components.InlineError
import app.valen.ui.components.ItemArrival
import app.valen.ui.components.PageBottom
import app.valen.ui.components.PageScrollbar
import app.valen.ui.components.PageTitle
import app.valen.ui.components.PageTop
import app.valen.ui.components.QuietButton
import app.valen.ui.components.ResultRow
import app.valen.ui.components.ScrollPage
import app.valen.ui.components.SearchField
import app.valen.ui.components.SectionHeader
import app.valen.ui.components.SkeletonRows
import app.valen.ui.components.arrive
import app.valen.ui.components.bleed
import app.valen.ui.components.pageScrollbar
import app.valen.ui.components.rememberPageScroll
import app.valen.ui.components.rise
import app.valen.ui.components.touchDragScroll
import app.valen.ui.menu.MenuOrigin
import app.valen.ui.theme.Layout
import app.valen.ui.components.tap
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private const val DebounceMs = 320L

/** Result-type filter inside [SearchResultsContent]. */
private enum class SearchResultFilter(val label: String) {
    EVERYTHING("Everything"),
    SONGS("Songs"),
    ARTISTS("Artists"),
    ALBUMS("Albums"),
    PLAYLISTS("Playlists"),
}

/** What the Search browse/results pane is currently displaying. */
private sealed interface SearchPane {
    data object Browse : SearchPane
    data class Category(val category: SearchCategory) : SearchPane
    data class Results(val query: String) : SearchPane
}

/**
 * What the search screen is holding. It lives in the app, not in the screen, so going to the
 * stage and coming back finds the same words, results, selected mood/genre, and hydrated covers.
 */
@Stable
class SearchState(initialQuery: String = "") {
    var query by mutableStateOf(initialQuery)

    /** Counts the times the keyboard asked for the field (Ctrl F, /): each one puts the caret back in it. */
    internal var focusAsk by mutableStateOf(0)
    var enabled by mutableStateOf(ProviderId.entries.toSet())
    internal var answer by mutableStateOf<UnifiedSearch?>(null)

    /** The question [answer] is the answer to; a different one means it is stale. */
    internal var answered by mutableStateOf<Any?>(null)

    /** Currently opened Mood or Genre category, if any. */
    var selectedCategory by mutableStateOf<SearchCategory?>(null)

    /** Up to 6 recent non-blank search queries, newest first. */
    var recentQueries by mutableStateOf<List<String>>(emptyList())

    /** Hydrated cover URLs (up to 2) per [SearchCategory.id]. */
    internal val categoryArt = mutableStateMapOf<String, List<String>>()

    /** Categories already attempted for cover hydration this session. */
    internal val artAttempted = HashSet<String>()

    /** Categories currently being hydrated so background pre-warm and SearchScreen share work. */
    private val artInFlight = HashSet<String>()

    /** Cached tracks/playlists for opened [SearchCategory] detail views. */
    internal val categoryContent = mutableStateMapOf<String, CategoryBrowseData>()

    /** Category whose mix is currently being built. */
    internal var buildingCategoryId by mutableStateOf<String?>(null)

    internal fun recordQuery(q: String) {
        val clean = q.trim()
        if (clean.length < 2) return
        recentQueries = (listOf(clean) + recentQueries.filterNot { it.equals(clean, ignoreCase = true) }).take(6)
    }

    /**
     * Hydrates up to 2 covers per mood/genre card using fast single-provider searches
     * ([PlaybackCoordinator.quickCovers]), 8 in parallel with no artificial delay.
     */
    internal suspend fun hydrateCategoryArt(coordinator: PlaybackCoordinator) {
        val pending = SearchCatalog.all.filter {
            it.id !in artAttempted && it.id !in artInFlight && categoryArt[it.id].isNullOrEmpty()
        }
        if (pending.isEmpty()) return
        val semaphore = Semaphore(8)
        coroutineScope {
            for (cat in pending) {
                if (!artInFlight.add(cat.id)) continue
                launch {
                    try {
                        semaphore.withPermit {
                            if (cat.id in artAttempted || !categoryArt[cat.id].isNullOrEmpty()) return@withPermit
                            val urls = runCatching {
                                coordinator.quickCovers(cat.searchQuery, limit = 2)
                            }.getOrElse { e ->
                                if (e is CancellationException) throw e
                                emptyList()
                            }
                            artAttempted += cat.id
                            if (urls.isNotEmpty()) {
                                categoryArt[cat.id] = urls
                            }
                        }
                    } finally {
                        artInFlight.remove(cat.id)
                    }
                }
            }
        }
    }
}

/**
 * Mochy-inspired split Search experience in Valen's design language:
 * - On wide windows: anchored left rail (Search title, capsule field, service chips, "Recommended
 *   for you" list) beside a scrollable right wall ("Moods & moments" and "Genres" tonal cards with
 *   overlapping fanned covers, inline category detail view, or unified search results).
 * - On narrow/compact windows: single-column flow stacking field, chips, recommendations, moods,
 *   and genres cleanly.
 */
@Composable
fun SearchScreen(
    coordinator: PlaybackCoordinator,
    state: SearchState,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = LocalAppScope.current
    val chrome = LocalChrome.current
    val reduced = LocalReducedMotion.current
    val feed = LocalHomeFeed.current
    val browser = LocalBrowser.current

    val priority by remember(coordinator) {
        coordinator.settings.map { it.priority }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.priority)
    val favouriteSongs by remember(coordinator) {
        coordinator.settings.map { it.favouriteSongs }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.favouriteSongs)
    val persistedRecents by remember(coordinator) {
        coordinator.settings.map { it.recentSearches }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.recentSearches)
    val recentQueries = remember(persistedRecents, state.recentQueries) {
        (state.recentQueries + persistedRecents).distinctBy { it.lowercase() }.take(8)
    }
    val nowPlayingSlice by remember(coordinator) {
        coordinator.nowPlaying.map { Triple(it?.track?.key, it?.track?.artworkUrl, it?.isPlaying == true) }.distinctUntilChanged()
    }.collectAsState(
        coordinator.nowPlaying.value.let { Triple(it?.track?.key, it?.track?.artworkUrl, it?.isPlaying == true) },
    )
    val queue by coordinator.queue.collectAsState()
    val queueIndex by coordinator.index.collectAsState()
    // Only recompose SearchScreen when discrete plays/songs change, not every 5s listening tick.
    val log by remember(coordinator) {
        coordinator.stats.log.distinctUntilChanged { a, b ->
            a.plays == b.plays && a.songs.size == b.songs.size && a.daily.size == b.daily.size
        }
    }.collectAsState(coordinator.stats.log.value)
    val focus = remember { FocusRequester() }
    var searchRetry by remember { mutableIntStateOf(0) }
    var categoryRetry by remember { mutableIntStateOf(0) }

    val trimmed = state.query.trim()
    val question = Pair(Triple(trimmed, state.enabled, priority), searchRetry)
    LaunchedEffect(question) {
        when {
            trimmed.isEmpty() -> {
                state.answer = null
                state.answered = null
            }
            state.enabled.isEmpty() -> {
                state.answer = UnifiedSearch()
                state.answered = question
            }
            state.answered != question -> {
                state.answer = null
                if (searchRetry == 0) delay(DebounceMs)
                state.answer = coordinator.unifiedSearch(trimmed, state.enabled, priority)
                state.answered = question
                state.recordQuery(trimmed)
                coordinator.recordRecentSearch(trimmed)
            }
        }
    }

    // A keyboard is already under the hands on a wide window; on a phone it would cover the page.
    if (!chrome.compact) {
        LaunchedEffect(Unit) {
            withFrameNanos {}
            runCatching { focus.requestFocus() }
        }
    }
    // Asked from the keyboard, on any width (a phone with a keyboard plugged in asked for it too).
    LaunchedEffect(state.focusAsk) {
        if (state.focusAsk > 0) {
            withFrameNanos {}
            runCatching { focus.requestFocus() }
        }
    }

    // Back closes an open Mood/Genre category before leaving Search.
    SystemBack(enabled = state.selectedCategory != null) { state.selectedCategory = null }

    // Fast parallel cover hydration for Mood & Genre cards (starts immediately with no artificial delay).
    LaunchedEffect(trimmed.isEmpty()) {
        if (trimmed.isNotEmpty()) return@LaunchedEffect
        state.hydrateCategoryArt(coordinator)
    }

    // Load tracks & playlists when a Mood/Genre category is opened.
    val activeCategory = state.selectedCategory
    LaunchedEffect(activeCategory?.id, state.enabled, priority, categoryRetry) {
        val cat = activeCategory ?: return@LaunchedEffect
        val existing = state.categoryContent[cat.id]
        // Kept only for the services and the order it was asked with: each row plays from one of them.
        val asked = state.enabled to priority
        if (existing != null && !existing.loading && existing.tracks.isNotEmpty() && existing.asked == asked && existing.error == null) return@LaunchedEffect
        state.categoryContent[cat.id] = CategoryBrowseData(loading = true)
        coroutineScope {
            var trackError: String? = null
            val tracksDeferred = async {
                runCatching {
                    val result = coordinator.unifiedSearch(cat.searchQuery, state.enabled, priority)
                    if (result.hits.isEmpty() && result.errors.isNotEmpty()) {
                        trackError = result.errors.entries.joinToString("; ") { (p, r) -> "${p.label}: $r" }
                    }
                    result.hits.map { it.track }
                }.getOrElse { e ->
                    if (e is CancellationException) throw e
                    trackError = e.message ?: "Check your connection and try again."
                    emptyList()
                }
            }
            val playlistsDeferred = async {
                runCatching {
                    coordinator.artists.searchPlaylists(cat.searchQuery, limit = 10)
                }.getOrElse { e ->
                    if (e is CancellationException) throw e
                    emptyList()
                }
            }
            val loadedTracks = tracksDeferred.await()
            val loadedPlaylists = playlistsDeferred.await()
            state.categoryContent[cat.id] = CategoryBrowseData(
                tracks = loadedTracks,
                playlists = loadedPlaylists,
                loading = false,
                asked = asked,
                error = if (loadedTracks.isEmpty() && loadedPlaylists.isEmpty()) trackError else null,
            )
            if (state.categoryArt[cat.id].isNullOrEmpty()) {
                val covers = (loadedPlaylists.mapNotNull { it.artworkUrl } + loadedTracks.mapNotNull { it.artworkUrl })
                    .filter { it.isNotBlank() }
                    .distinct()
                    .take(2)
                if (covers.isNotEmpty()) {
                    state.categoryArt[cat.id] = covers
                }
            }
        }
    }

    // Artists, albums, and playlists by the typed query.
    val artistsFound by produceState(emptyList<ArtistResult>(), trimmed, priority) {
        value = emptyList()
        if (trimmed.isEmpty()) return@produceState
        delay(DebounceMs)
        value = runCatching { coordinator.artists.search(trimmed, 8) }.getOrDefault(emptyList())
    }
    val releasesFound by produceState(emptyList<MergedRelease>(), trimmed, priority) {
        value = emptyList()
        if (trimmed.isEmpty()) return@produceState
        delay(DebounceMs)
        value = runCatching { coordinator.artists.searchReleases(trimmed, 12) }.getOrDefault(emptyList())
    }
    val playlistsFound by produceState(emptyList<ServicePlaylist>(), trimmed, priority) {
        value = emptyList()
        if (trimmed.isEmpty()) return@produceState
        delay(DebounceMs)
        value = runCatching { coordinator.artists.searchPlaylists(trimmed, 12) }.getOrDefault(emptyList())
    }
    val releases = remember(releasesFound, state.enabled) {
        releasesFound.mapNotNull { r ->
            r.copies.filter { it.provider in state.enabled }.takeIf { it.isNotEmpty() }?.let { r.copy(copies = it) }
        }
    }
    val lists = remember(playlistsFound, state.enabled) {
        playlistsFound.filter { it.provider in state.enabled }
    }

    var allSongs by remember(trimmed) { mutableStateOf(false) }

    val playingKey = nowPlayingSlice.first
    val isCurrentlyPlaying = nowPlayingSlice.third
    val accent = ArtworkPalette.tones(nowPlayingSlice.second).bright
    val queued = remember(queue) { queue.mapTo(HashSet()) { it.key } }
    val sources = remember(coordinator) { ProviderId.entries.filter { coordinator.provider(it) != null }.ifEmpty { ProviderId.services } }
    val order = remember(priority, coordinator) { coordinator.priorityOrder(priority) }

    val answer = state.answer
    val hits = answer?.hits.orEmpty()
    val folded = !allSongs && hits.size > SongsAtFirst + 2
    val shownHits = remember(hits, folded) { if (folded) hits.take(SongsAtFirst) else hits }
    val isSearching = trimmed.isNotEmpty() && (answer == null || state.answered != question)

    val recentTracks = remember(queue, queueIndex, log.plays, log.daily.size, playingKey) {
        HomeEngine.recentTracks(queue, queueIndex, log, playingKey, limit = 8)
    }
    // Never show the same song twice on screen when active search results are visible on the right.
    val excludedRecKeys = remember(trimmed, shownHits) {
        if (trimmed.isEmpty()) {
            emptySet()
        } else {
            shownHits.mapTo(HashSet()) { recordingKey(it.track.title, it.track.artist) }
        }
    }
    val recommended = remember(feed.forYou, feed.cachedRepeat, favouriteSongs, recentTracks, excludedRecKeys) {
        SearchCatalog.recommendedTracks(
            forYou = feed.forYou,
            repeat = feed.cachedRepeat,
            favourites = favouriteSongs,
            recent = recentTracks,
            excludeRecordingKeys = excludedRecKeys,
            limit = 8,
        )
    }

    val currentPane = when {
        trimmed.isNotEmpty() -> SearchPane.Results(trimmed)
        activeCategory != null -> SearchPane.Category(activeCategory)
        else -> SearchPane.Browse
    }

    val playCategoryMix: (SearchCategory, Boolean) -> Unit = { category, shuffle ->
        if (state.buildingCategoryId == null) {
            state.buildingCategoryId = category.id
            scope.launch {
                try {
                    val taste = coordinator.taste()
                    val built = runCatching {
                        coordinator.mixer().build(category.mixSpec, taste)
                    }.getOrElse { error ->
                        if (error is CancellationException) throw error
                        emptyList()
                    }
                    val tracks = built.ifEmpty { state.categoryContent[category.id]?.tracks.orEmpty() }
                    if (tracks.isNotEmpty()) {
                        val list = if (shuffle) tracks.shuffled() else tracks
                        coordinator.play(list.first(), list, from = category.title, generated = true)
                    } else {
                        coordinator.say("Nothing found for ${category.title}")
                    }
                } finally {
                    if (state.buildingCategoryId == category.id) state.buildingCategoryId = null
                }
            }
        }
    }

    val toggleProvider: (ProviderId) -> Unit = { provider ->
        state.enabled = when {
            state.enabled.containsAll(sources) -> setOf(provider)
            provider in state.enabled -> (state.enabled - provider).ifEmpty { ProviderId.entries.toSet() }
            else -> state.enabled + provider
        }
    }

    val pastedLink = remember(trimmed) {
        if (trimmed.length >= 10) app.valen.core.parsePlaylistLink(trimmed) else null
    }

    val onQueryChange: (String) -> Unit = { next ->
        if (next.isNotEmpty() && state.selectedCategory != null) {
            state.selectedCategory = null
        }
        state.query = next
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(start = chrome.start),
    ) {
        val split = !chrome.compact && maxWidth >= Layout.searchSplitFrom
        if (split) {
            val railWidth = if (maxWidth >= 1040.dp) Layout.searchRailWidth else Layout.searchRailCompactWidth
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = chrome.gutter),
            ) {
                // Anchored left rail: title, field, chips, and personalized recommendations.
                val railScroll = rememberPageScroll("search:rail")
                Column(
                    modifier = Modifier
                        .width(railWidth)
                        .fillMaxHeight()
                        .touchDragScroll(railScroll, Orientation.Vertical)
                        .verticalScroll(railScroll),
                ) {
                    PageTop()
                    PageTitle(
                        title = "Search",
                        trailing = {
                            IconTap(
                                icon = Icons.Rounded.Tune,
                                label = "Sources order",
                                onClick = onOpenSettings,
                            )
                        },
                    )
                    Spacer(Modifier.height(Space.step4))
                    SearchField(
                        value = state.query,
                        onValueChange = onQueryChange,
                        onClear = { state.query = "" },
                        focusRequester = focus,
                        loading = isSearching,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(Space.step2))
                    FilterChips(
                        options = sources,
                        selected = state.enabled,
                        onToggle = toggleProvider,
                        label = { it.short },
                        allLabel = "All",
                        allSelected = state.enabled.containsAll(sources),
                        onAll = { state.enabled = ProviderId.entries.toSet() },
                    )
                    Spacer(Modifier.height(Space.step6))

                    if (trimmed.isEmpty() && recentQueries.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Recent",
                                style = MaterialTheme.typography.titleSmall,
                                color = ValenColors.Text2,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .heightIn(min = Layout.hitTarget)
                                    .tap(
                                        onClick = {
                                            state.recentQueries = emptyList()
                                            coordinator.clearRecentSearches()
                                        },
                                        shape = app.valen.ui.theme.Radii.pillShape,
                                    )
                                    .padding(horizontal = Space.step3),
                            ) {
                                Text(
                                    text = "Clear",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ValenColors.Text2,
                                )
                            }
                        }
                        Spacer(Modifier.height(Space.step1))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                        ) {
                            recentQueries.forEach { recentQ ->
                                FilterPill(
                                    label = recentQ,
                                    selected = false,
                                    onClick = { onQueryChange(recentQ) },
                                )
                            }
                        }
                        Spacer(Modifier.height(Space.step4))
                    }

                    when {
                        recommended.isNotEmpty() -> {
                            SectionHeader(title = "Recommended for you")
                            Spacer(Modifier.height(Space.step1))
                            Column(modifier = Modifier.fillMaxWidth().bleed(Space.step2)) {
                                recommended.forEachIndexed { i, track ->
                                    key("rec-" + track.key) {
                                        SearchRecommendedRow(
                                            track = track,
                                            current = track.key == playingKey,
                                            playing = track.key == playingKey && isCurrentlyPlaying,
                                            queued = track.key in queued,
                                            onPlay = { scope.launch { coordinator.play(track, recommended, from = "Recommended for you", generated = true) } },
                                            onEnqueue = { coordinator.enqueue(track) },
                                            modifier = Modifier.rise(i),
                                        )
                                    }
                                }
                            }
                        }

                        feed.loading -> SkeletonRows(count = 5)

                        else -> SearchRailStarterPicks(
                            order = order,
                            onPickQuery = onQueryChange,
                            onOpenSettings = onOpenSettings,
                        )
                    }
                    PageBottom()
                }

                Spacer(Modifier.width(Space.step5))

                // Right column: browse wall, opened category detail, or active search results.
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clipToBounds(),
                ) {
                    AnimatedContent(
                        targetState = currentPane,
                        transitionSpec = {
                            if (reduced) {
                                fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                            } else {
                                (fadeIn(Motion.enter()) + scaleIn(Motion.enter(), initialScale = 0.97f)) togetherWith
                                    (fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.97f))
                            }.using(SizeTransform(clip = false))
                        },
                        contentKey = { pane ->
                            when (pane) {
                                SearchPane.Browse -> "browse"
                                is SearchPane.Category -> "cat:${pane.category.id}"
                                is SearchPane.Results -> "results"
                            }
                        },
                        label = "searchRightPane",
                    ) { pane ->
                        when (pane) {
                            SearchPane.Browse -> {
                                val browseScroll = rememberPageScroll("search:browse")
                                Box(modifier = Modifier.fillMaxSize()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .touchDragScroll(browseScroll, Orientation.Vertical)
                                            .verticalScroll(browseScroll)
                                            .padding(start = Space.step3, end = chrome.gutter),
                                    ) {
                                        PageTop()
                                        SectionHeader(
                                            title = "Moods & moments",
                                            modifier = Modifier.arrive(1, ItemArrival.Swing),
                                        )
                                        Spacer(Modifier.height(Space.step3))
                                        SearchBrowseGrid(
                                            categories = SearchCatalog.moods,
                                            artById = state.categoryArt,
                                            buildingId = state.buildingCategoryId,
                                            baseIndex = 0,
                                            onOpen = { state.selectedCategory = it },
                                        )
                                        Spacer(Modifier.height(Space.step8))
                                        SectionHeader(
                                            title = "Genres",
                                            modifier = Modifier.arrive(4, ItemArrival.Swing),
                                        )
                                        Spacer(Modifier.height(Space.step3))
                                        SearchBrowseGrid(
                                            categories = SearchCatalog.genres,
                                            artById = state.categoryArt,
                                            buildingId = state.buildingCategoryId,
                                            baseIndex = 4,
                                            onOpen = { state.selectedCategory = it },
                                        )
                                        PageBottom()
                                    }
                                    PageScrollbar(browseScroll, Modifier.align(Alignment.CenterEnd).pageScrollbar())
                                }
                            }

                            is SearchPane.Category -> {
                                val cat = pane.category
                                val catScroll = rememberPageScroll("search:cat:${cat.id}")
                                Box(modifier = Modifier.fillMaxSize()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .touchDragScroll(catScroll, Orientation.Vertical)
                                            .verticalScroll(catScroll)
                                            .padding(start = Space.step3, end = chrome.gutter),
                                    ) {
                                        PageTop()
                                        SearchCategoryView(
                                            category = cat,
                                            artUrls = state.categoryArt[cat.id].orEmpty(),
                                            data = state.categoryContent[cat.id] ?: CategoryBrowseData(loading = true),
                                            building = state.buildingCategoryId == cat.id,
                                            playingKey = playingKey,
                                            isCurrentlyPlaying = isCurrentlyPlaying,
                                            queued = queued,
                                            accent = accent,
                                            shelfBleed = Space.step2,
                                            onBack = { state.selectedCategory = null },
                                            onPlayMix = { shuffle -> playCategoryMix(cat, shuffle) },
                                            onPlayTrack = { track, tracks -> scope.launch { coordinator.play(track, tracks, from = cat.title) } },
                                            onEnqueue = { coordinator.enqueue(it) },
                                            onOpenPlaylist = { list -> browser.open(BrowsePage.Listing(list)) },
                                            onRetry = {
                                                state.categoryContent.remove(cat.id)
                                                categoryRetry++
                                            },
                                        )
                                        PageBottom()
                                    }
                                    PageScrollbar(catScroll, Modifier.align(Alignment.CenterEnd).pageScrollbar())
                                }
                            }

                            is SearchPane.Results -> {
                                val resultsScroll = rememberPageScroll("search:results:${pane.query}")
                                Box(modifier = Modifier.fillMaxSize()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .touchDragScroll(resultsScroll, Orientation.Vertical)
                                            .verticalScroll(resultsScroll)
                                            .padding(start = Space.step3, end = chrome.gutter),
                                    ) {
                                        PageTop()
                                        if (pastedLink != null) {
                                            PastedLinkBanner(
                                                link = pastedLink,
                                                onOpen = {
                                                    browser.open(
                                                        BrowsePage.Listing(
                                                            ServicePlaylist(
                                                                provider = pastedLink.provider,
                                                                id = pastedLink.playlistId ?: pastedLink.url,
                                                                title = "${pastedLink.provider.label} playlist",
                                                                owner = null,
                                                                artworkUrl = null,
                                                                link = pastedLink,
                                                            ),
                                                        ),
                                                    )
                                                },
                                            )
                                            Spacer(Modifier.height(Space.step4))
                                        }
                                        SearchResultsContent(
                                            trimmed = pane.query,
                                            searching = isSearching,
                                            answer = answer,
                                            artistsFound = artistsFound,
                                            shownHits = shownHits,
                                            allSongs = allSongs,
                                            folded = folded,
                                            onToggleAllSongs = { allSongs = !allSongs },
                                            releases = releases,
                                            lists = lists,
                                            playingKey = playingKey,
                                            isCurrentlyPlaying = isCurrentlyPlaying,
                                            queued = queued,
                                            accent = accent,
                                            compact = false,
                                            shelfBleed = Space.step2,
                                            onPlayTrack = { track -> scope.launch { coordinator.startRadio(track) } },
                                            onEnqueue = { coordinator.enqueue(it) },
                                            onOpenArtist = { artist -> browser.open(BrowsePage.Artist(artist.name, artist.copies)) },
                                            onOpenAlbum = { release -> browser.open(BrowsePage.Album(release)) },
                                            onOpenPlaylist = { list -> browser.open(BrowsePage.Listing(list)) },
                                            onRetry = { searchRetry++ },
                                        )
                                        PageBottom()
                                    }
                                    PageScrollbar(resultsScroll, Modifier.align(Alignment.CenterEnd).pageScrollbar())
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Single-column layout for narrow rail and phone widths.
            val scrollKey = "search:" + (activeCategory?.id ?: trimmed)
            ScrollPage(key = scrollKey, modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = chrome.gutter),
                ) {
                    PageTop()
                    PageTitle(
                        title = "Search",
                        trailing = {
                            IconTap(
                                icon = Icons.Rounded.Tune,
                                label = "Sources order",
                                onClick = onOpenSettings,
                            )
                        },
                    )
                    Spacer(Modifier.height(Space.step4))
                    SearchField(
                        value = state.query,
                        onValueChange = onQueryChange,
                        onClear = { state.query = "" },
                        focusRequester = focus,
                        loading = isSearching,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(Space.step2))
                    FilterChips(
                        options = sources,
                        selected = state.enabled,
                        onToggle = toggleProvider,
                        label = { it.short },
                        allLabel = "All",
                        allSelected = state.enabled.containsAll(sources),
                        onAll = { state.enabled = ProviderId.entries.toSet() },
                    )
                    Spacer(Modifier.height(Space.step6))

                    AnimatedContent(
                        targetState = currentPane,
                        transitionSpec = {
                            if (reduced) {
                                fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                            } else {
                                (fadeIn(Motion.enter()) + scaleIn(Motion.enter(), initialScale = 0.98f)) togetherWith
                                    (fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.98f))
                            }.using(SizeTransform(clip = false))
                        },
                        contentKey = { pane ->
                            when (pane) {
                                SearchPane.Browse -> "browse"
                                is SearchPane.Category -> "cat:${pane.category.id}"
                                is SearchPane.Results -> "results"
                            }
                        },
                        label = "searchCompactPane",
                    ) { pane ->
                        Column(modifier = Modifier.fillMaxWidth()) {
                            when (pane) {
                                SearchPane.Browse -> {
                                    if (recentQueries.isNotEmpty()) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(
                                                text = "Recent",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = ValenColors.Text2,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .heightIn(min = Layout.hitTarget)
                                                    .tap(
                                                        onClick = {
                                                            state.recentQueries = emptyList()
                                                            coordinator.clearRecentSearches()
                                                        },
                                                        shape = app.valen.ui.theme.Radii.pillShape,
                                                    )
                                                    .padding(horizontal = Space.step3),
                                            ) {
                                                Text(
                                                    text = "Clear",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = ValenColors.Text2,
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(Space.step1))
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .bleed(chrome.gutter)
                                                .horizontalScroll(rememberScrollState())
                                                .padding(horizontal = chrome.gutter),
                                        ) {
                                            recentQueries.forEach { recentQ ->
                                                FilterPill(
                                                    label = recentQ,
                                                    selected = false,
                                                    onClick = { onQueryChange(recentQ) },
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(Space.step5))
                                    }
                                    if (recommended.isNotEmpty()) {
                                        SectionHeader(title = "Recommended for you")
                                        Spacer(Modifier.height(Space.step1))
                                        Column(modifier = Modifier.fillMaxWidth().bleed(Space.step2)) {
                                            recommended.take(5).forEachIndexed { i, track ->
                                                key("rec-c-" + track.key) {
                                                    SearchRecommendedRow(
                                                        track = track,
                                                        current = track.key == playingKey,
                                                        playing = track.key == playingKey && isCurrentlyPlaying,
                                                        queued = track.key in queued,
                                                        onPlay = { scope.launch { coordinator.play(track, recommended, from = "Recommended for you", generated = true) } },
                                                        onEnqueue = { coordinator.enqueue(track) },
                                                        modifier = Modifier.rise(i),
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(Space.step6))
                                    }
                                    SectionHeader(
                                        title = "Moods & moments",
                                        modifier = Modifier.arrive(1, ItemArrival.Swing),
                                    )
                                    Spacer(Modifier.height(Space.step3))
                                    SearchBrowseGrid(
                                        categories = SearchCatalog.moods,
                                        artById = state.categoryArt,
                                        buildingId = state.buildingCategoryId,
                                        baseIndex = 0,
                                        onOpen = { state.selectedCategory = it },
                                    )
                                    Spacer(Modifier.height(Space.step8))
                                    SectionHeader(
                                        title = "Genres",
                                        modifier = Modifier.arrive(4, ItemArrival.Swing),
                                    )
                                    Spacer(Modifier.height(Space.step3))
                                    SearchBrowseGrid(
                                        categories = SearchCatalog.genres,
                                        artById = state.categoryArt,
                                        buildingId = state.buildingCategoryId,
                                        baseIndex = 4,
                                        onOpen = { state.selectedCategory = it },
                                    )
                                }

                                is SearchPane.Category -> {
                                    val cat = pane.category
                                    SearchCategoryView(
                                        category = cat,
                                        artUrls = state.categoryArt[cat.id].orEmpty(),
                                        data = state.categoryContent[cat.id] ?: CategoryBrowseData(loading = true),
                                        building = state.buildingCategoryId == cat.id,
                                        playingKey = playingKey,
                                        isCurrentlyPlaying = isCurrentlyPlaying,
                                        queued = queued,
                                        accent = accent,
                                        shelfBleed = chrome.gutter,
                                        onBack = { state.selectedCategory = null },
                                        onPlayMix = { shuffle -> playCategoryMix(cat, shuffle) },
                                        onPlayTrack = { track, tracks -> scope.launch { coordinator.play(track, tracks, from = cat.title) } },
                                        onEnqueue = { coordinator.enqueue(it) },
                                        onOpenPlaylist = { list -> browser.open(BrowsePage.Listing(list)) },
                                        onRetry = {
                                            state.categoryContent.remove(cat.id)
                                            categoryRetry++
                                        },
                                    )
                                }

                                is SearchPane.Results -> {
                                    if (pastedLink != null) {
                                        PastedLinkBanner(
                                            link = pastedLink,
                                            onOpen = {
                                                browser.open(
                                                    BrowsePage.Listing(
                                                        ServicePlaylist(
                                                            provider = pastedLink.provider,
                                                            id = pastedLink.playlistId ?: pastedLink.url,
                                                            title = "${pastedLink.provider.label} playlist",
                                                            owner = null,
                                                            artworkUrl = null,
                                                            link = pastedLink,
                                                        ),
                                                    ),
                                                )
                                            },
                                        )
                                        Spacer(Modifier.height(Space.step4))
                                    }
                                    SearchResultsContent(
                                        trimmed = pane.query,
                                        searching = isSearching,
                                        answer = answer,
                                        artistsFound = artistsFound,
                                        shownHits = shownHits,
                                        allSongs = allSongs,
                                        folded = folded,
                                        onToggleAllSongs = { allSongs = !allSongs },
                                        releases = releases,
                                        lists = lists,
                                        playingKey = playingKey,
                                        isCurrentlyPlaying = isCurrentlyPlaying,
                                        queued = queued,
                                        accent = accent,
                                        compact = chrome.compact,
                                        shelfBleed = chrome.gutter,
                                        onPlayTrack = { track -> scope.launch { coordinator.startRadio(track) } },
                                        onEnqueue = { coordinator.enqueue(it) },
                                        onOpenArtist = { artist -> browser.open(BrowsePage.Artist(artist.name, artist.copies)) },
                                        onOpenAlbum = { release -> browser.open(BrowsePage.Album(release)) },
                                        onOpenPlaylist = { list -> browser.open(BrowsePage.Listing(list)) },
                                        onRetry = { searchRetry++ },
                                    )
                                }
                            }
                        }
                    }

                    PageBottom()
                }
            }
        }
    }
}

/** How many songs a long result opens with, before "All … songs". */
private const val SongsAtFirst = 6

@Composable
private fun SearchResultsContent(
    trimmed: String,
    searching: Boolean,
    answer: UnifiedSearch?,
    artistsFound: List<ArtistResult>,
    shownHits: List<app.valen.core.SearchHit>,
    allSongs: Boolean,
    folded: Boolean,
    onToggleAllSongs: () -> Unit,
    releases: List<MergedRelease>,
    lists: List<ServicePlaylist>,
    playingKey: String?,
    isCurrentlyPlaying: Boolean,
    queued: Set<String>,
    accent: Color,
    compact: Boolean,
    shelfBleed: Dp,
    onPlayTrack: (Track) -> Unit,
    onEnqueue: (Track) -> Unit,
    onOpenArtist: (ArtistResult) -> Unit,
    onOpenAlbum: (MergedRelease) -> Unit,
    onOpenPlaylist: (ServicePlaylist) -> Unit,
    onRetry: () -> Unit = {},
) {
    val reduced = LocalReducedMotion.current
    val hits = answer?.hits.orEmpty()
    if (searching || answer == null) {
        SkeletonRows(count = 8)
        return
    }

    var filter by remember(trimmed) { mutableStateOf(SearchResultFilter.EVERYTHING) }
    val availableFilters = remember(hits.size, artistsFound.size, releases.size, lists.size) {
        buildList {
            if (hits.isNotEmpty()) add(SearchResultFilter.SONGS)
            if (artistsFound.isNotEmpty()) add(SearchResultFilter.ARTISTS)
            if (releases.isNotEmpty()) add(SearchResultFilter.ALBUMS)
            if (lists.isNotEmpty()) add(SearchResultFilter.PLAYLISTS)
        }
    }
    val activeFilter = if (filter == SearchResultFilter.EVERYTHING || filter in availableFilters) {
        filter
    } else {
        SearchResultFilter.EVERYTHING
    }
    LaunchedEffect(availableFilters, filter) {
        if (filter != SearchResultFilter.EVERYTHING && filter !in availableFilters) {
            filter = SearchResultFilter.EVERYTHING
        }
    }
    if (availableFilters.size > 1) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier
                .fillMaxWidth()
                .bleed(shelfBleed)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = shelfBleed),
        ) {
            FilterPill(
                label = SearchResultFilter.EVERYTHING.label,
                selected = activeFilter == SearchResultFilter.EVERYTHING,
                onClick = { filter = SearchResultFilter.EVERYTHING },
            )
            availableFilters.forEach { tab ->
                FilterPill(
                    label = tab.label,
                    selected = activeFilter == tab,
                    onClick = { filter = tab },
                )
            }
        }
        Spacer(Modifier.height(Space.step4))
    }

    val showArtists = activeFilter == SearchResultFilter.EVERYTHING || activeFilter == SearchResultFilter.ARTISTS
    val showSongs = activeFilter == SearchResultFilter.EVERYTHING || activeFilter == SearchResultFilter.SONGS
    val showAlbums = activeFilter == SearchResultFilter.EVERYTHING || activeFilter == SearchResultFilter.ALBUMS
    val showPlaylists = activeFilter == SearchResultFilter.EVERYTHING || activeFilter == SearchResultFilter.PLAYLISTS
    val displayedHits = if (activeFilter == SearchResultFilter.SONGS) hits else shownHits

    if (showArtists && artistsFound.isNotEmpty()) {
        SectionHeader(title = "Artists", modifier = Modifier.arrive(0, ItemArrival.Swing))
        Spacer(Modifier.height(Space.step2))
        val artistsRowState = rememberLazyListState()
        LazyRow(
            state = artistsRowState,
            horizontalArrangement = Arrangement.spacedBy(Space.step5),
            contentPadding = PaddingValues(horizontal = shelfBleed),
            modifier = Modifier
                .fillMaxWidth()
                .bleed(shelfBleed)
                .touchDragScroll(artistsRowState, Orientation.Horizontal),
        ) {
            itemsIndexed(artistsFound, key = { i, it -> "${it.key}#$i" }, contentType = { _, _ -> "artist" }) { i, artist ->
                ArtistBubble(
                    name = artist.name,
                    artwork = artist.imageUrl,
                    size = if (compact) 96.dp else 116.dp,
                    onClick = { onOpenArtist(artist) },
                    modifier = Modifier.arrive(1 + i, ItemArrival.Slap),
                )
            }
        }
        Spacer(Modifier.height(Space.step6))
    }

    if (showSongs) {
    if (artistsFound.isNotEmpty() || releases.isNotEmpty() || lists.isNotEmpty()) {
        SectionHeader(title = "Songs")
    }
    Text(
        text = when (hits.size) {
            0 -> "Nothing found"
            1 -> "1 song"
            else -> "${hits.size} songs"
        },
        style = MaterialTheme.typography.bodySmall,
        color = ValenColors.Text2,
    )
    answer.errors.forEach { (provider, reason) ->
        InlineError(message = "${provider.label} did not answer: $reason")
    }
    Spacer(Modifier.height(Space.step2))

    if (hits.isEmpty()) {
        Spacer(Modifier.height(Space.step4))
        if (answer.errors.isNotEmpty()) {
            EmptyState(
                title = "Couldn't reach your services",
                body = "Check your connection or try searching again.",
                actionLabel = "Try again",
                onAction = onRetry,
            )
        } else {
            EmptyState(
                title = "No match for “$trimmed”",
                body = "None of the services you selected has a song by that name. Check the spelling, or search more services.",
            )
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .bleed(Space.step2)
                .then(if (reduced) Modifier else Modifier.animateContentSize(Motion.liquid())),
        ) {
            displayedHits.forEachIndexed { i, hit ->
                val trackKey = hit.track.key
                key(trackKey) {
                    ResultRow(
                        modifier = Modifier.rise(i),
                        track = hit.track,
                        alsoOn = hit.alsoOn,
                        current = trackKey == playingKey,
                        playing = trackKey == playingKey && isCurrentlyPlaying,
                        queued = trackKey in queued,
                        accent = accent,
                        onPlay = { onPlayTrack(hit.track) },
                        onEnqueue = { onEnqueue(hit.track) },
                        menu = MenuOrigin.Song,
                    )
                }
            }
        }
        if (activeFilter == SearchResultFilter.EVERYTHING && hits.size > SongsAtFirst + 2) {
            Spacer(Modifier.height(Space.step2))
            QuietButton(
                label = if (folded) "All ${hits.size} songs" else "Fewer songs",
                icon = if (folded) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                onClick = onToggleAllSongs,
                small = true,
            )
        }
    }
    }

    if (showAlbums && releases.isNotEmpty()) {
        if (showSongs || showArtists) Spacer(Modifier.height(Space.step8))
        SectionHeader(title = "Albums")
        Spacer(Modifier.height(Space.step3))
        CoverShelf(releases, shelfBleed = shelfBleed, key = { it.key + "|" + it.artist + "|" + it.kind }) { i, release ->
            CoverCard(
                seed = (release.key + release.artist).hashCode(),
                artwork = release.artworkUrl,
                title = release.title,
                detail = listOfNotNull(
                    release.artist.takeIf { it.isNotBlank() },
                    release.kind.takeIf { it != ReleaseKind.ALBUM }?.label,
                    release.year?.toString(),
                ).joinToString("  ·  "),
                size = if (compact) 148.dp else 176.dp,
                onClick = { onOpenAlbum(release) },
                modifier = Modifier.arrive(i, ItemArrival.Slap),
            )
        }
    }

    if (showPlaylists && lists.isNotEmpty()) {
        if (showSongs || showArtists || showAlbums) Spacer(Modifier.height(Space.step8))
        SectionHeader(title = "Playlists")
        Spacer(Modifier.height(Space.step3))
        CoverShelf(lists, shelfBleed = shelfBleed, key = { it.provider.name + it.id }) { i, list ->
            CoverCard(
                seed = list.id.hashCode(),
                artwork = list.artworkUrl,
                title = list.title,
                detail = listOfNotNull(
                    list.owner?.takeUnless { it.equals(list.provider.label, true) || it.equals(list.provider.short, true) },
                    list.provider.short,
                ).joinToString("  ·  "),
                size = if (compact) 148.dp else 176.dp,
                onClick = { if (list.link != null) onOpenPlaylist(list) },
                modifier = Modifier.arrive(i, ItemArrival.Slap),
            )
        }
    }
}

@Composable
private fun PastedLinkBanner(
    link: app.valen.core.PlaylistLink,
    onOpen: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = Modifier
            .fillMaxWidth()
            .tap(onClick = onOpen, shape = app.valen.ui.theme.Radii.cardShape, rest = ValenColors.Surface)
            .padding(horizontal = Space.step4, vertical = Space.step3),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${link.provider.label} playlist link",
                style = MaterialTheme.typography.titleMedium,
                color = ValenColors.Text,
            )
            Text(
                text = "Open this playlist directly in Valen",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
            )
        }
        app.valen.ui.components.PrimaryButton(label = "Open", small = true, onClick = onOpen)
    }
}

/** A row of covers running off the pane's edges, scrolled sideways (albums, playlists). */
@Composable
private fun <T> CoverShelf(
    items: List<T>,
    shelfBleed: Dp,
    key: (T) -> Any,
    card: @Composable (Int, T) -> Unit,
) {
    val rowState = rememberLazyListState()
    LazyRow(
        state = rowState,
        horizontalArrangement = Arrangement.spacedBy(Space.step4),
        contentPadding = PaddingValues(horizontal = shelfBleed),
        modifier = Modifier
            .fillMaxWidth()
            .bleed(shelfBleed)
            .touchDragScroll(rowState, Orientation.Horizontal),
    ) {
        itemsIndexed(items, key = { i, it -> "${key(it)}#$i" }, contentType = { _, _ -> "card" }) { i, item -> card(i, item) }
    }
}
