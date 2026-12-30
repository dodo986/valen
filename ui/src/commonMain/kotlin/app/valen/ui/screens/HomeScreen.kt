/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.util.lerp
import androidx.compose.ui.unit.dp
import app.valen.core.AppSettings
import app.valen.core.HomeEngine
import app.valen.core.ImportResult
import app.valen.core.ListeningLog
import app.valen.core.PlaybackCoordinator
import app.valen.core.Playlist
import app.valen.core.PlaylistManager
import app.valen.core.PlaylistRef
import app.valen.core.ProviderId
import app.valen.core.QuickAccessItem
import app.valen.core.SessionState
import app.valen.core.SoundPresets
import app.valen.core.Taste
import app.valen.core.Track
import app.valen.core.localEpochDay
import app.valen.core.recapDue
import app.valen.core.recordingKey
import app.valen.ui.LocalAppScope
import app.valen.ui.Route
import app.valen.ui.artist.BrowsePage
import app.valen.ui.artist.LocalBrowser
import app.valen.ui.artwork.ArtworkTones
import app.valen.ui.artwork.LocalPlayingTones
import app.valen.ui.artwork.rememberSettledTones
import app.valen.ui.components.AmbientWash
import app.valen.ui.components.ArtistBubble
import app.valen.ui.components.ContentColumn
import app.valen.ui.components.HorizontalShelf
import app.valen.ui.components.IconTap
import app.valen.ui.components.KineticText
import app.valen.ui.components.LiquidWait
import app.valen.ui.components.LocalRepaintSpot
import app.valen.ui.components.PageScrollbar
import app.valen.ui.components.PageTop
import app.valen.ui.components.touchDragScroll
import app.valen.ui.components.PlaylistCard
import app.valen.ui.components.RepaintSpot
import app.valen.ui.components.SectionHeader
import app.valen.ui.components.ServiceTile
import app.valen.ui.components.ShelfCard
import app.valen.ui.components.Tag
import app.valen.ui.components.pageScrollbar
import app.valen.ui.components.pasted
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.rememberPageList
import app.valen.ui.components.rememberPageValue
import app.valen.ui.components.tap
import app.valen.ui.components.taped
import app.valen.ui.recap.WeekCard
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.util.currentHour
import app.valen.ui.util.greetingFor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private data class HomeUiSettings(
    val avatar: String?,
    val profileName: String,
    val favouriteArtists: List<String>,
    val favouriteSongs: List<Track>,
    val activeSourceName: String?,
    val soundLabel: String,
    val soundActive: Boolean,
    val recapAlways: Boolean,
)

private fun AppSettings.homeSlice(): HomeUiSettings {
    val activeSound = sound.on && !sound.isFlat
    val presetName = if (!sound.on) {
        "Effects off"
    } else if (!sound.edited) {
        SoundPresets.byId(sound.preset)?.name ?: if (activeSound) "Custom sound" else "Flat / as recorded"
    } else if (activeSound) {
        "My sound"
    } else {
        "Flat / as recorded"
    }
    return HomeUiSettings(
        avatar = avatar,
        profileName = profileName,
        favouriteArtists = favouriteArtists,
        favouriteSongs = favouriteSongs,
        activeSourceName = session?.from,
        soundLabel = presetName,
        soundActive = activeSound,
        recapAlways = recapAlways,
    )
}

/**
 * Home: a rich, responsive listening hub backed by [LazyColumn] and off-thread [HomeFeed]
 * snapshots so switching back to Home on Android renders smoothly on Frame 1.
 */
@Composable
fun HomeScreen(
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    onRoute: (Route) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = LocalAppScope.current
    val chrome = LocalChrome.current
    val reduced = LocalReducedMotion.current
    val feed = LocalHomeFeed.current
    val browser = LocalBrowser.current
    val listState = rememberPageList("home")

    // Narrow subscriptions so position ticks, volume changes, and 10s session saves never recompose Home.
    val homePlayer = remember(coordinator) {
        coordinator.nowPlaying.homePlayerUpdates()
    }
    val snapshot by homePlayer.collectAsState(initial = coordinator.nowPlaying.value?.let { it.track to it.isPlaying })
    val uiSettingsFlow = remember(coordinator) {
        coordinator.settings.map { it.homeSlice() }.distinctUntilChanged()
    }
    val uiSettings by uiSettingsFlow.collectAsState(coordinator.settings.value.homeSlice())
    val queue by coordinator.queue.collectAsState()
    val index by coordinator.index.collectAsState()
    val sessions by coordinator.sessions.collectAsState()
    val saved by playlists.library.playlists.collectAsState()
    val accounts by playlists.accounts.collectAsState()
    val log by remember(coordinator) { coordinator.stats.log.homeUpdates() }.collectAsState(coordinator.stats.log.value)

    var filter by rememberPageValue("home.filter", HomeFilter.All)
    var filterTransitioning by remember { mutableStateOf(false) }
    var filterDir by remember { mutableIntStateOf(1) }
    LaunchedEffect(filterTransitioning, filter) {
        if (filterTransitioning) {
            delay(Motion.StaggerWindowMs)
            filterTransitioning = false
        }
    }
    var tagPlayed by rememberPageValue("home.tag.played", false)
    val animateOpen = remember { !tagPlayed }
    LaunchedEffect(Unit) {
        if (!tagPlayed) {
            delay(Motion.TagWriteMs.toLong())
            tagPlayed = true
        }
    }
    DisposableEffect(Unit) {
        onDispose { tagPlayed = true }
    }

    val connected = remember(sessions) {
        sessions.filterValues { it is SessionState.Connected }.keys
    }
    LaunchedEffect(connected) {
        feed.pruneDisconnectedFollows(connected)
    }
    val availableFollowServices = remember(coordinator.services) {
        ProviderId.services.filter { it in coordinator.services }
    }
    val savedKeys = remember(saved) { saved.mapNotNullTo(HashSet()) { it.source?.key } }
    val accountRefs = remember(accounts, connected, savedKeys) {
        ProviderId.services
            .filter { it in connected }
            .flatMap { accounts[it]?.playlists.orEmpty() }
            .filterNot { it.sourceKey in savedKeys }
            .distinctBy { it.sourceKey }
    }

    val current = snapshot?.first ?: queue.getOrNull(index)
    val durationFlow = remember(coordinator) { coordinator.nowPlaying.homeDurationUpdates() }
    val snapshotDurationMs by durationFlow.collectAsState(initial = coordinator.nowPlaying.value?.durationMs ?: 0L)
    val effectiveDurationMs = snapshotDurationMs.takeIf { it > 0L } ?: (current?.durationMs ?: 0L)
    val recentTracks = remember(queue, index, log, current?.key) {
        HomeEngine.recentTracks(queue, index, log, current?.key, limit = 12)
    }
    val signedOut = coordinator.services.none { sessions[it] is SessionState.Connected }
    val rail = chrome.rail
    val cardSize = if (chrome.compact) 140.dp else 168.dp

    val today = remember { localEpochDay() }
    val hour = remember { currentHour() }
    val periodWord = remember(hour) {
        when (hour) {
            in 5..11 -> "morning"
            in 12..17 -> "afternoon"
            in 18..22 -> "evening"
            else -> "night"
        }
    }

    val dailyMixes = feed.cachedDailyMixes
    val artistMixes = feed.cachedArtistMixes
    val moods = feed.cachedMoods.ifEmpty { remember(hour) { HomeEngine.moods(hour, hasTaste = false) } }
    val artists = feed.cachedArtists
    val repeat = feed.cachedRepeat
    val rediscover = feed.cachedRediscover
    val forYou = feed.forYou
    val freshDiscoveries = feed.freshDiscoveries
    val deepCuts = feed.deepCuts
    val pulse = feed.cachedPulse
    val shownAboveRecs = remember(repeat, forYou) {
        (repeat.take(6) + forYou).mapTo(HashSet()) { recordingKey(it.title, it.artist) }
    }
    val dedupedRecent = remember(recentTracks, shownAboveRecs) {
        recentTracks.filterNot { recordingKey(it.title, it.artist) in shownAboveRecs }
            .ifEmpty { recentTracks }
    }
    val hasTaste = artists.isNotEmpty() || uiSettings.favouriteArtists.isNotEmpty() || uiSettings.favouriteSongs.isNotEmpty()
    val hasPlaylists = saved.isNotEmpty() || accountRefs.isNotEmpty()
    val leadMix = remember(dailyMixes) {
        dailyMixes.firstOrNull { it.kind == app.valen.core.HomeMixKind.TimeOfDay } ?: dailyMixes.firstOrNull()
    }
    val quickItems = remember(saved, accountRefs, log, dailyMixes, artists, feed.artistArtwork) {
        val raw = HomeEngine.quickAccess(
            saved = saved,
            accountRefs = accountRefs,
            log = log,
            dailyMixes = dailyMixes,
            topArtists = artists,
            artistArtwork = feed.artistArtwork,
            limit = 8,
        )
        // Avoid repeating Daily Mix tiles in Quick Access when Made for you already shows them below.
        val nonMix = raw.filterNot { it is QuickAccessItem.Mix }
        if (nonMix.size >= 2) nonMix else raw
    }

    fun playPlaylist(playlist: Playlist) {
        val playable = playlist.tracks.filter { playlists.canPlay(it) }
        if (playable.isEmpty()) {
            onRoute(Route.Playlists)
        } else {
            scope.launch { coordinator.play(playable.first(), playable, from = playlist.name) }
        }
    }

    fun playAccountPlaylist(ref: PlaylistRef) {
        scope.launch {
            when (val result = playlists.openAccountPlaylist(ref)) {
                is ImportResult.Imported -> playPlaylist(result.playlist)
                is ImportResult.Failed -> onRoute(Route.Playlists)
            }
        }
    }

    val showRecapCard = (uiSettings.recapAlways || recapDue(today)) && feed.cachedWeekRecap != null
    val showAll = filter == HomeFilter.All
    val showMixes = showAll || filter == HomeFilter.Mixes
    val showArtists = showAll || filter == HomeFilter.Artists
    val showPlaylists = showAll || filter == HomeFilter.Playlists
    val showExplore = showAll || filter == HomeFilter.Explore
    val fadeInSpec = remember(reduced) { if (reduced) Motion.fade<Float>() else tween(Motion.EnterMs, easing = Motion.Enter) }
    val fadeOutSpec = remember(reduced) { if (reduced) Motion.fade<Float>() else tween(Motion.ExitMs, easing = Motion.Exit) }
    val placementSpec = if (reduced) null else Motion.HomeSectionPlacement

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = chrome.bottom + Space.step12),
            modifier = Modifier
                .fillMaxSize()
                .touchDragScroll(listState, Orientation.Vertical),
        ) {
            item(key = "lead", contentType = "lead") {
                Lead(
                    coordinator = coordinator,
                    track = current,
                    isPlaying = snapshot?.second == true,
                    durationMs = effectiveDurationMs,
                    queue = queue,
                    index = index,
                    log = log,
                    sourceFrom = uiSettings.activeSourceName,
                    nextTrack = queue.getOrNull(index + 1),
                    connected = connected.size,
                    profileName = uiSettings.profileName,
                    avatar = uiSettings.avatar,
                    animateOpen = animateOpen,
                    hasTaste = hasTaste || hasPlaylists,
                    leadMix = leadMix,
                    periodWord = periodWord,
                    buildingId = feed.buildingId,
                    rail = rail,
                    onToggle = { scope.launch { coordinator.toggle() } },
                    onOpenPlayer = { onRoute(Route.NowPlaying) },
                    onPlayLead = {
                        scope.launch {
                            if (leadMix != null) feed.playMix(leadMix, coordinator) else feed.surpriseMe(coordinator)
                        }
                    },
                    onSurprise = { scope.launch { feed.surpriseMe(coordinator) } },
                    onSearch = { onRoute(Route.Search) },
                    onSettings = { onRoute(Route.Settings) },
                    onProfile = { onRoute(Route.Profile) },
                )
            }

            item(key = "filters", contentType = "filters") {
                HomeFilterRail(
                    selected = filter,
                    onSelect = { next ->
                        if (next != filter) {
                            filterDir = if (next.ordinal > filter.ordinal) 1 else -1
                            filterTransitioning = true
                            filter = next
                        }
                    },
                    modifier = Modifier.padding(top = Space.step2, bottom = Space.step5),
                )
            }

            if (showRecapCard && showAll) {
                item(key = "week", contentType = "week") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            WeekCard(
                                coordinator = coordinator,
                                precomputed = feed.cachedWeekRecap,
                                modifier = Modifier.padding(bottom = Space.step6),
                            )
                        }
                    }
                }
            }

            if ((showAll || filter == HomeFilter.Playlists) && quickItems.isNotEmpty()) {
                item(key = "quick", contentType = "quick") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            HomeQuickGrid(
                                items = quickItems,
                                rail = rail,
                                activeSourceName = uiSettings.activeSourceName,
                                isPlaying = snapshot?.second == true,
                                buildingId = feed.buildingId,
                                onClick = { item ->
                                    when (item) {
                                        is QuickAccessItem.SavedPlaylist -> playPlaylist(item.playlist)
                                        is QuickAccessItem.AccountPlaylist -> playAccountPlaylist(item.ref)
                                        is QuickAccessItem.Mix -> scope.launch { feed.playMix(item.recipe, coordinator) }
                                        is QuickAccessItem.Artist -> browser.open(BrowsePage.Artist(item.name))
                                        is QuickAccessItem.Action -> when (item.actionId) {
                                            "new-mix" -> onRoute(Route.Mix)
                                            "import" -> onRoute(Route.Import)
                                            else -> onRoute(Route.Search)
                                        }
                                    }
                                },
                                modifier = Modifier.padding(bottom = Space.step6),
                            )
                        }
                    }
                }
            }

            if (showAll || filter == HomeFilter.Mixes) {
                item(key = "mood-pulse", contentType = "widgets") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            MoodRibbon(
                                moods = moods,
                                buildingId = feed.buildingId,
                                soundLabel = uiSettings.soundLabel,
                                soundActive = uiSettings.soundActive,
                                onPickMood = { mood -> scope.launch { feed.playMood(mood, coordinator) } },
                                onOpenSound = { onRoute(Route.Sound) },
                                onOpenMix = { onRoute(Route.Mix) },
                                onOpenImport = { onRoute(Route.Import) },
                                modifier = Modifier.padding(bottom = if (showAll && pulse != null && pulse.totalPlays > 0) Space.step4 else Space.step6),
                            )
                            if (showAll && pulse != null && pulse.totalPlays > 0) {
                                ListeningPulseRibbon(
                                    pulse = pulse,
                                    todayEpochDay = today,
                                    onOpenProfile = { onRoute(Route.Profile) },
                                    modifier = Modifier.padding(bottom = Space.step6),
                                )
                            }
                        }
                    }
                }
            }

            if (filter == HomeFilter.Explore) {
                item(key = "taste-tuner", contentType = "taste") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            TasteStarterWidget(
                                picked = uiSettings.favouriteArtists,
                                onToggle = { artist ->
                                    val key = Taste.artistKey(artist)
                                    val existing = uiSettings.favouriteArtists.firstOrNull { Taste.artistKey(it) == key }
                                    val next = if (existing != null) {
                                        uiSettings.favouriteArtists - existing
                                    } else {
                                        uiSettings.favouriteArtists + artist
                                    }
                                    coordinator.setFavourites(next, uiSettings.favouriteSongs)
                                },
                                followedByService = feed.followedByService,
                                connectedServices = connected,
                                availableServices = availableFollowServices,
                                loadingFollows = feed.loadingFollows,
                                onLoadFollows = { provider -> scope.launch { feed.loadFollowed(provider, coordinator) } },
                                onConnectService = { provider -> scope.launch { coordinator.connect(provider) } },
                                onSearchArtists = { query -> coordinator.searchArtists(query) },
                                modifier = Modifier.padding(bottom = Space.step8),
                            )
                        }
                    }
                }
            }

            if ((showMixes || showExplore) && dailyMixes.isNotEmpty()) {
                item(key = "daily-mixes", contentType = "shelf") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            DailyMixShelf(
                                mixes = dailyMixes,
                                buildingId = feed.buildingId,
                                onPlay = { recipe -> scope.launch { feed.playMix(recipe, coordinator) } },
                                modifier = Modifier.padding(bottom = Space.step8),
                            )
                        }
                    }
                }
            }

            if ((showAll || showExplore) && forYou.isNotEmpty()) {
                item(key = "for-you", contentType = "shelf") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            SectionHeader(
                                title = "For you",
                                trailing = {
                                    SectionPlayActions(
                                        onPlay = { scope.launch { coordinator.play(forYou.first(), forYou, from = "For you", generated = true) } },
                                        onShuffle = if (forYou.size > 1) ({
                                            val mixed = forYou.shuffled()
                                            scope.launch { coordinator.play(mixed.first(), mixed, from = "For you", generated = true) }
                                        }) else null,
                                        onRefresh = { scope.launch { feed.refreshForYou(coordinator) } },
                                        refreshing = feed.loading,
                                    )
                                },
                            )
                            Spacer(Modifier.height(Space.step2))
                            HorizontalShelf(
                                arrowCenterY = cardSize / 2,
                                label = "For you",
                            ) {
                                itemsIndexed(forYou, key = { _, it -> "fy-" + it.key }, contentType = { _, _ -> "card" }) { _, track ->
                                    ShelfCard(
                                        track = track,
                                        size = cardSize,
                                        onClick = { scope.launch { coordinator.play(track, forYou, from = null, generated = true) } },
                                    )
                                }
                            }
                            Spacer(Modifier.height(Space.step8))
                        }
                    }
                }
            }

            if ((showAll || showExplore) && freshDiscoveries.isNotEmpty()) {
                item(key = "fresh-discoveries", contentType = "shelf") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            SectionHeader(
                                title = "Fresh for your taste",
                                trailing = {
                                    SectionPlayActions(
                                        onPlay = {
                                            scope.launch {
                                                coordinator.play(
                                                    freshDiscoveries.first(),
                                                    freshDiscoveries,
                                                    from = "Fresh for your taste",
                                                    generated = true,
                                                )
                                            }
                                        },
                                        onShuffle = if (freshDiscoveries.size > 1) ({
                                            val mixed = freshDiscoveries.shuffled()
                                            scope.launch {
                                                coordinator.play(
                                                    mixed.first(),
                                                    mixed,
                                                    from = "Fresh for your taste",
                                                    generated = true,
                                                )
                                            }
                                        }) else null,
                                        onRefresh = { scope.launch { feed.refreshFreshDiscoveries(coordinator) } },
                                        refreshing = feed.freshLoading,
                                    )
                                },
                            )
                            Spacer(Modifier.height(Space.step2))
                            HorizontalShelf(
                                arrowCenterY = cardSize / 2,
                                label = "Fresh for your taste",
                            ) {
                                itemsIndexed(freshDiscoveries, key = { _, it -> "fd-" + it.key }, contentType = { _, _ -> "card" }) { _, track ->
                                    ShelfCard(
                                        track = track,
                                        size = cardSize,
                                        onClick = {
                                            scope.launch {
                                                coordinator.play(track, freshDiscoveries, from = "Fresh for your taste", generated = true)
                                            }
                                        },
                                    )
                                }
                            }
                            Spacer(Modifier.height(Space.step8))
                        }
                    }
                }
            }

            if ((showMixes || showArtists) && artistMixes.isNotEmpty()) {
                item(key = "featured-mixes", contentType = "posters") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            FeaturedMixShelf(
                                mixes = artistMixes,
                                buildingId = feed.buildingId,
                                onPlay = { recipe -> scope.launch { feed.playMix(recipe, coordinator) } },
                                modifier = Modifier.padding(bottom = Space.step8),
                            )
                        }
                    }
                }
            }

            val shownArtists = when {
                artists.isNotEmpty() -> artists
                filter == HomeFilter.Artists -> HomeEngine.StarterArtists
                else -> emptyList()
            }
            if (showArtists && shownArtists.isNotEmpty()) {
                item(key = "your-artists", contentType = "artists") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            val artistsTitle = if (artists.isNotEmpty()) "Your artists" else "Artists to start with"
                            val bubbleSize = if (chrome.compact) 104.dp else 128.dp
                            SectionHeader(title = artistsTitle)
                            Spacer(Modifier.height(Space.step2))
                            HorizontalShelf(
                                horizontalArrangement = Arrangement.spacedBy(Space.step5),
                                arrowCenterY = bubbleSize / 2,
                                label = artistsTitle,
                            ) {
                                itemsIndexed(shownArtists, key = { _, it -> "ar-$it" }, contentType = { _, _ -> "artist" }) { _, artist ->
                                    val art = feed.artistArtwork[artist]
                                        ?: uiSettings.favouriteSongs.firstOrNull { it.artist.equals(artist, true) }?.artworkUrl
                                        ?: forYou.firstOrNull { it.artist.contains(artist, true) }?.artworkUrl
                                    ArtistBubble(
                                        name = artist,
                                        artwork = art,
                                        size = bubbleSize,
                                        onClick = { browser.open(BrowsePage.Artist(artist)) },
                                    )
                                }
                            }
                            Spacer(Modifier.height(Space.step8))
                        }
                    }
                }
            }

            if (showAll && repeat.size >= 3) {
                item(key = "on-repeat", contentType = "contact-sheet") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            SectionHeader(
                                title = "On repeat",
                                trailing = {
                                    SectionPlayActions(
                                        onPlay = { scope.launch { coordinator.play(repeat.first(), repeat, from = "On repeat") } },
                                        onShuffle = {
                                            val mixed = repeat.shuffled()
                                            scope.launch { coordinator.play(mixed.first(), mixed, from = "On repeat") }
                                        },
                                    )
                                },
                            )
                            Spacer(Modifier.height(Space.step2))
                            OnRepeatContactSheet(
                                tracks = repeat.take(6),
                                log = log,
                                playingKey = current?.key,
                                isPlaying = snapshot?.second == true,
                                compact = chrome.compact,
                                onPlay = { track -> scope.launch { coordinator.play(track, repeat, from = "On repeat") } },
                            )
                            Spacer(Modifier.height(Space.step8))
                        }
                    }
                }
            }

            val moreLikeArtist = feed.moreLikeArtist
            val moreLikeTracks = feed.moreLikeTracks
            if ((showAll || showArtists || showExplore) && moreLikeArtist != null && moreLikeTracks.isNotEmpty()) {
                item(key = "more-like", contentType = "shelf") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            MoreLikeSection(
                                artist = moreLikeArtist,
                                avatar = feed.moreLikeAvatar,
                                tracks = moreLikeTracks,
                                onOpenArtist = { browser.open(BrowsePage.Artist(moreLikeArtist)) },
                                onPlay = { track ->
                                    scope.launch { coordinator.play(track, moreLikeTracks, from = null, generated = true) }
                                },
                                onSpin = if (artists.size >= 2) ({ scope.launch { feed.spinMoreLike(coordinator) } }) else null,
                                spinning = feed.moreLikeLoading,
                                onShuffle = if (moreLikeTracks.size > 1) ({
                                    val mixed = moreLikeTracks.shuffled()
                                    scope.launch { coordinator.play(mixed.first(), mixed, from = "More like $moreLikeArtist", generated = true) }
                                }) else null,
                                modifier = Modifier.padding(bottom = Space.step8),
                            )
                        }
                    }
                }
            }

            if ((showAll || showArtists || showExplore) && deepCuts.isNotEmpty()) {
                item(key = "deep-cuts", contentType = "shelf") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            SectionHeader(
                                title = "Beyond the hits",
                                trailing = {
                                    SectionPlayActions(
                                        onPlay = {
                                            scope.launch {
                                                coordinator.play(deepCuts.first(), deepCuts, from = "Beyond the hits", generated = true)
                                            }
                                        },
                                        onShuffle = if (deepCuts.size > 1) ({
                                            val mixed = deepCuts.shuffled()
                                            scope.launch {
                                                coordinator.play(mixed.first(), mixed, from = "Beyond the hits", generated = true)
                                            }
                                        }) else null,
                                    )
                                },
                            )
                            Spacer(Modifier.height(Space.step2))
                            HorizontalShelf(
                                arrowCenterY = cardSize / 2,
                                label = "Beyond the hits",
                            ) {
                                itemsIndexed(deepCuts, key = { _, it -> "dc-" + it.key }, contentType = { _, _ -> "card" }) { _, track ->
                                    ShelfCard(
                                        track = track,
                                        size = cardSize,
                                        onClick = {
                                            scope.launch {
                                                coordinator.play(track, deepCuts, from = "Beyond the hits", generated = true)
                                            }
                                        },
                                    )
                                }
                            }
                            Spacer(Modifier.height(Space.step8))
                        }
                    }
                }
            }

            if ((showAll || showExplore) && rediscover.isNotEmpty()) {
                item(key = "rediscover", contentType = "taped-split") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            SectionHeader(
                                title = "Rediscover",
                                trailing = {
                                    SectionPlayActions(
                                        onPlay = { scope.launch { coordinator.play(rediscover.first(), rediscover, from = "Rediscover") } },
                                        onShuffle = if (rediscover.size > 1) ({
                                            val mixed = rediscover.shuffled()
                                            scope.launch { coordinator.play(mixed.first(), mixed, from = "Rediscover") }
                                        }) else null,
                                    )
                                },
                            )
                            Spacer(Modifier.height(Space.step3))
                            RediscoverTapedSplit(
                                tracks = rediscover.take(5),
                                playingKey = current?.key,
                                isPlaying = snapshot?.second == true,
                                compact = chrome.compact,
                                onPlay = { track -> scope.launch { coordinator.play(track, rediscover, from = "Rediscover") } },
                            )
                            Spacer(Modifier.height(Space.step8))
                        }
                    }
                }
            }

            if (showPlaylists && (saved.isNotEmpty() || accountRefs.isNotEmpty())) {
                item(key = "your-playlists", contentType = "shelf") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            SectionHeader(title = "Your playlists", onOpen = { onRoute(Route.Playlists) })
                            Spacer(Modifier.height(Space.step2))
                            HorizontalShelf(
                                arrowCenterY = cardSize / 2,
                                label = "Your playlists",
                            ) {
                                itemsIndexed(saved, key = { _, it -> it.id }, contentType = { _, _ -> "playlist" }) { _, playlist ->
                                    PlaylistCard(
                                        playlist = playlist,
                                        size = cardSize,
                                        onClick = { playPlaylist(playlist) },
                                    )
                                }
                                itemsIndexed(accountRefs, key = { _, it -> "account:${it.sourceKey}" }, contentType = { _, _ -> "account-playlist" }) { _, ref ->
                                    PlaylistCard(
                                        ref = ref,
                                        size = cardSize,
                                        onClick = { playAccountPlaylist(ref) },
                                    )
                                }
                            }
                            Spacer(Modifier.height(Space.step8))
                        }
                    }
                }
            }

            if (showAll && dedupedRecent.isNotEmpty()) {
                item(key = "recently-played", contentType = "shelf") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            SectionHeader(
                                title = "Recently played",
                                trailing = {
                                    SectionPlayActions(
                                        onPlay = {
                                            val context = queue.ifEmpty { dedupedRecent }
                                            scope.launch { coordinator.play(dedupedRecent.first(), context) }
                                        },
                                        onShuffle = if (dedupedRecent.size > 1) ({
                                            val mixed = dedupedRecent.shuffled()
                                            scope.launch { coordinator.play(mixed.first(), mixed) }
                                        }) else null,
                                    )
                                },
                            )
                            Spacer(Modifier.height(Space.step2))
                            HorizontalShelf(
                                arrowCenterY = cardSize / 2,
                                label = "Recently played",
                            ) {
                                itemsIndexed(dedupedRecent, key = { _, it -> "rp-" + it.key }, contentType = { _, _ -> "card" }) { _, track ->
                                    ShelfCard(
                                        track = track,
                                        size = cardSize,
                                        onClick = {
                                            val context = queue.ifEmpty { dedupedRecent }
                                            scope.launch { coordinator.play(track, context) }
                                        },
                                    )
                                }
                            }
                            Spacer(Modifier.height(Space.step8))
                        }
                    }
                }
            }

            if (showExplore) {
                item(key = "explore-sounds", contentType = "sounds") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            ExploreSoundsSection(
                                genres = feed.cachedExploreGenres.ifEmpty { HomeEngine.ExploreGenres },
                                buildingId = feed.buildingId,
                                grid = filter == HomeFilter.Explore,
                                rail = rail,
                                onPick = { genre -> scope.launch { feed.playGenre(genre, coordinator) } },
                                modifier = Modifier.padding(bottom = Space.step8),
                            )
                        }
                    }
                }
            }

            if (showAll && signedOut) {
                item(key = "services", contentType = "services") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            SectionHeader(title = "Services")
                            Spacer(Modifier.height(Space.step2))
                            ServiceTiles(
                                services = coordinator.services,
                                sessions = sessions,
                                onConnect = { id -> scope.launch { coordinator.connect(id) } },
                            )
                        }
                    }
                }
            }
        }

        PageScrollbar(listState, Modifier.align(Alignment.CenterEnd).pageScrollbar())
    }
}

@Composable
private fun HomeSectionSlot(
    animate: Boolean,
    direction: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val initial = if (animate && !reduced) 0f else 1f
    val anim = remember { Animatable(initial) }
    LaunchedEffect(Unit) {
        if (anim.value < 1f) {
            anim.animateTo(1f, tween(Motion.EnterMs, easing = Motion.Enter))
        }
    }
    Box(
        modifier = modifier.graphicsLayer {
            val p = anim.value
            if (p < 0.999f) {
                alpha = p
                translationX = (1f - p) * Motion.HomeFilterSlideDistance.toPx() * direction
                translationY = (1f - p) * Motion.HomeFilterRiseDistance.toPx()
                val s = lerp(0.985f, 1f, p)
                scaleX = s
                scaleY = s
            }
        },
    ) {
        content()
    }
}

/**
 * The top of the page: the greeting and either what is playing or the rich [IdleHero].
 */
@Composable
private fun Lead(
    coordinator: PlaybackCoordinator,
    track: Track?,
    isPlaying: Boolean,
    durationMs: Long,
    queue: List<Track>,
    index: Int,
    log: ListeningLog,
    sourceFrom: String?,
    nextTrack: Track?,
    connected: Int,
    profileName: String,
    avatar: String?,
    animateOpen: Boolean,
    hasTaste: Boolean,
    leadMix: app.valen.core.HomeMixRecipe?,
    periodWord: String,
    buildingId: String?,
    rail: Boolean,
    onToggle: () -> Unit,
    onOpenPlayer: () -> Unit,
    onPlayLead: () -> Unit,
    onSurprise: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    onProfile: () -> Unit,
) {
    val chrome = LocalChrome.current
    val reduced = LocalReducedMotion.current
    var lastTrack by remember { mutableStateOf<Track?>(null) }
    if (track != null) lastTrack = track
    val shownTrack = lastTrack
    val baseGreeting = greetingFor(remember { currentHour() })
    val greeting = remember(baseGreeting, profileName) {
        val trimmed = profileName.trim()
        if (trimmed.isNotEmpty()) "$baseGreeting, $trimmed" else baseGreeting
    }
    val settled = rememberSettledTones(track?.artworkUrl)
    val tones = if (track != null) settled else LocalPlayingTones.current
    if (chrome.compact) {
        ContentColumn {
            Spacer(Modifier.height(Space.step6))
            Greeting(
                greeting = greeting,
                compact = true,
                animateOpen = animateOpen,
                onSettings = onSettings,
                onProfile = onProfile,
                avatar = avatar,
                syncSlot = { app.valen.ui.sync.SyncDevicesIconButton(coordinator) },
            )
        }
        Spacer(Modifier.height(Space.step5))
        val heroTrack = track ?: shownTrack
        ContentColumn {
            if (track != null && heroTrack != null) {
                HomeHeroCard(
                    coordinator = coordinator,
                    track = heroTrack,
                    isPlaying = isPlaying,
                    durationMs = durationMs,
                    queue = queue,
                    index = index,
                    log = log,
                    tones = tones,
                    rail = false,
                    sourceFrom = sourceFrom,
                    nextTrack = nextTrack,
                    onToggle = onToggle,
                    onOpen = onOpenPlayer,
                )
            } else {
                PhoneIdleHero(
                    hasTaste = hasTaste,
                    leadMix = leadMix,
                    periodWord = periodWord,
                    buildingId = buildingId,
                    onPlayLead = onPlayLead,
                    onSurprise = onSurprise,
                    onSearch = onSearch,
                )
            }
            Spacer(Modifier.height(Space.step4))
        }
    } else {
        WashedBand(
            tones = tones,
            lit = if (track != null) isPlaying else true,
            strength = if (track != null) 1f else 0.55f,
        ) {
            WideLead(greeting = greeting, animateOpen = animateOpen, onSettings = onSettings) {
                val heroTrack = track ?: shownTrack
                if (track != null && heroTrack != null) {
                    HomeHeroCard(
                        coordinator = coordinator,
                        track = heroTrack,
                        isPlaying = isPlaying,
                        durationMs = durationMs,
                        queue = queue,
                        index = index,
                        log = log,
                        tones = tones,
                        rail = rail,
                        sourceFrom = sourceFrom,
                        nextTrack = nextTrack,
                        onToggle = onToggle,
                        onOpen = onOpenPlayer,
                    )
                } else {
                    WideIdleHero(
                        hasTaste = hasTaste,
                        leadMix = leadMix,
                        periodWord = periodWord,
                        buildingId = buildingId,
                        connectedCount = connected,
                        onPlayLead = onPlayLead,
                        onSurprise = onSurprise,
                        onSearch = onSearch,
                    )
                }
            }
        }
    }
}

/** A wide window's opening: greeting first, then the song — or the idle hero. */
@Composable
private fun WideLead(
    greeting: String,
    animateOpen: Boolean,
    onSettings: () -> Unit,
    content: @Composable () -> Unit,
) {
    PageTop()
    Greeting(greeting = greeting, compact = false, animateOpen = animateOpen, onSettings = onSettings)
    Spacer(Modifier.height(Space.step8))
    content()
    Spacer(Modifier.height(Space.step8))
}

/** The page's opening band: one wash, and content pinned to the page's left edge. */
@Composable
private fun WashedBand(
    tones: ArtworkTones,
    lit: Boolean = true,
    strength: Float = 1f,
    content: @Composable () -> Unit,
) {
    val spot = remember { RepaintSpot() }
    Box(modifier = Modifier.fillMaxWidth()) {
        AmbientWash(
            tones = tones,
            spot = spot,
            lit = lit,
            strength = strength,
            modifier = Modifier.matchParentSize(),
        )
        androidx.compose.runtime.CompositionLocalProvider(LocalRepaintSpot provides spot) {
            ContentColumn { content() }
        }
    }
}

/** The greeting, in the app's voice. On a phone it carries the way to Settings; the panel does. */
@Composable
private fun Greeting(
    greeting: String,
    compact: Boolean,
    animateOpen: Boolean,
    onSettings: () -> Unit,
    onProfile: () -> Unit = {},
    avatar: String? = null,
    syncSlot: (@Composable () -> Unit)? = null,
) {
    var tagReplay by remember { mutableIntStateOf(0) }
    Column {
        if (compact) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val tagSource = rememberInteraction()
                Tag(
                    ink = ValenColors.Primary,
                    mist = ValenColors.Primary,
                    replay = tagReplay,
                    source = tagSource,
                    animate = animateOpen,
                    modifier = Modifier
                        .width(88.dp)
                        .tap(onClick = { tagReplay++ }, shape = Radii.rowShape, source = tagSource),
                )
                Spacer(Modifier.weight(1f))
                syncSlot?.invoke()
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(Layout.hitTarget)
                        .tap(onClick = onProfile, shape = CircleShape),
                ) {
                    if (avatar != null) {
                        app.valen.ui.profile.PictureImage(uri = avatar, modifier = Modifier.size(32.dp).clip(CircleShape))
                    } else {
                        Icon(
                            imageVector = Route.Profile.icon,
                            contentDescription = Route.Profile.label,
                            tint = ValenColors.Text,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
                IconTap(
                    icon = Icons.Rounded.Settings,
                    label = "Settings",
                    onClick = onSettings,
                    tint = ValenColors.Text,
                )
            }
            Spacer(Modifier.height(Space.step2))
        }
        KineticText(
            text = greeting,
            style = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium,
            color = ValenColors.Text,
            underline = LocalPlayingTones.current.bright,
            animate = animateOpen,
        )
    }
}

/** The services this build has: side by side on wide windows, stacked on compact phones. */
@Composable
private fun ServiceTiles(
    services: List<ProviderId>,
    sessions: Map<ProviderId, SessionState>,
    onConnect: (ProviderId) -> Unit,
) {
    if (!LocalChrome.current.compact) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.step2), modifier = Modifier.fillMaxWidth()) {
            services.forEach { provider ->
                ServiceTile(
                    provider = provider,
                    state = sessions[provider] ?: SessionState.SignedOut,
                    onConnect = { onConnect(provider) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(Space.step2), modifier = Modifier.fillMaxWidth()) {
            services.forEach { provider ->
                ServiceTile(
                    provider = provider,
                    state = sessions[provider] ?: SessionState.SignedOut,
                    onConnect = { onConnect(provider) },
                )
            }
        }
    }
}

/** Bare inline refresh, play, and shuffle triggers for a Home section header. */
@Composable
private fun SectionPlayActions(
    onPlay: () -> Unit,
    onShuffle: (() -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    refreshing: Boolean = false,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (onRefresh != null) {
            if (refreshing) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(38.dp),
                ) {
                    LiquidWait(modifier = Modifier.size(16.dp))
                }
            } else {
                IconTap(
                    icon = Icons.Rounded.Refresh,
                    label = "Refresh section",
                    onClick = onRefresh,
                    tint = ValenColors.Text3,
                    iconSize = 18.dp,
                    size = 38.dp,
                )
            }
        }
        IconTap(
            icon = Icons.Rounded.PlayArrow,
            label = "Play section",
            onClick = onPlay,
            tint = ValenColors.Text2,
            iconSize = 22.dp,
            size = 38.dp,
        )
        if (onShuffle != null) {
            IconTap(
                icon = Icons.Rounded.Shuffle,
                label = "Shuffle section",
                onClick = onShuffle,
                tint = ValenColors.Text3,
                iconSize = 18.dp,
                size = 38.dp,
            )
        }
    }
}

/**
 * "On repeat" as a Valen contact sheet — numbered editorial rows with odometer rank indices and
 * honest play counts rather than yet another horizontal carousel.
 */
@Composable
private fun OnRepeatContactSheet(
    tracks: List<Track>,
    log: ListeningLog,
    playingKey: String?,
    isPlaying: Boolean,
    compact: Boolean,
    onPlay: (Track) -> Unit,
) {
    val columns = if (compact) 1 else 2
    val rows = remember(tracks, columns) { tracks.chunked(columns) }
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = Modifier.fillMaxWidth(),
    ) {
        rows.forEachIndexed { r, row ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.step4),
                modifier = Modifier.fillMaxWidth(),
            ) {
                row.forEachIndexed { c, track ->
                    val rank = r * columns + c + 1
                    val plays = log.songs[track.key]?.plays ?: 0
                    val active = track.key == playingKey
                    val source = rememberInteraction()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .height(64.dp)
                            .tap(
                                onClick = { onPlay(track) },
                                shape = Radii.rowShape,
                                rest = if (active) ValenColors.Container.copy(alpha = 0.55f) else ValenColors.Surface.copy(alpha = 0.72f),
                                source = source,
                                onLongClick = app.valen.ui.menu.rememberSongMenuOpener(track, app.valen.ui.menu.MenuOrigin.Song),
                            )
                            .padding(horizontal = Space.step3),
                    ) {
                        Text(
                            text = "$rank",
                            style = MaterialTheme.typography.titleLarge,
                            color = if (rank == 1 || active) ValenColors.Primary else ValenColors.Text3,
                            maxLines = 1,
                            modifier = Modifier.width(24.dp),
                        )
                        Spacer(Modifier.width(Space.step2))
                        app.valen.ui.components.StatefulCover(
                            url = track.artworkUrl,
                            size = 44.dp,
                            current = active,
                            playing = active && isPlaying,
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = Space.step3),
                        ) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = ValenColors.Text,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                            Text(
                                text = track.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = ValenColors.Text2,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                        if (plays > 0) {
                            Text(
                                text = "${plays}×",
                                style = app.valen.ui.theme.timeStyle(),
                                color = if (rank == 1) ValenColors.Primary else ValenColors.Text3,
                            )
                        }
                    }
                }
                repeat(columns - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * "Rediscover" as a taped feature split: one pasted-and-taped lead sleeve beside quick-play rows
 * for the rest, breaking horizontal carousel repetition in Valen's own paper-and-tape grammar.
 */
@Composable
private fun RediscoverTapedSplit(
    tracks: List<Track>,
    playingKey: String?,
    isPlaying: Boolean,
    compact: Boolean,
    onPlay: (Track) -> Unit,
) {
    val lead = tracks.firstOrNull() ?: return
    val rest = tracks.drop(1)
    val leadActive = lead.key == playingKey
    val leadSource = rememberInteraction()
    val leadCard: @Composable (Modifier) -> Unit = { mod ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step4),
            modifier = mod
                .clip(Radii.cardShape)
                .background(ValenColors.Surface)
                .tap(
                    onClick = { onPlay(lead) },
                    shape = Radii.cardShape,
                    source = leadSource,
                    onLongClick = app.valen.ui.menu.rememberSongMenuOpener(lead, app.valen.ui.menu.MenuOrigin.Song),
                )
                .padding(Space.step4),
        ) {
            app.valen.ui.components.Artwork(
                url = lead.artworkUrl,
                shape = Radii.cardShape,
                modifier = Modifier
                    .size(if (compact) 96.dp else 136.dp)
                    .pasted(seed = lead.key.hashCode(), source = leadSource)
                    .taped(lead.key),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Worth another spin",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Primary,
                    maxLines = 1,
                )
                Spacer(Modifier.height(Space.step1))
                Text(
                    text = lead.title,
                    style = if (compact) MaterialTheme.typography.titleLarge else app.valen.ui.theme.TrackType.headline,
                    color = ValenColors.Text,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = lead.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ValenColors.Text2,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(Space.step3))
                app.valen.ui.components.PrimaryButton(
                    label = if (leadActive && isPlaying) "Playing" else "Play again",
                    icon = Icons.Rounded.PlayArrow,
                    small = true,
                    onClick = { onPlay(lead) },
                )
            }
        }
    }

    val companionRows: @Composable (Modifier) -> Unit = { mod ->
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step1),
            modifier = mod,
        ) {
            rest.forEach { track ->
                val active = track.key == playingKey
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .tap(
                            onClick = { onPlay(track) },
                            shape = Radii.rowShape,
                            rest = if (active) ValenColors.Container.copy(alpha = 0.5f) else Color.Transparent,
                            onLongClick = app.valen.ui.menu.rememberSongMenuOpener(track, app.valen.ui.menu.MenuOrigin.Song),
                        )
                        .padding(horizontal = Space.step2),
                ) {
                    app.valen.ui.components.StatefulCover(
                        url = track.artworkUrl,
                        size = 40.dp,
                        current = active,
                        playing = active && isPlaying,
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = Space.step3),
                    ) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = ValenColors.Text,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                        Text(
                            text = track.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = ValenColors.Text2,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    if (compact || rest.isEmpty()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = Modifier.fillMaxWidth(),
        ) {
            leadCard(Modifier.fillMaxWidth())
            if (rest.isNotEmpty()) companionRows(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.step5),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            leadCard(Modifier.weight(1.15f))
            companionRows(Modifier.weight(1f))
        }
    }
}

/** Home needs song and transport changes, never the position/volume polling clock. */
internal fun kotlinx.coroutines.flow.Flow<app.valen.core.PlayerSnapshot?>.homePlayerUpdates() =
    map { it?.let { player -> player.track to player.isPlaying } }.distinctUntilChanged()

/** Effective duration for the Home hero ring and stats, separate from frequent position ticks. */
internal fun kotlinx.coroutines.flow.Flow<app.valen.core.PlayerSnapshot?>.homeDurationUpdates() =
    map { it?.durationMs ?: 0L }.distinctUntilChanged()
