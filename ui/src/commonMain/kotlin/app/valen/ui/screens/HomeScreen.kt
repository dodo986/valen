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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.util.lerp
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.valen.core.AppSettings
import app.valen.core.HomeEngine
import app.valen.core.ImportResult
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
import app.valen.ui.LocalAppScope
import app.valen.ui.Route
import app.valen.ui.artist.BrowsePage
import app.valen.ui.artist.LocalBrowser
import app.valen.ui.artwork.ArtworkTones
import app.valen.ui.artwork.LocalPlayingTones
import app.valen.ui.artwork.rememberSettledTones
import app.valen.ui.components.AmbientWash
import app.valen.ui.components.ArtistBubble
import app.valen.ui.components.Artwork
import app.valen.ui.components.ContentColumn
import app.valen.ui.components.IconTap
import app.valen.ui.components.KineticText
import app.valen.ui.components.LocalRepaintSpot
import app.valen.ui.components.PageScrollbar
import app.valen.ui.components.PlaylistCard
import app.valen.ui.components.PosterEntry
import app.valen.ui.components.Posters
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.RepaintSpot
import app.valen.ui.components.SectionHeader
import app.valen.ui.components.ServiceTile
import app.valen.ui.components.ShelfCard
import app.valen.ui.components.Tag
import app.valen.ui.components.bleed
import app.valen.ui.components.hoverLift
import app.valen.ui.components.pageScrollbar
import app.valen.ui.components.pasted
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.rememberPageList
import app.valen.ui.components.rememberPageValue
import app.valen.ui.components.rememberWentBack
import app.valen.ui.components.repaintFrom
import app.valen.ui.components.tap
import app.valen.ui.components.taped
import app.valen.ui.components.tilt
import app.valen.ui.recap.WeekCard
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.TrackType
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
    }

    val current = snapshot?.first ?: queue.getOrNull(index)
    val back = rememberWentBack(current?.key, index, queue)
    val recentTracks = remember(queue, index, log, current?.key) {
        HomeEngine.recentTracks(queue, index, log, current?.key, limit = 12)
    }
    val signedOut = coordinator.services.none { sessions[it] is SessionState.Connected }
    val rail = !chrome.compact && chrome.start < 120.dp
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
    val pulse = feed.cachedPulse
    val hasTaste = artists.isNotEmpty() || uiSettings.favouriteArtists.isNotEmpty() || uiSettings.favouriteSongs.isNotEmpty()
    val hasPlaylists = saved.isNotEmpty() || accountRefs.isNotEmpty()
    val leadMix = remember(dailyMixes) {
        dailyMixes.firstOrNull { it.kind == app.valen.core.HomeMixKind.TimeOfDay } ?: dailyMixes.firstOrNull()
    }
    val quickItems = remember(saved, accountRefs, log, dailyMixes, artists, feed.artistArtwork) {
        HomeEngine.quickAccess(
            saved = saved,
            accountRefs = accountRefs,
            log = log,
            dailyMixes = dailyMixes,
            topArtists = artists,
            artistArtwork = feed.artistArtwork,
            limit = 8,
        )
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
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "lead", contentType = "lead") {
                Lead(
                    track = current,
                    back = back,
                    isPlaying = snapshot?.second == true,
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

            if (showAll || filter == HomeFilter.Mixes || filter == HomeFilter.Explore) {
                item(key = "widgets", contentType = "widgets") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            HomeWidgetsStrip(
                                pulse = pulse,
                                moods = moods,
                                favouriteArtists = uiSettings.favouriteArtists,
                                showTasteStarter = filter == HomeFilter.Explore ||
                                    ((pulse?.totalPlays ?: 0) < 5 && uiSettings.favouriteArtists.size < 3),
                                buildingId = feed.buildingId,
                                soundLabel = uiSettings.soundLabel,
                                soundActive = uiSettings.soundActive,
                                todayEpochDay = today,
                                onOpenProfile = { onRoute(Route.Profile) },
                                onToggleStarterArtist = { artist ->
                                    val key = Taste.artistKey(artist)
                                    val existing = uiSettings.favouriteArtists.firstOrNull { Taste.artistKey(it) == key }
                                    val next = if (existing != null) {
                                        uiSettings.favouriteArtists - existing
                                    } else {
                                        uiSettings.favouriteArtists + artist
                                    }
                                    coordinator.setFavourites(next, uiSettings.favouriteSongs)
                                },
                                onPickMood = { mood -> scope.launch { feed.playMood(mood, coordinator) } },
                                onOpenSound = { onRoute(Route.Sound) },
                                onOpenMix = { onRoute(Route.Mix) },
                                onOpenImport = { onRoute(Route.Import) },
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
                            SectionHeader(title = "For you")
                            Spacer(Modifier.height(Space.step2))
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(Space.step4),
                                contentPadding = PaddingValues(horizontal = chrome.gutter),
                                modifier = Modifier.fillMaxWidth().bleed(chrome.gutter),
                            ) {
                                itemsIndexed(forYou, key = { _, it -> "fy-" + it.key }) { _, track ->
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
                            SectionHeader(title = if (artists.isNotEmpty()) "Your artists" else "Artists to start with")
                            Spacer(Modifier.height(Space.step2))
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(Space.step5),
                                contentPadding = PaddingValues(horizontal = chrome.gutter),
                                modifier = Modifier.fillMaxWidth().bleed(chrome.gutter),
                            ) {
                                itemsIndexed(shownArtists, key = { _, it -> "ar-$it" }) { _, artist ->
                                    val art = feed.artistArtwork[artist]
                                        ?: uiSettings.favouriteSongs.firstOrNull { it.artist.equals(artist, true) }?.artworkUrl
                                        ?: forYou.firstOrNull { it.artist.contains(artist, true) }?.artworkUrl
                                    ArtistBubble(
                                        name = artist,
                                        artwork = art,
                                        size = if (chrome.compact) 104.dp else 128.dp,
                                        onClick = { browser.open(BrowsePage.Artist(artist)) },
                                    )
                                }
                            }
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
                                modifier = Modifier.padding(bottom = Space.step8),
                            )
                        }
                    }
                }
            }

            if (showAll && repeat.size >= 3) {
                item(key = "on-repeat", contentType = "shelf") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            SectionHeader(title = "On repeat")
                            Spacer(Modifier.height(Space.step2))
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(Space.step4),
                                contentPadding = PaddingValues(horizontal = chrome.gutter),
                                modifier = Modifier.fillMaxWidth().bleed(chrome.gutter),
                            ) {
                                itemsIndexed(repeat, key = { _, it -> "or-" + it.key }) { _, track ->
                                    ShelfCard(
                                        track = track,
                                        size = cardSize,
                                        onClick = { scope.launch { coordinator.play(track, repeat, from = null) } },
                                    )
                                }
                            }
                            Spacer(Modifier.height(Space.step8))
                        }
                    }
                }
            }

            if ((showAll || showExplore) && rediscover.isNotEmpty()) {
                item(key = "rediscover", contentType = "shelf") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            SectionHeader(title = "Rediscover")
                            Spacer(Modifier.height(Space.step2))
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(Space.step4),
                                contentPadding = PaddingValues(horizontal = chrome.gutter),
                                modifier = Modifier.fillMaxWidth().bleed(chrome.gutter),
                            ) {
                                itemsIndexed(rediscover, key = { _, it -> "rd-" + it.key }) { _, track ->
                                    ShelfCard(
                                        track = track,
                                        size = cardSize,
                                        onClick = { scope.launch { coordinator.play(track, rediscover, from = null) } },
                                    )
                                }
                            }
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
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(Space.step4),
                                contentPadding = PaddingValues(horizontal = chrome.gutter),
                                modifier = Modifier.fillMaxWidth().bleed(chrome.gutter),
                            ) {
                                itemsIndexed(saved, key = { _, it -> it.id }) { _, playlist ->
                                    PlaylistCard(
                                        playlist = playlist,
                                        size = cardSize,
                                        onClick = { playPlaylist(playlist) },
                                    )
                                }
                                itemsIndexed(accountRefs, key = { _, it -> "account:${it.sourceKey}" }) { _, ref ->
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

            if (showAll && recentTracks.isNotEmpty()) {
                item(key = "recently-played", contentType = "shelf") {
                    HomeSectionSlot(
                        animate = filterTransitioning,
                        direction = filterDir,
                        modifier = Modifier.animateItem(fadeInSpec, placementSpec, fadeOutSpec),
                    ) {
                        ContentColumn {
                            SectionHeader(title = "Recently played")
                            Spacer(Modifier.height(Space.step2))
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(Space.step4),
                                contentPadding = PaddingValues(horizontal = chrome.gutter),
                                modifier = Modifier.fillMaxWidth().bleed(chrome.gutter),
                            ) {
                                itemsIndexed(recentTracks, key = { _, it -> "rp-" + it.key }) { _, track ->
                                    ShelfCard(
                                        track = track,
                                        size = cardSize,
                                        onClick = {
                                            val context = queue.ifEmpty { recentTracks }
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
                                genres = HomeEngine.ExploreGenres,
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
    track: Track?,
    back: Boolean,
    isPlaying: Boolean,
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
            )
        }
        Spacer(Modifier.height(Space.step5))
        AnimatedContent(
            targetState = track != null,
            transitionSpec = {
                if (reduced) {
                    fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                } else {
                    (fadeIn(Motion.enter()) + slideInVertically(Motion.enter()) { it / 16 }) togetherWith
                        (fadeOut(Motion.exit()) + slideOutVertically(Motion.exit()) { -it / 16 })
                } using SizeTransform(clip = false) { _, _ -> Motion.liquid() }
            },
            label = "phoneHeroSwap",
        ) { playingHero ->
            val heroTrack = track ?: shownTrack
            if (playingHero && heroTrack != null) {
                Column {
                    PhoneHero(
                        track = heroTrack,
                        isPlaying = isPlaying,
                        onToggle = onToggle,
                        onOpen = onOpenPlayer,
                    )
                    Spacer(Modifier.height(Space.step4))
                }
            } else {
                ContentColumn {
                    PhoneIdleHero(
                        hasTaste = hasTaste,
                        leadMix = leadMix,
                        periodWord = periodWord,
                        buildingId = buildingId,
                        onPlayLead = onPlayLead,
                        onSurprise = onSurprise,
                        onSearch = onSearch,
                    )
                    Spacer(Modifier.height(Space.step4))
                }
            }
        }
    } else {
        val settled = rememberSettledTones(track?.artworkUrl)
        val tones = if (track != null) settled else LocalPlayingTones.current
        WashedBand(
            tones = tones,
            lit = if (track != null) isPlaying else true,
            strength = if (track != null) 1f else 0.55f,
        ) {
            WideLead(greeting = greeting, animateOpen = animateOpen, onSettings = onSettings) {
                AnimatedContent(
                    targetState = track != null,
                    transitionSpec = {
                        if (reduced) {
                            fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                        } else {
                            (fadeIn(Motion.enter()) + slideInVertically(Motion.enter()) { it / 16 }) togetherWith
                                (fadeOut(Motion.exit()) + slideOutVertically(Motion.exit()) { -it / 16 })
                        } using SizeTransform(clip = false) { _, _ -> Motion.liquid() }
                    },
                    label = "wideHeroSwap",
                ) { playingHero ->
                    val heroTrack = track ?: shownTrack
                    if (playingHero && heroTrack != null) {
                        WideHero(
                            track = heroTrack,
                            back = back,
                            isPlaying = isPlaying,
                            rail = rail,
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
}

/** A wide window's opening: greeting first, then the song — or the idle hero. */
@Composable
private fun WideLead(
    greeting: String,
    animateOpen: Boolean,
    onSettings: () -> Unit,
    content: @Composable () -> Unit,
) {
    Spacer(Modifier.height(Space.step10))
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

/**
 * What is playing, as the top of the page. On a wide window the cover sits at the right end of the
 * washed band; on a phone the cover is the band, edge to edge, fading into the page.
 */
@Composable
private fun PhoneHero(
    track: Track,
    isPlaying: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    val chrome = LocalChrome.current
    Box(
        contentAlignment = Alignment.BottomStart,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f),
    ) {
        Artwork(
            url = track.artworkUrl,
            shape = RectangleShape,
            measure = true,
            decodeSize = 420.dp,
            iconSize = 48.dp,
            modifier = Modifier.fillMaxSize(),
        )
        Spacer(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to ValenColors.Background.copy(alpha = 0.35f),
                        0.26f to Color.Transparent,
                        0.52f to ValenColors.Background.copy(alpha = 0.62f),
                        0.78f to ValenColors.Background.copy(alpha = 0.90f),
                        1f to ValenColors.Background,
                    ),
                ),
        )
        Column(modifier = Modifier.padding(horizontal = chrome.gutter)) {
            HeroWords(track = track, isPlaying = isPlaying, wide = false)
            Spacer(Modifier.height(Space.step4))
            HeroActions(isPlaying = isPlaying, onToggle = onToggle, onOpen = onOpen)
            Spacer(Modifier.height(Space.step6))
        }
    }
}

@Composable
private fun WideHero(
    track: Track,
    back: Boolean,
    isPlaying: Boolean,
    rail: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    val cover = if (rail) HeroCover else HeroCoverWide
    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = Space.step8),
        ) {
            HeroWords(track = track, isPlaying = isPlaying, wide = true)
            Spacer(Modifier.height(Space.step6))
            HeroActions(isPlaying = isPlaying, onToggle = onToggle, onOpen = onOpen)
        }
        val coverSource = rememberInteraction()
        val spot = LocalRepaintSpot.current
        Posters(
            item = track,
            key = { it.key },
            same = { a, b -> a.artworkUrl != null && a.artworkUrl == b.artworkUrl },
            back = back,
            modifier = Modifier
                .size(cover)
                .then(if (spot != null) Modifier.repaintFrom(spot) else Modifier)
                .tilt()
                .hoverLift(coverSource),
        ) { shown, entry, onReady ->
            Artwork(
                url = shown.artworkUrl,
                shape = Radii.artworkShape,
                contentDescription = null,
                measure = shown.key == track.key,
                animate = entry == PosterEntry.First,
                decodeSize = cover,
                onReady = onReady,
                iconSize = 48.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .pasted(seed = shown.key.hashCode(), source = coverSource)
                    .taped(shown.key, already = entry == PosterEntry.Returned)
                    .tap(onClick = onOpen, shape = Radii.artworkShape, source = coverSource),
            )
        }
    }
}

private val HeroCover = 248.dp
private val HeroCoverWide = 288.dp

/** "Playing from Spotify": the lead-in dimmed, the service in full white, then the song. */
@Composable
private fun HeroWords(track: Track, isPlaying: Boolean, wide: Boolean) {
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = ValenColors.Text2)) {
                append(if (isPlaying) "Playing from " else "Paused on ")
            }
            append(track.provider.label)
        },
        style = MaterialTheme.typography.titleMedium,
        color = ValenColors.Text,
        maxLines = 1,
    )
    Spacer(Modifier.height(if (wide) Space.step2 else Space.step1))
    KineticText(
        text = track.title,
        style = if (wide) TrackType.display else TrackType.title,
        color = ValenColors.Text,
        maxLines = 2,
    )
    Spacer(Modifier.height(if (wide) Space.step2 else Space.step1))
    Text(
        text = track.artist,
        style = MaterialTheme.typography.titleLarge,
        color = ValenColors.Text2,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun HeroActions(isPlaying: Boolean, onToggle: () -> Unit, onOpen: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.step2)) {
        PrimaryButton(
            label = if (isPlaying) "Pause" else "Play",
            icon = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            onClick = onToggle,
        )
        QuietButton(label = "Open player", onClick = onOpen)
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

/** Home needs song and transport changes, never the position/volume polling clock. */
internal fun kotlinx.coroutines.flow.Flow<app.valen.core.PlayerSnapshot?>.homePlayerUpdates() =
    map { it?.let { player -> player.track to player.isPlaying } }.distinctUntilChanged()
