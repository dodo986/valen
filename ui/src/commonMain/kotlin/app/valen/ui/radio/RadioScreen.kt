/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.radio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.core.PlaybackCoordinator
import app.valen.core.RadioStation
import app.valen.ui.components.ArtworkSquare
import app.valen.ui.components.ChipRow
import app.valen.ui.components.ContentColumn
import app.valen.ui.components.EmptyState
import app.valen.ui.components.IconTap
import app.valen.ui.components.InlineError
import app.valen.ui.components.ItemArrival
import app.valen.ui.components.LinkField
import app.valen.ui.components.PageBottom
import app.valen.ui.components.PageTitle
import app.valen.ui.components.PageTop
import app.valen.ui.components.PlayingBars
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.ScrollPage
import app.valen.ui.components.SearchField
import app.valen.ui.components.SectionHeader
import app.valen.ui.components.SkeletonRows
import app.valen.ui.components.arrive
import app.valen.ui.components.bleed
import app.valen.ui.components.markerSwipe
import app.valen.ui.components.pasted
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.rememberPageValue
import app.valen.ui.components.tap
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val RadioGenres = listOf(
    "Top",
    "Lo-fi",
    "Jazz",
    "Ambient",
    "Electronic",
    "Classical",
    "Rock",
    "Hip-hop",
    "Indie",
    "News",
)

private const val RadioSearchDebounceMs = 350L

/**
 * Live internet radio directory and saved stations: sprayed out like Search, unified liquid
 * [ChipRow] genres, station logos inset on container sleeves, pasted saved-station cards slapped
 * onto the shelf, and a single Valen [LinkField] for pasting any direct stream URL.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RadioScreen(
    coordinator: PlaybackCoordinator,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val chrome = LocalChrome.current
    val settings by coordinator.settings.collectAsState()
    val savedStations = settings.savedRadioStations
    val savedUrls = remember(savedStations) {
        savedStations.mapTo(HashSet()) { it.streamUrl.lowercase() }
    }

    val playingSlice by remember(coordinator) {
        coordinator.nowPlaying
            .map { snap ->
                val track = snap?.track
                val url = if (track != null && RadioStation.isLiveRadio(track)) RadioStation.streamUrlOf(track) else null
                url to (snap?.isPlaying == true)
            }
            .distinctUntilChanged()
    }.collectAsState(
        coordinator.nowPlaying.value.let { snap ->
            val track = snap?.track
            val url = if (track != null && RadioStation.isLiveRadio(track)) RadioStation.streamUrlOf(track) else null
            url to (snap?.isPlaying == true)
        },
    )
    val playingUrl = playingSlice.first
    val isPlaying = playingSlice.second

    var query by rememberPageValue("radio.query", "")
    var selectedGenre by rememberPageValue("radio.genre", RadioGenres.first())
    var reloadNonce by remember { mutableIntStateOf(0) }
    var stations by remember { mutableStateOf<List<RadioStation>>(emptyList()) }
    var loading by remember { mutableStateOf(coordinator.radio != null) }
    var error by remember { mutableStateOf<String?>(null) }

    var customOpen by remember { mutableStateOf(false) }
    var customUrl by remember { mutableStateOf("") }
    var customError by remember { mutableStateOf<String?>(null) }

    val catalog = coordinator.radio
    LaunchedEffect(catalog, query, selectedGenre, reloadNonce) {
        if (catalog == null) {
            stations = emptyList()
            loading = false
            error = null
            return@LaunchedEffect
        }
        val trimmed = query.trim()
        loading = true
        error = null
        if (trimmed.isNotEmpty()) {
            delay(RadioSearchDebounceMs)
        }
        val result = runCatching {
            val tagArg = selectedGenre.takeUnless { it == "Top" }?.lowercase()
            when {
                trimmed.isNotEmpty() -> catalog.search(query = trimmed, tag = tagArg, limit = 40)
                tagArg != null -> catalog.byTag(tag = tagArg, limit = 40)
                else -> catalog.topStations(limit = 40)
            }
        }
        result.onSuccess {
            stations = it
            loading = false
        }.onFailure { err ->
            error = err.message ?: "Could not load radio stations."
            loading = false
        }
    }

    ScrollPage(key = "radio", modifier = modifier.fillMaxSize()) {
        PageTop()
        ContentColumn {
            PageTitle(
                title = "Radio",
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
                trailing = {
                    QuietButton(
                        label = if (customOpen) "Close" else "Add stream",
                        icon = if (customOpen) Icons.Rounded.Close else Icons.Rounded.Add,
                        small = true,
                        onClick = {
                            customOpen = !customOpen
                            customError = null
                        },
                    )
                },
            )
            Spacer(Modifier.height(Space.step4))
            Text(
                text = "Live internet radio stations from around the world, or paste any direct stream link.",
                style = MaterialTheme.typography.bodyMedium,
                color = ValenColors.Text2,
                modifier = Modifier.widthIn(max = 560.dp),
            )

                        AnimatedVisibility(
                visible = customOpen,
                enter = expandVertically(Motion.liquid()) + fadeIn(Motion.enter()),
                exit = shrinkVertically(Motion.liquid()) + fadeOut(Motion.exit()),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(Space.step3),
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .padding(top = Space.step4),
                ) {
                    LinkField(
                        value = customUrl,
                        onValueChange = {
                            customUrl = it
                            customError = null
                        },
                        placeholder = "Paste a stream link",
                        icon = Icons.Rounded.Radio,
                    )
                    customError?.let { InlineError(it) }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        verticalArrangement = Arrangement.spacedBy(Space.step2),
                    ) {
                        PrimaryButton(
                            label = "Tune in",
                            icon = Icons.Rounded.PlayArrow,
                            small = true,
                            onClick = {
                                val url = customUrl.trim()
                                if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                                    customError = "Paste an http:// or https:// stream link (.mp3, .aac, .m3u, .pls)."
                                } else {
                                    val station = coordinator.addCustomRadioStation(streamLabelFromUrl(url), url)
                                    coordinator.playRadioStation(station)
                                    customUrl = ""
                                    customOpen = false
                                }
                            },
                        )
                        QuietButton(
                            label = "Save",
                            small = true,
                            onClick = {
                                val url = customUrl.trim()
                                if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                                    customError = "Paste an http:// or https:// stream link (.mp3, .aac, .m3u, .pls)."
                                } else {
                                    coordinator.addCustomRadioStation(streamLabelFromUrl(url), url)
                                    customUrl = ""
                                    customOpen = false
                                }
                            },
                        )
                    }
                }
            }

            if (savedStations.isNotEmpty()) {
                Spacer(Modifier.height(Space.step6))
                SectionHeader(title = "Saved stations", modifier = Modifier.arrive(0, ItemArrival.Swing))
                Spacer(Modifier.height(Space.step3))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.step4),
                    modifier = Modifier
                        .fillMaxWidth()
                        .bleed(chrome.gutter)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = chrome.gutter, vertical = Space.step2),
                ) {
                    savedStations.forEachIndexed { idx, station ->
                        val active = playingUrl != null && playingUrl.equals(station.streamUrl, ignoreCase = true)
                        SavedStationCard(
                            station = station,
                            current = active,
                            playing = active && isPlaying,
                            onPlay = { coordinator.playRadioStation(station) },
                            onRemove = { coordinator.removeSavedRadioStation(station.id) },
                            modifier = Modifier.arrive(idx, ItemArrival.Slap),
                        )
                    }
                }
            }

            Spacer(Modifier.height(Space.step6))
            SearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = if (chrome.compact) "Search stations" else "Search stations by name, genre, or country",
                onClear = { query = "" },
                loading = loading && query.isNotBlank(),
                modifier = Modifier.widthIn(max = 560.dp),
            )
            Spacer(Modifier.height(Space.step3))
            ChipRow(
                options = RadioGenres,
                selected = selectedGenre,
                onSelect = { selectedGenre = it },
                label = { it },
                horizontalPadding = chrome.gutter,
                modifier = Modifier
                    .fillMaxWidth()
                    .bleed(chrome.gutter),
            )
            Spacer(Modifier.height(Space.step5))

                        // key on genre only, otherwise typing doubles every row before debounce fires
            AnimatedContent(
                targetState = selectedGenre,
                transitionSpec = {
                    fadeIn(Motion.enter()) togetherWith fadeOut(Motion.exit())
                },
                label = "radio-stations",
            ) { shownGenre ->
                val shownQuery = query.trim()
                Column(modifier = Modifier.fillMaxWidth()) {
                    when {
                        catalog == null -> {
                            EmptyState(
                                title = "Radio directory unavailable",
                                body = "Paste a direct stream link above to listen to live broadcasts.",
                                actionLabel = "Add stream",
                                onAction = { customOpen = true },
                            )
                        }
                        loading && stations.isEmpty() -> {
                            SkeletonRows(count = 6)
                        }
                        error != null && stations.isEmpty() -> {
                            InlineError(error!!)
                            Spacer(Modifier.height(Space.step3))
                            QuietButton(label = "Try again", small = true, onClick = { reloadNonce++ })
                        }
                        stations.isEmpty() -> {
                            EmptyState(
                                title = "No stations found",
                                body = if (shownQuery.isNotBlank()) {
                                    "Nothing matched “$shownQuery”. Try another genre or paste a stream link directly."
                                } else {
                                    "No stations answered for $shownGenre right now."
                                },
                            )
                        }
                        else -> {
                            SectionHeader(
                                title = if (shownQuery.isNotBlank()) "Results" else "$shownGenre stations",
                                modifier = Modifier.arrive(0, ItemArrival.Swing),
                            )
                            Spacer(Modifier.height(Space.step2))
                            Column {
                                stations.forEachIndexed { idx, station ->
                                    val active = playingUrl != null && playingUrl.equals(station.streamUrl, ignoreCase = true)
                                    val saved = station.streamUrl.lowercase() in savedUrls
                                    RadioStationRow(
                                        station = station,
                                        current = active,
                                        playing = active && isPlaying,
                                        saved = saved,
                                        onPlay = { coordinator.playRadioStation(station) },
                                        onToggleSave = { coordinator.toggleSavedRadioStation(station) },
                                        modifier = Modifier.arrive(idx.coerceAtMost(12)),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        PageBottom()
    }
}

/** Pasted saved-station card slapped onto the shelf with an inset container logo sleeve. */
@Composable
private fun SavedStationCard(
    station: RadioStation,
    current: Boolean,
    playing: Boolean,
    onPlay: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val src = rememberInteraction()
    Column(
        modifier = modifier
            .width(172.dp)
            .pasted(seed = station.id.hashCode(), source = src)
            .pressScale(src)
            .tap(
                onClick = onPlay,
                shape = Radii.cardShape,
                source = src,
                rest = if (current) ValenColors.Container else ValenColors.Surface,
            )
            .padding(Space.step3),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            StationSleeve(
                favicon = station.favicon,
                size = 60.dp,
                current = current,
                playing = playing,
                modifier = Modifier.align(Alignment.CenterStart),
            )
            IconTap(
                icon = Icons.Rounded.Close,
                label = "Remove ${station.name}",
                onClick = onRemove,
                tint = if (current) ValenColors.OnContainer.copy(alpha = 0.7f) else ValenColors.Text3,
                iconSize = 16.dp,
                size = 32.dp,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
        Spacer(Modifier.height(Space.step3))
        Text(
            text = station.name,
            style = MaterialTheme.typography.titleSmall,
            color = if (current) ValenColors.OnContainer else ValenColors.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = remember(station) {
            buildList {
                station.country?.takeIf { it.isNotBlank() }?.let { add(it) }
                normalizedRadioTags(station.tags, limit = 2).forEach { add(it) }
            }.joinToString(" · ").ifEmpty { "Live stream" }
        }
        Text(
            text = meta,
            style = MaterialTheme.typography.bodySmall,
            color = if (current) ValenColors.OnContainer.copy(alpha = 0.72f) else ValenColors.Text2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RadioStationRow(
    station: RadioStation,
    current: Boolean,
    playing: Boolean,
    saved: Boolean,
    onPlay: () -> Unit,
    onToggleSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalChrome.current.compact
    val subtitle = remember(station) {
        buildList {
            station.country?.takeIf { it.isNotBlank() }?.let { add(it) }
            normalizedRadioTags(station.tags, limit = 3).forEach { add(it) }
        }.joinToString(" · ").ifEmpty { "Live broadcast" }
    }
    val streamSpec = remember(station) {
        buildList {
            station.codec?.takeIf { it.isNotBlank() }?.let { add(it.uppercase()) }
            if (station.bitrateKbps > 0) add("${station.bitrateKbps} kbps")
        }.joinToString(" · ")
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .bleed(Space.step2)
            .heightIn(min = Layout.rowHeight)
            .tap(onClick = onPlay, shape = Radii.rowShape)
            .padding(start = Space.step2, end = Space.step1, top = Space.step2, bottom = Space.step2),
    ) {
        StationSleeve(
            favicon = station.favicon,
            size = 48.dp,
            current = current,
            playing = playing,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Space.step3),
        ) {
            Text(
                text = station.name,
                style = MaterialTheme.typography.titleMedium,
                color = ValenColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.markerSwipe(
                    active = current,
                    color = ValenColors.Container,
                    seed = station.id.hashCode(),
                ),
            )
            Text(
                text = if (compact && streamSpec.isNotEmpty()) "$subtitle · $streamSpec" else subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!compact && streamSpec.isNotEmpty()) {
            Text(
                text = streamSpec,
                style = timeStyle(),
                color = if (current) ValenColors.Primary else ValenColors.Text3,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = Space.step3),
            )
        }
        IconTap(
            icon = if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
            label = if (saved) "Remove from saved stations" else "Save station",
            onClick = onToggleSave,
            tint = if (saved) ValenColors.Primary else ValenColors.Text2,
        )
    }
}

/**
 * Station logo inset on a sleeve in [ValenColors.Container], keeping small or uneven radio
 * favicons crisp and framed rather than stretched edge-to-edge.
 */
@Composable
private fun StationSleeve(
    favicon: String?,
    size: Dp,
    current: Boolean,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val inset = (size * 0.14f).coerceAtLeast(5.dp)
    val innerSize = (size - inset * 2).coerceAtLeast(20.dp)
    val innerShape = RoundedCornerShape((Radii.cover - 3.dp).coerceAtLeast(4.dp))
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(Radii.coverShape)
            .background(ValenColors.Container),
    ) {
        if (!favicon.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .size(innerSize)
                    .clip(innerShape),
            ) {
                ArtworkSquare(url = favicon, size = innerSize)
            }
        } else {
            Icon(
                imageVector = Icons.Rounded.Radio,
                contentDescription = null,
                tint = ValenColors.OnContainer.copy(alpha = 0.72f),
                modifier = Modifier.size(size * 0.44f),
            )
        }
        if (current) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .matchParentSize()
                    .background(ValenColors.CoverScrim),
            ) {
                PlayingBars(playing = playing, tint = ValenColors.Text, modifier = Modifier.size(16.dp))
            }
        }
    }
}

private fun streamLabelFromUrl(url: String): String {
    val stripped = url.substringAfter("://").substringBefore('?').substringBefore('#')
    val host = stripped.substringBefore('/').removePrefix("www.")
    val tail = stripped.substringAfter('/', "").substringAfterLast('/').substringBeforeLast('.')
    return when {
        tail.length in 3..32 && !tail.equals("live", true) && !tail.equals("stream", true) ->
            tail.replace('-', ' ').replace('_', ' ')
        host.isNotBlank() -> host
        else -> "Custom stream"
    }
}

private val RadioWhitespaceRegex = Regex("\\s+")

private fun normalizedRadioTags(tags: List<String>, limit: Int): List<String> {
    val seen = LinkedHashSet<String>()
    val result = mutableListOf<String>()
    for (raw in tags) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) continue
        val words = trimmed.split(RadioWhitespaceRegex)
        val parts = if (words.size > 3) words else listOf(trimmed)
        for (part in parts) {
            val clean = part.trim(',', ';', '.', ' ')
            if (clean.length < 2) continue
            if (seen.add(clean.lowercase())) {
                result += clean
                if (result.size >= limit) return result
            }
        }
    }
    return result
}
