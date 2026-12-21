/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.ui.platform.LocalFocusManager
import app.valen.core.RepeatMode
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.core.EffectSupport
import app.valen.core.ImportResult
import app.valen.core.NavigationStyle
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlaylistRef
import app.valen.core.ProviderId
import app.valen.core.SessionState
import app.valen.core.StageChromeMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import app.valen.core.PlaylistManager
import app.valen.ui.artwork.ArtworkPalette
import app.valen.ui.artwork.LocalPlayingTones
import app.valen.ui.components.rememberPosition
import app.valen.ui.util.systemReducedMotion
import app.valen.ui.components.Backdrop
import app.valen.ui.components.LocalBackdrop
import app.valen.ui.components.LocalPageEntrance
import app.valen.ui.components.backdropSource
import app.valen.ui.components.arrivalFor
import app.valen.ui.components.drawArrival
import app.valen.ui.components.arriving
import app.valen.ui.components.Reach
import app.valen.ui.components.noteReach
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.geometry.Offset
import app.valen.ui.components.rememberPageEntrance
import app.valen.ui.components.rememberPageValue
import app.valen.ui.components.wallGrain
import app.valen.ui.components.BottomIsland
import app.valen.ui.components.FullScreenSheet
import app.valen.ui.components.NoticeToast
import app.valen.ui.components.PlayerBar
import app.valen.ui.components.PlayModes
import app.valen.ui.components.PageMemory
import app.valen.ui.components.SidebarPlaylist
import app.valen.ui.menu.LocalSongMenu
import app.valen.ui.menu.LocalPlaylistMenu
import app.valen.ui.menu.LocalProviderPicker
import app.valen.ui.menu.PlaylistMenuHost
import app.valen.ui.menu.PlaylistMenuState
import app.valen.ui.menu.PlaylistTarget
import app.valen.ui.menu.ProviderPickerHost
import app.valen.ui.menu.ProviderPickerState
import app.valen.ui.artist.Browser
import app.valen.ui.artist.BrowsePage
import app.valen.ui.artist.BrowseScreen
import app.valen.ui.artist.LocalBrowser
import app.valen.ui.menu.SongMenuHost
import app.valen.ui.sound.SoundScreen
import app.valen.ui.menu.SongMenuState
import app.valen.ui.components.LocalPageMemory
import app.valen.ui.components.Sidebar
import app.valen.ui.nav.CrateState
import app.valen.ui.nav.MinimalStagePill
import app.valen.ui.nav.QuickListsPopout
import app.valen.ui.nav.StudioFrameChrome
import app.valen.ui.nav.TopBarChrome
import app.valen.ui.nav.UnifiedDockChrome
import app.valen.ui.nav.WideNavModel
import app.valen.ui.screens.HomeScreen
import app.valen.ui.screens.NowPlayingScreen
import app.valen.ui.screens.PlaylistImportScreen
import app.valen.ui.screens.PlaylistsScreen
import app.valen.ui.screens.QueueScreen
import app.valen.ui.screens.SearchScreen
import app.valen.ui.screens.SearchState
import app.valen.ui.screens.SettingsScreen
import app.valen.ui.profile.ProfileScreen
import app.valen.ui.welcome.WelcomeFlow
import app.valen.ui.recap.LocalRecap
import app.valen.ui.recap.RecapState
import app.valen.ui.recap.WeekStoryHost
import app.valen.ui.smart.MixScreen
import app.valen.ui.screens.HomeFeed
import app.valen.ui.screens.AboutScreen
import app.valen.ui.screens.LocalHomeFeed
import app.valen.ui.theme.Chrome
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.ValenTheme
import app.valen.ui.theme.Tonal
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.SideEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The scope every screen sends its playback commands on. It is remembered once, at the root, which
 * never leaves the composition, so a command started from a screen that is then navigated away
 * from still completes. A scope remembered inside a screen would be cancelled with it, and one
 * used after it left throws inside the composition and freezes the window.
 */
val LocalAppScope = staticCompositionLocalOf<CoroutineScope> { error("ValenApp provides the app scope") }
val LocalWallVisible = androidx.compose.runtime.compositionLocalOf { true }

/**
 * Where the app is. A place ([base]) is one of the screens the navigation lists; the stage and the
 * queue open over a place and close back to it. The same state serves every width: on a phone the
 * things in [over] are sheets, on a wide window the top one is simply the screen shown.
 *
 * It lives above the width switch, so resizing a window across a breakpoint keeps you where you were.
 */
private data class NavSnapshot(val base: Route, val over: List<Route>)

@Stable
private class Nav(start: Route) {
    var base by mutableStateOf(if (start in Places) start else Route.Home)
        private set
    var over by mutableStateOf(if (start in Places) emptyList() else listOf(start))
        private set

    private var backStack by mutableStateOf<List<NavSnapshot>>(emptyList())
    private var forwardStack by mutableStateOf<List<NavSnapshot>>(emptyList())

    val top: Route get() = over.lastOrNull() ?: base
    val canGoBack: Boolean get() = backStack.isNotEmpty()
    val canGoForward: Boolean get() = forwardStack.isNotEmpty()

    private fun pushHistory() {
        val current = NavSnapshot(base, over)
        backStack = (backStack + current).takeLast(MaxHistory)
        forwardStack = emptyList()
    }

    fun open(route: Route) {
        if (route == top && (route !in Places || over.isEmpty())) return
        pushHistory()
        if (route in Places) {
            base = route
            over = emptyList()
        } else if (top != route) {
            over = (over - route) + route
        }
    }

    fun close(route: Route) {
        if (route !in over) return
        pushHistory()
        over = over - route
    }

    fun goBack(): Boolean {
        val prev = backStack.lastOrNull() ?: return false
        forwardStack = (forwardStack + NavSnapshot(base, over)).takeLast(MaxHistory)
        backStack = backStack.dropLast(1)
        base = prev.base
        over = prev.over
        return true
    }

    fun goForward(): Boolean {
        val next = forwardStack.lastOrNull() ?: return false
        backStack = (backStack + NavSnapshot(base, over)).takeLast(MaxHistory)
        forwardStack = forwardStack.dropLast(1)
        base = next.base
        over = next.over
        return true
    }

    companion object {
        private const val MaxHistory = 40
        val Places = setOf(Route.Home, Route.Search, Route.Playlists, Route.Settings, Route.Profile, Route.About)
    }
}

/**
 * The app. Responsive by width, not by platform: a floating side panel and player dock on wide
 * windows, an icon rail in the middle, and a floating tab bar with two sheets on a phone.
 */
@Composable
fun ValenApp(
    coordinator: PlaybackCoordinator,
    /** The playlists Valen keeps; the one library both platforms hand in. */
    playlists: PlaylistManager,
    startRoute: String? = null,
    /** Text the search field starts with; the development `--query` flag. */
    startQuery: String? = null,
    /** The song menu's state; the screenshot run passes its own to open the menu. */
    songMenu: SongMenuState = remember { SongMenuState() },
    /** The playlist context menu's state. */
    playlistMenu: PlaylistMenuState = remember { PlaylistMenuState() },
    /** Where each page was left; the screenshot run passes its own to open a playlist. */
    pageMemory: PageMemory = remember { PageMemory() },
    /** "Your week"; the screenshot run passes its own to open it. */
    recap: RecapState = remember { RecapState() },
    /** The window's keyboard, where there is one to speak of: the desktop hands its window's keys in. */
    keys: KeyShortcuts? = null,
    /** Post-update "What's new" showcase state; can be opened manually from Settings or captures. */
    whatsNew: app.valen.ui.update.WhatsNewState = remember { app.valen.ui.update.WhatsNewState() },
    /** Suppresses automatic post-update "What's new" modal (used by normal screenshot captures). */
    suppressWhatsNew: Boolean = false,
) {
    ValenTheme(reducedMotion = systemReducedMotion()) {
        val scope = rememberCoroutineScope()
        val nav = remember(startRoute) { Nav(Route.from(startRoute)) }
        val search = remember(startQuery) { SearchState(startQuery.orEmpty()) }
        val playingArtFlow = remember(coordinator) {
            coordinator.nowPlaying.map { it?.track?.artworkUrl }.distinctUntilChanged()
        }
        val playingArt by playingArtFlow.collectAsState(coordinator.nowPlaying.value?.track?.artworkUrl)
        val rootSettingsFlow = remember(coordinator) {
            coordinator.settings.map {
                Triple(it.coverColour to it.colorPreset, it.onboarded, it.motionSpeed to it.elementBlur)
            }.distinctUntilChanged()
        }
        val rootSettings by rootSettingsFlow.collectAsState(
            coordinator.settings.value.let {
                Triple(it.coverColour to it.colorPreset, it.onboarded, it.motionSpeed to it.elementBlur)
            },
        )
        val followCover = rootSettings.first.first
        val colorPreset = rootSettings.first.second
        val onboarded = rootSettings.second
        val motionSpeed = rootSettings.third.first
        val elementBlur = rootSettings.third.second
        // Set before anything reads a tone this frame, so the first frame is already right.
        ArtworkPalette.followCover = followCover
        ArtworkPalette.seedColor = androidx.compose.ui.graphics.Color(colorPreset.seedHex)
        val tones = app.valen.ui.artwork.rememberSettledTones(playingArt)
        // The whole app is one colour: preset on black by default, or the playing cover's.
        // AmbientWash pours the colour transition in the draw phase; updating the scheme once per
        // settled cover avoids recomposing the entire app tree 60 times a second.
        val scheme = remember(tones.accent, followCover, colorPreset) {
            Tonal.scheme(if (followCover) tones.accent else androidx.compose.ui.graphics.Color(colorPreset.seedHex), black = !followCover)
        }
        ValenColors.scheme = scheme
        val homeFeed = remember { HomeFeed() }
        // The catalogue's pages (artists, releases, playlists of a service), opened from anywhere.
        val browser = remember(nav) {
            Browser().apply {
                onShow = { nav.open(Route.Artist) }
                onHide = { nav.close(Route.Artist) }
            }
        }
        // Opened on an artist (the development `--route artist --query NAME`): their page.
        LaunchedEffect(Unit) {
            if (Route.from(startRoute) == Route.Artist && !startQuery.isNullOrBlank()) browser.open(BrowsePage.Artist(startQuery.trim()))
        }
        // Another place opened over them takes the pages away: their stack goes with them.
        LaunchedEffect(nav.over) { if (Route.Artist !in nav.over) browser.forget() }
        // The keys page (`?`), and what every key does.
        val keysShown = remember { mutableStateOf(false) }
        val dismissNavOverlay = remember { mutableStateOf<(() -> Boolean)?>(null) }
        val lastSeenVersionFlow = remember(coordinator) {
            coordinator.settings.map { it.lastSeenVersion }.distinctUntilChanged()
        }
        val lastSeenVersion by lastSeenVersionFlow.collectAsState(coordinator.settings.value.lastSeenVersion)
        LaunchedEffect(suppressWhatsNew, onboarded, lastSeenVersion, coordinator.version) {
            if (!suppressWhatsNew && onboarded && app.valen.ui.update.WhatsNewRelease.shouldAutoShow(coordinator.version, lastSeenVersion)) {
                whatsNew.show()
            }
        }

        // Before the app scope is provided below: it is handed in rather than read.
        val spotifyKillSheet = remember { app.valen.ui.components.SpotifyKillSheetState() }
        val openKillOnStart = pageMemory.value("spotify.killSheetOpen", false).value
        LaunchedEffect(openKillOnStart) {
            if (openKillOnStart) spotifyKillSheet.show()
        }
        if (keys != null) KeyCommands(keys, coordinator, playlists, nav, search, browser, keysShown, dismissNavOverlay, spotifyKillSheet, scope)
        val focusManager = LocalFocusManager.current
        // Where every page was left (above the width switch, so a resize keeps it too): [pageMemory].
        CompositionLocalProvider(
            LocalAppScope provides scope,
            app.valen.ui.theme.LocalMotionSpeed provides motionSpeed,
            app.valen.ui.theme.LocalElementBlur provides elementBlur,
            LocalPlayingTones provides tones,
            LocalHomeFeed provides homeFeed,
            LocalPageMemory provides pageMemory,
            LocalSongMenu provides songMenu,
            LocalPlaylistMenu provides playlistMenu,
            LocalProviderPicker provides remember { ProviderPickerState() },
            LocalBrowser provides browser,
            LocalRecap provides recap,
            app.valen.ui.update.LocalUpdateSheet provides remember { app.valen.ui.update.UpdateSheetState() },
            app.valen.ui.components.LocalSpotifyKillSheet provides spotifyKillSheet,
            app.valen.ui.update.LocalWhatsNew provides whatsNew,
            app.valen.ui.components.LocalWarm provides remember(coordinator) { { t: app.valen.core.Track -> coordinator.warm(t) } },
            app.valen.ui.components.LocalFlights provides remember { app.valen.ui.components.Flights() },
        ) {
            if (onboarded) {
                app.valen.ui.screens.SyncHomeFeed(coordinator)
                LaunchedEffect(coordinator) {
                    kotlinx.coroutines.delay(1_200L)
                    search.hydrateCategoryArt(coordinator)
                }
            }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ValenColors.Background)
                    .blurOnOutsideClick(focusManager)
                    .noteReach(),
            ) {
                if (onboarded) {
                    when {
                        maxWidth >= Layout.wideFrom -> WideApp(coordinator, playlists, nav, search, rail = false, dismissNavOverlay = dismissNavOverlay)
                        maxWidth >= Layout.railFrom -> WideApp(coordinator, playlists, nav, search, rail = true, dismissNavOverlay = dismissNavOverlay)
                        else -> PhoneApp(coordinator, playlists, nav, search)
                    }
                }
                KeysPage(visible = keysShown.value, onDismiss = { keysShown.value = false })
                // "Your week", over everything (chrome too) while it is told.
                WeekStoryHost(coordinator = coordinator, playlists = playlists)
                // The welcome, once, over everything until it is done; it fades up and away.
                val compactWelcome = maxWidth < Layout.railFrom
                AnimatedVisibility(
                    visible = !onboarded,
                    enter = fadeIn(Motion.fade()),
                    exit = fadeOut(Motion.pour()) + scaleOut(Motion.pour(), targetScale = 1.04f),
                ) {
                    val welcomeBackdrop = remember { Backdrop() }
                    Box(Modifier.fillMaxSize()) {
                        val welcomeChrome = Chrome(
                            compact = compactWelcome,
                            gutter = if (compactWelcome) Layout.phoneGutter else Layout.desktopGutter,
                        )
                        Box(Modifier.fillMaxSize().backdropSource(welcomeBackdrop)) {
                            CompositionLocalProvider(LocalChrome provides welcomeChrome) {
                                WelcomeFlow(coordinator)
                            }
                        }
                        CompositionLocalProvider(LocalBackdrop provides welcomeBackdrop) {
                            app.valen.ui.signin.SignInSheetHost(
                                coordinator = coordinator,
                                compact = compactWelcome,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * What each key does here ([KeyShortcuts], [Shortcut]): the transport and the volume on the
 * keyboard, and every place a key away. A shortcut that changes something you might not be looking
 * at (shuffle, repeat, mute, a like) says so in a notice; the ones you can see happen (seeking, the
 * volume, a place opening) need no word.
 */
@Composable
private fun KeyCommands(
    keys: KeyShortcuts,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    nav: Nav,
    search: SearchState,
    browser: Browser,
    keysShown: MutableState<Boolean>,
    dismissNavOverlay: MutableState<(() -> Boolean)?>,
    spotifyKillSheet: app.valen.ui.components.SpotifyKillSheetState,
    scope: CoroutineScope,
) {
    val focus = LocalFocusManager.current
    val steps = remember(coordinator, scope) { KeySteps(coordinator, scope) }
    DisposableEffect(keys, coordinator, nav, search, browser, steps, focus, dismissNavOverlay, spotifyKillSheet) {
        keys.perform = perform@{ shortcut ->
            val settings = coordinator.settings.value
            // The welcome has the keyboard to itself: it asks for a name.
            if (!settings.onboarded) return@perform false
            val track = coordinator.nowPlaying.value?.track
            when (shortcut) {
                Shortcut.Back -> when {
                    // Esc in a field lets go of it, so the next key plays rather than types.
                    Typing.active -> focus.clearFocus()
                    spotifyKillSheet.open -> spotifyKillSheet.close()
                    dismissNavOverlay.value?.invoke() == true -> Unit
                    keysShown.value -> keysShown.value = false
                    nav.over.isEmpty() && nav.base == Route.Search && search.selectedCategory != null -> {
                        search.selectedCategory = null
                    }
                    else -> when (val top = nav.over.lastOrNull()) {
                        null -> return@perform false
                        // The catalogue's pages go back one page at a time before they close.
                        Route.Artist -> browser.back()
                        else -> nav.close(top)
                    }
                }
                Shortcut.Help -> keysShown.value = !keysShown.value
                Shortcut.PlayPause -> scope.launch { coordinator.toggle() }
                Shortcut.Next -> scope.launch { coordinator.next() }
                Shortcut.Previous -> scope.launch { coordinator.previous() }
                Shortcut.SeekForward -> return@perform steps.seekBy(KeySteps.SeekStepMs)
                Shortcut.SeekBack -> return@perform steps.seekBy(-KeySteps.SeekStepMs)
                Shortcut.VolumeUp -> steps.volumeBy(KeySteps.VolumeStep)
                Shortcut.VolumeDown -> steps.volumeBy(-KeySteps.VolumeStep)
                Shortcut.Mute -> coordinator.confirm(if (steps.mute()) "Muted" else "Unmuted")
                Shortcut.Like -> {
                    val song = track ?: return@perform false
                    scope.launch {
                        val liked = playlists.library.toggleLiked(song)
                        coordinator.confirm(if (liked) "Added to Liked songs" else "Removed from Liked songs")
                    }
                }
                Shortcut.Shuffle -> {
                    val on = !settings.shuffle
                    coordinator.setShuffle(on)
                    coordinator.confirm(if (on) "Shuffle on" else "Shuffle off")
                }
                Shortcut.Repeat -> {
                    coordinator.cycleRepeat()
                    coordinator.confirm(
                        when (coordinator.settings.value.repeat) {
                            RepeatMode.OFF -> "Repeat off"
                            RepeatMode.ALL -> "Repeat all"
                            RepeatMode.ONE -> "Repeat one"
                        },
                    )
                }
                Shortcut.Search -> {
                    nav.open(Route.Search)
                    search.focusAsk++
                }
                Shortcut.Stage -> when {
                    nav.top == Route.NowPlaying -> nav.close(Route.NowPlaying)
                    track != null -> nav.open(Route.NowPlaying)
                    else -> return@perform false
                }
                Shortcut.Queue -> if (nav.top == Route.Queue) nav.close(Route.Queue) else nav.open(Route.Queue)
                Shortcut.Lyrics -> coordinator.setLyricsShown(!coordinator.settings.value.lyrics)
                Shortcut.Sound -> if (nav.top == Route.Sound) nav.close(Route.Sound) else nav.open(Route.Sound)
                Shortcut.Playlists -> nav.open(Route.Playlists)
                Shortcut.TabHome -> nav.open(Route.Home)
                Shortcut.TabSearch -> {
                    nav.open(Route.Search)
                    search.focusAsk++
                }
                Shortcut.TabPlaylists -> nav.open(Route.Playlists)
            }
            true
        }
        onDispose { keys.perform = null }
    }
}

private data class WideSettings(
    val profileName: String,
    val avatar: String?,
    val privateMode: Boolean,
    val volume: Float,
    val lyrics: Boolean,
    val shuffle: Boolean,
    val repeat: RepeatMode,
)

private fun app.valen.core.AppSettings.wideSlice() = WideSettings(
    profileName = profileName,
    avatar = avatar,
    privateMode = privateMode,
    volume = volume,
    lyrics = lyrics,
    shuffle = shuffle,
    repeat = repeat,
)

private data class WideChromeSettings(
    val profileName: String,
    val avatar: String?,
    val privateMode: Boolean,
    val navigationStyle: NavigationStyle,
    val stageChromeMode: StageChromeMode,
    val navShowQuickSearch: Boolean,
    val navShowPlaylists: Boolean,
)

private fun app.valen.core.AppSettings.wideChromeSlice() = WideChromeSettings(
    profileName = profileName,
    avatar = avatar,
    privateMode = privateMode,
    navigationStyle = navigationStyle,
    stageChromeMode = stageChromeMode,
    navShowQuickSearch = navShowQuickSearch,
    navShowPlaylists = navShowPlaylists,
)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun WideApp(
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    nav: Nav,
    search: SearchState,
    rail: Boolean,
    dismissNavOverlay: MutableState<(() -> Boolean)?>,
) {
    val scope = LocalAppScope.current
    val browser = LocalBrowser.current
    val hasTrack by remember(coordinator) {
        coordinator.nowPlaying.map { it?.track != null }.distinctUntilChanged()
    }.collectAsState(coordinator.nowPlaying.value?.track != null)
    val chromeSettingsFlow = remember(coordinator) {
        coordinator.settings.map { it.wideChromeSlice() }.distinctUntilChanged()
    }
    val chromeSettings by chromeSettingsFlow.collectAsState(coordinator.settings.value.wideChromeSlice())
    val route = nav.top
    val style = chromeSettings.navigationStyle
    val stageChromeMode = chromeSettings.stageChromeMode
    val onStage = route == Route.NowPlaying

    // Hoisted navigation overlay states (always siblings under LocalBackdrop, never nested glass).
    val crate = remember { CrateState() }
    val openQuickListsOnStart by rememberPageValue("nav.quickListsOpen", false)
    var stagePeekRevealed by remember { mutableStateOf(false) }

    // Dismiss popovers cleanly whenever switching styles or entering Now Playing.
    LaunchedEffect(style, onStage, openQuickListsOnStart) {
        stagePeekRevealed = false
        if (openQuickListsOnStart && style == NavigationStyle.UNIFIED_DOCK && !onStage) {
            crate.open = true
        } else {
            crate.dismiss()
        }
    }

    DisposableEffect(dismissNavOverlay, crate) {
        dismissNavOverlay.value = {
            if (crate.open) {
                crate.dismiss()
                true
            } else {
                false
            }
        }
        onDispose { dismissNavOverlay.value = null }
    }

    // Playlist collection hoisted once so every navigation variation shares the same live list.
    val saved by playlists.library.playlists.collectAsState()
    val sessions by coordinator.sessions.collectAsState()
    val accounts by playlists.accounts.collectAsState()
    val reviveTick by coordinator.reviveTick.collectAsState()
    val connected = remember(sessions) {
        sessions.filterValues { it is SessionState.Connected }.keys
    }
    LaunchedEffect(connected) {
        scope.launch { playlists.loadAccounts(connected) }
    }
    LaunchedEffect(reviveTick) {
        if (reviveTick > 0) scope.launch { playlists.loadAccounts(connected, force = true) }
    }
    val savedKeys = remember(saved) { saved.mapNotNullTo(HashSet()) { it.source?.key } }
    val accountRefs = remember(accounts, connected, savedKeys) {
        ProviderId.services
            .filter { it in connected }
            .flatMap { accounts[it]?.playlists.orEmpty() }
            .filterNot { it.sourceKey in savedKeys }
    }
    val navPlaylists = remember(saved, accountRefs) {
        saved.map { SidebarPlaylist.Saved(it) } + accountRefs.map { SidebarPlaylist.Account(it) }
    }
    var openId by rememberPageValue<String?>("playlists.open", null)
    var openRef by rememberPageValue<PlaylistRef?>("playlists.openRef", null)
    var creatingPlaylist by rememberPageValue("playlists.creating", false)
    val activePlaylistKey = if (route == Route.Playlists) {
        openId?.let { "saved:$it" } ?: openRef?.let { ref ->
            saved.firstOrNull { it.source?.key == ref.sourceKey }?.let { "saved:${it.id}" }
                ?: "account:${ref.sourceKey}"
        }
    } else {
        null
    }

    val navModel = WideNavModel(
        current = route,
        playlists = navPlaylists,
        activePlaylistKey = activePlaylistKey,
        profileName = chromeSettings.profileName,
        avatar = chromeSettings.avatar,
        privateMode = chromeSettings.privateMode,
        canGoBack = (route == Route.Artist && browser.stack.size > 1) || nav.canGoBack,
        canGoForward = nav.canGoForward,
        showQuickSearch = chromeSettings.navShowQuickSearch,
        showPlaylists = true,
        compactWidth = rail,
        onNavigate = { target ->
            crate.dismiss()
            if (target == Route.Playlists && route == Route.Playlists) {
                openId = null
                openRef = null
            } else {
                nav.open(target)
            }
        },
        onOpenPlaylist = { item ->
            crate.dismiss()
            when (item) {
                is SidebarPlaylist.Saved -> {
                    openId = item.playlist.id
                    openRef = null
                    nav.open(Route.Playlists)
                }
                is SidebarPlaylist.Account -> {
                    openId = null
                    openRef = item.ref
                    nav.open(Route.Playlists)
                }
            }
        },
        onPlayPlaylist = { item ->
            scope.launch {
                val tracks = when (item) {
                    is SidebarPlaylist.Saved -> item.playlist.tracks
                    is SidebarPlaylist.Account -> (playlists.openAccountPlaylist(item.ref) as? ImportResult.Imported)?.playlist?.tracks.orEmpty()
                }
                val playable = tracks.filter { playlists.canPlay(it) }.ifEmpty { tracks }
                val first = playable.firstOrNull() ?: return@launch
                coordinator.play(first, playable, from = item.title)
            }
        },
        onCreatePlaylist = {
            openId = null
            openRef = null
            creatingPlaylist = true
            nav.open(Route.Playlists)
        },
        onBack = {
            if (route == Route.Artist && browser.stack.size > 1) browser.back()
            else nav.goBack()
        },
        onForward = { nav.goForward() },
        onPrivateMode = coordinator::setPrivateMode,
        onOpenSearchWithQuery = { q ->
            search.query = q
            nav.open(Route.Search)
        },
    )

    // The stage carries its own transport; a player dock under it would only repeat it.
    // Unified Dock keeps its compact nav capsule mounted on Now Playing so it glides smoothly to center.
    val docked = hasTrack && !onStage
    val stageHidden = onStage && stageChromeMode != StageChromeMode.ALWAYS
    val stageMinimal = onStage && stageChromeMode == StageChromeMode.MINIMAL
    val stagePeek = onStage && stageChromeMode == StageChromeMode.PEEK
    val topBarExpanded = style == NavigationStyle.TOP_BAR && onStage && !stageHidden

    val gutter = if (rail) Layout.railGutter else Layout.desktopGutter
    val effectiveStart = when {
        stageHidden -> 0.dp
        style == NavigationStyle.SIDEBAR -> Layout.chromeInset + (if (rail) Layout.railWidth else Layout.sidebarWidth)
        style == NavigationStyle.STUDIO_FRAME -> Layout.chromeInset + Layout.railWidth
        else -> 0.dp
    }
    val effectiveTop = when {
        stageHidden -> 0.dp
        topBarExpanded -> Layout.topBarHeight
        style == NavigationStyle.TOP_BAR -> Layout.chromeInset + Layout.topBarHeight
        style == NavigationStyle.STUDIO_FRAME -> Layout.chromeInset + Layout.studioRibbonHeight
        else -> 0.dp
    }
    val effectiveBottom = when {
        style == NavigationStyle.UNIFIED_DOCK && !stageHidden -> Layout.dockHeight + Space.step4
        docked -> Layout.dockHeight + Space.step4
        else -> 0.dp
    }
    val chrome = Chrome(
        start = effectiveStart,
        top = effectiveTop,
        bottom = effectiveBottom,
        gutter = gutter,
        compact = false,
        rail = rail,
    )

    val backdrop = remember { Backdrop() }
    CompositionLocalProvider(LocalChrome provides chrome) {
    Box(modifier = Modifier.fillMaxSize()) {
        Wall(backdrop) {
            Pages(route) { shown ->
                Screen(
                    route = shown,
                    coordinator = coordinator,
                    playlists = playlists,
                    search = search,
                    onRoute = nav::open,
                    // The stage and the import close back to where you were. When Top Bar expands across
                    // Now Playing it carries the close chevron itself so there is never a duplicate.
                    onClose = if ((shown == Route.NowPlaying && !topBarExpanded) || shown == Route.Import || shown == Route.Mix || shown == Route.Sound) {
                        ({ nav.close(shown) })
                    } else {
                        null
                    },
                    onBack = null,
                )
            }

            Lowlight(
                visible = effectiveBottom > 0.dp,
                height = if (docked) Layout.dockHeight + Space.step12 else Layout.dockHeight + Space.step4,
            )
        }

        CompositionLocalProvider(LocalBackdrop provides backdrop) {
        // Stage Peek hover zones (only when on NowPlaying with StageChromeMode.PEEK).
        if (stagePeek) {
            if (style == NavigationStyle.SIDEBAR || style == NavigationStyle.STUDIO_FRAME) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .width(18.dp)
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val e = awaitPointerEvent(PointerEventPass.Initial)
                                    if (e.type == PointerEventType.Enter) stagePeekRevealed = true
                                }
                            }
                        },
                )
            }
            if (style == NavigationStyle.TOP_BAR || style == NavigationStyle.STUDIO_FRAME) {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(18.dp)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val e = awaitPointerEvent(PointerEventPass.Initial)
                                    if (e.type == PointerEventType.Enter) stagePeekRevealed = true
                                }
                            }
                        },
                )
            }
        }

        val showMainNav = !stageMinimal && (!stagePeek || stagePeekRevealed)
        val peekWrapModifier = if (stagePeek) {
            Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.type == PointerEventType.Exit) stagePeekRevealed = false
                    }
                }
            }
        } else {
            Modifier
        }

        when (style) {
            NavigationStyle.SIDEBAR -> {
                AnimatedVisibility(
                    visible = showMainNav,
                    enter = fadeIn(Motion.fade()) + slideInHorizontally(Motion.liquid()) { -it },
                    exit = fadeOut(Motion.fade()) + slideOutHorizontally(Motion.standard()) { -it },
                    modifier = Modifier.align(Alignment.CenterStart).then(peekWrapModifier),
                ) {
                    Sidebar(
                        current = route,
                        onNavigate = navModel.onNavigate,
                        profileName = chromeSettings.profileName,
                        avatar = chromeSettings.avatar,
                        privateMode = chromeSettings.privateMode,
                        onPrivateMode = coordinator::setPrivateMode,
                        playlists = navPlaylists,
                        activePlaylistKey = activePlaylistKey,
                        onOpenPlaylist = navModel.onOpenPlaylist,
                        condensed = rail,
                        modifier = Modifier.padding(
                            start = Layout.chromeInset,
                            top = Layout.chromeInset,
                            bottom = Layout.chromeInset,
                        ),
                    )
                }

                Rising(
                    visible = docked,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = chrome.start + gutter, end = gutter, bottom = Space.step4),
                ) {
                    WidePlayerDock(
                        coordinator = coordinator,
                        playlists = playlists,
                        route = route,
                        nav = nav,
                    )
                }
            }

            NavigationStyle.TOP_BAR -> {
                AnimatedVisibility(
                    visible = showMainNav,
                    enter = fadeIn(Motion.fade()) + slideInVertically(Motion.liquid()) { -it },
                    exit = fadeOut(Motion.fade()) + slideOutVertically(Motion.standard()) { -it },
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().then(peekWrapModifier),
                ) {
                    TopBarChrome(
                        model = navModel,
                        expanded = topBarExpanded,
                        onCloseStage = { nav.close(Route.NowPlaying) },
                    )
                }

                Rising(
                    visible = docked,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = gutter, vertical = Space.step4),
                ) {
                    WidePlayerDock(
                        coordinator = coordinator,
                        playlists = playlists,
                        route = route,
                        nav = nav,
                    )
                }
            }

            NavigationStyle.STUDIO_FRAME -> {
                AnimatedVisibility(
                    visible = showMainNav,
                    enter = fadeIn(Motion.fade()),
                    exit = fadeOut(Motion.fade()),
                    modifier = Modifier.fillMaxSize().then(peekWrapModifier),
                ) {
                    StudioFrameChrome(
                        model = navModel,
                    )
                }

                Rising(
                    visible = docked,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = chrome.start + gutter, end = gutter, bottom = Space.step4),
                ) {
                    WidePlayerDock(
                        coordinator = coordinator,
                        playlists = playlists,
                        route = route,
                        nav = nav,
                    )
                }
            }

            NavigationStyle.UNIFIED_DOCK -> {
                AnimatedVisibility(
                    visible = showMainNav,
                    enter = fadeIn(Motion.fade()) + slideInVertically(Motion.liquid()) { it },
                    exit = fadeOut(Motion.fade()) + slideOutVertically(Motion.standard()) { it },
                    modifier = Modifier.align(Alignment.BottomCenter).then(peekWrapModifier),
                ) {
                    UnifiedDockChrome(
                        model = navModel,
                        crate = crate,
                        docked = docked,
                        onStage = onStage,
                        playerContent = {
                            WidePlayerDock(
                                coordinator = coordinator,
                                playlists = playlists,
                                route = route,
                                nav = nav,
                            )
                        },
                    )
                }
            }
        }

        if (stageMinimal) {
            MinimalStagePill(
                model = navModel,
                onOpenCrate = if (style == NavigationStyle.UNIFIED_DOCK) {
                    { crate.toggle() }
                } else {
                    null
                },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = chrome.gutter + Space.step10, top = Space.step2),
            )
        }

        // Sibling overlays under LocalBackdrop so glass never stacks inside glass.
        if (style == NavigationStyle.UNIFIED_DOCK) {
            QuickListsPopout(
                state = crate,
                model = navModel,
            )
        }

        SongMenuHost(
            coordinator = coordinator,
            playlists = playlists,
            onSound = { nav.open(Route.Sound) },
            compact = false,
            start = chrome.start,
            bottom = chrome.bottom,
            modifier = Modifier.fillMaxSize(),
        )
        AppPlaylistMenuHost(
            coordinator = coordinator,
            playlists = playlists,
            nav = nav,
            compact = false,
            start = chrome.start,
            bottom = chrome.bottom,
            modifier = Modifier.fillMaxSize(),
        )
        ProviderPickerHost(
            compact = false,
            start = chrome.start,
            bottom = chrome.bottom,
            modifier = Modifier.fillMaxSize(),
        )

        // A new release: by itself once it is ready, or from Settings → About.
        app.valen.ui.update.UpdateSheetHost(
            coordinator = coordinator,
            compact = false,
            start = chrome.start,
            bottom = chrome.bottom,
            modifier = Modifier.fillMaxSize(),
        )
        app.valen.ui.update.WhatsNewHost(
            coordinator = coordinator,
            compact = false,
            modifier = Modifier.fillMaxSize(),
        )

        app.valen.ui.signin.SignInSheetHost(
            coordinator = coordinator,
            compact = false,
            start = chrome.start,
            bottom = chrome.bottom,
            modifier = Modifier.fillMaxSize(),
        )
        app.valen.ui.components.SpotifyKillSheetHost(
            coordinator = coordinator,
            compact = false,
            start = chrome.start,
            bottom = chrome.bottom,
            modifier = Modifier.fillMaxSize(),
        )

        NoticeBanner(
            coordinator = coordinator,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(start = chrome.start + gutter, end = gutter, top = chrome.top + Space.step4),
        )
        // Songs added to the queue, flying into the dock.
        app.valen.ui.components.FlightHost(app.valen.ui.components.LocalFlights.current)
        }
    }
    }
}

@Composable
private fun WidePlayerDock(
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    route: Route,
    nav: Nav,
) {
    val scope = LocalAppScope.current
    val snapshot by coordinator.nowPlaying.collectAsState()
    val position = rememberPosition(coordinator)
    val settings by remember(coordinator) {
        coordinator.settings.map { it.wideSlice() }.distinctUntilChanged()
    }.collectAsState(coordinator.settings.value.wideSlice())
    val queueSize = remember(coordinator) { coordinator.queue.map { it.size }.distinctUntilChanged() }
        .collectAsState(coordinator.queue.value.size)
    val shown = rememberLast(snapshot?.track) ?: return
    val liked by remember(playlists, shown.key) {
        playlists.library.playlists.map { list ->
            list.firstOrNull { it.isLiked }?.tracks?.any { it.key == shown.key } == true
        }.distinctUntilChanged()
    }.collectAsState(playlists.library.playlists.value.firstOrNull { it.isLiked }?.tracks?.any { it.key == shown.key } == true)
    val sound by coordinator.sound.collectAsState()
    val soundSupported = coordinator.effectSupport(shown) !is EffectSupport.None
    val soundActive = soundSupported && sound.on && !sound.isFlat
    PlayerBar(
        track = shown,
        isPlaying = snapshot?.isPlaying == true,
        isBuffering = snapshot?.isBuffering == true,
        canSkipPrevious = snapshot?.canSkip != false,
        canSkipNext = snapshot?.canSkip != false,
        positionMs = { position.value },
        durationMs = snapshot?.durationMs ?: shown.durationMs,
        volume = settings.volume,
        tones = ArtworkPalette.tones(shown.artworkUrl),
        onOpen = { nav.open(Route.NowPlaying) },
        onPrevious = { scope.launch { coordinator.previous() } },
        onToggle = { scope.launch { coordinator.toggle() } },
        onNext = { scope.launch { coordinator.next() } },
        onSeek = { pos -> scope.launch { coordinator.seek(pos) } },
        onVolume = { value -> scope.launch { coordinator.setVolume(value) } },
        onQueue = { nav.open(Route.Queue) },
        queueSize = { queueSize.value },
        liked = liked,
        onToggleLike = { scope.launch { playlists.library.toggleLiked(shown) } },
        lyricsOn = settings.lyrics,
        onLyrics = { coordinator.setLyricsShown(true); nav.open(Route.NowPlaying) },
        soundActive = soundActive,
        soundSupported = soundSupported,
        onSound = { if (route == Route.Sound) nav.close(Route.Sound) else nav.open(Route.Sound) },
        modes = PlayModes(
            shuffle = settings.shuffle,
            repeat = settings.repeat,
            onShuffle = { coordinator.setShuffle(!settings.shuffle) },
            onRepeat = { coordinator.cycleRepeat() },
        ),
    )
}

@Composable
private fun NoticeBanner(coordinator: PlaybackCoordinator, modifier: Modifier = Modifier) {
    val notice by coordinator.notice.collectAsState()
    val confirmation by coordinator.noticeIsConfirmation.collectAsState()
    Notice(
        message = notice,
        confirmation = confirmation,
        onDismiss = { coordinator.clearNotice() },
        modifier = modifier,
    )
}

@Composable
private fun PhoneApp(
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    nav: Nav,
    search: SearchState,
) {
    val hasTrack by remember(coordinator) {
        coordinator.nowPlaying.map { it?.track != null }.distinctUntilChanged()
    }.collectAsState(coordinator.nowPlaying.value?.track != null)

    val bars = Layout.bottomNavHeight + Layout.chromeInset +
        (if (hasTrack) Layout.islandPlayerHeight + Layout.islandSeamHeight else 0.dp)
    val page = Chrome(start = 0.dp, bottom = bars, gutter = Layout.phoneGutter, compact = true)
    val backdrop = remember { Backdrop() }
    val sheet = Chrome(start = 0.dp, bottom = 0.dp, gutter = Layout.phoneGutter, compact = true)

    // The catalogue's pages (an artist, a release, a service's playlist) are a page of the wall on
    // a phone, like a place: the mini player and the tab bar float over them as over Home, so the
    // song stays in reach while you browse. A sheet opened before them (the stage an artist was
    // opened from) steps aside while they show, and comes back when Back closes them; one opened
    // after them (the stage, from the mini player) covers them.
    val browsingAt = nav.over.indexOf(Route.Artist)
    val wallRoute = if (browsingAt >= 0) Route.Artist else nav.base
    fun sheetShown(route: Route): Boolean = nav.over.indexOf(route) > browsingAt
    val wallVisible = nav.over.none { it != Route.Artist && sheetShown(it) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        CompositionLocalProvider(LocalWallVisible provides wallVisible) {
        Wall(backdrop) {
        CompositionLocalProvider(LocalChrome provides page) {
            Pages(wallRoute) { shown ->
                Screen(
                    route = shown,
                    coordinator = coordinator,
                    playlists = playlists,
                    search = search,
                    onRoute = nav::open,
                    onClose = null,
                    onBack = { nav.open(Route.Home) },
                )
            }
        }

        Lowlight(visible = true, height = bars + Space.step16)
        }

        CompositionLocalProvider(LocalBackdrop provides backdrop) {
        PhoneIsland(
            current = nav.top,
            onNavigate = nav::open,
            coordinator = coordinator,
            playlists = playlists,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = Layout.chromeInset)
                .padding(bottom = Layout.chromeInset),
        )

        NoticeBanner(
            coordinator = coordinator,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = Layout.chromeInset, vertical = Space.step2),
        )
        // Songs added to the queue, flying into the mini player.
        app.valen.ui.components.FlightHost(app.valen.ui.components.LocalFlights.current)
        }
        }

        CompositionLocalProvider(LocalChrome provides sheet) {
            FullScreenSheet(
                visible = sheetShown(Route.NowPlaying),
                onDismiss = { nav.close(Route.NowPlaying) },
            ) {
                NowPlayingScreen(
                    coordinator = coordinator,
                    onOpenQueue = { nav.open(Route.Queue) },
                    onBrowse = { nav.open(Route.Search) },
                    onClose = { nav.close(Route.NowPlaying) },
                    playlists = playlists,
                    onSound = { nav.open(Route.Sound) },
                )
            }
            FullScreenSheet(
                visible = sheetShown(Route.Queue),
                onDismiss = { nav.close(Route.Queue) },
            ) {
                QueueScreen(
                    coordinator = coordinator,
                    onBrowse = { nav.open(Route.Search) },
                    onClose = { nav.close(Route.Queue) },
                )
            }
            FullScreenSheet(
                visible = sheetShown(Route.Mix),
                onDismiss = { nav.close(Route.Mix) },
            ) {
                MixScreen(
                    coordinator = coordinator,
                    manager = playlists,
                    onClose = { nav.close(Route.Mix) },
                    onSaved = { nav.close(Route.Mix); nav.open(Route.Playlists) },
                )
            }
            FullScreenSheet(
                visible = sheetShown(Route.Sound),
                onDismiss = { nav.close(Route.Sound) },
            ) {
                SoundScreen(coordinator = coordinator, playlists = playlists, onClose = { nav.close(Route.Sound) })
            }
            FullScreenSheet(
                visible = sheetShown(Route.Import),
                onDismiss = { nav.close(Route.Import) },
            ) {
                PlaylistImportScreen(
                    coordinator = coordinator,
                    manager = playlists,
                    onClose = { nav.close(Route.Import) },
                )
            }
        }

        // Back closes the sheet on top, or returns a place to Home, before it leaves the app.
        val pages = LocalBrowser.current
        SystemBack(enabled = nav.over.isNotEmpty()) {
            // The catalogue's pages go back one page at a time before they close.
            when (val top = nav.over.lastOrNull()) {
                Route.Artist -> pages.back()
                null -> Unit
                else -> nav.close(top)
            }
        }
        SystemBack(enabled = nav.over.isEmpty() && nav.base != Route.Home) { nav.open(Route.Home) }

        // The song menu over everything, sheets included.
        SongMenuHost(coordinator = coordinator, playlists = playlists, onSound = { nav.open(Route.Sound) }, compact = true, modifier = Modifier.fillMaxSize())
        AppPlaylistMenuHost(coordinator = coordinator, playlists = playlists, nav = nav, compact = true, modifier = Modifier.fillMaxSize())
        ProviderPickerHost(compact = true, modifier = Modifier.fillMaxSize())
        app.valen.ui.update.UpdateSheetHost(coordinator = coordinator, compact = true, modifier = Modifier.fillMaxSize())
        app.valen.ui.update.WhatsNewHost(coordinator = coordinator, compact = true, modifier = Modifier.fillMaxSize())
        app.valen.ui.signin.SignInSheetHost(coordinator = coordinator, compact = true, modifier = Modifier.fillMaxSize())
        app.valen.ui.components.SpotifyKillSheetHost(coordinator = coordinator, compact = true, modifier = Modifier.fillMaxSize())
    }
}

/**
 * One screen replacing another in the same place. Each place arrives its own way ([arrivalFor]),
 * a little differently each visit: poured, sprayed, burst, rolled, taped up, unrolled, printed,
 * a shutter rolled up, slapped on, a page turned over, a tube switched on. The old page runs its own
 * arrival backwards and sinks under it; then the new page's rows and cards rise in one after
 * another ([arrive]). Under reduced motion it is a short cross-fade.
 */
@Composable
private fun Pages(route: Route, content: @Composable (Route) -> Unit) {
    val reduced = LocalReducedMotion.current
    val compact = LocalChrome.current.compact
    val pourSpec = if (compact) tween<Float>(Motion.CompactPourMs, easing = Motion.Pour) else Motion.pour()
    var pours by remember { mutableIntStateOf(0) }
    AnimatedContent(
        targetState = route,
        transitionSpec = {
            if (reduced) {
                fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
            } else {
                // The new page shows at once and is revealed by the pour below; the old one waits
                // underneath until the paint has covered it.
                fadeIn(tween(1)) togetherWith
                    (scaleOut(pourSpec, targetScale = Motion.PouredOverScale) +
                        fadeOut(pourSpec, targetAlpha = Motion.PouredOverAlpha))
            }
        },
        modifier = Modifier.fillMaxSize(),
        label = "pages",
    ) { shown ->
        val first = remember { pours == 0 }
        val seed = remember { ++pours }
        // A page that was still arriving when another took its place rewinds the same arrival as it
        // leaves (the same tool, the same curve), so two half-arrived pages never sit painted over
        // one another; one that had settled stays painted under the new paint.
        val arrived = remember { mutableStateOf(false) }
        app.valen.ui.theme.HighRefreshWhile { !arrived.value && !reduced && !first }
        val pourState = transition.animateFloat(
            transitionSpec = { if (reduced) Motion.fade() else pourSpec },
            label = "pour",
        ) { state ->
            when {
                reduced || first -> 1f
                state == EnterExitState.PreEnter -> 0f
                state == EnterExitState.PostExit && !arrived.value -> 0f
                else -> 1f
            }
        }
        // Observed via snapshotFlow instead of reading pourState.value in composition: reading an
        // animated float in the AnimatedContent body recomposed BOTH the entering and exiting
        // screens on every single frame of the transition.
        LaunchedEffect(transition) {
            snapshotFlow { pourState.value >= 1f }.first { it }
            arrived.value = true
        }
        val entrance = rememberPageEntrance(shown)
        val paint = LocalPlayingTones.current.bright
        // The press that opened this page, if one did (a click or a tap, not a key): in the window.
        val reached = remember { Reach.recent() }
        val at = remember { OffsetRef() }
        val buffers = remember { app.valen.ui.components.ArrivalBuffers() }
        CompositionLocalProvider(LocalPageEntrance provides entrance) {
            val arrival = arrivalFor(shown)
            val chrome = LocalChrome.current
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { at.value = it.positionInRoot() }
                    .arriving(arrival, active = !first && !reduced, seed = seed) { pourState.value }
                    .drawWithContent {
                        val p = pourState.value
                        if (p >= 1f) {
                            drawContent()
                            return@drawWithContent
                        }
                        // The page's own spot is about where its title is, at the top of its column.
                        val origin = Offset(chrome.start.toPx() + chrome.gutter.toPx() + 60.dp.toPx(), chrome.top.toPx() + 90.dp.toPx())
                        drawArrival(
                            arrival = arrival,
                            progress = p,
                            seed = seed,
                            paint = paint,
                            origin = origin,
                            reach = reached?.let { it - at.value },
                            buffers = buffers,
                            fastClip = chrome.compact,
                        )
                    },
            ) {
                content(shown)
            }
        }
    }
}

private class OffsetRef {
    var value: Offset = Offset.Zero
}

/**
 * The wall the pages are painted on: black, with the grain of sprayed concrete over them, and
 * recorded for the glass floating above it.
 */
@Composable
private fun Wall(backdrop: Backdrop, content: @Composable BoxScope.() -> Unit) {
    val visible = LocalWallVisible.current
    val reduced = LocalReducedMotion.current
    val blurOn = app.valen.ui.theme.LocalElementBlur.current
    val recordBackdrop = visible && app.valen.ui.components.GlassBlur.supported && !reduced && blurOn
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (recordBackdrop) Modifier.backdropSource(backdrop) else Modifier)
            .background(ValenColors.Background)
            .wallGrain(),
        content = content,
    )
}

@Composable
private fun Screen(
    route: Route,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    search: SearchState,
    onRoute: (Route) -> Unit,
    onClose: (() -> Unit)?,
    onBack: (() -> Unit)?,
) {
    when (route) {
        Route.Home -> HomeScreen(coordinator = coordinator, playlists = playlists, onRoute = onRoute)
        Route.Playlists -> PlaylistsScreen(
            coordinator = coordinator,
            manager = playlists,
            onImport = { onRoute(Route.Import) },
            onMix = { onRoute(Route.Mix) },
        )
        Route.Import -> PlaylistImportScreen(
            coordinator = coordinator,
            manager = playlists,
            onClose = onClose ?: { onRoute(Route.Playlists) },
        )
        Route.Search -> SearchScreen(
            coordinator = coordinator,
            state = search,
            onOpenSettings = { onRoute(Route.Settings) },
        )
        Route.NowPlaying -> NowPlayingScreen(
            coordinator = coordinator,
            onOpenQueue = { onRoute(Route.Queue) },
            onBrowse = { onRoute(Route.Search) },
            onClose = onClose,
            playlists = playlists,
            onSound = { onRoute(Route.Sound) },
        )
        Route.Queue -> QueueScreen(
            coordinator = coordinator,
            onBrowse = { onRoute(Route.Search) },
            onClose = onClose,
        )
        Route.Settings -> SettingsScreen(
            coordinator = coordinator,
            onBack = onBack,
            playlists = playlists,
            onAbout = { onRoute(Route.About) },
            onCleared = { onRoute(Route.Home) },
        )
        Route.About -> AboutScreen(version = coordinator.version)
        Route.Artist -> BrowseScreen(coordinator = coordinator, playlists = playlists)
        Route.Sound -> SoundScreen(coordinator = coordinator, playlists = playlists, onClose = onClose ?: { onRoute(Route.NowPlaying) })
        Route.Profile -> ProfileScreen(coordinator = coordinator)
        Route.Mix -> MixScreen(
            coordinator = coordinator,
            manager = playlists,
            onClose = onClose ?: { onRoute(Route.Playlists) },
            onSaved = { onRoute(Route.Playlists) },
        )
    }
}

/**
 * The page dimming to black under floating chrome, so a list scrolling beneath the player fades
 * out instead of colliding with it.
 */
@Composable
private fun BoxScope.Lowlight(visible: Boolean, height: Dp) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(Motion.standard()),
        exit = fadeOut(Motion.exit()),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        Spacer(
            Modifier
                .fillMaxWidth()
                .height(height)
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.55f to ValenColors.Background.copy(alpha = 0.78f),
                        1f to ValenColors.Background.copy(alpha = 0.96f),
                    ),
                ),
        )
    }
}

/** Chrome that arrives from below when there is something to play, and leaves the same way. */
@Composable
private fun Rising(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    AnimatedVisibility(
        visible = visible,
        enter = if (reduced) fadeIn(Motion.fade()) else slideInVertically(Motion.enter()) { it / 2 } + fadeIn(Motion.enter()),
        exit = if (reduced) fadeOut(Motion.fade()) else slideOutVertically(Motion.exit()) { it / 2 } + fadeOut(Motion.exit()),
        modifier = modifier,
    ) {
        content()
    }
}

@Composable
private fun Notice(message: String?, confirmation: Boolean, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    // Glass poured out of a drop, like the song menu; see PouredNotice.
    app.valen.ui.components.PouredNotice(message = message, confirmation = confirmation, onDismiss = onDismiss, modifier = modifier)
}

@Composable
private fun WideSidebar(
    current: Route,
    onNavigate: (Route) -> Unit,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    profileName: String,
    avatar: String?,
    privateMode: Boolean,
    onPrivateMode: (Boolean) -> Unit,
    condensed: Boolean,
    modifier: Modifier = Modifier,
) {
    val saved by playlists.library.playlists.collectAsState()
    val sessions by coordinator.sessions.collectAsState()
    val accounts by playlists.accounts.collectAsState()
    val reviveTick by coordinator.reviveTick.collectAsState()
    val connected = remember(sessions) {
        sessions.filterValues { it is SessionState.Connected }.keys
    }
    val appScope = LocalAppScope.current
    LaunchedEffect(connected) {
        appScope.launch { playlists.loadAccounts(connected) }
    }
    LaunchedEffect(reviveTick) {
        if (reviveTick > 0) appScope.launch { playlists.loadAccounts(connected, force = true) }
    }
    val savedKeys = remember(saved) { saved.mapNotNullTo(HashSet()) { it.source?.key } }
    val accountRefs = remember(accounts, connected, savedKeys) {
        ProviderId.services
            .filter { it in connected }
            .flatMap { accounts[it]?.playlists.orEmpty() }
            .filterNot { it.sourceKey in savedKeys }
    }
    val items = remember(saved, accountRefs) {
        saved.map { SidebarPlaylist.Saved(it) } + accountRefs.map { SidebarPlaylist.Account(it) }
    }
    var openId by rememberPageValue<String?>("playlists.open", null)
    var openRef by rememberPageValue<PlaylistRef?>("playlists.openRef", null)
    val activePlaylistKey = if (current == Route.Playlists) {
        openId?.let { "saved:$it" } ?: openRef?.let { ref ->
            saved.firstOrNull { it.source?.key == ref.sourceKey }?.let { "saved:${it.id}" }
                ?: "account:${ref.sourceKey}"
        }
    } else {
        null
    }
    Sidebar(
        current = current,
        onNavigate = { target ->
            if (target == Route.Playlists && current == Route.Playlists) {
                openId = null
                openRef = null
            } else {
                onNavigate(target)
            }
        },
        profileName = profileName,
        avatar = avatar,
        privateMode = privateMode,
        onPrivateMode = onPrivateMode,
        playlists = items,
        activePlaylistKey = activePlaylistKey,
        onOpenPlaylist = { item ->
            when (item) {
                is SidebarPlaylist.Saved -> {
                    openId = item.playlist.id
                    openRef = null
                    onNavigate(Route.Playlists)
                }
                is SidebarPlaylist.Account -> {
                    openId = null
                    openRef = item.ref
                    onNavigate(Route.Playlists)
                }
            }
        },
        condensed = condensed,
        modifier = modifier,
    )
}

@Composable
private fun PhoneIsland(
    current: Route,
    onNavigate: (Route) -> Unit,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    modifier: Modifier = Modifier,
) {
    val scope = LocalAppScope.current
    val snapshot by coordinator.nowPlaying.collectAsState()
    val position = rememberPosition(coordinator)
    val track = snapshot?.track
    val trackKey = track?.key
    val liked by remember(playlists, trackKey) {
        if (trackKey == null) kotlinx.coroutines.flow.flowOf(false)
        else playlists.library.playlists.map { list ->
            list.firstOrNull { it.isLiked }?.tracks?.any { it.key == trackKey } == true
        }.distinctUntilChanged()
    }.collectAsState(
        trackKey != null && playlists.library.playlists.value.firstOrNull { it.isLiked }?.tracks?.any { it.key == trackKey } == true,
    )
    val canSkipPrevious = snapshot?.canSkip != false
    BottomIsland(
        current = current,
        onNavigate = onNavigate,
        track = track,
        isPlaying = snapshot?.isPlaying == true,
        isBuffering = snapshot?.isBuffering == true,
        canSkipNext = snapshot?.canSkip != false,
        liked = liked,
        positionMs = { position.value },
        durationMs = snapshot?.durationMs ?: track?.durationMs ?: 0L,
        tones = track?.let { ArtworkPalette.tones(it.artworkUrl) },
        onOpen = { onNavigate(Route.NowPlaying) },
        onToggle = { scope.launch { coordinator.toggle() } },
        onNext = { scope.launch { coordinator.next() } },
        onToggleLike = { track?.let { t -> scope.launch { playlists.library.toggleLiked(t) } } },
        onPrevious = if (canSkipPrevious) ({ scope.launch { coordinator.previous() } }) else null,
        modifier = modifier,
    )
}

/** The last non-null [value]: what something keeps showing while it animates away. */
@Composable
private fun <T : Any> rememberLast(value: T?): T? {
    var last by remember { mutableStateOf(value) }
    if (value != null && value != last) last = value
    return value ?: last
}

@Composable
private fun AppPlaylistMenuHost(
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    nav: Nav,
    compact: Boolean,
    modifier: Modifier = Modifier,
    start: Dp = 0.dp,
    bottom: Dp = 0.dp,
) {
    var openId by rememberPageValue<String?>("playlists.open", null)
    var openRef by rememberPageValue<PlaylistRef?>("playlists.openRef", null)
    val saved by playlists.library.playlists.collectAsState()
    val current = nav.top
    PlaylistMenuHost(
        coordinator = coordinator,
        playlists = playlists,
        compact = compact,
        isOpen = { target ->
            if (current != Route.Playlists) {
                false
            } else {
                when (target) {
                    is PlaylistTarget.Saved -> openId == target.playlist.id ||
                        (target.playlist.source?.key != null && openRef?.sourceKey == target.playlist.source?.key)
                    is PlaylistTarget.Account -> openRef?.sourceKey == target.ref.sourceKey ||
                        saved.any { it.id == openId && it.source?.key == target.ref.sourceKey }
                }
            }
        },
        onOpenPlaylist = { target ->
            when (target) {
                is PlaylistTarget.Saved -> {
                    openId = target.playlist.id
                    openRef = null
                    nav.open(Route.Playlists)
                }
                is PlaylistTarget.Account -> {
                    openId = null
                    openRef = target.ref
                    nav.open(Route.Playlists)
                }
            }
        },
        onDeleted = { deletedId ->
            if (openId == deletedId) openId = null
        },
        start = start,
        bottom = bottom,
        modifier = modifier,
    )
}
