/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.profile

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.core.ListeningLog
import app.valen.core.PlaybackCoordinator
import app.valen.core.ProviderId
import app.valen.core.SessionState
import app.valen.core.SocialProfile
import app.valen.ui.LocalAppScope
import app.valen.ui.SystemBack
import app.valen.ui.artist.BrowsePage
import app.valen.ui.artist.LocalBrowser
import app.valen.ui.artwork.ArtworkTones
import app.valen.ui.artwork.rememberSettledTones
import app.valen.ui.components.AmbientWash
import app.valen.ui.components.ArtistBubble
import app.valen.ui.components.Artwork
import app.valen.ui.components.ArtworkSquare
import app.valen.ui.components.ContentColumn
import app.valen.ui.components.ItemArrival
import app.valen.ui.components.KineticText
import app.valen.ui.components.PageBottom
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.ScrollPage
import app.valen.ui.components.SectionHeader
import app.valen.ui.components.Tag
import app.valen.ui.components.arrive
import app.valen.ui.components.bleed
import app.valen.ui.components.glyph
import app.valen.ui.components.hoverLift
import app.valen.ui.components.IconTap
import app.valen.ui.components.markerSwipe
import app.valen.ui.components.pasted
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import app.valen.ui.typing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.hypot

/**
 * The profile. An editorial public-profile header with Valen's 3D CRT television standing in front
 * of a full-bleed atmospheric banner, editable name, interactive Followers & Following counts from
 * a connected social service, Top artists, Public playlists, and personal listening statistics.
 */
@Composable
fun ProfileScreen(
    coordinator: PlaybackCoordinator,
    modifier: Modifier = Modifier,
    onOpenSettings: (() -> Unit)? = null,
) {
    val settings by coordinator.settings.collectAsState()
    val log by coordinator.stats.log.collectAsState()
    val sessions by coordinator.sessions.collectAsState()
    val reviveTick by coordinator.reviveTick.collectAsState()
    val reduced = LocalReducedMotion.current

    val socialProviders = remember(sessions, coordinator) {
        coordinator.socialProviders()
    }
    var chosenProvider by remember { mutableStateOf<ProviderId?>(null) }
    val selectedProvider = chosenProvider?.takeIf { it in socialProviders } ?: socialProviders.firstOrNull()

    var socialProfiles by remember { mutableStateOf<Map<ProviderId, SocialProfile>>(emptyMap()) }
    LaunchedEffect(socialProviders) {
        if (socialProfiles.keys.any { it !in socialProviders }) {
            socialProfiles = socialProfiles.filterKeys { it in socialProviders }
        }
    }
    LaunchedEffect(selectedProvider, reviveTick) {
        val target = selectedProvider ?: return@LaunchedEffect
        val loaded = try {
            coordinator.mySocialProfile(target)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (loaded != null) {
            socialProfiles = socialProfiles + (target to loaded)
        }
    }
    val socialProfile = selectedProvider?.let { socialProfiles[it] }

    var stack by remember { mutableStateOf<List<ProfileDest>>(emptyList()) }
    var forward by remember { mutableStateOf(true) }
    val current: ProfileDest = stack.lastOrNull() ?: ProfileDest.Me

    fun push(dest: ProfileDest) {
        forward = true
        val existing = stack.indexOf(dest)
        stack = if (existing >= 0) stack.take(existing + 1) else stack + dest
    }

    fun pop() {
        if (stack.isEmpty()) return
        forward = false
        stack = stack.dropLast(1)
    }

    SystemBack(enabled = stack.isNotEmpty()) { pop() }

    AnimatedContent(
        targetState = current,
        transitionSpec = {
            if (reduced) {
                fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade())
            } else {
                val enter = fadeIn(Motion.enter()) +
                    slideInHorizontally(Motion.enter()) { w -> if (forward) w / 8 else -w / 8 } +
                    scaleIn(Motion.enter(), initialScale = 0.985f)
                val exit = fadeOut(Motion.exit()) +
                    slideOutHorizontally(Motion.exit()) { w -> if (forward) -w / 8 else w / 8 } +
                    scaleOut(Motion.exit(), targetScale = 0.985f)
                enter togetherWith exit
            } using SizeTransform(clip = false) { _, _ -> Motion.liquid() }
        },
        label = "profileNavigation",
        modifier = modifier.fillMaxSize(),
    ) { dest ->
        when (dest) {
            ProfileDest.Me -> MyProfilePage(
                coordinator = coordinator,
                name = settings.profileName,
                avatar = settings.avatar,
                banner = settings.banner,
                privateMode = settings.privateMode,
                log = log,
                socialProvider = selectedProvider,
                socialProviders = socialProviders,
                social = socialProfile,
                canConnectSpotify = ProviderId.SPOTIFY in coordinator.services &&
                    sessions[ProviderId.SPOTIFY] !is SessionState.Connected,
                onSelectProvider = { chosenProvider = it },
                onOpenFollows = { tab, provider, p ->
                    val owner = settings.profileName.ifBlank { p?.name?.takeIf { n -> n.isNotBlank() } ?: provider.short }
                    push(
                        ProfileDest.Follows(
                            provider = provider,
                            userId = null,
                            ownerName = owner,
                            initialTab = tab,
                            followersCount = p?.followersCount,
                            followingCount = p?.followingCount,
                            availableProviders = socialProviders,
                        ),
                    )
                },
                onOpenSettings = onOpenSettings,
            )
            is ProfileDest.Follows -> FollowsPage(
                dest = dest,
                coordinator = coordinator,
                onBack = { pop() },
                onOpenUser = { person ->
                    push(ProfileDest.User(person.provider, person.id, person.name, person.imageUrl))
                },
            )
            is ProfileDest.User -> PublicUserProfilePage(
                dest = dest,
                coordinator = coordinator,
                onBack = { pop() },
                onOpenFollows = { tab, profile ->
                    push(
                        ProfileDest.Follows(
                            provider = profile.provider,
                            userId = profile.id,
                            ownerName = profile.name,
                            initialTab = tab,
                            followersCount = profile.followersCount,
                            followingCount = profile.followingCount,
                        ),
                    )
                },
            )
        }
    }
}

@Composable
private fun MyProfilePage(
    coordinator: PlaybackCoordinator,
    name: String,
    avatar: String?,
    banner: String?,
    privateMode: Boolean,
    log: ListeningLog,
    socialProvider: ProviderId?,
    socialProviders: List<ProviderId>,
    social: SocialProfile?,
    canConnectSpotify: Boolean,
    onSelectProvider: (ProviderId) -> Unit,
    onOpenFollows: (FollowTab, ProviderId, SocialProfile?) -> Unit,
    onOpenSettings: (() -> Unit)? = null,
) {
    val chrome = LocalChrome.current
    val scope = LocalAppScope.current
    val browser = LocalBrowser.current
    val pickAvatar = rememberPicturePicker(PictureKind.Avatar) { coordinator.setAvatar(it) }
    val pickBanner = rememberPicturePicker(PictureKind.Banner) { coordinator.setBanner(it) }

    val heroPicture = avatar ?: social?.imageUrl
    val tones = rememberSettledTones(banner ?: heroPicture)
    val topArtists = remember(log) { log.topArtists(10) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val compact = chrome.compact
        val bannerHeight = (if (compact) 180.dp else 236.dp) + chrome.top
        val room = maxWidth - chrome.start - chrome.gutter * 2
        val tvWidth = if (compact) room.coerceIn(156.dp, 200.dp) else 204.dp
        val overlap = if (compact) 78.dp else 98.dp
        val bubbleSize = if (compact) 104.dp else 132.dp
        val cardSize = if (compact) 140.dp else 168.dp

        ScrollPage(key = "profile", modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxWidth().height(bannerHeight)) {
                Banner(url = banner, tones = tones, modifier = Modifier.fillMaxSize())
                if (compact && onOpenSettings != null) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = chrome.top + Space.step4, end = chrome.gutter)
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.42f))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape),
                    ) {
                        IconTap(
                            icon = Icons.Rounded.Settings,
                            label = "Settings",
                            onClick = onOpenSettings,
                            tint = ValenColors.Text,
                            iconSize = 20.dp,
                            size = 40.dp,
                        )
                    }
                }
            }

            Box(modifier = Modifier.fillMaxWidth().pullUp(overlap)) {
                ContentColumn {
                    if (compact) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            CrtTv(
                                picture = heroPicture,
                                onTune = pickAvatar,
                                modifier = Modifier.width(tvWidth).arrive(0, ItemArrival.Slap),
                            )
                            Spacer(Modifier.height(Space.step4))
                            EditorialIdentity(
                                name = name,
                                fallbackName = social?.name,
                                centered = true,
                                socialProvider = socialProvider,
                                socialProviders = socialProviders,
                                social = social,
                                canConnectSpotify = canConnectSpotify,
                                hasPicture = avatar != null,
                                hasBanner = banner != null,
                                onName = coordinator::setProfileName,
                                onPicture = pickAvatar,
                                onBanner = pickBanner,
                                onRemovePicture = avatar?.let { uri -> { forgetPicture(uri); coordinator.setAvatar(null) } },
                                onRemoveBanner = banner?.let { uri -> { forgetPicture(uri); coordinator.setBanner(null) } },
                                onSelectProvider = onSelectProvider,
                                onOpenFollows = onOpenFollows,
                                onConnectSpotify = { scope.launch { coordinator.connect(ProviderId.SPOTIFY) } },
                            )
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(Space.step6),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            CrtTv(
                                picture = heroPicture,
                                onTune = pickAvatar,
                                modifier = Modifier.width(tvWidth).arrive(0, ItemArrival.Slap),
                            )
                            EditorialIdentity(
                                name = name,
                                fallbackName = social?.name,
                                centered = false,
                                socialProvider = socialProvider,
                                socialProviders = socialProviders,
                                social = social,
                                canConnectSpotify = canConnectSpotify,
                                hasPicture = avatar != null,
                                hasBanner = banner != null,
                                onName = coordinator::setProfileName,
                                onPicture = pickAvatar,
                                onBanner = pickBanner,
                                onRemovePicture = avatar?.let { uri -> { forgetPicture(uri); coordinator.setAvatar(null) } },
                                onRemoveBanner = banner?.let { uri -> { forgetPicture(uri); coordinator.setBanner(null) } },
                                onSelectProvider = onSelectProvider,
                                onOpenFollows = onOpenFollows,
                                onConnectSpotify = { scope.launch { coordinator.connect(ProviderId.SPOTIFY) } },
                                modifier = Modifier.weight(1f).padding(bottom = Space.step1),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(Space.step8))

            if (topArtists.isNotEmpty()) {
                ContentColumn {
                    SectionHeader(title = "Top artists")
                    Text(
                        text = "Only visible to you",
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text3,
                    )
                    Spacer(Modifier.height(Space.step3))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(Space.step3),
                        contentPadding = PaddingValues(horizontal = chrome.gutter),
                        modifier = Modifier.fillMaxWidth().bleed(chrome.gutter),
                    ) {
                        itemsIndexed(topArtists, key = { _, (artist, _) -> artist }) { idx, (artist, _) ->
                            ArtistBubble(
                                name = artist,
                                artwork = log.artworkFor(artist),
                                size = bubbleSize,
                                onClick = { browser.open(BrowsePage.Artist(artist)) },
                                modifier = Modifier.arrive(idx.coerceAtMost(8)),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(Space.step8))
            }

            if (social != null && social.publicPlaylists.isNotEmpty()) {
                ContentColumn {
                    SectionHeader(title = "Public playlists")
                    Spacer(Modifier.height(Space.step3))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(Space.step3),
                        contentPadding = PaddingValues(horizontal = chrome.gutter),
                        modifier = Modifier.fillMaxWidth().bleed(chrome.gutter),
                    ) {
                        itemsIndexed(social.publicPlaylists, key = { _, pl -> pl.id }) { idx, pl ->
                            SocialPlaylistCard(
                                playlist = pl,
                                size = cardSize,
                                onClick = {
                                    pl.toServicePlaylist()?.let { browser.open(BrowsePage.Listing(it)) }
                                },
                                modifier = Modifier.arrive(idx.coerceAtMost(8)),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(Space.step8))
            }

            ContentColumn {
                Stats(coordinator = coordinator, log = log, privateMode = privateMode)
                // "Your week" beside the listening it is told from, once it is turned on.
                app.valen.ui.recap.WeekCard(coordinator = coordinator, modifier = Modifier.padding(top = Space.step8))
            }
            PageBottom()
        }
    }
}

/** Draws this [by] higher than it is laid out, and gives that space back to what follows. */
private fun Modifier.pullUp(by: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val up = by.roundToPx().coerceAtMost(placeable.height)
    layout(placeable.width, placeable.height - up) { placeable.place(0, -up) }
}

/** Editorial identity block: eyebrow, editable marker-swiped name, social counts, and compact media actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorialIdentity(
    name: String,
    fallbackName: String?,
    centered: Boolean,
    socialProvider: ProviderId?,
    socialProviders: List<ProviderId>,
    social: SocialProfile?,
    canConnectSpotify: Boolean,
    hasPicture: Boolean,
    hasBanner: Boolean,
    onName: (String) -> Unit,
    onPicture: () -> Unit,
    onBanner: () -> Unit,
    onRemovePicture: (() -> Unit)?,
    onRemoveBanner: (() -> Unit)?,
    onSelectProvider: (ProviderId) -> Unit,
    onOpenFollows: (FollowTab, ProviderId, SocialProfile?) -> Unit,
    onConnectSpotify: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var typed by remember { mutableStateOf(name) }
    LaunchedEffect(name) {
        if (name != typed) typed = name
    }
    LaunchedEffect(typed) {
        if (typed == name) return@LaunchedEffect
        kotlinx.coroutines.delay(350L)
        onName(typed)
    }
    val compact = LocalChrome.current.compact
    val style = (if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayLarge)
        .copy(color = ValenColors.Text, textAlign = if (centered) TextAlign.Center else TextAlign.Start)

    Column(
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step1),
            modifier = Modifier.arrive(1),
        ) {
            Text(
                text = "Profile",
                style = MaterialTheme.typography.bodyMedium,
                color = ValenColors.Text2,
                maxLines = 1,
            )
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = "Editable name",
                tint = ValenColors.Text3,
                modifier = Modifier.size(13.dp),
            )
        }
        Spacer(Modifier.height(Space.step1))
        BasicTextField(
            value = typed,
            onValueChange = { typed = it.take(40) },
            singleLine = true,
            textStyle = style,
            cursorBrush = SolidColor(ValenColors.Primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { onName(typed) }),
            modifier = Modifier
                .typing()
                .width(IntrinsicSize.Max)
                .widthIn(min = if (centered) 200.dp else 160.dp, max = 560.dp)
                .markerSwipe(active = typed.isNotBlank(), color = ValenColors.Container, seed = 986)
                .arrive(1, ItemArrival.Rise),
            decorationBox = { field ->
                Box(contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart) {
                    if (typed.isEmpty()) {
                        Text(
                            text = fallbackName?.takeIf { it.isNotBlank() } ?: "Your name",
                            style = style.copy(color = ValenColors.Text3),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    field()
                }
            },
        )
        Spacer(Modifier.height(Space.step2))
        if (socialProvider != null) {
            SocialCountStrip(
                playlistsCount = social?.publicPlaylists?.size?.takeIf { it > 0 },
                followersCount = social?.followersCount,
                followingCount = social?.followingCount,
                centered = centered,
                onFollowers = { onOpenFollows(FollowTab.Followers, socialProvider, social) },
                onFollowing = { onOpenFollows(FollowTab.Following, socialProvider, social) },
                showFollowersButton = true,
                showFollowingButton = true,
                modifier = Modifier.arrive(2),
            )
            Spacer(Modifier.height(Space.step4))
        } else if (canConnectSpotify) {
            Box(modifier = Modifier.arrive(2)) {
                QuietButton(
                    label = "Connect Spotify for followers & following",
                    icon = ProviderId.SPOTIFY.glyph(),
                    small = true,
                    onClick = onConnectSpotify,
                )
            }
            Spacer(Modifier.height(Space.step3))
        }

        FlowRow(
            horizontalArrangement = if (centered) Arrangement.spacedBy(Space.step2, Alignment.CenterHorizontally) else Arrangement.spacedBy(Space.step2),
            verticalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier.arrive(3),
        ) {
            PrimaryButton(label = "Change picture", icon = Icons.Rounded.Image, small = true, onClick = onPicture)
            QuietButton(label = "Change banner", icon = Icons.Rounded.Wallpaper, small = true, onClick = onBanner)
            if (hasPicture && onRemovePicture != null) {
                QuietButton(label = "Remove picture", icon = Icons.Rounded.Delete, small = true, onClick = onRemovePicture)
            }
            if (hasBanner && onRemoveBanner != null) {
                QuietButton(label = "Remove banner", icon = Icons.Rounded.Delete, small = true, onClick = onRemoveBanner)
            }
        }
    }
}

/**
 * What the listening adds up to. Counting is Valen's own and starts with the first song played
 * here, so before that the section says so instead of showing zeros.
 */
@Composable
private fun Stats(coordinator: PlaybackCoordinator, log: ListeningLog, privateMode: Boolean) {
    val scope = LocalAppScope.current
    val browser = LocalBrowser.current
    KineticText(
        text = "Your listening",
        style = if (LocalChrome.current.compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium,
        color = ValenColors.Text,
        underline = ValenColors.Primary,
    )
    Spacer(Modifier.height(Space.step4))
    if (log.totalMs < 1_000) {
        Text(
            text = if (privateMode) {
                "Private mode is on, so nothing is being counted. Turn it off and every song you play " +
                    "adds to this page: the time, your days, and what you come back to most."
            } else {
                "Nothing counted yet. Every song you play in Valen adds to this page: the time, your " +
                    "days, and what you come back to most."
            },
            style = MaterialTheme.typography.bodyLarge,
            color = ValenColors.Text2,
            modifier = Modifier.widthIn(max = 560.dp),
        )
        return
    }

    // The total, big, in the one colour.
    Text(
        text = listenedFor(log.totalMs),
        style = MaterialTheme.typography.displayLarge,
        color = ValenColors.Primary,
        maxLines = 1,
        modifier = Modifier.arrive(1, ItemArrival.Slap),
    )
    Text(
        text = buildString {
            append(if (log.plays == 1) "1 play" else "${log.plays} plays")
            append(" · ").append(if (log.songs.size == 1) "1 song" else "${log.songs.size} songs")
            if (log.since > 0) append(" · counting since ").append(dateOf(log.since))
        },
        style = MaterialTheme.typography.bodyLarge,
        color = ValenColors.Text2,
        modifier = Modifier.arrive(2),
    )
    if (privateMode) {
        Spacer(Modifier.height(Space.step3))
        Text(
            text = "Private mode is on: nothing new is added to this page while it is out.",
            style = MaterialTheme.typography.bodyLarge,
            color = ValenColors.Text2,
            modifier = Modifier.widthIn(max = 560.dp),
        )
    }
    Spacer(Modifier.height(Space.step8))

    Week(log = log, modifier = Modifier.arrive(3))
    Spacer(Modifier.height(Space.step10))

    // The four favourites, as pasted cards.
    val artist = log.topArtists(1).firstOrNull()
    val topSongEntry = remember(log) { log.songs.entries.maxByOrNull { it.value.ms } }
    val album = log.topAlbums(1).firstOrNull()
    val playlist = log.topPlaylists(1).firstOrNull()
    val cards = listOfNotNull(
        artist?.let {
            Favourite(
                label = "Most played artist",
                name = it.first,
                detail = listenedFor(it.second),
                artwork = log.artworkFor(it.first),
                onClick = { browser.open(BrowsePage.Artist(it.first)) },
            )
        },
        topSongEntry?.let { (key, listened) ->
            val track = listened.track(key)
            Favourite(
                label = "Most played song",
                name = listened.title,
                detail = "${listened.artist} · ${listenedFor(listened.ms)}",
                artwork = listened.artworkUrl,
                onClick = track?.let { t -> { scope.launch { coordinator.play(t) } } },
            )
        },
        album?.let {
            Favourite(
                label = "Most played album",
                name = it.first,
                detail = listenedFor(it.second),
                artwork = log.artworkForAlbum(it.first),
                onClick = null,
            )
        },
        playlist?.let {
            Favourite(
                label = "Most played playlist",
                name = it.first,
                detail = listenedFor(it.second),
                artwork = null,
                onClick = null,
            )
        },
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 900.dp) 4 else 2
        val gap = Space.step4
        val width = (maxWidth - gap * (columns - 1)) / columns
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            cards.chunked(columns).forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEachIndexed { c, card ->
                        FavouriteCard(card, width, Modifier.arrive(4 + r * columns + c, ItemArrival.Slap))
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(Space.step10))

    // The top five of each, ranked and tappable.
    val topSongRows = remember(log) {
        log.songs.entries.sortedByDescending { it.value.ms }.take(5).map { (key, listened) ->
            val track = listened.track(key)
            Rank(
                name = listened.title,
                detail = listened.artist,
                ms = listened.ms,
                artwork = listened.artworkUrl,
                onClick = track?.let { t -> { scope.launch { coordinator.play(t) } } },
            )
        }
    }
    val topArtistRows = remember(log) {
        log.topArtists(5).map { (name, ms) ->
            Rank(
                name = name,
                detail = null,
                ms = ms,
                artwork = log.artworkFor(name),
                onClick = { browser.open(BrowsePage.Artist(name)) },
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val side = maxWidth >= 900.dp
        val songs: @Composable () -> Unit = { Ranked(title = "Top songs", rows = topSongRows) }
        val artists: @Composable () -> Unit = { Ranked(title = "Top artists", rows = topArtistRows) }
        if (side) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.step10)) {
                Box(Modifier.weight(1f)) { Column { songs() } }
                Box(Modifier.weight(1f)) { Column { artists() } }
            }
        } else {
            Column {
                songs()
                Spacer(Modifier.height(Space.step8))
                artists()
            }
        }
    }
}

private class Favourite(
    val label: String,
    val name: String,
    val detail: String,
    val artwork: String?,
    val onClick: (() -> Unit)? = null,
)

/** One favourite as a cover pasted to the wall, with what it is under it. */
@Composable
private fun FavouriteCard(card: Favourite, width: Dp, modifier: Modifier = Modifier) {
    val source = rememberInteraction()
    Column(
        modifier = modifier
            .width(width)
            .pasted(seed = card.name.hashCode(), source = source)
            .hoverLift(source)
            .then(if (card.onClick != null) Modifier.pressScale(source).tap(onClick = card.onClick, shape = Radii.cardShape, rest = ValenColors.Surface, source = source) else Modifier.clip(Radii.cardShape).background(ValenColors.Surface))
            .padding(Space.step3),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(width * 0.62f)
                .clip(Radii.rowShape)
                .background(ValenColors.Container),
        ) {
            if (card.artwork != null) {
                Artwork(url = card.artwork, shape = RectangleShape, modifier = Modifier.fillMaxSize())
            } else {
                Tag(ink = ValenColors.OnContainer, mist = ValenColors.OnContainer, modifier = Modifier.fillMaxWidth(0.6f))
            }
        }
        Spacer(Modifier.height(Space.step3))
        Text(card.label, style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2, maxLines = 1)
        Text(card.name, style = MaterialTheme.typography.titleLarge, color = ValenColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(card.detail, style = MaterialTheme.typography.bodySmall, color = ValenColors.Primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private class Rank(
    val name: String,
    val detail: String?,
    val ms: Long,
    val artwork: String?,
    val onClick: (() -> Unit)? = null,
)

/** A ranked five: the rank in the app's voice, the cover, the name, and a bar of the time. */
@Composable
private fun Ranked(title: String, rows: List<Rank>) {
    Text(title, style = MaterialTheme.typography.headlineMedium, color = ValenColors.Text)
    Spacer(Modifier.height(Space.step3))
    val most = rows.maxOfOrNull { it.ms }?.coerceAtLeast(1) ?: 1
    rows.forEachIndexed { i, row ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .then(if (row.onClick != null) Modifier.tap(onClick = row.onClick, shape = Radii.rowShape) else Modifier)
                .padding(horizontal = Space.step1)
                .arrive(6 + i),
        ) {
            app.valen.ui.components.OdometerNumber(
                value = "${i + 1}",
                style = MaterialTheme.typography.headlineLarge,
                color = if (i == 0) ValenColors.Primary else ValenColors.Text3,
                modifier = Modifier.width(40.dp),
            )
            ArtworkSquare(url = row.artwork, size = 44.dp)
            Column(modifier = Modifier.weight(1f).padding(horizontal = Space.step3)) {
                Text(row.name, style = MaterialTheme.typography.titleMedium, color = ValenColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (row.detail != null) {
                    Text(row.detail, style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(Space.step1))
                Bar(share = row.ms.toFloat() / most, index = i)
            }
            Text(listenedFor(row.ms), style = timeStyle(), color = ValenColors.Text2)
        }
    }
}

/** A thin bar of the one colour, growing to [share] of the row as it arrives. */
@Composable
private fun Bar(share: Float, index: Int) {
    val reduced = LocalReducedMotion.current
    val grow = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!reduced) grow.animateTo(1f, tween(Motion.EnterMs * 2, delayMillis = 200 + index * Motion.StaggerMs * 2, easing = Motion.Enter))
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(4.dp)
            .drawBehind {
                val r = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(ValenColors.Surface2, cornerRadius = r)
                drawRoundRect(ValenColors.Primary, size = Size(size.width * share * grow.value, size.height), cornerRadius = r)
            },
    )
}

private val DayNames = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** The last seven days as bars that grow up from their line, today in the one colour. */
@Composable
private fun Week(log: ListeningLog, modifier: Modifier = Modifier) {
    val today = app.valen.core.localEpochDay()
    val days = log.lastDays(today, 7)
    val most = days.maxOrNull()?.coerceAtLeast(1) ?: 1
    val reduced = LocalReducedMotion.current
    val grow = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { if (!reduced) grow.animateTo(1f, tween(Motion.EnterMs * 3, delayMillis = 250, easing = Motion.Kinetic)) }
    Column(modifier = modifier.fillMaxWidth()) {
        Text("This week", style = MaterialTheme.typography.headlineMedium, color = ValenColors.Text)
        Spacer(Modifier.height(Space.step4))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.step3), modifier = Modifier.fillMaxWidth().height(160.dp)) {
            days.forEachIndexed { i, ms ->
                val isToday = i == days.lastIndex
                // 1970-01-01 was a Thursday, the fourth day of a week that starts on Monday.
                val name = DayNames[((today - (days.lastIndex - i) + 3) % 7).toInt()]
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clipToBounds()
                            .drawBehind {
                                val h = size.height * (ms.toFloat() / most).coerceIn(0.02f, 1f) * grow.value
                                drawRoundRect(
                                    if (isToday) ValenColors.Primary else ValenColors.Container,
                                    topLeft = Offset(size.width * 0.2f, size.height - h),
                                    size = Size(size.width * 0.6f, h + 12f),
                                    cornerRadius = CornerRadius(10f, 10f),
                                )
                            },
                    )
                    Spacer(Modifier.height(Space.step2))
                    Text(name, style = timeStyle(), color = if (isToday) ValenColors.Text else ValenColors.Text3)
                    Text(if (ms > 0) shortTime(ms) else "–", style = timeStyle(), color = ValenColors.Text3)
                }
            }
        }
    }
}

/** "42 h 18 min", "18 min", "40 s". */
private fun listenedFor(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes >= 60 -> "${minutes / 60} h ${minutes % 60} min"
        minutes >= 1 -> "$minutes min"
        else -> "${ms / 1000} s"
    }
}

private fun shortTime(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes >= 60) "${minutes / 60}h${(minutes % 60).toString().padStart(2, '0')}" else "${minutes}m"
}

private val Months = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

/** "14 November 2026", from epoch milliseconds (UTC), by the civil-from-days method. */
private fun dateOf(ms: Long): String {
    val z = ms / 86_400_000L + 719_468
    val era = (if (z >= 0) z else z - 146_096) / 146_097
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = doy - (153 * mp + 2) / 5 + 1
    val m = if (mp < 10) mp + 3 else mp - 9
    val y = yoe + era * 400 + if (m <= 2) 1 else 0
    return "$d ${Months[(m - 1).toInt()]} $y"
}

/**
 * The wall behind the header: the chosen banner, or an ambient wash + screentone in the profile's
 * tones with the Valen tag watermark. Fades cleanly into [ValenColors.Background] at its foot.
 */
@Composable
private fun Banner(url: String?, tones: ArtworkTones, modifier: Modifier = Modifier) {
    Box(modifier = modifier.clipToBounds().background(ValenColors.Background)) {
        if (url != null) {
            PictureImage(uri = url, modifier = Modifier.fillMaxSize())
        } else {
            AmbientWash(tones = tones, drift = false, fade = 0.78f, modifier = Modifier.fillMaxSize())
            Screentone(modifier = Modifier.fillMaxSize())
            Tag(
                ink = ValenColors.Primary.copy(alpha = 0.18f),
                mist = ValenColors.Primary.copy(alpha = 0.25f),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxWidth(0.36f)
                    .padding(end = Space.step10)
                    .graphicsLayer { rotationZ = -6f },
            )
        }
        Spacer(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to ValenColors.Background.copy(alpha = 0.08f),
                        0.55f to ValenColors.Background.copy(alpha = 0.42f),
                        1f to ValenColors.Background,
                    ),
                ),
        )
    }
}

/** A screentone: dots on a grid, largest in the top right, fading out toward the left. */
@Composable
private fun Screentone(modifier: Modifier = Modifier, pitch: Dp = 14.dp) {
    val dot = ValenColors.Container.copy(alpha = 0.72f)
    Spacer(
        modifier.drawWithCache {
            val step = pitch.toPx()
            val reach = hypot(size.width, size.height).coerceAtLeast(1f)
            val dots = ArrayList<Float>(192)
            var row = 0
            var y = 0f
            while (y < size.height + step) {
                var x = if (row % 2 == 0) 0f else step / 2f
                while (x < size.width + step) {
                    val near = 1f - (hypot(size.width - x, y) / reach)
                    val r = step * 0.5f * (near * near * 1.15f).coerceIn(0f, 0.95f)
                    if (r > 0.4f) {
                        dots.add(x)
                        dots.add(y)
                        dots.add(r)
                    }
                    x += step
                }
                y += step * 0.87f
                row++
            }
            onDrawBehind {
                var i = 0
                while (i + 2 < dots.size) {
                    drawCircle(dot, radius = dots[i + 2], center = Offset(dots[i], dots[i + 1]))
                    i += 3
                }
            }
        },
    )
}
