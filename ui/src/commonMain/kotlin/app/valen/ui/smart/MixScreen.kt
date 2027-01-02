/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.smart

import app.valen.ui.typing
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import app.valen.ui.components.ScrollPage
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.valen.core.ArtistFollows
import app.valen.core.GenreCatalog
import app.valen.core.LIKED_PLAYLIST_ID
import app.valen.core.ListOrder
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlaylistManager
import app.valen.core.ProviderId
import app.valen.core.RuleField
import app.valen.core.RuleMatchMode
import app.valen.core.RuleOp
import app.valen.core.RuleValueKind
import app.valen.core.SessionState
import app.valen.core.SmartRule
import app.valen.core.SmartRuleEvaluator
import app.valen.core.SmartRuleSet
import app.valen.core.SmartSource
import app.valen.core.SmartSpec
import app.valen.core.Track
import app.valen.core.recordingKey
import app.valen.ui.LocalAppScope
import app.valen.ui.components.ArtworkSquare
import app.valen.ui.components.ChipRow
import app.valen.ui.components.ContentColumn
import app.valen.ui.components.FilterPill
import app.valen.ui.components.IconTap
import app.valen.ui.components.ItemArrival
import app.valen.ui.components.KineticText
import app.valen.ui.components.OdometerNumber
import app.valen.ui.components.PageBottom
import app.valen.ui.components.PageTop
import app.valen.ui.components.PickChips
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.ProgressRail
import app.valen.ui.components.QuietButton
import app.valen.ui.components.SearchField
import app.valen.ui.components.SegmentedFilter
import app.valen.ui.components.Tag
import app.valen.ui.components.arrive
import app.valen.ui.components.bleed
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import app.valen.ui.profile.PictureImage
import app.valen.ui.profile.PictureKind
import app.valen.ui.profile.rememberPicturePicker
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Sounds organized cleanly by family and sorted against the listener's taste. */
private val GenreGroups = GenreCatalog.Groups

private class SourceInfo(val source: SmartSource, val label: String, val hint: String, val icon: ImageVector)

private val Sources = listOf(
    SourceInfo(SmartSource.Favourites, "Favourites", "Artists and songs you picked", Icons.Rounded.Favorite),
    SourceInfo(SmartSource.MostPlayed, "Most played", "What you play most", Icons.AutoMirrored.Rounded.TrendingUp),
    SourceInfo(SmartSource.SpotifyFollows, "Followed artists", "Artists you follow", Icons.Rounded.Star),
    SourceInfo(SmartSource.Artists, "Pick artists", "Choose them yourself", Icons.Rounded.Person),
    SourceInfo(SmartSource.Genres, "Genres", "Build from a sound", Icons.Rounded.GraphicEq),
)

private enum class MixMode(val label: String) {
    Taste("By taste"),
    Rules("By rules"),
}

/**
 * A smart playlist, made here: either built from listening taste ("By taste") or defined as live
 * boolean rules ("By rules"). Results can be saved (and refreshed later from the same recipe or
 * rule set) or played straight away.
 */
@Composable
fun MixScreen(
    coordinator: PlaybackCoordinator,
    manager: PlaylistManager,
    onClose: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = LocalAppScope.current
    val chrome = LocalChrome.current
    val sessions by coordinator.sessions.collectAsState()
    val hasFollows = coordinator.services.any { id ->
        sessions[id] is SessionState.Connected && coordinator.provider(id) is ArtistFollows
    }
    var mode by remember { mutableStateOf(MixMode.Taste) }
    var name by remember { mutableStateOf("") }
    var picture by remember { mutableStateOf<String?>(null) }
    val sources = remember { mutableStateListOf(SmartSource.Favourites, SmartSource.MostPlayed) }
    val artists = remember { mutableStateListOf<String>() }
    val genres = remember { mutableStateListOf<String>() }
    var size by remember { mutableStateOf(50) }
    var discovery by remember { mutableStateOf(0.5f) }
    var working by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var result by remember { mutableStateOf<List<Track>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val pickCover = rememberPicturePicker(PictureKind.Cover) { picture = it }

    var matchMode by remember { mutableStateOf(RuleMatchMode.ALL) }
    val rules = remember {
        mutableStateListOf(SmartRule(RuleField.PLAY_COUNT, RuleOp.GREATER_THAN, "3"))
    }
    var ruleSort by remember { mutableStateOf(ListOrder.PlayCount) }
    var ruleReversed by remember { mutableStateOf(true) }
    var ruleLimit by remember { mutableStateOf(100) }

    val allPlaylists by manager.library.playlists.collectAsState()
    val statsLog by coordinator.stats.log.collectAsState()
    val offlineState by remember(coordinator.offline) {
        coordinator.offline?.state ?: kotlinx.coroutines.flow.MutableStateFlow(app.valen.core.OfflineState())
    }.collectAsState()

    val ruleSet = remember(matchMode, rules.toList(), ruleSort, ruleReversed, ruleLimit) {
        SmartRuleSet(
            matchMode = matchMode,
            rules = rules.toList(),
            sortBy = ruleSort,
            reversed = ruleReversed,
            limit = ruleLimit,
        )
    }
    val ruleCandidates = remember(mode, allPlaylists, statsLog, offlineState) {
        if (mode != MixMode.Rules) emptyList()
        else {
            val known = manager.library.allKnownTracks()
            val fromLog = statsLog.songs.mapNotNull { (k, v) -> v.track(k) }
            val singles = coordinator.offline?.singleTracks().orEmpty()
            known + fromLog + singles
        }
    }
    val likedRecordingKeys = remember(mode, allPlaylists) {
        if (mode != MixMode.Rules) emptySet()
        else allPlaylists.firstOrNull { it.id == LIKED_PLAYLIST_ID }
            ?.tracks
            ?.mapTo(HashSet()) { recordingKey(it.title, it.artist) }
            .orEmpty()
    }
    // Evaluate SmartRuleSet off the UI thread with a light debounce so typing in rule values
    // never stutters large libraries on desktop or phones.
    var ruleMatched by remember { mutableStateOf<List<Track>>(emptyList()) }
    LaunchedEffect(mode, ruleSet, ruleCandidates, statsLog, likedRecordingKeys, offlineState.kept) {
        if (mode != MixMode.Rules) {
            ruleMatched = emptyList()
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(90L)
        ruleMatched = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            SmartRuleEvaluator.evaluate(
                ruleSet = ruleSet,
                candidates = ruleCandidates,
                stats = coordinator.stats,
                likedRecordingKeys = likedRecordingKeys,
                offlineKeys = offlineState.kept,
            )
        }
    }

    fun spec() = SmartSpec(sources.toSet(), artists.toList(), genres.toList(), size, discovery)
    fun make() {
        working = true
        failure = null
        progress = 0f
        scope.launch {
            val songs = runCatching { coordinator.mixer().build(spec(), coordinator.taste(), onProgress = { progress = it }) }.getOrDefault(emptyList())
            working = false
            result = songs
            if (songs.isEmpty()) failure = "Nothing found. Try more sources or other artists."
        }
    }
    val title = name.ifBlank { if (mode == MixMode.Rules) "Smart playlist" else "My mix" }

    ScrollPage(key = "mix", modifier = modifier.fillMaxSize()) {
        PageTop()
        ContentColumn {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.step3),
            ) {
                KineticText(
                    text = "New mix",
                    style = if (chrome.compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium,
                    color = ValenColors.Text,
                    underline = ValenColors.Primary,
                    modifier = Modifier.weight(1f),
                )
                if (!chrome.compact) {
                    SegmentedFilter(
                        options = MixMode.entries,
                        selected = mode,
                        onSelect = { mode = it },
                        label = { it.label },
                    )
                }
                IconTap(icon = Icons.Rounded.Close, label = "Close", onClick = onClose, tint = ValenColors.Text)
            }
            if (chrome.compact) {
                Spacer(Modifier.height(Space.step4))
                SegmentedFilter(
                    options = MixMode.entries,
                    selected = mode,
                    onSelect = { mode = it },
                    label = { it.label },
                )
            }
            Spacer(Modifier.height(Space.step6))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val side = maxWidth >= 860.dp
                val cover: @Composable () -> Unit = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        MixCover(picture = picture, name = title, working = working && mode == MixMode.Taste, size = if (side) 300.dp else 240.dp)
                        Spacer(Modifier.height(Space.step4))
                        NameField(name = name, onName = { name = it.take(60) })
                        Spacer(Modifier.height(Space.step3))
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.step2)) {
                            QuietButton(label = if (picture == null) "Add picture" else "Change picture", icon = Icons.Rounded.Image, small = true, onClick = pickCover)
                            if (picture != null) QuietButton(label = "Remove", small = true, onClick = { picture = null })
                        }
                    }
                }
                val options: @Composable () -> Unit = {
                    if (mode == MixMode.Taste) {
                        Column {
                            Label("Build from")
                            SourceTiles(
                                shown = { it != SmartSource.SpotifyFollows || coordinator.services.isNotEmpty() },
                                selected = { it in sources },
                                enabled = { it != SmartSource.SpotifyFollows || hasFollows },
                                onToggle = { if (it in sources) sources.remove(it) else sources.add(it) },
                            )
                            if (SmartSource.Artists in sources) {
                                Spacer(Modifier.height(Space.step5))
                                ArtistPicker(coordinator, artists)
                            }
                            if (SmartSource.Genres in sources) {
                                Spacer(Modifier.height(Space.step5))
                                GenrePicker(coordinator = coordinator, selected = genres)
                            }
                            Spacer(Modifier.height(Space.step6))
                            Label("Length")
                            SegmentedFilter(options = listOf(25, 50, 100), selected = size, onSelect = { size = it }, label = { "$it songs" })
                            Spacer(Modifier.height(Space.step5))
                            Label("Mix")
                            SegmentedFilter(
                                options = listOf(0f, 0.5f, 1f),
                                selected = discovery,
                                onSelect = { discovery = it },
                                label = { when (it) { 0f -> "Familiar"; 1f -> "Fresh"; else -> "Balanced" } },
                            )
                            Spacer(Modifier.height(Space.step6))
                            if (working) {
                                Text("Finding songs…", style = MaterialTheme.typography.titleMedium, color = ValenColors.Text)
                                Spacer(Modifier.height(Space.step2))
                                ProgressRail(fraction = progress, modifier = Modifier.fillMaxWidth())
                            } else {
                                PrimaryButton(
                                    label = if (result == null) "Make it" else "Make again",
                                    icon = if (result == null) null else Icons.Rounded.Refresh,
                                    enabled = sources.isNotEmpty() && (SmartSource.Artists !in sources || artists.isNotEmpty() || sources.size > 1) &&
                                        (SmartSource.Genres !in sources || genres.isNotEmpty() || sources.size > 1),
                                    onClick = ::make,
                                )
                            }
                            failure?.let {
                                Spacer(Modifier.height(Space.step3))
                                Text(it, style = MaterialTheme.typography.bodyMedium, color = ValenColors.Text2)
                            }
                        }
                    } else {
                        RuleBuilderOptions(
                            matchMode = matchMode,
                            onMatchMode = { matchMode = it },
                            rules = rules,
                            sortBy = ruleSort,
                            reversed = ruleReversed,
                            onSort = { way ->
                                if (way == ruleSort) {
                                    ruleReversed = !ruleReversed
                                } else {
                                    ruleSort = way
                                    ruleReversed = way == ListOrder.PlayCount || way == ListOrder.Recent || way == ListOrder.DateAdded
                                }
                            },
                            limit = ruleLimit,
                            onLimit = { ruleLimit = it },
                        )
                    }
                }
                if (side) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.step10)) {
                        Box(Modifier.width(300.dp)) { cover() }
                        Box(Modifier.weight(1f)) { options() }
                    }
                } else {
                    Column {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { cover() }
                        Spacer(Modifier.height(Space.step8))
                        options()
                    }
                }
            }

            if (mode == MixMode.Taste) {
                val songs = result
                if (!songs.isNullOrEmpty()) {
                    Spacer(Modifier.height(Space.step10))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$title · ${songs.size} songs", style = MaterialTheme.typography.headlineMedium, color = ValenColors.Text, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(Space.step3))
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.step2)) {
                        PrimaryButton(label = "Save", onClick = {
                            scope.launch {
                                manager.library.add(title, songs, artworkUrl = picture, smart = spec())
                                onSaved()
                            }
                        })
                        QuietButton(label = "Play", icon = Icons.Rounded.PlayArrow, onClick = {
                            scope.launch { coordinator.play(songs.first(), songs, from = title, generated = true) }
                        })
                    }
                    Spacer(Modifier.height(Space.step4))
                    songs.forEachIndexed { i, track -> MixRow(index = i, track = track) }
                }
            } else {
                Spacer(Modifier.height(Space.step10))
                SmartMatchResultHeader(
                    count = ruleMatched.size,
                    covers = remember(ruleMatched) {
                        ruleMatched.mapNotNull { it.artworkUrl?.takeIf { u -> u.isNotBlank() } }.distinct().take(3)
                    },
                )
                Spacer(Modifier.height(Space.step4))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.step2)) {
                    PrimaryButton(
                        label = "Save",
                        enabled = ruleMatched.isNotEmpty(),
                        onClick = {
                            scope.launch {
                                manager.library.add(title, ruleMatched, artworkUrl = picture, rules = ruleSet)
                                onSaved()
                            }
                        },
                    )
                    QuietButton(
                        label = "Play",
                        icon = Icons.Rounded.PlayArrow,
                        enabled = ruleMatched.isNotEmpty(),
                        onClick = {
                            val first = ruleMatched.firstOrNull() ?: return@QuietButton
                            scope.launch { coordinator.play(first, ruleMatched, from = title, generated = true) }
                        },
                    )
                }
                if (ruleMatched.isNotEmpty()) {
                    Spacer(Modifier.height(Space.step4))
                    val previewCount = 30
                    ruleMatched.take(previewCount).forEachIndexed { i, track -> MixRow(index = i, track = track) }
                    if (ruleMatched.size > previewCount) {
                        Spacer(Modifier.height(Space.step2))
                        Text(
                            text = "Showing $previewCount of ${ruleMatched.size} matching songs.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ValenColors.Text3,
                        )
                    }
                } else {
                    Spacer(Modifier.height(Space.step3))
                    Text(
                        text = "Adjust your rules above or add more songs to your library and listening history.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ValenColors.Text2,
                    )
                }
            }
        }
        PageBottom()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartMatchResultHeader(
    count: Int,
    covers: List<String>,
) {
    val reduced = LocalReducedMotion.current
    val fanKey = remember(count, covers) { "$count:${covers.joinToString(",")}" }
    val slap = remember { Animatable(1f) }
    LaunchedEffect(fanKey, reduced) {
        if (reduced) {
            slap.snapTo(1f)
        } else {
            slap.snapTo(0f)
            slap.animateTo(1f, tween(Motion.SlapMs, easing = Motion.Kinetic))
        }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step4),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (covers.isNotEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(width = 76.dp, height = 56.dp)
                    .graphicsLayer {
                        val p = slap.value
                        val s = 1.18f - 0.18f * p
                        scaleX = s
                        scaleY = s
                        alpha = (p * 2.5f).coerceIn(0f, 1f)
                    },
            ) {
                val specs = when (covers.size) {
                    1 -> listOf(Triple(covers[0], 0f, 0.dp))
                    2 -> listOf(Triple(covers[0], -10f, (-10).dp), Triple(covers[1], 8f, 10.dp))
                    else -> listOf(
                        Triple(covers[0], -13f, (-16).dp),
                        Triple(covers[2], 13f, 16.dp),
                        Triple(covers[1], 0f, 0.dp),
                    )
                }
                specs.forEach { (url, angle, xOff) ->
                    Box(
                        modifier = Modifier
                            .offset(x = xOff)
                            .size(44.dp)
                            .graphicsLayer { rotationZ = angle + (1f - slap.value) * (if (angle < 0f) -6f else 6f) }
                            .clip(RoundedCornerShape(8.dp))
                            .background(ValenColors.Container),
                    ) {
                        ArtworkSquare(url = url, size = 44.dp)
                    }
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
        ) {
            OdometerNumber(
                value = count.toString(),
                style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                color = if (count > 0) ValenColors.Primary else ValenColors.Text3,
            )
            Text(
                text = if (count == 1) "matching song" else "matching songs",
                style = MaterialTheme.typography.headlineMedium,
                color = ValenColors.Text,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuleBuilderOptions(
    matchMode: RuleMatchMode,
    onMatchMode: (RuleMatchMode) -> Unit,
    rules: MutableList<SmartRule>,
    sortBy: ListOrder,
    reversed: Boolean,
    onSort: (ListOrder) -> Unit,
    limit: Int,
    onLimit: (Int) -> Unit,
) {
    val chrome = LocalChrome.current
    Column(verticalArrangement = Arrangement.spacedBy(Space.step5)) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.step3)) {
            Label("Rules")
            rules.forEachIndexed { idx, rule ->
                SmartSentenceRuleLine(
                    index = idx,
                    rule = rule,
                    matchMode = matchMode,
                    onToggleConjunction = {
                        onMatchMode(
                            if (matchMode == RuleMatchMode.ALL) RuleMatchMode.ANY else RuleMatchMode.ALL,
                        )
                    },
                    onUpdate = { updated -> rules[idx] = updated },
                    onRemove = { if (rules.size > 1) rules.removeAt(idx) },
                    canRemove = rules.size > 1,
                )
            }
            Spacer(Modifier.height(Space.step1))
            QuietButton(
                label = "Add rule",
                icon = Icons.Rounded.Add,
                small = true,
                onClick = { rules.add(SmartRule(RuleField.ARTIST, RuleOp.CONTAINS, "")) },
            )
        }

        Column {
            Label("Sort by")
            ChipRow(
                options = ListOrder.entries,
                selected = sortBy,
                onSelect = onSort,
                label = { way -> way.label(way == sortBy, reversed) },
                horizontalPadding = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Column {
            Label("Track limit")
            SegmentedFilter(
                options = listOf(25, 50, 100, 250),
                selected = limit,
                onSelect = onLimit,
                label = { "$it songs" },
            )
        }
    }
}

private enum class RulePickerPart { None, Field, Op, Provider }

/**
 * One rule written as a plain sentence directly on the page:
 * `Songs where [Play count] [is greater than] [3]`
 * `and [Artist] [contains] [Daft Punk]`
 * Each part is a tappable chip that pours open a small picker; `and`/`or` is a tappable word;
 * newly added lines write themselves in left-to-right.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartSentenceRuleLine(
    index: Int,
    rule: SmartRule,
    matchMode: RuleMatchMode,
    onToggleConjunction: () -> Unit,
    onUpdate: (SmartRule) -> Unit,
    onRemove: () -> Unit,
    canRemove: Boolean,
) {
    val reduced = LocalReducedMotion.current
    var openPicker by remember { mutableStateOf(RulePickerPart.None) }
    val ops = remember(rule.field) { RuleOp.forKind(rule.field.kind) }

    // Write-in reveal when a new sentence line is added
    val reveal = remember { Animatable(if (reduced || index == 0) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (reveal.value < 1f) {
            reveal.animateTo(1f, tween(340, easing = Motion.Enter))
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = Modifier
            .fillMaxWidth()
            .drawWithContent {
                val edge = size.width * reveal.value
                clipRect(right = edge) { this@drawWithContent.drawContent() }
            },
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            verticalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier.fillMaxWidth(),
        ) {
            // Sentence lead-in: "Songs where" on first line, tappable "and" / "or" word on following lines
            if (index == 0) {
                Text(
                    text = "Songs where",
                    style = MaterialTheme.typography.titleMedium,
                    color = ValenColors.Text2,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
            } else {
                val conj = if (matchMode == RuleMatchMode.ALL) "and" else "or"
                Text(
                    text = conj,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = ValenColors.Primary,
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .clip(Radii.pillShape)
                        .tap(onClick = onToggleConjunction, shape = Radii.pillShape)
                        .padding(horizontal = Space.step2, vertical = 4.dp),
                )
            }

            // [Field] chip
            SentencePartChip(
                label = rule.field.label.lowercase(),
                open = openPicker == RulePickerPart.Field,
                onClick = {
                    openPicker = if (openPicker == RulePickerPart.Field) RulePickerPart.None else RulePickerPart.Field
                },
                modifier = Modifier.align(Alignment.CenterVertically),
            )

            // [Operator] chip
            SentencePartChip(
                label = rule.op.label.lowercase(),
                open = openPicker == RulePickerPart.Op,
                onClick = {
                    openPicker = if (openPicker == RulePickerPart.Op) RulePickerPart.None else RulePickerPart.Op
                },
                modifier = Modifier.align(Alignment.CenterVertically),
            )

            // [Value] inline part
            when (rule.field.kind) {
                RuleValueKind.TEXT, RuleValueKind.NUMBER -> {
                    val src = rememberInteraction()
                    val focused by src.collectIsFocusedAsState()
                    val underlineColor by animateColorAsState(
                        targetValue = if (focused) ValenColors.Primary else ValenColors.Hairline,
                        animationSpec = Motion.press(),
                        label = "ruleValLine",
                    )
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .widthIn(min = 84.dp, max = 220.dp)
                            .heightIn(min = 36.dp)
                            .typing()
                            .drawBehind {
                                drawLine(
                                    color = underlineColor,
                                    start = Offset(0f, size.height - 2.dp.toPx()),
                                    end = Offset(size.width, size.height - 2.dp.toPx()),
                                    strokeWidth = if (focused) 2.dp.toPx() else 1.2.dp.toPx(),
                                )
                            }
                            .padding(horizontal = Space.step2, vertical = 6.dp),
                    ) {
                        if (rule.value.isEmpty()) {
                            Text(
                                text = if (rule.field.kind == RuleValueKind.NUMBER) "3" else "Daft Punk",
                                style = MaterialTheme.typography.titleMedium,
                                color = ValenColors.Text3,
                                maxLines = 1,
                            )
                        }
                        BasicTextField(
                            value = rule.value,
                            onValueChange = { next ->
                                val clean = if (rule.field.kind == RuleValueKind.NUMBER) {
                                    next.filter { it.isDigit() || it == '.' }.take(12)
                                } else {
                                    next.take(80)
                                }
                                onUpdate(rule.copy(value = clean))
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (rule.field.kind == RuleValueKind.NUMBER) KeyboardType.Number else KeyboardType.Text,
                            ),
                            textStyle = MaterialTheme.typography.titleMedium.copy(color = ValenColors.Text),
                            cursorBrush = SolidColor(ValenColors.Primary),
                            interactionSource = src,
                            modifier = Modifier.widthIn(min = 64.dp, max = 200.dp),
                        )
                    }
                }
                RuleValueKind.PROVIDER -> {
                    val chosenPid = ProviderId.entries.firstOrNull {
                        rule.value.equals(it.name, ignoreCase = true) || rule.value.equals(it.label, ignoreCase = true)
                    } ?: ProviderId.SPOTIFY
                    SentencePartChip(
                        label = chosenPid.label,
                        open = openPicker == RulePickerPart.Provider,
                        onClick = {
                            openPicker = if (openPicker == RulePickerPart.Provider) RulePickerPart.None else RulePickerPart.Provider
                        },
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                }
                RuleValueKind.BOOL -> Unit
            }

            if (canRemove) {
                IconTap(
                    icon = Icons.Rounded.Close,
                    label = "Remove rule",
                    onClick = onRemove,
                    tint = ValenColors.Text3,
                    iconSize = 16.dp,
                    size = 34.dp,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
            }
        }

        // Compact poured picker tray opening right under the sentence when a part chip is tapped
        AnimatedVisibility(
            visible = openPicker != RulePickerPart.None,
            enter = expandVertically(Motion.liquid()) + fadeIn(Motion.enter()),
            exit = shrinkVertically(Motion.liquid()) + fadeOut(Motion.exit()),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radii.rowShape)
                    .background(ValenColors.Surface)
                    .padding(Space.step3),
            ) {
                when (openPicker) {
                    RulePickerPart.Field -> FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        verticalArrangement = Arrangement.spacedBy(Space.step2),
                    ) {
                        RuleField.entries.forEach { field ->
                            FilterPill(
                                label = field.label,
                                selected = rule.field == field,
                                onClick = {
                                    val nextOps = RuleOp.forKind(field.kind)
                                    val nextVal = when (field.kind) {
                                        RuleValueKind.PROVIDER -> ProviderId.SPOTIFY.name
                                        RuleValueKind.BOOL -> ""
                                        RuleValueKind.NUMBER -> if (rule.field.kind == RuleValueKind.NUMBER) rule.value else "1"
                                        RuleValueKind.TEXT -> if (rule.field.kind == RuleValueKind.TEXT) rule.value else ""
                                    }
                                    onUpdate(SmartRule(field = field, op = nextOps.first(), value = nextVal))
                                    openPicker = RulePickerPart.None
                                },
                            )
                        }
                    }
                    RulePickerPart.Op -> FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        verticalArrangement = Arrangement.spacedBy(Space.step2),
                    ) {
                        ops.forEach { op ->
                            FilterPill(
                                label = op.label,
                                selected = rule.op == op,
                                onClick = {
                                    onUpdate(rule.copy(op = op))
                                    openPicker = RulePickerPart.None
                                },
                            )
                        }
                    }
                    RulePickerPart.Provider -> FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Space.step2),
                        verticalArrangement = Arrangement.spacedBy(Space.step2),
                    ) {
                        ProviderId.entries.forEach { pid ->
                            val selected = rule.value.equals(pid.name, ignoreCase = true) ||
                                rule.value.equals(pid.label, ignoreCase = true)
                            FilterPill(
                                label = pid.label,
                                selected = selected,
                                onClick = {
                                    onUpdate(rule.copy(value = pid.name))
                                    openPicker = RulePickerPart.None
                                },
                            )
                        }
                    }
                    RulePickerPart.None -> Unit
                }
            }
        }
    }
}

@Composable
private fun SentencePartChip(
    label: String,
    open: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val src = rememberInteraction()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .heightIn(min = 36.dp)
            .pressScale(src)
            .tap(
                onClick = onClick,
                shape = Radii.pillShape,
                source = src,
                rest = if (open) ValenColors.Primary else ValenColors.Container,
            )
            .padding(horizontal = Space.step3, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = if (open) ValenColors.OnPrimary else ValenColors.OnContainer,
            maxLines = 1,
        )
        Icon(
            imageVector = if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            contentDescription = null,
            tint = if (open) ValenColors.OnPrimary else ValenColors.OnContainer,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.headlineSmall, color = ValenColors.Text)
    Spacer(Modifier.height(Space.step3))
}

@Composable
private fun NameField(name: String, onName: (String) -> Unit) {
    val style = MaterialTheme.typography.headlineLarge.copy(color = ValenColors.Text, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    BasicTextField(
        value = name,
        onValueChange = onName,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(ValenColors.Primary),
        modifier = Modifier.typing().widthIn(max = 300.dp).fillMaxWidth(),
        decorationBox = { field ->
            Box(contentAlignment = Alignment.Center) {
                if (name.isEmpty()) Text("Name it", style = style.copy(color = ValenColors.Text3))
                field()
            }
        },
    )
}

/** The five sources as tiles: icon, name, one line; chosen ones fill with the one colour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceTiles(
    shown: (SmartSource) -> Boolean,
    selected: (SmartSource) -> Boolean,
    enabled: (SmartSource) -> Boolean,
    onToggle: (SmartSource) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.step2), verticalArrangement = Arrangement.spacedBy(Space.step2)) {
        Sources.filter { shown(it.source) }.forEachIndexed { i, info ->
            val on = selected(info.source)
            val usable = enabled(info.source)
            val fill by animateColorAsState(if (on) ValenColors.Container else ValenColors.Surface, Motion.standard(), label = "sourceFill")
            val lift by animateFloatAsState(if (on) 1f else 0f, Motion.liquid(), label = "sourceLift")
            val source = rememberInteraction()
            Column(
                modifier = Modifier
                    .width(168.dp)
                    .arrive(i, ItemArrival.Slap)
                    .graphicsLayer { translationY = -lift * 4.dp.toPx() }
                    .pressScale(source)
                    .tap(onClick = { if (usable) onToggle(info.source) }, shape = Radii.rowShape, rest = fill, enabled = usable, source = source, role = Role.Checkbox)
                    .padding(Space.step4),
            ) {
                Icon(info.icon, contentDescription = null, tint = if (on) ValenColors.Primary else ValenColors.Text2, modifier = Modifier.size(24.dp))
                Spacer(Modifier.height(Space.step3))
                Text(info.label, style = MaterialTheme.typography.titleMedium, color = if (usable) ValenColors.Text else ValenColors.Text3, maxLines = 1)
                Text(
                    if (usable) info.hint else "Connect a service first",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun GenrePicker(coordinator: PlaybackCoordinator, selected: MutableList<String>) {
    Label("Genres")
    Text(
        text = "Genres blend with your listening taste so \"Indie rock\" follows your sound, not generic charts.",
        style = MaterialTheme.typography.bodySmall,
        color = ValenColors.Text2,
    )
    Spacer(Modifier.height(Space.step3))
    var custom by remember { mutableStateOf("") }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = Modifier.fillMaxWidth(),
    ) {
        SearchField(
            value = custom,
            onValueChange = { custom = it.take(40) },
            placeholder = "Add custom genre (e.g. epunk, darkwave)",
            onClear = { custom = "" },
            modifier = Modifier.weight(1f),
        )
        val trimmed = custom.trim()
        if (trimmed.isNotEmpty()) {
            QuietButton(
                label = "Add",
                small = true,
                onClick = {
                    if (selected.none { it.equals(trimmed, ignoreCase = true) }) {
                        selected.add(trimmed)
                    }
                    custom = ""
                },
            )
        }
    }
    val customChosen = selected.filter { chosen -> GenreCatalog.AllGenres.none { it.name.equals(chosen, ignoreCase = true) } }
    if (customChosen.isNotEmpty()) {
        Spacer(Modifier.height(Space.step3))
        PickChips(
            options = customChosen,
            selected = { true },
            onToggle = { selected.remove(it) },
        )
    }
    val tasteRanked = remember(coordinator) {
        val taste = coordinator.taste()
        val log = coordinator.stats.log.value
        GenreCatalog.sortedForTaste(taste, log, GenreCatalog.AllGenres).take(6).map { it.name }
    }
    if (tasteRanked.isNotEmpty()) {
        Spacer(Modifier.height(Space.step4))
        Text("Tuned to your taste", style = MaterialTheme.typography.labelLarge, color = ValenColors.Primary)
        Spacer(Modifier.height(Space.step2))
        PickChips(
            options = tasteRanked,
            selected = { it in selected },
            onToggle = { if (it in selected) selected.remove(it) else selected.add(it) },
        )
    }
    GenreGroups.forEach { group ->
        Spacer(Modifier.height(Space.step4))
        Text(group.name, style = MaterialTheme.typography.labelLarge, color = ValenColors.Text2)
        Spacer(Modifier.height(Space.step2))
        PickChips(
            options = group.genres.map { it.name },
            selected = { it in selected },
            onToggle = { if (it in selected) selected.remove(it) else selected.add(it) },
        )
    }
}

@Composable
private fun ArtistPicker(coordinator: PlaybackCoordinator, picked: MutableList<String>) {
    Label("Artists")
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(query) {
        if (query.isBlank()) { found = emptyList(); return@LaunchedEffect }
        delay(350)
        found = runCatching { coordinator.unifiedSearch(query).tracks.map { it.artist.substringBefore(",").trim() } }
            .getOrDefault(emptyList()).filter { it.isNotBlank() }.distinct().take(10)
    }
    SearchField(value = query, onValueChange = { query = it }, placeholder = "Search artists", onClear = { query = "" })
    Spacer(Modifier.height(Space.step3))
    val favourites = coordinator.settings.value.favouriteArtists
    val shown = (picked + if (query.isBlank()) favourites else found).distinct()
    if (shown.isNotEmpty()) {
        PickChips(options = shown, selected = { it in picked }, onToggle = { if (it in picked) picked.remove(it) else picked.add(it) })
    }
}

@Composable
private fun MixRow(index: Int, track: Track) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().height(60.dp).arrive(index, if (index % 3 == 0) ItemArrival.Slap else ItemArrival.Rise),
    ) {
        Text("${index + 1}", style = timeStyle(), color = ValenColors.Text3, modifier = Modifier.width(32.dp))
        ArtworkSquare(url = track.artworkUrl, size = 44.dp)
        Column(Modifier.weight(1f).padding(horizontal = Space.step3)) {
            Text(track.title, style = MaterialTheme.typography.titleMedium, color = ValenColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${track.artist} · ${track.provider.short}", style = MaterialTheme.typography.bodySmall, color = ValenColors.Text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The mix's cover: the chosen picture (a GIF moves), or one drawn for it — soft light drifting over
 * the one colour, with the tag and the name. While songs are being found a record slides out from
 * behind it and spins; when they are in, it slides back.
 */
@Composable
fun MixCover(picture: String?, name: String, working: Boolean, size: Dp, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val drift = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val spin = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val animating = working && !reduced && picture == null
    LaunchedEffect(animating) {
        if (!animating) return@LaunchedEffect
        var lastNs = -1L
        while (true) {
            androidx.compose.runtime.withFrameNanos { now ->
                if (lastNs < 0L) lastNs = now
                val dtMs = (now - lastNs) / 1_000_000f
                lastNs = now
                drift.floatValue = (drift.floatValue + dtMs / 14_000f) % 1f
                spin.floatValue = (spin.floatValue + dtMs * 360f / 1_800f) % 360f
            }
        }
    }
    val outState = animateFloatAsState(if (working && !reduced) 1f else 0f, Motion.liquid(), label = "recordOut")
    val primary = ValenColors.Primary
    val container = ValenColors.Container
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        // The record, behind the cover.
        Box(
            Modifier
                .size(size * 0.92f)
                .graphicsLayer {
                    val out = outState.value
                    translationX = out * this.size.width * 0.42f
                    rotationZ = if (working && !reduced) spin.floatValue else 0f
                    alpha = if (out > 0.01f) 1f else 0f
                }
                .drawBehind {
                    val r = this.size.minDimension / 2f
                    drawCircle(Color(0xFF0B0B0D), r)
                    for (k in 1..9) drawCircle(Color.White.copy(alpha = 0.05f), r * (0.4f + k * 0.065f), style = Stroke(1.dp.toPx()))
                    drawCircle(primary, r * 0.3f)
                    drawCircle(Color(0xFF0B0B0D), r * 0.04f)
                    drawLine(Color.White.copy(alpha = 0.18f), center, Offset(center.x + r * 0.9f, center.y), strokeWidth = 2.dp.toPx())
                },
        )
        Box(
            Modifier
                .size(size)
                .graphicsLayer {
                    val breathe = if (working && !reduced) 1f + 0.02f * sin(drift.floatValue * 2f * PI.toFloat() * 8f) else 1f
                    scaleX = breathe
                    scaleY = breathe
                }
                .clip(Radii.artworkShape)
                .background(container),
        ) {
            if (picture != null) {
                PictureImage(uri = picture, modifier = Modifier.fillMaxSize())
            } else {
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val a = drift.floatValue * 2f * PI.toFloat()
                            for (k in 0..2) {
                                val c = Offset(
                                    this.size.width * (0.5f + 0.32f * cos(a + k * 2.1f)),
                                    this.size.height * (0.5f + 0.32f * sin(a * 1.3f + k * 2.1f)),
                                )
                                drawCircle(
                                    Brush.radialGradient(listOf(primary.copy(alpha = 0.55f), Color.Transparent), center = c, radius = this.size.width * 0.55f),
                                    radius = this.size.width * 0.55f,
                                    center = c,
                                )
                            }
                        },
                )
                Tag(
                    ink = ValenColors.OnContainer,
                    mist = ValenColors.OnContainer,
                    modifier = Modifier.align(Alignment.Center).width(size * 0.62f),
                )
                Text(
                    name,
                    style = MaterialTheme.typography.headlineMedium,
                    color = ValenColors.OnContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).padding(Space.step5),
                )
            }
        }
    }
}
