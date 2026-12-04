/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.profile

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.core.PlaybackCoordinator
import app.valen.core.ProviderId
import app.valen.core.ServiceArtist
import app.valen.core.SocialAccountKind
import app.valen.core.SocialPerson
import app.valen.core.SocialPlaylist
import app.valen.core.SocialProfile
import app.valen.ui.LocalAppScope
import app.valen.ui.artist.BrowsePage
import app.valen.ui.artist.LocalBrowser
import app.valen.ui.artwork.rememberSettledTones
import app.valen.ui.components.AmbientWash
import app.valen.ui.components.Artwork
import app.valen.ui.components.ContentColumn
import app.valen.ui.components.EmptyState
import app.valen.ui.components.FilterPill
import app.valen.ui.components.IconTap
import app.valen.ui.components.ItemArrival
import app.valen.ui.components.PageBottom
import app.valen.ui.components.PageTitle
import app.valen.ui.components.PageTop
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.ScrollPage
import app.valen.ui.components.SearchField
import app.valen.ui.components.SectionHeader
import app.valen.ui.components.SegmentedFilter
import app.valen.ui.components.arrive
import app.valen.ui.components.bleed
import app.valen.ui.components.hoverLift
import app.valen.ui.components.pasted
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal enum class FollowTab(val label: String) {
    Followers("Followers"),
    Following("Following"),
}

internal sealed interface ProfileDest {
    data object Me : ProfileDest
    data class Follows(
        val provider: ProviderId?,
        val userId: String?,
        val ownerName: String,
        val initialTab: FollowTab,
        val followersCount: Int? = null,
        val followingCount: Int? = null,
        val availableProviders: List<ProviderId> = emptyList(),
    ) : ProfileDest

    data class User(
        val provider: ProviderId,
        val userId: String,
        val name: String,
        val imageUrl: String? = null,
    ) : ProfileDest
}

/** Circular user or artist portrait with clean surface fallback. */
@Composable
internal fun PersonAvatar(
    url: String?,
    size: Dp,
    fallback: ImageVector = Icons.Rounded.Person,
    modifier: Modifier = Modifier,
) {
    if (!url.isNullOrBlank()) {
        Artwork(
            url = url,
            shape = CircleShape,
            decodeSize = size,
            modifier = modifier.size(size),
        )
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(ValenColors.Surface2),
        ) {
            Icon(
                imageVector = fallback,
                contentDescription = null,
                tint = ValenColors.Text3,
                modifier = Modifier.size(size * 0.44f),
            )
        }
    }
}

/** Public playlist card styled as a pasted Valen shelf cover. */
@Composable
internal fun SocialPlaylistCard(
    playlist: SocialPlaylist,
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = rememberInteraction()
    val compact = LocalChrome.current.compact
    Column(
        modifier = modifier
            .width(size)
            .pasted(seed = playlist.id.hashCode(), source = source)
            .tap(
                onClick = onClick,
                shape = Radii.cardShape,
                rest = ValenColors.Background,
                source = source,
            ),
    ) {
        Box(contentAlignment = Alignment.BottomEnd) {
            Artwork(
                url = playlist.artworkUrl,
                shape = Radii.cardShape,
                iconSize = 32.dp,
                decodeSize = size,
                modifier = Modifier.size(size),
            )
            if (!compact) {
                val hovered by source.collectIsHoveredAsState()
                val mark by animateFloatAsState(
                    targetValue = if (hovered) 1f else 0f,
                    animationSpec = Motion.press(),
                    label = "socialPlaylistPlayMark",
                )
                if (mark > 0.01f) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .padding(Space.step2)
                            .size(36.dp)
                            .graphicsLayer {
                                alpha = mark
                                scaleX = 0.85f + 0.15f * mark
                                scaleY = 0.85f + 0.15f * mark
                            }
                            .clip(CircleShape)
                            .background(ValenColors.Primary),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = ValenColors.OnPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(Space.step2))
        Text(
            text = playlist.title,
            style = MaterialTheme.typography.titleMedium,
            color = ValenColors.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val sub = playlist.owner?.takeIf { it.isNotBlank() } ?: playlist.provider.short
        Text(
            text = sub,
            style = MaterialTheme.typography.bodySmall,
            color = ValenColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Followers and following browser built with Valen's standard page, search, and filter controls. */
@Composable
internal fun FollowsPage(
    dest: ProfileDest.Follows,
    coordinator: PlaybackCoordinator,
    onBack: () -> Unit,
    onOpenUser: (SocialPerson) -> Unit,
    modifier: Modifier = Modifier,
) {
    val browser = LocalBrowser.current
    val reduced = LocalReducedMotion.current
    val providers = remember(dest) {
        if (dest.userId == null && dest.availableProviders.isNotEmpty()) {
            dest.availableProviders
        } else {
            listOfNotNull(dest.provider)
        }
    }

    var activeTab by remember(dest) { mutableStateOf(dest.initialTab) }
    var selectedProvider by remember(dest) { mutableStateOf<ProviderId?>(null) }
    var query by remember(dest) { mutableStateOf("") }
    var followersByProvider by remember(dest) { mutableStateOf<Map<ProviderId, List<SocialPerson>>>(emptyMap()) }
    var followingByProvider by remember(dest) { mutableStateOf<Map<ProviderId, List<SocialPerson>>>(emptyMap()) }
    var failedProviders by remember(dest) { mutableStateOf<Set<ProviderId>>(emptySet()) }
    var loading by remember(dest) { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(dest, attempt) {
        if (providers.isEmpty()) {
            followersByProvider = emptyMap()
            followingByProvider = emptyMap()
            failedProviders = emptySet()
            loading = false
            return@LaunchedEffect
        }
        loading = true
        failedProviders = emptySet()
        coroutineScope {
            val fetched = providers.map { provider ->
                async {
                    val followers = runCatching { coordinator.socialFollowers(provider, dest.userId) }
                        .onFailure { if (it is CancellationException) throw it }
                    val following = runCatching { coordinator.socialFollowing(provider, dest.userId) }
                        .onFailure { if (it is CancellationException) throw it }
                    Triple(provider, followers, following)
                }
            }.awaitAll()

            val nextFollowers = linkedMapOf<ProviderId, List<SocialPerson>>()
            val nextFollowing = linkedMapOf<ProviderId, List<SocialPerson>>()
            val nextFailed = linkedSetOf<ProviderId>()
            for ((provider, fr, fg) in fetched) {
                fr.getOrNull()?.let { nextFollowers[provider] = it }
                fg.getOrNull()?.let { nextFollowing[provider] = it }
                if (fr.isFailure && fg.isFailure) nextFailed += provider
            }
            followersByProvider = nextFollowers
            followingByProvider = nextFollowing
            failedProviders = nextFailed
            loading = false
        }
    }

    Column(modifier = modifier.fillMaxSize().background(ValenColors.Background)) {
        ContentColumn {
            PageTop()
            PageTitle(
                title = dest.ownerName,
                leading = {
                    IconTap(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        label = "Back",
                        onClick = onBack,
                    )
                },
                trailing = {
                    IconTap(
                        icon = Icons.Rounded.Refresh,
                        label = "Refresh",
                        onClick = { attempt++ },
                    )
                },
            )
            Spacer(Modifier.height(Space.step4))

            SegmentedFilter(
                options = FollowTab.entries,
                selected = activeTab,
                onSelect = { activeTab = it },
                label = { it.label },
            )
            Spacer(Modifier.height(Space.step3))

            SearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Filter by name",
                onClear = { query = "" },
            )

            if (providers.size > 1) {
                Spacer(Modifier.height(Space.step3))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    FilterPill(
                        label = "All",
                        selected = selectedProvider == null,
                        onClick = { selectedProvider = null },
                    )
                    providers.forEach { provider ->
                        FilterPill(
                            label = provider.short,
                            selected = selectedProvider == provider,
                            onClick = {
                                selectedProvider = if (selectedProvider == provider) null else provider
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(Space.step3))
        }

        val scopeProviders = remember(providers, selectedProvider) {
            selectedProvider?.let(::listOf) ?: providers
        }

        AnimatedContent(
            targetState = activeTab,
            transitionSpec = {
                val forward = targetState.ordinal > initialState.ordinal
                val enter = if (reduced) {
                    fadeIn(Motion.fade())
                } else {
                    fadeIn(Motion.enter()) + slideInHorizontally(Motion.enter()) { w -> if (forward) w / 8 else -w / 8 }
                }
                val exit = if (reduced) {
                    fadeOut(Motion.fade())
                } else {
                    fadeOut(Motion.exit()) + slideOutHorizontally(Motion.exit()) { w -> if (forward) -w / 10 else w / 10 }
                }
                (enter togetherWith exit).using(SizeTransform(clip = false))
            },
            label = "followsTab",
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { tab ->
            val rawMap = if (tab == FollowTab.Followers) followersByProvider else followingByProvider
            val raw = remember(rawMap, scopeProviders) {
                scopeProviders
                    .flatMap { rawMap[it].orEmpty() }
                    .distinctBy { it.key }
                    .sortedBy { it.name.lowercase() }
            }
            val needle = query.trim().lowercase()
            val shown = remember(raw, needle) {
                if (needle.isEmpty()) raw else raw.filter { needle in it.name.lowercase() }
            }
            val allFailed = !loading && raw.isEmpty() && scopeProviders.isNotEmpty() && scopeProviders.all { it in failedProviders }

            when {
                loading && raw.isEmpty() -> ContentColumn {
                    SkeletonFollowRows(8)
                }

                allFailed -> ContentColumn {
                    val serviceLabel = if (scopeProviders.size == 1) scopeProviders.first().short else "connected services"
                    EmptyState(
                        title = "Couldn't load ${tab.label.lowercase()}",
                        body = "Check your $serviceLabel connection and try again.",
                        actionLabel = "Retry",
                        onAction = { attempt++ },
                    )
                }

                shown.isEmpty() -> ContentColumn {
                    val onlyYt = scopeProviders.singleOrNull() == ProviderId.YOUTUBE_MUSIC
                    val title = when {
                        needle.isNotEmpty() -> "No matches"
                        tab == FollowTab.Followers -> "No followers yet"
                        else -> "Not following anyone yet"
                    }
                    val body = when {
                        needle.isNotEmpty() -> "Nothing matches \"${query.trim()}\"."
                        onlyYt && tab == FollowTab.Followers ->
                            "YouTube Music does not expose a follower list for your channel."
                        else -> "Accounts connected here will appear in this list."
                    }
                    EmptyState(title = title, body = body)
                }

                else -> LazyColumn(
                    contentPadding = PaddingValues(vertical = Space.step1),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(key = "count") {
                        ContentColumn {
                            val noun = if (tab == FollowTab.Followers) {
                                if (shown.size == 1) "follower" else "followers"
                            } else {
                                "following"
                            }
                            Text(
                                text = "${shown.size} $noun",
                                style = MaterialTheme.typography.bodySmall,
                                color = ValenColors.Text2,
                                modifier = Modifier.padding(horizontal = Space.step2, vertical = Space.step1),
                            )
                        }
                    }
                    itemsIndexed(shown, key = { _, p -> p.key }) { index, person ->
                        ContentColumn {
                            FollowPersonRow(
                                person = person,
                                index = index,
                                onClick = {
                                    if (person.kind == SocialAccountKind.ARTIST) {
                                        browser.open(
                                            BrowsePage.Artist(
                                                name = person.name,
                                                known = listOf(
                                                    ServiceArtist(person.provider, person.id, person.name, person.imageUrl),
                                                ),
                                            ),
                                        )
                                    } else {
                                        onOpenUser(person)
                                    }
                                },
                            )
                        }
                    }
                    item(key = "bottom") { PageBottom() }
                }
            }
        }
    }
}

@Composable
private fun FollowPersonRow(
    person: SocialPerson,
    index: Int,
    onClick: () -> Unit,
) {
    val source = rememberInteraction()
    val fallback = if (person.kind == SocialAccountKind.ARTIST) Icons.Rounded.GraphicEq else Icons.Rounded.Person
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step3),
        modifier = Modifier
            .fillMaxWidth()
            .height(Layout.rowHeight)
            .arrive(index.coerceAtMost(Motion.StaggerCap))
            .hoverLift(source)
            .pressScale(source)
            .tap(onClick = onClick, shape = Radii.rowShape, source = source)
            .padding(horizontal = Space.step2),
    ) {
        PersonAvatar(url = person.imageUrl, size = 48.dp, fallback = fallback)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = person.name,
                style = MaterialTheme.typography.titleMedium,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (person.kind == SocialAccountKind.ARTIST) {
                    "Artist · ${person.provider.short}"
                } else {
                    "Profile · ${person.provider.short}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SkeletonFollowRows(count: Int) {
    Column {
        repeat(count) { index ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step3),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Layout.rowHeight)
                    .padding(horizontal = Space.step2),
            ) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(ValenColors.Skeleton))
                Column(verticalArrangement = Arrangement.spacedBy(Space.step2)) {
                    val titleWidth = if (index % 2 == 0) 172.dp else 132.dp
                    Box(Modifier.width(titleWidth).height(12.dp).clip(Radii.pillShape).background(ValenColors.Skeleton))
                    Box(Modifier.width(88.dp).height(10.dp).clip(Radii.pillShape).background(ValenColors.Skeleton))
                }
            }
        }
    }
}

/** Public user profile opened from Followers or Following: hero portrait, counts, Follow button, playlists. */
@Composable
internal fun PublicUserProfilePage(
    dest: ProfileDest.User,
    coordinator: PlaybackCoordinator,
    onBack: () -> Unit,
    onOpenFollows: (FollowTab, SocialProfile) -> Unit,
    modifier: Modifier = Modifier,
) {
    val chrome = LocalChrome.current
    val scope = LocalAppScope.current
    val browser = LocalBrowser.current
    val reduced = LocalReducedMotion.current

    var profile by remember(dest.provider, dest.userId) { mutableStateOf<SocialProfile?>(null) }
    var loading by remember(dest.provider, dest.userId) { mutableStateOf(true) }
    var failed by remember(dest.provider, dest.userId) { mutableStateOf(false) }
    var following by remember(dest.provider, dest.userId) { mutableStateOf<Boolean?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(dest.provider, dest.userId, attempt) {
        loading = true
        failed = false
        val loaded = runCatching { coordinator.socialProfile(dest.provider, dest.userId) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        profile = loaded
        failed = loaded == null
        loading = false
        if (loaded != null && !loaded.isSelf) {
            following = runCatching { coordinator.isFollowingSocialUser(dest.provider, dest.userId) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull()
        } else {
            following = null
        }
    }

    val avatarUrl = profile?.imageUrl ?: dest.imageUrl
    val displayName = profile?.name?.takeIf { it.isNotBlank() } ?: dest.name
    val tones = rememberSettledTones(avatarUrl)

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(ValenColors.Background)) {
        val compact = chrome.compact
        val avatarSize = if (compact) 136.dp else 160.dp
        val cardSize = if (compact) 144.dp else 168.dp

        ScrollPage(key = "user-profile:${dest.userId}", modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxWidth()) {
                AmbientWash(
                    tones = tones,
                    drift = false,
                    fade = 0.85f,
                    modifier = Modifier.fillMaxWidth().height(if (compact) 310.dp else 330.dp),
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.65f to ValenColors.Background.copy(alpha = 0.5f),
                                1f to ValenColors.Background,
                            ),
                        ),
                )
                ContentColumn {
                    PageTop()
                    Column(
                        horizontalAlignment = if (compact) Alignment.CenterHorizontally else Alignment.Start,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = Space.step6),
                    ) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            IconTap(
                                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                                label = "Back",
                                onClick = onBack,
                            )
                        }
                        Spacer(Modifier.height(Space.step4))
                        val toggleFollow: () -> Unit = {
                            val prev = following
                            if (prev != null) {
                                val next = !prev
                                following = next
                                scope.launch {
                                    val ok = coordinator.setFollowingSocialUser(dest.provider, dest.userId, next)
                                    if (!ok) {
                                        following = prev
                                        coordinator.say("Couldn't update follow right now")
                                    }
                                }
                            }
                        }
                        if (compact) {
                            PersonAvatar(url = avatarUrl, size = avatarSize, modifier = Modifier.arrive(0, ItemArrival.Slap))
                            Spacer(Modifier.height(Space.step4))
                            PublicUserHeaderCopy(
                                displayName = displayName,
                                provider = dest.provider,
                                profile = profile,
                                following = following,
                                reduced = reduced,
                                centered = true,
                                onToggleFollow = toggleFollow,
                                onOpenFollows = onOpenFollows,
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Space.step6),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                PersonAvatar(url = avatarUrl, size = avatarSize, modifier = Modifier.arrive(0, ItemArrival.Slap))
                                Column(modifier = Modifier.weight(1f)) {
                                    PublicUserHeaderCopy(
                                        displayName = displayName,
                                        provider = dest.provider,
                                        profile = profile,
                                        following = following,
                                        reduced = reduced,
                                        centered = false,
                                        onToggleFollow = toggleFollow,
                                        onOpenFollows = onOpenFollows,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            ContentColumn {
                Spacer(Modifier.height(Space.step4))
                when {
                    loading -> SkeletonFollowRows(4)
                    failed -> EmptyState(
                        title = "Couldn't load profile",
                        body = "Check your ${dest.provider.short} connection and try again.",
                        actionLabel = "Retry",
                        onAction = { attempt++ },
                    )
                    profile?.publicPlaylists.isNullOrEmpty() -> EmptyState(
                        title = "No public playlists",
                        body = "$displayName has not shared any public playlists here yet.",
                    )
                    else -> {
                        val list = profile!!.publicPlaylists
                        SectionHeader(title = "Public playlists")
                        Spacer(Modifier.height(Space.step3))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(Space.step3),
                            contentPadding = PaddingValues(horizontal = chrome.gutter),
                            modifier = Modifier.fillMaxWidth().bleed(chrome.gutter),
                        ) {
                            itemsIndexed(list, key = { _, pl -> pl.id }) { idx, pl ->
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
                }
            }
            PageBottom()
        }
    }
}

@Composable
private fun PublicUserHeaderCopy(
    displayName: String,
    provider: ProviderId,
    profile: SocialProfile?,
    following: Boolean?,
    reduced: Boolean,
    centered: Boolean,
    onToggleFollow: () -> Unit,
    onOpenFollows: (FollowTab, SocialProfile) -> Unit,
) {
    Column(horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
        Text(
            text = "Profile · ${provider.short}",
            style = MaterialTheme.typography.bodyMedium,
            color = ValenColors.Text2,
            maxLines = 1,
            modifier = Modifier.arrive(1),
        )
        Spacer(Modifier.height(Space.step1))
        Text(
            text = displayName,
            style = if (LocalChrome.current.compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayLarge,
            color = ValenColors.Text,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.arrive(1),
        )
        if (profile != null) {
            Spacer(Modifier.height(Space.step3))
            SocialCountStrip(
                playlistsCount = profile.publicPlaylists.size.takeIf { it > 0 },
                followersCount = profile.followersCount,
                followingCount = profile.followingCount,
                centered = centered,
                onFollowers = { onOpenFollows(FollowTab.Followers, profile) },
                onFollowing = { onOpenFollows(FollowTab.Following, profile) },
            )
        }
        if (profile != null && !profile.isSelf && following != null) {
            Spacer(Modifier.height(Space.step4))
            val jump = remember { Animatable(1f) }
            val first = remember { booleanArrayOf(true) }
            LaunchedEffect(following) {
                if (first[0]) {
                    first[0] = false
                    return@LaunchedEffect
                }
                if (!reduced) {
                    jump.snapTo(if (following) 1.08f else 0.94f)
                    jump.animateTo(1f, Motion.squish())
                }
            }
            Box(
                modifier = Modifier.graphicsLayer {
                    val s = jump.value
                    scaleX = s
                    scaleY = s
                },
            ) {
                if (following) {
                    QuietButton(
                        label = "Following",
                        icon = Icons.Rounded.Check,
                        onClick = onToggleFollow,
                    )
                } else {
                    PrimaryButton(
                        label = "Follow",
                        onClick = onToggleFollow,
                    )
                }
            }
        }
    }
}

/** Inline editorial counts and navigation links (`3 Public playlists · 8 Followers · 111 Following`). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SocialCountStrip(
    playlistsCount: Int? = null,
    followersCount: Int? = null,
    followingCount: Int? = null,
    centered: Boolean = false,
    onFollowers: (() -> Unit)? = null,
    onFollowing: (() -> Unit)? = null,
    showFollowersButton: Boolean = followersCount != null && onFollowers != null,
    showFollowingButton: Boolean = followingCount != null && onFollowing != null,
    modifier: Modifier = Modifier,
) {
    val hasPlaylists = playlistsCount != null && playlistsCount > 0
    if (!hasPlaylists && !showFollowersButton && !showFollowingButton) return

    FlowRow(
        horizontalArrangement = if (centered) {
            Arrangement.spacedBy(Space.step1, Alignment.CenterHorizontally)
        } else {
            Arrangement.spacedBy(Space.step1)
        },
        verticalArrangement = Arrangement.spacedBy(Space.step1, Alignment.CenterVertically),
        modifier = modifier,
    ) {
        if (hasPlaylists) {
            val noun = if (playlistsCount == 1) "Public playlist" else "Public playlists"
            CountText(count = playlistsCount, noun = noun)
        }
        if (hasPlaylists && (showFollowersButton || showFollowingButton)) {
            CountDot()
        }
        if (showFollowersButton && onFollowers != null) {
            val noun = if (followersCount == 1) "Follower" else "Followers"
            CountLink(count = followersCount, noun = noun, onClick = onFollowers)
        }
        if (showFollowersButton && showFollowingButton && onFollowers != null && onFollowing != null) {
            CountDot()
        }
        if (showFollowingButton && onFollowing != null) {
            CountLink(count = followingCount, noun = "Following", onClick = onFollowing)
        }
    }
}

@Composable
private fun CountDot() {
    Text(
        text = "·",
        style = MaterialTheme.typography.bodyMedium,
        color = ValenColors.Text3,
        modifier = Modifier.padding(vertical = 3.dp),
    )
}

@Composable
private fun CountText(count: Int, noun: String) {
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = ValenColors.Text, fontWeight = FontWeight.SemiBold)) {
                append(count.toString())
            }
            withStyle(SpanStyle(color = ValenColors.Text2)) {
                append(" $noun")
            }
        },
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        modifier = Modifier.padding(vertical = 3.dp),
    )
}

@Composable
private fun CountLink(count: Int?, noun: String, onClick: () -> Unit) {
    val source = rememberInteraction()
    Text(
        text = buildAnnotatedString {
            if (count != null) {
                withStyle(SpanStyle(color = ValenColors.Text, fontWeight = FontWeight.SemiBold)) {
                    append(count.toString())
                }
                withStyle(SpanStyle(color = ValenColors.Text2)) {
                    append(" $noun")
                }
            } else {
                withStyle(SpanStyle(color = ValenColors.Text, fontWeight = FontWeight.Medium)) {
                    append(noun)
                }
            }
        },
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        modifier = Modifier
            .pressScale(source)
            .tap(
                onClick = onClick,
                shape = Radii.rowShape,
                rest = Color.Transparent,
                source = source,
            )
            .padding(horizontal = Space.step2, vertical = 3.dp),
    )
}
