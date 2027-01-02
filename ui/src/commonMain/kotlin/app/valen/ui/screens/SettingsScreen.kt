/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import kotlin.math.abs
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.EnterExitState
import app.valen.ui.theme.Motion
import app.valen.ui.components.ScrollPage
import app.valen.ui.profile.forgetPicture
import app.valen.ui.components.QuietButton
import app.valen.core.PlaylistManager
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.togetherWith
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import app.valen.core.UpdatePrefs
import app.valen.core.UpdateRoute
import app.valen.core.UpdateState
import app.valen.core.Updates
import app.valen.core.ValenVersion
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import app.valen.ui.components.ProgressRail
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.automirrored.rounded.ViewQuilt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Slider
import app.valen.core.ColorPreset
import app.valen.core.CrossfadeMode
import app.valen.core.FolderFilterMode
import app.valen.core.FolderFilterPrefs
import app.valen.core.NavigationStyle
import app.valen.core.NowPlayingStyle
import app.valen.core.PodcastDetector
import app.valen.core.SponsorCategory
import app.valen.core.TranslationLanguages
import app.valen.ui.typing
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.rounded.Close
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Person
import app.valen.core.SponsorSegment
import app.valen.ui.components.LinkField
import app.valen.ui.components.FilterPill
import app.valen.ui.components.NameField
import app.valen.ui.components.SearchField
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.valen.core.AudioQuality
import app.valen.core.PenFrequency
import app.valen.core.PlaybackCoordinator
import app.valen.core.ProviderId
import app.valen.core.SessionState
import app.valen.core.PresenceStatus
import app.valen.ui.rememberFolderOpener
import androidx.compose.ui.text.style.TextOverflow
import app.valen.ui.LocalAppScope
import app.valen.ui.components.ContentColumn
import app.valen.ui.components.Group
import app.valen.ui.components.IconTap
import app.valen.ui.components.PageBottom
import app.valen.ui.components.PageTitle
import app.valen.ui.components.PageTop
import app.valen.ui.components.SectionHeader
import app.valen.ui.components.SegmentedFilter
import app.valen.ui.components.ServiceTile
import app.valen.ui.components.Toggle
import app.valen.ui.components.LocalSpotifyKillSheet
import app.valen.ui.components.NavigationStyleGallery
import app.valen.ui.components.StageStyleGallery
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import androidx.compose.ui.semantics.Role
import app.valen.ui.theme.Layout
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import kotlinx.coroutines.launch
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material3.Icon
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import app.valen.core.localEpochDay
import app.valen.core.week
import app.valen.ui.SystemBack
import app.valen.ui.components.ItemArrival
import app.valen.ui.components.KineticText
import app.valen.ui.components.LocalPageEntrance
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.arrive
import app.valen.ui.components.rememberPageEntrance
import app.valen.ui.components.rememberPageValue
import app.valen.ui.recap.listenedFor
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion

/**
 * Settings, in parts: the services and their order, how songs play and show their words, the
 * colour, downloads, Discord, what this app is (with your data), and switches for testing. A wide window
 * shows the parts as an index beside the one that is open; a phone lists them, and a part opens as
 * its own page. Every row reports real state; none of the buttons are decorative. Each group is
 * one raised surface with hairlines between its rows.
 */
@Composable
fun SettingsScreen(
    coordinator: PlaybackCoordinator,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    playlists: PlaylistManager? = null,
    onAbout: () -> Unit = {},
    onCleared: () -> Unit = {},
    onOpenFolders: (() -> Unit)? = null,
) {
    val parts = remember(coordinator) {
        SettingsPart.entries.filter {
            when (it) {
                SettingsPart.Sync -> coordinator.sync != null
                SettingsPart.Downloads -> coordinator.offline != null
                SettingsPart.Discord -> coordinator.presence != null
                else -> true
            }
        }
    }
    // Which part is open, kept above the width switch: a phone's open page is the wide window's
    // chosen part and back. Null on a phone is the index.
    var openName by rememberPageValue<String?>("settings:part", null)
    val open = parts.firstOrNull { it.name.equals(openName, ignoreCase = true) }
    val content: @Composable (SettingsPart) -> Unit = { part ->
        PartContent(part, coordinator, playlists, onAbout, onCleared, onOpenFolders)
    }

    var query by rememberPageValue("settings:query", "")
    var wideSearchOpen by rememberPageValue("settings:wideSearch", false)
    var highlightSection by remember { mutableStateOf<String?>(null) }
    var highlightNonce by remember { mutableIntStateOf(0) }
    LaunchedEffect(highlightNonce) {
        if (highlightSection != null) {
            kotlinx.coroutines.delay(2_400L)
            highlightSection = null
        }
    }
    CompositionLocalProvider(app.valen.ui.components.LocalSectionHighlight provides highlightSection) {
    Box(modifier = modifier.fillMaxSize().background(ValenColors.Background)) {
        if (LocalChrome.current.compact) {
            PhoneSettings(
                parts = parts,
                open = open,
                onOpen = { openName = it?.name },
                onPickEntry = { entry ->
                    openName = entry.part.name
                    highlightSection = entry.section
                    highlightNonce++
                },
                query = query,
                onQuery = { query = it },
                onBack = onBack,
                coordinator = coordinator,
                content = content,
            )
        } else {
            WideSettings(
                parts = parts,
                open = open ?: parts.first(),
                onOpen = { openName = it.name },
                onPickEntry = { entry ->
                    openName = entry.part.name
                    highlightSection = entry.section
                    highlightNonce++
                },
                searchOpen = wideSearchOpen || query.isNotEmpty(),
                onSearchOpen = { wideSearchOpen = it },
                query = query,
                onQuery = { query = it },
                coordinator = coordinator,
                content = content,
            )
        }
    }
    }
}

/** The parts of Settings, in the order the index lists them. */
internal enum class SettingsPart(val title: String, val icon: ImageVector) {
    Services("Services", Icons.Rounded.Link),
    Sync("Sync", Icons.Rounded.Devices),
    Playback("Playback", Icons.Rounded.Headphones),
    Customizability("Customizability", Icons.Rounded.Palette),
    Downloads("Downloads", Icons.Rounded.Download),
    Discord("Discord", Icons.Rounded.Groups),
    About("About", Icons.Rounded.Info),
    Test("Test", Icons.Rounded.Science),
}

private data class SettingsSearchEntry(
    val title: String,
    val part: SettingsPart,
    val keywords: String,
    val section: String? = null,
)

private val SettingsSearchIndex = listOf(
    SettingsSearchEntry("Streaming services & accounts", SettingsPart.Services, "spotify youtube music soundcloud sign in connect"),
    SettingsSearchEntry("Source priority order", SettingsPart.Services, "sources priority order search", section = "Sources"),
    SettingsSearchEntry("Scrobbling (Last.fm, Libre.fm, ListenBrainz, Maloja)", SettingsPart.Services, "scrobble lastfm librefm listenbrainz maloja audioscrobbler token api key", section = "Scrobbling"),
    SettingsSearchEntry("Wi-Fi Sync & QR pairing", SettingsPart.Sync, "sync wifi qr code pair desktop android phone remote control handoff profile playlists taste"),
    SettingsSearchEntry("Pause other device when playing", SettingsPart.Sync, "auto pause remote control sync wifi devices", section = "Sync preferences"),
    SettingsSearchEntry("Audio quality", SettingsPart.Playback, "auto standard high bitrate stream", section = "Audio quality"),
    SettingsSearchEntry("Normalize volume & Skip silence", SettingsPart.Playback, "normalize loudness skip silence mono crossfeed", section = "Audio defaults"),
    SettingsSearchEntry("Mono audio & Headphone crossfeed", SettingsPart.Playback, "mono crossfeed stereo headphones", section = "Audio defaults"),
    SettingsSearchEntry("Keep playing (Auto radio)", SettingsPart.Playback, "queue radio keep playing", section = "Queue & Radio"),
    SettingsSearchEntry("Filter AI slop music", SettingsPart.Playback, "ai slop suno udio generated filter recommendations mixes radio", section = "Queue & Radio"),
    SettingsSearchEntry("Private mode", SettingsPart.Playback, "private incognito history stats recap", section = "Listening"),
    SettingsSearchEntry("Lyrics & Pen marks", SettingsPart.Playback, "lyrics stage pen marks moving words sparse standard frequent", section = "Lyrics"),
    SettingsSearchEntry("Romanize lyrics", SettingsPart.Playback, "romanize romanization romaji pinyin hangul lyrics non latin", section = "Lyrics"),
    SettingsSearchEntry("Translate lyrics language", SettingsPart.Playback, "translate translation language code", section = "Lyrics"),
    SettingsSearchEntry("SponsorBlock segment skipping", SettingsPart.Playback, "sponsorblock sponsor skip non music intro outro self promo filler youtube", section = "SponsorBlock"),
    SettingsSearchEntry("Podcasts & playback speed", SettingsPart.Playback, "podcast podcasts speed skip back forward trim silence voice boost hide music feed", section = "Podcasts"),
    SettingsSearchEntry("Crossfade & DJ Crossmix", SettingsPart.Customizability, "crossfade crossmix overlap gapless transition auto manual"),
    SettingsSearchEntry("Colour presets & Cover colour", SettingsPart.Customizability, "colour color pink preset accent palette theme", section = "Colour presets"),
    SettingsSearchEntry("Now Playing layout & Music videos", SettingsPart.Customizability, "now playing stage immersive classic room crt tv vhs music video"),
    SettingsSearchEntry("Navigation bar & layout", SettingsPart.Customizability, "navigation sidebar topbar top bar dock rail studio frame auto hide peek crate quick search"),
    SettingsSearchEntry("Motion speed & Element blur", SettingsPart.Customizability, "motion speed animation blur glass performance", section = "Motion & blur"),
    SettingsSearchEntry("Downloads & Offline folder", SettingsPart.Downloads, "offline downloads folder storage"),
    SettingsSearchEntry("Local folder filters", SettingsPart.Downloads, "local folders folder blacklist whitelist exclude include scan", section = "Local folders"),
    SettingsSearchEntry("Backup & restore (.zip)", SettingsPart.Downloads, "backup restore zip export import playlists", section = "Backup & restore"),
    SettingsSearchEntry("Discord Rich Presence", SettingsPart.Discord, "discord presence status"),
    SettingsSearchEntry("Updates, Version & Clear data", SettingsPart.About, "about version updates license clear data reset", section = "Updates"),
    SettingsSearchEntry("Your week on Home", SettingsPart.Test, "test recap your week experimental"),
)

/**
 * A wide window: the title, then the index on the left — the open part marked by a droplet of
 * the container tone that pours from row to row — and the open part beside it, scrolling on its
 * own, so the index stays where it is.
 */
@Composable
private fun WideSettings(
    parts: List<SettingsPart>,
    open: SettingsPart,
    onOpen: (SettingsPart) -> Unit,
    onPickEntry: (SettingsSearchEntry) -> Unit,
    searchOpen: Boolean,
    onSearchOpen: (Boolean) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    coordinator: PlaybackCoordinator,
    content: @Composable (SettingsPart) -> Unit,
) {
    val chrome = LocalChrome.current
    val reduced = LocalReducedMotion.current
    // Which way the index last moved: the part turns over with it.
    val down = remember { mutableStateOf(true) }
    var was by remember { mutableStateOf(open) }
    if (was != open) {
        down.value = parts.indexOf(open) >= parts.indexOf(was)
        was = open
    }
    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = Modifier.fillMaxSize().padding(start = chrome.start),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = Layout.settingsMaxWidth)
                .fillMaxSize()
                .padding(horizontal = chrome.gutter),
        ) {
            PageTop()
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.weight(1f)) { PageTitle(title = "Settings") }
                QuietButton(
                    label = if (searchOpen) "Close" else "Search",
                    icon = Icons.Rounded.Search,
                    small = true,
                    onClick = {
                        if (searchOpen) {
                            onQuery("")
                            onSearchOpen(false)
                        } else {
                            onSearchOpen(true)
                        }
                    },
                )
            }
            Spacer(Modifier.height(Space.step4))
            if (searchOpen) {
                SearchField(
                    value = query,
                    onValueChange = onQuery,
                    onClear = {
                        onQuery("")
                        onSearchOpen(false)
                    },
                    modifier = Modifier.fillMaxWidth().padding(bottom = Space.step4),
                )
            }
            val trimmedQuery = query.trim()
            if (searchOpen && trimmedQuery.isNotEmpty()) {
                val matches = remember(trimmedQuery, parts) {
                    SettingsSearchIndex.filter { entry ->
                        entry.part in parts && (
                            entry.title.contains(trimmedQuery, ignoreCase = true) ||
                                entry.keywords.contains(trimmedQuery, ignoreCase = true) ||
                                entry.part.title.contains(trimmedQuery, ignoreCase = true)
                            )
                    }
                }
                SettingsSearchResults(
                    query = trimmedQuery,
                    matches = matches,
                    onPick = { picked ->
                        onQuery("")
                        onSearchOpen(false)
                        onPickEntry(picked)
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            } else {
            Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                Index(
                    parts = parts,
                    open = open,
                    onOpen = onOpen,
                    coordinator = coordinator,
                    modifier = Modifier.width(Layout.settingsIndexWidth),
                )
                Spacer(Modifier.width(Space.step10))
                AnimatedContent(
                    targetState = open,
                    transitionSpec = {
                        if (reduced) {
                            fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                        } else {
                            // Turned over like a slat of the page's shutter, below.
                            EnterTransition.None togetherWith ExitTransition.KeepUntilTransitionsFinished
                        }.using(SizeTransform(clip = false))
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    label = "settingsPart",
                ) { part ->
                    // The open part tips away from the way the index moved, and the next tips in from
                    // the other side once it is half gone, as one slat turning over.
                    val tipState = transition.animateFloat(
                        transitionSpec = {
                            if (targetState == EnterExitState.Visible) {
                                tween(Motion.SlatInMs, delayMillis = Motion.SlatOutMs / 2, easing = Motion.Enter)
                            } else {
                                tween(Motion.SlatOutMs, easing = Motion.Exit)
                            }
                        },
                        label = "slat",
                    ) { state ->
                        when (state) {
                            EnterExitState.PreEnter -> -1f
                            EnterExitState.Visible -> 0f
                            EnterExitState.PostExit -> 1f
                        }
                    }
                    // Each part arrives like a page: its title rises letter by letter, its groups after it.
                    CompositionLocalProvider(LocalPageEntrance provides rememberPageEntrance(part)) {
                        ScrollPage(
                            key = "settings:" + part.name,
                            modifier = Modifier.fillMaxSize().graphicsLayer {
                                if (!reduced) {
                                    val tip = tipState.value
                                    rotationX = tip * (if (down.value) 1f else -1f) * Motion.SlatDegrees
                                    alpha = 1f - abs(tip)
                                    transformOrigin = TransformOrigin(0.5f, 0.25f)
                                    cameraDistance = 16f * density
                                }
                            },
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(end = Space.step4)) {
                                KineticText(
                                    text = part.title,
                                    style = MaterialTheme.typography.headlineLarge,
                                    color = ValenColors.Text,
                                    modifier = Modifier.padding(top = Space.step2),
                                )
                                Spacer(Modifier.height(Space.step2))
                                content(part)
                                PageBottom()
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

/**
 * The index of a wide window. Where you are is a droplet of the container tone, its two ends on
 * the droplet's springs: the one reaching for the new row quick, the other following slow, so it
 * stretches toward the row and gathers itself there.
 */
@Composable
private fun Index(
    parts: List<SettingsPart>,
    open: SettingsPart,
    onOpen: (SettingsPart) -> Unit,
    coordinator: PlaybackCoordinator,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val row = Layout.settingsIndexRow
    val target: Dp? = parts.indexOf(open).takeIf { it >= 0 }?.let { row * it }
    val down = remember { mutableStateOf(true) }
    var last by remember { mutableStateOf(open) }
    if (last != open) {
        down.value = parts.indexOf(open) > parts.indexOf(last)
        last = open
    }
    val lead = if (reduced) tween<Dp>(Motion.ReducedTweenMs) else Motion.liquidLead()
    val trail = if (reduced) tween<Dp>(Motion.ReducedTweenMs) else Motion.liquidTrail()
    val topState = animateDpAsState(target ?: 0.dp, if (down.value) trail else lead, label = "dropTop")
    val bottomState = animateDpAsState((target ?: 0.dp) + row, if (down.value) lead else trail, label = "dropBottom")
    Box(modifier = modifier) {
        if (target != null) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        val topPx = topState.value.roundToPx()
                        val botPx = bottomState.value.roundToPx()
                        val h = (botPx - topPx).coerceAtLeast(row.roundToPx() / 2)
                        val placeable = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                        layout(placeable.width, h) { placeable.place(0, topPx) }
                    }
                    .clip(Radii.rowShape)
                    .background(ValenColors.Container),
            )
        }
        Column {
            parts.forEachIndexed { i, part ->
                val chosen = part == open
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(row)
                        .tap(onClick = { onOpen(part) }, shape = Radii.rowShape, role = Role.Tab)
                        .padding(horizontal = Space.step3)
                        .arrive(i),
                ) {
                    val ink = if (chosen) ValenColors.OnContainer else ValenColors.Text
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (chosen) ValenColors.OnContainer.copy(alpha = 0.14f) else ValenColors.Fill),
                    ) {
                        Icon(part.icon, contentDescription = null, tint = if (chosen) ValenColors.OnContainer else ValenColors.Text2, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(Space.step3))
                    Column(Modifier.weight(1f)) {
                        Text(part.title, style = MaterialTheme.typography.titleMedium, color = ink, maxLines = 1)
                        PartSummary(part, coordinator, color = if (chosen) ValenColors.OnContainer.copy(alpha = 0.72f) else ValenColors.Text2)
                    }
                }
            }
        }
    }
}

/**
 * A phone: the title and the parts as one group; a part opens as a page of its own, sliding in
 * from the side it leads to, with Back (or the system's back) to the list.
 */
@Composable
private fun PhoneSettings(
    parts: List<SettingsPart>,
    open: SettingsPart?,
    onOpen: (SettingsPart?) -> Unit,
    onPickEntry: (SettingsSearchEntry) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    onBack: (() -> Unit)?,
    coordinator: PlaybackCoordinator,
    content: @Composable (SettingsPart) -> Unit,
) {
    val reduced = LocalReducedMotion.current
    SystemBack(enabled = open != null) { onOpen(null) }
    AnimatedContent(
        targetState = open,
        transitionSpec = {
            val forward = targetState != null
            if (reduced) {
                fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
            } else {
                (slideInHorizontally(Motion.enter()) { if (forward) it / 3 else -it / 3 } + fadeIn(Motion.enter())) togetherWith
                    (slideOutHorizontally(Motion.exit()) { if (forward) -it / 6 else it / 6 } + fadeOut(Motion.exit()))
            }.using(SizeTransform(clip = false))
        },
        modifier = Modifier.fillMaxSize(),
        label = "settingsPage",
    ) { part ->
        CompositionLocalProvider(LocalPageEntrance provides rememberPageEntrance(part)) {
            ScrollPage(key = "settings:" + (part?.name ?: "index"), modifier = Modifier.fillMaxSize()) {
                ContentColumn {
                    PageTop()
                    if (part == null) {
                        PageTitle(
                            title = "Settings",
                            leading = onBack?.let { back -> { IconTap(icon = Icons.AutoMirrored.Rounded.ArrowBack, label = "Back", onClick = back, tint = ValenColors.Text) } },
                        )
                        Spacer(Modifier.height(Space.step4))
                        SearchField(
                            value = query,
                            onValueChange = onQuery,
                            onClear = { onQuery("") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(Space.step4))
                        val trimmedQuery = query.trim()
                        if (trimmedQuery.isNotEmpty()) {
                            val matches = remember(trimmedQuery, parts) {
                                SettingsSearchIndex.filter { entry ->
                                    entry.part in parts && (
                                        entry.title.contains(trimmedQuery, ignoreCase = true) ||
                                            entry.keywords.contains(trimmedQuery, ignoreCase = true) ||
                                            entry.part.title.contains(trimmedQuery, ignoreCase = true)
                                        )
                                }
                            }
                            SettingsSearchResults(
                                query = trimmedQuery,
                                matches = matches,
                                onPick = { picked ->
                                    onQuery("")
                                    onPickEntry(picked)
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                        Group(
                            parts.mapIndexed { i, p ->
                                {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = Layout.settingsIndexRow + Space.step2)
                                            .tap(onClick = { onOpen(p) })
                                            .padding(start = Space.step4, end = Space.step2)
                                            .arrive(i),
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .background(ValenColors.Fill),
                                        ) {
                                            Icon(p.icon, contentDescription = null, tint = ValenColors.Text2, modifier = Modifier.size(19.dp))
                                        }
                                        Spacer(Modifier.width(Space.step4))
                                        Column(Modifier.weight(1f)) {
                                            Text(p.title, style = MaterialTheme.typography.titleMedium, color = ValenColors.Text, maxLines = 1)
                                            PartSummary(p, coordinator, color = ValenColors.Text2)
                                        }
                                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = ValenColors.Text3, modifier = Modifier.size(22.dp))
                                    }
                                }
                            },
                        )
                        }
                    } else {
                        PageTitle(
                            title = part.title,
                            leading = { IconTap(icon = Icons.AutoMirrored.Rounded.ArrowBack, label = "Back to settings", onClick = { onOpen(null) }, tint = ValenColors.Text) },
                        )
                        Spacer(Modifier.height(Space.step4))
                        content(part)
                    }
                }
                PageBottom()
            }
        }
    }
}

/** A part's state in one line, under its name in the index. */
@Composable
private fun PartSummary(part: SettingsPart, coordinator: PlaybackCoordinator, color: Color) {
    val settings by coordinator.settings.collectAsState()
    val line = when (part) {
        SettingsPart.Services -> {
            val sessions by coordinator.sessions.collectAsState()
            val services = coordinator.services
            val signed = services.count { sessions[it] is SessionState.Connected }
            val first = coordinator.priorityOrder(settings.priority).firstOrNull { it.isService }
            listOfNotNull(
                when (signed) {
                    0 -> "None signed in"
                    services.size -> "All signed in"
                    else -> "$signed of ${services.size} signed in"
                },
                first?.let { "${it.label} first" },
            ).joinToString(" · ")
        }
        SettingsPart.Sync -> app.valen.ui.sync.syncPartSummary(coordinator)
        SettingsPart.Playback ->
            buildList {
                add(if (settings.privateMode) "Private mode" else "${settings.quality.label} quality")
                add("Lyrics ${if (settings.lyrics) "on" else "off"}")
            }.joinToString(" · ")
        SettingsPart.Customizability -> {
            val cfLabel = when (settings.effectiveCrossfadeMode()) {
                CrossfadeMode.OFF -> "Crossfade off"
                CrossfadeMode.AUTO -> "Auto fade"
                CrossfadeMode.MANUAL -> "Fade ${settings.effectiveCrossfadeMs() / 1000}s"
                CrossfadeMode.CROSSMIX -> "Crossmix"
            }
            val colorLabel = if (settings.coverColour) "Cover colour" else settings.colorPreset.label
            "$cfLabel · $colorLabel · ${when (settings.nowPlayingStyle) {
                NowPlayingStyle.IMMERSIVE -> "Immersive"
                NowPlayingStyle.CLASSIC -> "Classic"
                NowPlayingStyle.ROOM -> "Room"
                NowPlayingStyle.DECK -> "Deck"
                NowPlayingStyle.BEDSIDE -> "Bedside"
                NowPlayingStyle.DRIVE -> "Drive"
            }}"
        }
        SettingsPart.Downloads -> {
            val shelf = coordinator.offline
            val state = shelf?.state?.collectAsState()?.value
            when (val n = state?.files ?: 0) {
                0 -> "No songs yet"
                1 -> "1 song kept"
                else -> "$n songs kept"
            }
        }
        SettingsPart.Discord -> {
            val status = coordinator.presence?.status?.collectAsState()?.value
            when {
                settings.privateMode -> "Off by private mode"
                !settings.presence.enabled -> "Off"
                status is PresenceStatus.Connected -> "Showing on Discord"
                status == PresenceStatus.NoDiscord -> "On · Discord is not open"
                else -> "On"
            }
        }
        SettingsPart.About -> {
            val update = coordinator.updates?.state?.collectAsState()?.value
            updateSummary(update) ?: "Valen ${coordinator.version} · your data"
        }
        SettingsPart.Test -> if (settings.recapAlways) "Your week on Home always" else "For trying things out"
    }
    Text(line, style = MaterialTheme.typography.bodySmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** What a part holds. */
@Composable
private fun PartContent(
    part: SettingsPart,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager?,
    onAbout: () -> Unit,
    onCleared: () -> Unit,
    onOpenFolders: (() -> Unit)? = null,
) {
    when (part) {
        SettingsPart.Services -> ServicesPart(coordinator)
        SettingsPart.Sync -> app.valen.ui.sync.SyncSettingsPart(coordinator)
        SettingsPart.Playback -> PlaybackPart(coordinator)
        SettingsPart.Customizability -> CustomizabilityPart(coordinator)
        SettingsPart.Downloads -> DownloadsPart(coordinator, onOpenFolders)
        SettingsPart.Discord -> DiscordPart(coordinator)
        SettingsPart.About -> AboutPart(coordinator, playlists, onAbout, onCleared)
        SettingsPart.Test -> TestPart(coordinator)
    }
}

@Composable
private fun ServicesPart(coordinator: PlaybackCoordinator) {
    val scope = LocalAppScope.current
    val sessions by coordinator.sessions.collectAsState()
    val settings by coordinator.settings.collectAsState()
    val killedProviders by coordinator.killedProviders.collectAsState()
    val busyProviders by coordinator.busyProviders.collectAsState()
    val killSheet = LocalSpotifyKillSheet.current
    Note("Signing in opens the service's own page. Valen never sees your password and never asks for it.", Modifier.arrive(1))
    Group(
        coordinator.services.map { provider ->
            {
                val killable = provider == ProviderId.SPOTIFY && coordinator.canKill(provider)
                ServiceTile(
                    provider = provider,
                    state = sessions[provider] ?: SessionState.SignedOut,
                    onConnect = { scope.launch { coordinator.connect(provider) } },
                    onDisconnect = { scope.launch { coordinator.disconnect(provider) } },
                    contained = true,
                    killed = killable && provider in killedProviders,
                    killBusy = killable && provider in busyProviders,
                    onKill = if (killable) ({ killSheet.show() }) else null,
                    onRevive = if (killable) ({ scope.launch { coordinator.reviveProvider(provider) } }) else null,
                )
            }
        },
        modifier = Modifier.arrive(2),
    )

    Spacer(Modifier.height(Space.step8))
    SectionHeader(title = "Sources", modifier = Modifier.arrive(3, ItemArrival.Swing))
    Note(
        "A song that more than one service has appears once in search. It plays from the " +
            "first service here, and songs the services rank equally are listed in this order.",
        Modifier.arrive(4),
    )
    // Songs on this device always come first; only the services are put in order.
    val order = coordinator.priorityOrder(settings.priority)
    val priority = order.filter { it.isService }
    Group(
        priority.mapIndexed { index, provider ->
            {
                SourceRow(
                    position = index + 1,
                    provider = provider,
                    canRise = index > 0,
                    canFall = index < priority.lastIndex,
                    onRise = { coordinator.setPriority(priority.moved(index, index - 1)) },
                    onFall = { coordinator.setPriority(priority.moved(index, index + 1)) },
                )
            }
        },
        modifier = Modifier.arrive(5),
    )

    coordinator.scrobble?.let { scrobbler ->
        Spacer(Modifier.height(Space.step8))
        ScrobbleSection(scrobbler)
    }
}

@Composable
private fun ScrobbleSection(scrobbler: app.valen.core.ScrobbleController) {
    val scope = LocalAppScope.current
    val cfg by scrobbler.config.collectAsState()
    val status by scrobbler.status.collectAsState()
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    var editingService by androidx.compose.runtime.remember { mutableStateOf<app.valen.core.ScrobbleService?>(null) }
    var apiKey by androidx.compose.runtime.remember { mutableStateOf("") }
    var apiSecret by androidx.compose.runtime.remember { mutableStateOf("") }
    var username by androidx.compose.runtime.remember { mutableStateOf("") }
    var password by androidx.compose.runtime.remember { mutableStateOf("") }
    var directToken by androidx.compose.runtime.remember { mutableStateOf("") }
    var serverUrl by androidx.compose.runtime.remember { mutableStateOf("") }
    var pendingToken by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
    var errorMsg by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
    var busy by androidx.compose.runtime.remember { mutableStateOf(false) }

    SectionHeader(title = "Scrobbling", modifier = Modifier.arrive(6, ItemArrival.Swing))
    Note(
        "Scrobble plays to Last.fm, Libre.fm, ListenBrainz, or self-hosted Maloja. Suppressed automatically in Private mode.",
        Modifier.arrive(7),
    )
    Group(
        buildList {
            add {
                SwitchRow(
                    title = "Enable scrobbling",
                    body = buildString {
                        append("Logs plays after 50% or 4 minutes.")
                        if (status.queuedCount > 0) append(" ${status.queuedCount} queued offline.")
                        status.lastScrobbled?.let { append(" Last: $it.") }
                    },
                    checked = cfg.enabled,
                    onChange = scrobbler::setEnabled,
                )
            }
            app.valen.core.ScrobbleService.entries.forEach { svc ->
                val acc = cfg.accounts.firstOrNull { it.service == svc }
                val expanded = editingService == svc
                add {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Space.step4, vertical = Space.step3),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(svc.label, style = MaterialTheme.typography.titleSmall, color = ValenColors.Text)
                                Text(
                                    text = acc?.let {
                                        buildString {
                                            append("Signed in as ${it.username}")
                                            it.serverUrl?.takeIf { u -> u.isNotBlank() }?.let { u -> append(" · $u") }
                                        }
                                    } ?: "Not connected",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (acc != null) ValenColors.Primary else ValenColors.Text2,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (acc != null) {
                                QuietButton(label = "Sign out", small = true, onClick = { scrobbler.signOut(svc) })
                            } else {
                                QuietButton(
                                    label = if (expanded) "Close" else "Connect",
                                    small = true,
                                    onClick = {
                                        editingService = if (expanded) null else svc
                                        pendingToken = null
                                        directToken = ""
                                        serverUrl = ""
                                        errorMsg = null
                                    },
                                )
                            }
                        }

                        // Expands smoothly inside the Services group with liquid height change using LinkField
                        AnimatedVisibility(
                            visible = expanded && acc == null,
                            enter = expandVertically(Motion.liquid()) + fadeIn(Motion.enter()),
                            exit = shrinkVertically(Motion.liquid()) + fadeOut(Motion.exit()),
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(Space.step3),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = Space.step3),
                            ) {
                                if (svc.usesDirectToken) {
                                    if (svc.requiresServerUrl || svc == app.valen.core.ScrobbleService.LISTENBRAINZ) {
                                        LinkField(
                                            value = serverUrl,
                                            onValueChange = { serverUrl = it },
                                            placeholder = if (svc.requiresServerUrl) "https://maloja.example.com" else "Custom server link (optional)",
                                            icon = Icons.Rounded.Link,
                                        )
                                    }
                                    LinkField(
                                        value = directToken,
                                        onValueChange = { directToken = it },
                                        placeholder = if (svc == app.valen.core.ScrobbleService.MALOJA) "Paste your Maloja API key" else "Paste your ListenBrainz token",
                                        icon = Icons.Rounded.Key,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(Space.step2)) {
                                        PrimaryButton(
                                            label = if (busy) "Connecting…" else "Connect",
                                            small = true,
                                            enabled = !busy && directToken.isNotBlank() && (!svc.requiresServerUrl || serverUrl.isNotBlank()),
                                            onClick = {
                                                if (busy) return@PrimaryButton
                                                busy = true
                                                errorMsg = null
                                                scope.launch {
                                                    scrobbler.signInWithToken(
                                                        service = svc,
                                                        token = directToken.trim(),
                                                        serverUrl = serverUrl.trim().takeIf { it.isNotEmpty() },
                                                    ).onSuccess {
                                                        editingService = null
                                                        directToken = ""
                                                        serverUrl = ""
                                                    }.onFailure {
                                                        errorMsg = it.message ?: "Connection failed"
                                                    }
                                                    busy = false
                                                }
                                            },
                                        )
                                    }
                                } else {
                                    LinkField(
                                        value = apiKey,
                                        onValueChange = { apiKey = it },
                                        placeholder = "Paste API key",
                                        icon = Icons.Rounded.Key,
                                    )
                                    LinkField(
                                        value = apiSecret,
                                        onValueChange = { apiSecret = it },
                                        placeholder = "Paste API secret",
                                        icon = Icons.Rounded.Key,
                                    )
                                    if (!svc.signsInWithToken) {
                                        LinkField(
                                            value = username,
                                            onValueChange = { username = it },
                                            placeholder = "Username",
                                            icon = Icons.Rounded.Person,
                                        )
                                        LinkField(
                                            value = password,
                                            onValueChange = { password = it },
                                            placeholder = "Password",
                                            icon = Icons.Rounded.Key,
                                        )
                                        PrimaryButton(
                                            label = if (busy) "Signing in…" else "Sign in",
                                            small = true,
                                            onClick = {
                                                if (busy) return@PrimaryButton
                                                busy = true
                                                errorMsg = null
                                                scope.launch {
                                                    scrobbler.signInWithPassword(svc, username, password, apiKey, apiSecret)
                                                        .onSuccess { editingService = null; password = "" }
                                                        .onFailure { errorMsg = it.message ?: "Sign in failed" }
                                                    busy = false
                                                }
                                            },
                                        )
                                    } else {
                                        Row(horizontalArrangement = Arrangement.spacedBy(Space.step2)) {
                                            QuietButton(
                                                label = if (busy) "Starting…" else "Open auth page",
                                                small = true,
                                                onClick = {
                                                    if (busy) return@QuietButton
                                                    busy = true
                                                    errorMsg = null
                                                    scope.launch {
                                                        scrobbler.startTokenAuth(svc, apiKey, apiSecret)
                                                            .onSuccess { (tok, url) ->
                                                                pendingToken = tok
                                                                openLink(uriHandler, url)
                                                            }
                                                            .onFailure { errorMsg = it.message ?: "Token request failed" }
                                                        busy = false
                                                    }
                                                },
                                            )
                                            if (pendingToken != null) {
                                                PrimaryButton(
                                                    label = if (busy) "Finishing…" else "Complete sign in",
                                                    small = true,
                                                    onClick = {
                                                        val tok = pendingToken ?: return@PrimaryButton
                                                        if (busy) return@PrimaryButton
                                                        busy = true
                                                        errorMsg = null
                                                        scope.launch {
                                                            scrobbler.finishTokenAuth(svc, tok, apiKey, apiSecret)
                                                                .onSuccess { editingService = null; pendingToken = null }
                                                                .onFailure { errorMsg = it.message ?: "Authorization incomplete" }
                                                            busy = false
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                                errorMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = ValenColors.Danger) }
                            }
                        }
                    }
                }
            }
        },
        modifier = Modifier.arrive(8),
    )
}

@Composable
private fun PlaybackPart(coordinator: PlaybackCoordinator) {
    val scope = LocalAppScope.current
    val settings by coordinator.settings.collectAsState()
    SectionHeader(title = "Listening", modifier = Modifier.arrive(1, ItemArrival.Swing))
    Group(
        listOf {
            SwitchRow(
                title = "Private mode",
                body = "Nothing about what you listen to is counted: no stats, no recap, no new " +
                    "taste for the mixes, no Discord card. Playback is unchanged, and what was " +
                    "already counted stays.",
                checked = settings.privateMode,
                onChange = coordinator::setPrivateMode,
            )
        },
        modifier = Modifier.arrive(2),
    )

    Spacer(Modifier.height(Space.step8))
    SectionHeader(title = "Audio quality", modifier = Modifier.arrive(3, ItemArrival.Swing))
    Note(
        when (settings.quality) {
            AudioQuality.AUTO -> "Each service picks the best stream it can currently deliver."
            AudioQuality.STANDARD -> "Asks every service for its standard stream."
            AudioQuality.HIGH -> "Asks every service for the highest stream your account allows."
        },
        Modifier.arrive(4),
    )
    SegmentedFilter(
        options = AudioQuality.entries,
        selected = settings.quality,
        onSelect = { quality -> scope.launch { coordinator.setQuality(quality) } },
        label = { it.label },
        modifier = Modifier.arrive(5),
    )

    Spacer(Modifier.height(Space.step8))
    SectionHeader(title = "Queue & Radio", modifier = Modifier.arrive(6, ItemArrival.Swing))
    Group(
        listOf(
            {
                SwitchRow(
                    title = "Keep playing",
                    body = "When the queue runs out, songs like its last ones play on. Off, the music stops with the last song.",
                    checked = settings.keepPlaying,
                    onChange = coordinator::setKeepPlaying,
                )
            },
            {
                SwitchRow(
                    title = "Filter AI slop music",
                    body = "Keeps AI generated tracks, Suno/Udio content farms, and spam release slop out of your mixes, radio, and Home recommendations.",
                    checked = settings.filterAiSlop,
                    onChange = coordinator::setFilterAiSlop,
                )
            },
        ),
        modifier = Modifier.arrive(7),
    )

    Spacer(Modifier.height(Space.step8))
    val sound by coordinator.sound.collectAsState()
    SectionHeader(title = "Audio defaults", modifier = Modifier.arrive(8, ItemArrival.Swing))
    Group(
        listOf(
            {
                SwitchRow(
                    title = "Normalize volume",
                    body = "Unifies loudness across Spotify, YouTube Music, SoundCloud, local files, and radio.",
                    checked = settings.normalizeVolume,
                    onChange = { on -> coordinator.setNormalizeVolume(on) },
                )
            },
            {
                SwitchRow(
                    title = "Skip silence",
                    body = "Trims long silent intros and outros.",
                    checked = sound.skipSilence,
                    onChange = { on -> scope.launch { coordinator.setEffects(sound.copy(on = true, skipSilence = on)) } },
                )
            },
            {
                SwitchRow(
                    title = "Mono audio",
                    body = "Combines left and right channels for one ear listening.",
                    checked = sound.mono,
                    onChange = { on -> scope.launch { coordinator.setEffects(sound.copy(on = true, mono = on)) } },
                )
            },
            {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.step4, vertical = Space.step3),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("Headphone crossfeed", style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
                            Text("Blends stereo slightly for a more open speaker stage.", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
                        }
                        Text(
                            "${(sound.crossfeed * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (sound.crossfeed > 0.01f) ValenColors.Primary else ValenColors.Text2,
                        )
                    }
                    Slider(
                        value = sound.crossfeed.coerceIn(0f, 1f),
                        onValueChange = { v -> scope.launch { coordinator.setEffects(sound.copy(on = true, crossfeed = v)) } },
                        valueRange = 0f..1f,
                    )
                }
            },
        ),
        modifier = Modifier.arrive(9),
    )

    Spacer(Modifier.height(Space.step8))
    SectionHeader(title = "Lyrics", modifier = Modifier.arrive(10, ItemArrival.Swing))
    Note(
        "Words come from lrc.red, Lyprio and LiriQo first, then Spotify when you are signed in, " +
            "then LRCLIB.",
        Modifier.arrive(11),
    )
    var translateExpanded by remember { mutableStateOf(false) }
    var customLang by remember(settings.lyricsTranslateLang) { mutableStateOf(settings.lyricsTranslateLang.orEmpty()) }
    Group(
        listOf(
            {
                SwitchRow(
                    title = "Show on the stage",
                    body = "The song's words beside its cover, or in its place on a phone.",
                    checked = settings.lyrics,
                    onChange = coordinator::setLyricsShown,
                )
            },
            {
                SwitchRow(
                    title = "Pen marks",
                    body = "When words are timed one by one, the marker strikes, circles or crosses out some once they are sung.",
                    checked = settings.lyricsMarks,
                    onChange = coordinator::setLyricsMarks,
                )
            },
            {
                SwitchRow(
                    title = "Moving words",
                    body = "Sung words rise a little, held notes ripple and the lines pour after each other. " +
                        "Off keeps that motion, softer.",
                    checked = settings.lyricsMotion,
                    onChange = coordinator::setLyricsMotion,
                )
            },
            {
                SwitchRow(
                    title = "Romanize lyrics",
                    body = "Shows romanized readings under Japanese, Korean, Cyrillic, Chinese, and Greek lines.",
                    checked = settings.lyricsRomanize,
                    onChange = coordinator::setLyricsRomanize,
                )
            },
            {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .tap(onClick = { translateExpanded = !translateExpanded })
                            .padding(horizontal = Space.step4, vertical = Space.step3),
                    ) {
                        Column(Modifier.weight(1f).padding(end = Space.step3)) {
                            Text("Translate lyrics", style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
                            Text("Show inline translations under each lyric line.", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
                        }
                        Text(
                            text = TranslationLanguages.labelFor(settings.lyricsTranslateLang),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (settings.lyricsTranslateLang != null) ValenColors.Primary else ValenColors.Text2,
                        )
                    }
                    AnimatedVisibility(
                        visible = translateExpanded,
                        enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
                        exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(Space.step3),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Space.step3, vertical = Space.step2)
                                .clip(Radii.rowShape)
                                .background(ValenColors.Surface2)
                                .padding(Space.step3),
                        ) {
                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                                verticalArrangement = Arrangement.spacedBy(Space.step2),
                            ) {
                                FilterPill(
                                    label = "Off",
                                    selected = settings.lyricsTranslateLang == null,
                                    onClick = { coordinator.setLyricsTranslateLang(null) },
                                )
                                TranslationLanguages.all.forEach { lang ->
                                    FilterPill(
                                        label = lang.label,
                                        selected = settings.lyricsTranslateLang.equals(lang.code, ignoreCase = true),
                                        onClick = { coordinator.setLyricsTranslateLang(lang.code) },
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                androidx.compose.material3.OutlinedTextField(
                                    value = customLang,
                                    onValueChange = { customLang = it },
                                    placeholder = { Text("Custom code (e.g. vi, th, fa)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).typing(),
                                )
                                QuietButton(
                                    label = "Use",
                                    small = true,
                                    onClick = { coordinator.setLyricsTranslateLang(customLang.trim().takeIf { it.isNotEmpty() }) },
                                )
                            }
                        }
                    }
                }
            },
        ),
        modifier = Modifier.arrive(12),
    )

    Spacer(Modifier.height(Space.step8))
    SectionHeader(title = "Pen frequency", modifier = Modifier.arrive(13, ItemArrival.Swing))
    Note(
        "How often the pen marks the words: about one in nine, one in five (the usual), or one in three.",
        Modifier.arrive(14),
    )
    SegmentedFilter(
        options = PenFrequency.entries,
        selected = settings.lyricsPenFrequency,
        onSelect = coordinator::setLyricsPenFrequency,
        label = { frequency ->
            when (frequency) {
                PenFrequency.SPARSE -> "Sparse"
                PenFrequency.STANDARD -> "Standard"
                PenFrequency.FREQUENT -> "Frequent"
            }
        },
        modifier = Modifier.arrive(15),
    )

    Spacer(Modifier.height(Space.step8))
    SectionHeader(title = "SponsorBlock", modifier = Modifier.arrive(16, ItemArrival.Swing))
    Note(
        "Skips crowd-sourced non-music sections, sponsors, and intros on YouTube Music tracks.",
        Modifier.arrive(17),
    )
    val sb = settings.sponsorBlock
    val sampleDurationMs = 240_000L
    val sampleSegments = remember(sb.enabled, sb.categories) {
        if (!sb.enabled) {
            emptyList()
        } else {
            val slots = listOf(
                0L to 22_000L,
                30_000L to 56_000L,
                92_000L to 128_000L,
                148_000L to 168_000L,
                180_000L to 198_000L,
                214_000L to 240_000L,
            )
            SponsorCategory.entries.mapIndexedNotNull { i, cat ->
                if (cat !in sb.categories) null
                else {
                    val (s, e) = slots[i % slots.size]
                    SponsorSegment("sample-$i", cat, s, e)
                }
            }
        }
    }
    // Live sample rail showing pencil-hatched sections that will be skipped
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step1),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = Space.step3)
            .arrive(18),
    ) {
        ProgressRail(
            valueProvider = { 0.42f },
            enabled = false,
            onScrub = {},
            onCommit = {},
            rest = 8.dp,
            active = 8.dp,
            sponsorSegments = sampleSegments,
            durationMs = sampleDurationMs,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = when {
                !sb.enabled -> "SponsorBlock is off, nothing is marked on the rail."
                sampleSegments.isEmpty() -> "Pick categories below to hatch and skip them on the rail."
                else -> "Hatched parts of the rail are skipped automatically."
            },
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text3,
        )
    }
    Group(
        buildList {
            add {
                SwitchRow(
                    title = "Skip non-music & sponsor segments",
                    body = "Looks up SponsorBlock markers for YouTube Music tracks and jumps past chosen categories.",
                    checked = sb.enabled,
                    onChange = { on -> coordinator.setSponsorBlock { it.copy(enabled = on) } },
                )
            }
            SponsorCategory.entries.forEach { cat ->
                add {
                    SwitchRow(
                        title = cat.label,
                        body = if (cat in sb.categories && sb.enabled) "Hatched and skipped" else "Played normally",
                        checked = sb.enabled && cat in sb.categories,
                        onChange = { on ->
                            coordinator.setSponsorBlock { cur ->
                                val next = if (on) cur.categories + cat else cur.categories - cat
                                cur.copy(enabled = if (on) true else cur.enabled, categories = next)
                            }
                        },
                    )
                }
            }
            add {
                SwitchRow(
                    title = "Show notice when skipping",
                    body = "Pours a brief confirmation with Undo whenever a segment is skipped.",
                    checked = sb.showNotice,
                    onChange = { on -> coordinator.setSponsorBlock { it.copy(showNotice = on) } },
                )
            }
        },
        modifier = Modifier.arrive(19),
    )

    Spacer(Modifier.height(Space.step8))
    SectionHeader(title = "Podcasts", modifier = Modifier.arrive(19, ItemArrival.Swing))
    Note(
        "Playback defaults and feed filtering for podcasts and long-form audio.",
        Modifier.arrive(20),
    )
    val pod = settings.podcasts
    val skipOptions = listOf(10, 15, 30, 45)
    Group(
        listOf(
            {
                SwitchRow(
                    title = "Hide podcasts from music feeds",
                    body = "Keeps long-form podcast uploads out of music mixes, Home shelves, and autoplay.",
                    checked = pod.hideFromMusicFeed,
                    onChange = { on -> coordinator.setPodcasts { it.copy(hideFromMusicFeed = on) } },
                )
            },
            {
                Column(
                    verticalArrangement = Arrangement.spacedBy(Space.step2),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.step4, vertical = Space.step3),
                ) {
                    Text("Default podcast speed", style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        verticalArrangement = Arrangement.spacedBy(Space.step1),
                    ) {
                        PodcastDetector.SPEED_PRESETS.forEach { preset ->
                            val chosen = abs(pod.defaultSpeed - preset) < 0.02f
                            FilterPill(
                                label = formatSpeedLabel(preset),
                                selected = chosen,
                                onClick = { coordinator.setPodcasts { it.copy(defaultSpeed = preset) } },
                            )
                        }
                    }
                }
            },
            {
                Column(
                    verticalArrangement = Arrangement.spacedBy(Space.step2),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.step4, vertical = Space.step3),
                ) {
                    Text("Skip-back interval", style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        verticalArrangement = Arrangement.spacedBy(Space.step1),
                    ) {
                        skipOptions.forEach { sec ->
                            FilterPill(
                                label = "${sec}s",
                                selected = pod.skipBackSec == sec,
                                onClick = { coordinator.setPodcasts { it.copy(skipBackSec = sec) } },
                            )
                        }
                    }
                    Spacer(Modifier.height(Space.step2))
                    Text("Skip-forward interval", style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        verticalArrangement = Arrangement.spacedBy(Space.step1),
                    ) {
                        skipOptions.forEach { sec ->
                            FilterPill(
                                label = "${sec}s",
                                selected = pod.skipForwardSec == sec,
                                onClick = { coordinator.setPodcasts { it.copy(skipForwardSec = sec) } },
                            )
                        }
                    }
                }
            },
            {
                SwitchRow(
                    title = "Trim silence",
                    body = "Shortens dead air and pauses while playing podcasts.",
                    checked = pod.trimSilence,
                    onChange = { on -> coordinator.setPodcasts { it.copy(trimSilence = on) } },
                )
            },
            {
                SwitchRow(
                    title = "Voice boost",
                    body = "Lifts speech presence and cuts low rumble for clearer dialogue.",
                    checked = pod.voiceBoost,
                    onChange = { on -> coordinator.setPodcasts { it.copy(voiceBoost = on) } },
                )
            },
        ),
        modifier = Modifier.arrive(21),
    )
}

private fun formatSpeedLabel(speed: Float): String {
    val hundredths = (speed * 100f).roundToInt()
    return when {
        hundredths % 100 == 0 -> "${hundredths / 100}.0×"
        hundredths % 10 == 0 -> "${hundredths / 100}.${(hundredths / 10) % 10}×"
        else -> "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}×"
    }
}

private enum class CustomizabilitySub(val title: String) {
    Crossfade("Crossfade"),
    Color("Colour"),
    NowPlaying("Now Playing"),
    Navigation("Navigation"),
}

@Composable
private fun CustomizabilityPart(coordinator: PlaybackCoordinator) {
    val settings by coordinator.settings.collectAsState()
    var subName by rememberPageValue<String?>("settings:customizability:sub", null)
    val sub = CustomizabilitySub.entries.firstOrNull { it.name == subName }

    if (sub == null) {
        Note(
            "Personalise how songs transition, Valen's accent colour, navigation, and the Now Playing stage.",
            Modifier.arrive(1),
        )
        val crossfadeSummary = when (settings.effectiveCrossfadeMode()) {
            CrossfadeMode.OFF -> "Off · plays songs back to back"
            CrossfadeMode.AUTO -> "Auto · smooth 5 s equal power blend"
            CrossfadeMode.MANUAL -> "Manual · ${settings.effectiveCrossfadeMs() / 1000} s overlap"
            CrossfadeMode.CROSSMIX -> "Crossmix · adaptive ${settings.effectiveCrossfadeMs() / 1000} s mix"
        }
        val colorSummary = if (settings.coverColour) {
            "From the cover · adapts to playing artwork"
        } else {
            "${settings.colorPreset.label} preset on dark wall"
        }
        val npSummary = buildString {
            append(when (settings.nowPlayingStyle) {
                NowPlayingStyle.IMMERSIVE -> "Immersive (Default)"
                NowPlayingStyle.CLASSIC -> "Classic"
                NowPlayingStyle.ROOM -> "Room"
                NowPlayingStyle.DECK -> "Deck"
                NowPlayingStyle.BEDSIDE -> "Bedside"
                NowPlayingStyle.DRIVE -> "Drive"
            })
            append(" · ")
            append(if (settings.nowPlayingMusicVideo) "Music videos on" else "Cover art only")
            if (settings.nowPlayingVisualizer) append(" · Visualizer on")
        }

        Group(
            rows = listOf(
                {
                    CustomizabilitySubCard(
                        title = "Crossfade",
                        summary = crossfadeSummary,
                        icon = Icons.Rounded.GraphicEq,
                        badgeTint = ValenColors.Primary,
                        onClick = { subName = CustomizabilitySub.Crossfade.name },
                    )
                },
                {
                    CustomizabilitySubCard(
                        title = "Colour",
                        summary = colorSummary,
                        icon = Icons.Rounded.Palette,
                        badgeTint = if (settings.coverColour) ValenColors.Primary else androidx.compose.ui.graphics.Color(settings.colorPreset.seedHex),
                        onClick = { subName = CustomizabilitySub.Color.name },
                    )
                },
                {
                    CustomizabilitySubCard(
                        title = "Now Playing",
                        summary = npSummary,
                        icon = Icons.Rounded.Album,
                        badgeTint = ValenColors.Primary,
                        onClick = { subName = CustomizabilitySub.NowPlaying.name },
                    )
                },
                {
                    CustomizabilitySubCard(
                        title = "Navigation",
                        summary = "${settings.navigationStyle.label} · ${settings.stageChromeMode.label}",
                        icon = Icons.AutoMirrored.Rounded.ViewQuilt,
                        badgeTint = ValenColors.Primary,
                        onClick = { subName = CustomizabilitySub.Navigation.name },
                    )
                },
            ),
            modifier = Modifier.arrive(2),
        )
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(Radii.rowShape)
                .clickable { subName = null }
                .padding(vertical = Space.step2, horizontal = Space.step1),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back to Customizability",
                tint = ValenColors.Text2,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(Space.step2))
            Text(
                text = "Customizability / ${sub.title}",
                style = MaterialTheme.typography.titleMedium,
                color = ValenColors.Text,
            )
        }
        Spacer(Modifier.height(Space.step4))
        when (sub) {
            CustomizabilitySub.Crossfade -> CrossfadeSettingsSection(coordinator)
            CustomizabilitySub.Color -> ColorSubcategory(coordinator)
            CustomizabilitySub.NowPlaying -> NowPlayingSubcategory(coordinator)
            CustomizabilitySub.Navigation -> NavigationSubcategory(coordinator)
        }
    }
}

@Composable
private fun CustomizabilitySubCard(
    title: String,
    summary: String,
    icon: ImageVector,
    badgeTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = modifier
            .fillMaxWidth()
            .tap(onClick = onClick, shape = androidx.compose.ui.graphics.RectangleShape)
            .padding(horizontal = Space.step4, vertical = Space.step3),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(badgeTint.copy(alpha = 0.16f)),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = badgeTint,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = ValenColors.Text)
            Spacer(Modifier.height(2.dp))
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = ValenColors.Text3,
            modifier = Modifier.size(22.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorSubcategory(coordinator: PlaybackCoordinator) {
    val settings by coordinator.settings.collectAsState()
    Note(
        if (settings.coverColour) {
            "The app takes its one colour from the cover that is playing, in soft tones."
        } else {
            "${settings.colorPreset.label} on dark wall, whatever is playing."
        },
        Modifier.arrive(1),
    )
    // Live colour preview card
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radii.cardShape)
            .background(ValenColors.Surface2)
            .padding(Space.step4)
            .arrive(1),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(Radii.artworkShape)
                .background(ValenColors.Primary),
        )
        Column(Modifier.weight(1f)) {
            Text("Live accent preview", style = MaterialTheme.typography.titleSmall, color = ValenColors.Text)
            Text(
                if (settings.coverColour) "Adapts softly to the current cover" else "${settings.colorPreset.label} on dark wall",
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
            )
        }
        Box(
            modifier = Modifier
                .clip(Radii.pillShape)
                .background(ValenColors.Container)
                .padding(horizontal = Space.step3, vertical = 6.dp),
        ) {
            Text("Active", style = MaterialTheme.typography.labelMedium, color = ValenColors.OnContainer)
        }
    }
    Spacer(Modifier.height(Space.step4))
    SegmentedFilter(
        options = listOf(false, true),
        selected = settings.coverColour,
        onSelect = { coordinator.setCoverColour(it) },
        label = { if (it) "From the cover" else "Preset colour" },
        modifier = Modifier.arrive(2),
    )

    AnimatedVisibility(
        visible = !settings.coverColour,
        enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
        exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
    ) {
        Column {
            Spacer(Modifier.height(Space.step5))
            SectionHeader(title = "Colour presets")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                verticalArrangement = Arrangement.spacedBy(Space.step2),
                modifier = Modifier.fillMaxWidth(),
            ) {
                ColorPreset.entries.forEach { preset ->
                    val chosen = settings.colorPreset == preset
                    val swatch = Color(preset.seedHex)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        modifier = Modifier
                            .clip(Radii.pillShape)
                            .background(if (chosen) ValenColors.Container else ValenColors.Surface)
                            .border(
                                width = 1.dp,
                                color = if (chosen) ValenColors.Primary.copy(alpha = 0.6f) else ValenColors.Hairline,
                                shape = Radii.pillShape,
                            )
                            .clickable { coordinator.setColorPreset(preset) }
                            .padding(horizontal = Space.step3, vertical = 8.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(swatch),
                        ) {
                            if (chosen) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = Color.Black.copy(alpha = 0.78f),
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (chosen) ValenColors.OnContainer else ValenColors.Text,
                        )
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(Space.step8))
    SectionHeader(title = "Motion & blur", modifier = Modifier.arrive(3, ItemArrival.Swing))
    val speedOptions = listOf(0f, 0.5f, 1.0f, 1.5f, 2.0f)
    SegmentedFilter(
        options = speedOptions,
        selected = speedOptions.minBy { abs(it - settings.motionSpeed) },
        onSelect = coordinator::setMotionSpeed,
        label = { if (it == 0f) "Off" else "${it}×" },
        modifier = Modifier.arrive(4),
    )
    Spacer(Modifier.height(Space.step3))
    Group(
        listOf {
            SwitchRow(
                title = "Element blur",
                body = "Soft depth blur on inactive lyric lines and glass overlays.",
                checked = settings.elementBlur,
                onChange = coordinator::setElementBlur,
            )
        },
        modifier = Modifier.arrive(5),
    )
}

@Composable
private fun NowPlayingSubcategory(coordinator: PlaybackCoordinator) {
    val settings by coordinator.settings.collectAsState()
    Note(
        "Choose how the Now Playing stage looks and whether lightweight music videos appear behind the cover.",
        Modifier.arrive(1),
    )

    StageStyleGallery(
        selected = settings.nowPlayingStyle,
        onSelect = coordinator::setNowPlayingStyle,
        modifier = Modifier.arrive(2),
    )

    Spacer(Modifier.height(Space.step6))
    Group(
        listOf(
            {
                SwitchRow(
                    title = "Music videos on stage",
                    body = "Fetches lightweight muted music videos for the Immersive and Room stages when available.",
                    checked = settings.nowPlayingMusicVideo,
                    onChange = coordinator::setNowPlayingMusicVideo,
                )
            },
            {
                SwitchRow(
                    title = "Graffiti visualizer in background",
                    body = "Sprays a graffiti piece that moves to the beat with wet drips and splatters across Now Playing backgrounds.",
                    checked = settings.nowPlayingVisualizer,
                    onChange = coordinator::setNowPlayingVisualizer,
                )
            },
            {
                SwitchRow(
                    title = "Lyrics on stage",
                    body = "Show synchronised lyrics beside the cover in Now Playing.",
                    checked = settings.lyrics,
                    onChange = coordinator::setLyricsShown,
                )
            },
            {
                SwitchRow(
                    title = "Element blur",
                    body = "Soft depth blur on inactive lyric lines.",
                    checked = settings.elementBlur,
                    onChange = coordinator::setElementBlur,
                )
            },
        ),
        modifier = Modifier.arrive(3),
    )
}

@Composable
private fun NavigationSubcategory(coordinator: PlaybackCoordinator) {
    val settings by coordinator.settings.collectAsState()
    Note(
        "Choose where navigation sits on wide windows.",
        Modifier.arrive(1),
    )

    NavigationStyleGallery(
        selected = settings.navigationStyle,
        onSelect = coordinator::setNavigationStyle,
        modifier = Modifier.padding(end = Space.step4).arrive(2),
    )
}

@Composable
private fun SettingsSearchResults(
    query: String,
    matches: List<SettingsSearchEntry>,
    onPick: (SettingsSearchEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = modifier,
    ) {
        if (matches.isEmpty()) {
            Text(
                text = "Nothing matches \"$query\".",
                style = MaterialTheme.typography.bodyMedium,
                color = ValenColors.Text2,
                modifier = Modifier.padding(Space.step2),
            )
        } else {
            Group(
                matches.map { entry ->
                    {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 60.dp)
                                .tap(onClick = { onPick(entry) })
                                .padding(horizontal = Space.step4, vertical = Space.step3),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(ValenColors.Fill),
                            ) {
                                Icon(entry.part.icon, contentDescription = null, tint = ValenColors.Text2, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(Space.step3))
                            Column(Modifier.weight(1f)) {
                                Text(entry.title, style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
                                Text(entry.part.title, style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
                            }
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = ValenColors.Text3, modifier = Modifier.size(20.dp))
                        }
                    }
                },
            )
        }
    }
}

/** Switches for trying things out before their time. */
@Composable
private fun TestPart(coordinator: PlaybackCoordinator) {
    val settings by coordinator.settings.collectAsState()
    Note(
        "For trying things out. Nothing here changes your music or your listening. Your week waits on Home " +
            "by itself at the end of each week, on Sunday and Monday.",
        Modifier.arrive(1),
    )
    Group(
        listOf {
            SwitchRow(
                title = "Your week on Home",
                body = "Shows the Your week card on Home and in your profile now, not only at the end of the week.",
                checked = settings.recapAlways,
                onChange = coordinator::setRecapAlways,
            )
        },
        modifier = Modifier.arrive(2),
    )
}

@Composable
private fun DownloadsPart(
    coordinator: PlaybackCoordinator,
    onOpenFolders: (() -> Unit)? = null,
) {
    val shelf = coordinator.offline ?: return
    val settings by coordinator.settings.collectAsState()
    Note(
        "A downloaded playlist plays with no network and no account needed. Each song is the best stream its service offers, " +
            "kept as it came (only tagged, never encoded again). Spotify songs are kept as the same recording from " +
            "YouTube Music or SoundCloud, so Spotify is never asked for anything.",
        Modifier.arrive(1),
    )
    val offline by shelf.state.collectAsState()
    Group(
        listOf(
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .padding(horizontal = Space.step4, vertical = Space.step3),
                ) {
                    Column(Modifier.weight(1f).padding(end = Space.step4)) {
                        Text(text = "Folder", style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
                        Text(
                            text = app.valen.ui.shortFolder(shelf.folder),
                            style = MaterialTheme.typography.bodySmall,
                            color = ValenColors.Text2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    rememberFolderOpener(shelf.folder)?.let { open -> QuietButton(label = "Open", small = true, onClick = open) }
                }
            },
            {
                AboutRow(
                    "Kept",
                    when (val n = offline.files) {
                        0 -> "No songs yet"
                        1 -> "1 song"
                        else -> "$n songs"
                    },
                )
            },
            {
                SwitchRow(
                    title = "Offline playlist",
                    body = "A list in your library of every song that plays with no network: downloaded, or kept whole after a listen.",
                    checked = settings.offlineList,
                    onChange = coordinator::setOfflineList,
                )
            },
        ),
        modifier = Modifier.arrive(2),
    )

    coordinator.backup?.let { backup ->
        val scope = LocalAppScope.current
        var backupBusy by androidx.compose.runtime.remember { mutableStateOf(false) }
        Spacer(Modifier.height(Space.step8))
        SectionHeader(title = "Backup & restore", modifier = Modifier.arrive(3, ItemArrival.Swing))
        Note(
            "Exports playlists, stats, and preferences to a clean .zip archive. Accounts and secrets are never included.",
            Modifier.arrive(4),
        )
        Group(
            listOf {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.step4, vertical = Space.step3),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Archive", style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
                        Text(
                            app.valen.ui.shortFolder((backup.defaultArchive.parentFile ?: backup.defaultArchive).absolutePath),
                            style = MaterialTheme.typography.bodySmall,
                            color = ValenColors.Text2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    QuietButton(
                        label = if (backupBusy) "Working…" else "Export",
                        small = true,
                        onClick = {
                            if (backupBusy) return@QuietButton
                            backupBusy = true
                            scope.launch {
                                backup.exportBackup()
                                    .onSuccess { coordinator.confirm("Backup saved: ${it.name}") }
                                    .onFailure { coordinator.confirm(it.message ?: "Backup failed") }
                                backupBusy = false
                            }
                        },
                    )
                    QuietButton(
                        label = "Restore",
                        small = true,
                        onClick = {
                            if (backupBusy) return@QuietButton
                            backupBusy = true
                            scope.launch {
                                backup.restoreBackup()
                                    .onSuccess { count -> coordinator.confirm("Restored $count files; restart to reload") }
                                    .onFailure { coordinator.confirm(it.message ?: "No backup found") }
                                backupBusy = false
                            }
                        },
                    )
                }
            },
            modifier = Modifier.arrive(5),
        )
    }

    Spacer(Modifier.height(Space.step8))
    SectionHeader(title = "Local folders", modifier = Modifier.arrive(6, ItemArrival.Swing))
    Note(
        "Choose which folders on this device are scanned for local music and shown in the folder browser.",
        Modifier.arrive(7),
    )
    val folderPrefs = settings.localFolders
    val activeRules = if (folderPrefs.mode == FolderFilterMode.BLACKLIST) folderPrefs.excludedFolders else folderPrefs.includedFolders
    var newRule by remember { mutableStateOf("") }
    Group(
        buildList {
            if (onOpenFolders != null) {
                add {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.step3),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = Layout.rowHeight)
                            .tap(onClick = onOpenFolders)
                            .padding(horizontal = Space.step4, vertical = Space.step3),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = ValenColors.Primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Browse local folders",
                                style = MaterialTheme.typography.titleMedium,
                                color = ValenColors.Text,
                            )
                            Text(
                                text = when (folderPrefs.mode) {
                                    FolderFilterMode.BLACKLIST -> when (val n = folderPrefs.excludedFolders.size) {
                                        0 -> "Scanning every folder"
                                        1 -> "1 folder skipped"
                                        else -> "$n folders skipped"
                                    }
                                    FolderFilterMode.WHITELIST -> when (val n = folderPrefs.includedFolders.size) {
                                        0 -> "All folders scanned"
                                        1 -> "Only scanning 1 folder"
                                        else -> "Only scanning $n folders"
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = ValenColors.Text2,
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = ValenColors.Text3,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            add {
                Column(
                    verticalArrangement = Arrangement.spacedBy(Space.step3),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Space.step4, vertical = Space.step3),
                ) {
                    SegmentedFilter(
                        options = FolderFilterMode.entries,
                        selected = folderPrefs.mode,
                        onSelect = { m -> coordinator.setLocalFolders { it.copy(mode = m) } },
                        label = { it.label },
                    )
                    if (activeRules.isEmpty()) {
                        Text(
                            text = if (folderPrefs.mode == FolderFilterMode.BLACKLIST) "No folders skipped." else "No folders picked yet (scanning all).",
                            style = MaterialTheme.typography.bodySmall,
                            color = ValenColors.Text3,
                        )
                    } else {
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(Space.step2),
                            verticalArrangement = Arrangement.spacedBy(Space.step2),
                        ) {
                            activeRules.forEach { rule ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(Space.step1),
                                    modifier = Modifier
                                        .clip(Radii.pillShape)
                                        .background(ValenColors.Surface2)
                                        .padding(start = Space.step3, end = Space.step1, top = 4.dp, bottom = 4.dp),
                                ) {
                                    Text(
                                        text = rule,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = ValenColors.Text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    IconTap(
                                        icon = Icons.Rounded.Close,
                                        label = "Remove $rule",
                                        onClick = {
                                            coordinator.setLocalFolders { cur ->
                                                if (cur.mode == FolderFilterMode.BLACKLIST) {
                                                    cur.copy(excludedFolders = cur.excludedFolders.filterNot { it == rule })
                                                } else {
                                                    cur.copy(includedFolders = cur.includedFolders.filterNot { it == rule })
                                                }
                                            }
                                        },
                                        tint = ValenColors.Text3,
                                        iconSize = 15.dp,
                                        size = 28.dp,
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        LinkField(
                            value = newRule,
                            onValueChange = { newRule = it.take(240) },
                            placeholder = "Folder name or path (e.g. WhatsApp Audio)",
                            icon = Icons.Rounded.FolderOpen,
                            modifier = Modifier.weight(1f),
                        )
                        QuietButton(
                            label = "Add",
                            small = true,
                            enabled = newRule.trim().isNotEmpty(),
                            onClick = {
                                val clean = newRule.trim()
                                if (clean.isNotEmpty()) {
                                    coordinator.setLocalFolders { cur ->
                                        if (cur.mode == FolderFilterMode.BLACKLIST) {
                                            if (cur.excludedFolders.any { it.equals(clean, ignoreCase = true) }) cur
                                            else cur.copy(excludedFolders = cur.excludedFolders + clean)
                                        } else {
                                            if (cur.includedFolders.any { it.equals(clean, ignoreCase = true) }) cur
                                            else cur.copy(includedFolders = cur.includedFolders + clean)
                                        }
                                    }
                                    newRule = ""
                                }
                            },
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        QuietButton(
                            label = "Reset default exclusions",
                            small = true,
                            onClick = {
                                coordinator.setLocalFolders {
                                    it.copy(excludedFolders = FolderFilterPrefs.DEFAULT_EXCLUDED_NAMES)
                                }
                            },
                        )
                    }
                }
            }
        },
        modifier = Modifier.arrive(8),
    )
}

@Composable
private fun AboutPart(
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager?,
    onAbout: () -> Unit,
    onCleared: () -> Unit,
) {
    val scope = LocalAppScope.current
    val feed = LocalHomeFeed.current
    val settings by coordinator.settings.collectAsState()
    Spacer(Modifier.height(Space.step2))
    Group(
        listOf(
            { AboutRow("Version", coordinator.version) },
            { AboutRow("Licence", "GPL-3.0") },
            { AboutRow("Playback built on", "Orpheon") },
            { AboutRow("Interface after", "Mochy Music, Orpheon") },
        ),
        modifier = Modifier.arrive(1),
    )
    Spacer(Modifier.height(Space.step3))
    val whatsNew = app.valen.ui.update.LocalWhatsNew.current
    Row(horizontalArrangement = Arrangement.spacedBy(Space.step2), modifier = Modifier.arrive(2)) {
        QuietButton(label = "Who made Valen", icon = Icons.Rounded.Info, onClick = onAbout)
        QuietButton(label = "What's new", icon = Icons.Rounded.NewReleases, onClick = whatsNew::show)
    }

    coordinator.updates?.let { updates ->
        Spacer(Modifier.height(Space.step8))
        SectionHeader(title = "Updates", modifier = Modifier.arrive(3, ItemArrival.Swing))
        UpdatesGroup(updates, settings.updates, onChange = coordinator::setUpdates, modifier = Modifier.arrive(4))
    }

    val crashAccess = app.valen.ui.rememberCrashLogAccess()
    var crashLog by remember(crashAccess) { mutableStateOf(crashAccess?.read()) }
    if (!crashLog.isNullOrBlank()) {
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        Spacer(Modifier.height(Space.step8))
        SectionHeader(title = "Diagnostics", modifier = Modifier.arrive(5, ItemArrival.Swing))
        Note(
            "A crash report was saved from a previous run. Copy it to share the exact error trace.",
            Modifier.arrive(6),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Space.step2), modifier = Modifier.arrive(6)) {
            QuietButton(
                label = "Copy last crash log",
                onClick = {
                    crashLog?.let { text ->
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
                        coordinator.confirm("Crash log copied")
                    }
                },
            )
            QuietButton(
                label = "Dismiss",
                onClick = {
                    crashAccess?.clear()
                    crashLog = null
                    coordinator.confirm("Crash log cleared")
                },
            )
        }
    }

    Spacer(Modifier.height(Space.step8))
    SectionHeader(title = "Your data", modifier = Modifier.arrive(5, ItemArrival.Swing))
    Note("Playlists, listening, pictures and settings are kept on this device.", Modifier.arrive(6))
    Box(Modifier.arrive(7)) {
        ClearData(
            onClear = {
                scope.launch {
                    // Pictures first, while the settings and playlists still say which are ours.
                    forgetPicture(settings.avatar)
                    forgetPicture(settings.banner)
                    playlists?.library?.playlists?.value?.forEach { forgetPicture(it.artworkUrl) }
                    playlists?.library?.clear()
                    feed.forYou = emptyList()
                    coordinator.clearData()
                    onCleared()
                }
            },
        )
    }
}

/** The About part's line in the index while an update is under way; null when there is none to speak of. */
private fun updateSummary(state: UpdateState?): String? = when (state) {
    is UpdateState.Available -> "Valen ${state.release.version} is out"
    is UpdateState.Downloading -> "Downloading Valen ${state.release.version}"
    is UpdateState.Ready -> "Valen ${state.release.version} is ready to install"
    is UpdateState.Installing -> "Installing Valen ${state.release.version}"
    is UpdateState.Installed -> "Valen ${state.release.version} opens next time"
    else -> null
}

/**
 * Updates from Valen's GitHub releases: where they stand, with the one press that moves them on,
 * then the two choices (looking by itself, test builds). The row's words change in place, as the
 * notebook's do: the old line fades as the new one rises, and a download fills a rail under them.
 */
@Composable
private fun UpdatesGroup(updates: Updates, prefs: UpdatePrefs, onChange: ((UpdatePrefs) -> UpdatePrefs) -> Unit, modifier: Modifier = Modifier) {
    val state by updates.state.collectAsState()
    val current = remember(updates) { ValenVersion.parse(updates.current) }
    Group(
        listOf(
            { UpdateRow(updates, state) },
            {
                SwitchRow(
                    title = "Update by itself",
                    body = when (updates.route) {
                        UpdateRoute.Itself -> "Looks on GitHub a few times a day and puts a new version in place for the next start."
                        UpdateRoute.System -> "Looks on GitHub a few times a day and downloads a new version off mobile data. Installing takes one press."
                        UpdateRoute.Tell -> "Looks on GitHub a few times a day and says when a new version is out."
                    },
                    checked = prefs.check,
                    onChange = { on -> onChange { it.copy(check = on) } },
                )
            },
            {
                SwitchRow(
                    title = "Test builds",
                    body = "Early versions, before they are a release. They can break.",
                    checked = prefs.takesTestBuilds(current),
                    onChange = { on -> onChange { it.copy(testBuilds = on) } },
                )
            },
        ),
        modifier = modifier,
    )
}

/** Where the update stands, in a title and a line, with the press that moves it on. */
@Composable
private fun UpdateRow(updates: Updates, state: UpdateState) {
    val reduced = LocalReducedMotion.current
    val words = updateWords(updates, state)
    val sheet = app.valen.ui.update.LocalUpdateSheet.current
    // With a release on show, the row opens its sheet: what changed, the file, the presses.
    val hasRelease = state is UpdateState.Available || state is UpdateState.Downloading || state is UpdateState.Ready ||
        state is UpdateState.Installing || state is UpdateState.Installed || (state as? UpdateState.Failed)?.release != null
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (hasRelease) Modifier.tap(onClick = sheet::show) else Modifier)
            .heightIn(min = 72.dp)
            .padding(horizontal = Space.step4, vertical = Space.step3),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AnimatedContent(
                targetState = words,
                transitionSpec = {
                    if (reduced) {
                        fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
                    } else {
                        (fadeIn(Motion.enter()) + slideInVertically(Motion.enter()) { it / 3 }) togetherWith fadeOut(Motion.exit())
                    }
                },
                contentKey = { it.title to it.body },
                label = "updateWords",
                modifier = Modifier.weight(1f).padding(end = Space.step4),
            ) { shown ->
                Column {
                    Text(shown.title, style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(shown.body, style = MaterialTheme.typography.bodySmall, color = if (shown.trouble) ValenColors.Danger else ValenColors.Text2)
                }
            }
            UpdateAction(updates, state)
        }
        val downloading = state as? UpdateState.Downloading
        AnimatedVisibility(
            visible = downloading != null,
            enter = fadeIn(Motion.enter()) + expandVertically(Motion.enter()),
            exit = fadeOut(Motion.exit()) + shrinkVertically(Motion.exit()),
        ) {
            val fraction by animateFloatAsState(downloading?.fraction ?: 1f, Motion.standard(), label = "updateRail")
            ProgressRail(fraction = fraction, modifier = Modifier.padding(top = Space.step3))
        }
    }
}

/** The one press an update's state asks for, if any. */
@Composable
private fun UpdateAction(updates: Updates, state: UpdateState) {
    when (state) {
        is UpdateState.Available ->
            if (updates.route == UpdateRoute.Tell) QuietButton(label = "Open", small = true, onClick = { updates.openPage(state.release) })
            else PrimaryButton(label = "Update", small = true, onClick = updates::update)
        is UpdateState.Ready -> PrimaryButton(label = "Install", small = true, onClick = updates::update)
        is UpdateState.Installed -> PrimaryButton(label = "Restart", small = true, onClick = updates::restart)
        is UpdateState.Failed -> QuietButton(label = "Try again", small = true, onClick = if (state.release != null) updates::update else updates::check)
        UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Installing -> Unit
        else -> QuietButton(label = "Check", small = true, onClick = updates::check)
    }
}

private data class UpdateWords(val title: String, val body: String, val trouble: Boolean = false)

private fun updateWords(updates: Updates, state: UpdateState): UpdateWords = when (state) {
    UpdateState.Off -> UpdateWords("Not looking", "Valen ${updates.current}. Check looks once.")
    UpdateState.Idle -> UpdateWords("Valen ${updates.current}", "Looks for a new version shortly")
    UpdateState.Checking -> UpdateWords("Looking for a new version", "On GitHub")
    is UpdateState.UpToDate -> UpdateWords("Up to date", "Valen ${updates.current} · looked ${agoText(state.at)}")
    is UpdateState.Available -> UpdateWords(
        "Valen ${state.release.version} is out",
        updates.elsewhere ?: listOfNotNull(if (state.release.test) "Test build" else null, sizeText(state.release.asset.size)).joinToString(" · "),
    )
    is UpdateState.Downloading -> UpdateWords("Downloading Valen ${state.release.version}", "${sizeText(state.done)} of ${sizeText(state.total)}")
    is UpdateState.Ready -> UpdateWords("Valen ${state.release.version} is ready", "Downloaded and checked")
    is UpdateState.Installing -> UpdateWords("Installing Valen ${state.release.version}", "The system finishes it")
    is UpdateState.Installed -> UpdateWords("Valen ${state.release.version} is ready", "It opens next time Valen starts")
    is UpdateState.Failed -> UpdateWords(if (state.release != null) "The update did not finish" else "Could not look for updates", state.reason, trouble = true)
}

/** "just now", "12 min ago", "3 h ago", "2 days ago". */
private fun agoText(at: Long): String {
    val minutes = ((System.currentTimeMillis() - at) / 60_000).coerceAtLeast(0)
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 48 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} days ago"
    }
}

/** A file's size the way people say it: "121 MB", "860 KB". */
private fun sizeText(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes >= 1_000_000 -> "${(bytes + 500_000) / 1_000_000} MB"
    else -> "${(bytes + 500) / 1000} KB"
}.ifEmpty { "0 KB" }

/** The line under a group's title that says what the group does. */
@Composable
internal fun Note(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = ValenColors.Text2,
        modifier = modifier.padding(bottom = Space.step4),
    )
}

/** A setting that is on or off: its name, a line saying what it does, and the switch. The row is the press. */
@Composable
internal fun SwitchRow(title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .tap(onClick = { onChange(!checked) }, role = Role.Switch)
            .padding(horizontal = Space.step4, vertical = Space.step3),
    ) {
        Column(Modifier.weight(1f).padding(end = Space.step4)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = ValenColors.Text)
            Text(text = body, style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2)
        }
        Toggle(checked = checked, onChange = onChange, label = title)
    }
}

@Composable
private fun AboutRow(label: String, value: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = Space.step4),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = ValenColors.Text,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = ValenColors.Text2,
        )
    }
}

/** A service in the preference order, moved a place at a time; no drag gesture to misread. */
@Composable
private fun SourceRow(
    position: Int,
    provider: ProviderId,
    canRise: Boolean,
    canFall: Boolean,
    onRise: () -> Unit,
    onFall: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .padding(start = Space.step3, end = Space.step2),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(ValenColors.Fill),
        ) {
            Text(text = "$position", style = timeStyle(), color = ValenColors.Text)
        }
        Text(
            text = provider.label,
            style = MaterialTheme.typography.titleMedium,
            color = ValenColors.Text,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Space.step3),
        )
        IconTap(
            icon = Icons.Rounded.KeyboardArrowUp,
            label = "Move ${provider.label} up",
            onClick = onRise,
            enabled = canRise,
            tint = ValenColors.Text,
            iconSize = 24.dp,
        )
        IconTap(
            icon = Icons.Rounded.KeyboardArrowDown,
            label = "Move ${provider.label} down",
            onClick = onFall,
            enabled = canFall,
            tint = ValenColors.Text,
            iconSize = 24.dp,
        )
    }
}

private fun List<ProviderId>.moved(from: Int, to: Int): List<ProviderId> {
    if (from !in indices || to !in indices) return this
    return toMutableList().also { it.add(to, it.removeAt(from)) }
}

/**
 * Starting over: one button, and a second, plain question before anything goes. Service sign-ins
 * are the browser's and are kept.
 */
@Composable
private fun ClearData(onClear: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    AnimatedContent(
        targetState = asking,
        transitionSpec = { (fadeIn(Motion.enter()) + scaleIn(Motion.enter(), initialScale = 0.96f)) togetherWith fadeOut(Motion.exit()) },
        label = "clearData",
    ) { open ->
        if (!open) {
            QuietButton(label = "Clear data", icon = Icons.Rounded.DeleteForever, contentColor = ValenColors.Danger, onClick = { asking = true })
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radii.cardShape)
                    .background(ValenColors.Surface)
                    .padding(Space.step5),
            ) {
                Text("Start over?", style = MaterialTheme.typography.headlineMedium, color = ValenColors.Text)
                Spacer(Modifier.height(Space.step2))
                Text(
                    "This removes your playlists, listening, pictures and settings, then opens the welcome again. Your connected accounts stay.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ValenColors.Text2,
                )
                Spacer(Modifier.height(Space.step4))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.step2)) {
                    QuietButton(label = "Clear everything", icon = Icons.Rounded.DeleteForever, contentColor = ValenColors.Danger, onClick = {
                        asking = false
                        onClear()
                    })
                    QuietButton(label = "Keep", onClick = { asking = false })
                }
            }
        }
    }
}
