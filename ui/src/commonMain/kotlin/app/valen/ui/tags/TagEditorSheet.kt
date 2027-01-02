/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.tags

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.valen.core.EditableTags
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlaylistManager
import app.valen.core.TagMatchCandidate
import app.valen.core.Track
import app.valen.ui.LocalAppScope
import app.valen.ui.SystemBack
import app.valen.ui.components.ArtworkSquare
import app.valen.ui.components.IconTap
import app.valen.ui.components.InlineError
import app.valen.ui.components.LiquidWait
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.pasted
import app.valen.ui.components.pressScale
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import app.valen.ui.components.taped
import app.valen.ui.sound.MarginAt
import app.valen.ui.sound.RuleGap
import app.valen.ui.sound.ruledPage
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import app.valen.ui.typing
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * In-app audio metadata tag editor & MusicBrainz auto-tagger, built as a ruled notebook page
 * slapped onto the dimmed room and taped at the corners (matching [app.valen.ui.KeysPage]).
 *
 * - Cover sits pasted & taped at the left; picking a new picture slaps it on over the old one.
 * - Fields are typed straight onto the ruled notebook lines, zero boxes or borders.
 * - "Find details" lays MusicBrainz matches out as slightly crooked stickers; picking one draws
 *   a hand-drawn marker loop around it (720ms), strikes out each changed field, and rewrites the
 *   new value at pen's pace.
 * - Saving lifts the page off and pours a confirmation notice with a drawn tick.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagEditorSheet(
    track: Track,
    coordinator: PlaybackCoordinator,
    playlists: PlaylistManager,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = LocalAppScope.current
    val reduced = LocalReducedMotion.current
    val editor = coordinator.tagEditor

    val shown = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    var putUp by remember { mutableIntStateOf(1) }

    fun dismissPage(after: (() -> Unit)? = null) {
        if (closing) return
        closing = true
        scope.launch {
            if (!reduced) {
                shown.animateTo(0f, Motion.exit())
            } else {
                shown.snapTo(0f)
            }
            after?.invoke()
            onClose()
        }
    }

    LaunchedEffect(Unit) {
        putUp++
        if (reduced) shown.snapTo(1f)
        else shown.animateTo(1f, tween(Motion.SlapMs, easing = Motion.Kinetic))
    }

    SystemBack(enabled = true) { dismissPage() }

    var loading by remember(track.id) { mutableStateOf(editor != null) }
    var saving by remember(track.id) { mutableStateOf(false) }
    var lookingUp by remember(track.id) { mutableStateOf(false) }
    var fetchingCover by remember(track.id) { mutableStateOf(false) }
    var error by remember(track.id) { mutableStateOf<String?>(null) }

    var path by remember(track.id) { mutableStateOf(track.id) }
    var title by remember(track.id) { mutableStateOf(track.title) }
    var artist by remember(track.id) { mutableStateOf(track.artist) }
    var album by remember(track.id) { mutableStateOf(track.album.orEmpty()) }
    var albumArtist by remember(track.id) { mutableStateOf("") }
    var trackNumber by remember(track.id) { mutableStateOf("") }
    var discNumber by remember(track.id) { mutableStateOf("") }
    var year by remember(track.id) { mutableStateOf("") }
    var genre by remember(track.id) { mutableStateOf("") }
    var comment by remember(track.id) { mutableStateOf("") }
    var artworkUrl by remember(track.id) { mutableStateOf(track.artworkUrl) }
    var previewCoverUrl by remember(track.id) { mutableStateOf(track.artworkUrl) }
    var newCoverBytes by remember(track.id) { mutableStateOf<ByteArray?>(null) }
    var removeCover by remember(track.id) { mutableStateOf(false) }
    var formatLabel by remember(track.id) { mutableStateOf<String?>(null) }
    var coverVersion by remember(track.id) { mutableIntStateOf(0) }

    val rewrites = remember(track.id) { mutableStateMapOf<String, Pair<String, Int>>() }
    var rewriteNonce by remember(track.id) { mutableIntStateOf(0) }

    var candidates by remember(track.id) { mutableStateOf<List<TagMatchCandidate>>(emptyList()) }
    var pickedCandidateIdx by remember(track.id) { mutableIntStateOf(-1) }
    var candidateMessage by remember(track.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(track.id, editor) {
        if (editor == null) {
            loading = false
            error = "Tag editing is not available on this platform."
            return@LaunchedEffect
        }
        loading = true
        error = null
        editor.readTags(track.id)
            .onSuccess { tags ->
                path = tags.path
                title = tags.title.ifBlank { track.title }
                artist = tags.artist.ifBlank { track.artist }
                album = tags.album.ifBlank { track.album.orEmpty() }
                albumArtist = tags.albumArtist
                trackNumber = tags.trackNumber
                discNumber = tags.discNumber
                year = tags.year
                genre = tags.genre
                comment = tags.comment
                artworkUrl = tags.artworkUrl ?: track.artworkUrl
                previewCoverUrl = tags.artworkUrl ?: track.artworkUrl
                formatLabel = tags.formatLabel
                loading = false
            }
            .onFailure { err ->
                error = err.message ?: "Could not read file tags."
                loading = false
            }
    }

    fun applyCandidate(index: Int, candidate: TagMatchCandidate) {
        if (pickedCandidateIdx == index) return
        pickedCandidateIdx = index
        scope.launch {
            // wait out the 720ms marker loop before rewriting the lines
            if (!reduced) delay(Motion.MarkerMs.toLong() + 80L)
            fun rewrite(key: String, oldVal: String, newVal: String?, setter: (String) -> Unit) {
                val clean = newVal?.trim().orEmpty()
                if (clean.isNotEmpty() && clean != oldVal) {
                    rewriteNonce++
                    rewrites[key] = oldVal to rewriteNonce
                    setter(clean)
                }
            }
            rewrite("title", title, candidate.title) { title = it }
            rewrite("artist", artist, candidate.artist) { artist = it }
            rewrite("album", album, candidate.album) { album = it }
            rewrite("albumArtist", albumArtist, candidate.albumArtist) { albumArtist = it }
            rewrite("track", trackNumber, candidate.trackNumber) { trackNumber = it }
            rewrite("disc", discNumber, candidate.discNumber) { discNumber = it }
            rewrite("year", year, candidate.year) { year = it }
            rewrite("genre", genre, candidate.genre) { genre = it }

            val cover = candidate.coverUrl
            if (!cover.isNullOrBlank() && editor != null) {
                previewCoverUrl = cover
                removeCover = false
                coverVersion++
                fetchingCover = true
                editor.fetchCoverBytes(cover)
                    .onSuccess { bytes -> newCoverBytes = bytes }
                    .onFailure { candidateMessage = "Applied tags (cover download failed)." }
                fetchingCover = false
            }
            candidates = emptyList()
            pickedCandidateIdx = -1
            candidateMessage = "Updated from ${candidate.source}."
        }
    }

    fun save() {
        if (editor == null || saving) return
        saving = true
        error = null
        val edited = EditableTags(
            path = path,
            title = title.trim(),
            artist = artist.trim(),
            album = album.trim(),
            albumArtist = albumArtist.trim(),
            trackNumber = trackNumber.trim(),
            discNumber = discNumber.trim(),
            year = year.trim(),
            genre = genre.trim(),
            comment = comment.trim(),
            artworkUrl = artworkUrl,
            newCoverBytes = newCoverBytes,
            removeCover = removeCover,
            formatLabel = formatLabel,
        )
        scope.launch {
            editor.writeTags(edited)
                .onSuccess { updated ->
                    coordinator.notifyTrackTagsUpdated(updated)
                    playlists.library.updateTrackMetadata(updated)
                    dismissPage {
                        coordinator.confirm("Saved tags to file")
                    }
                }
                .onFailure { err ->
                    error = err.message ?: "Could not save tags."
                    saving = false
                }
        }
    }

    val coverSlap = remember { Animatable(1f) }
    LaunchedEffect(coverVersion, reduced) {
        if (coverVersion == 0) return@LaunchedEffect
        if (reduced) {
            coverSlap.snapTo(1f)
        } else {
            coverSlap.snapTo(0f)
            coverSlap.animateTo(1f, tween(Motion.SlapMs, easing = Motion.Kinetic))
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val compact = maxWidth < Layout.railFrom

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = shown.value.coerceIn(0f, 1f) }
                .background(ValenColors.Background.copy(alpha = 0.62f))
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                        dismissPage()
                        true
                    } else {
                        false
                    }
                }
                .clickable(
                    interactionSource = rememberInteraction(),
                    indication = null,
                    onClick = { dismissPage() },
                ),
        ) {
            val pageMargin = if (compact) MarginAt + Space.step2 else MarginAt + Space.step4
            Column(
                modifier = Modifier
                    .then(
                        if (compact) {
                            Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(0.92f)
                                .windowInsetsPadding(WindowInsets.safeDrawing)
                                .padding(horizontal = Space.step3, vertical = Space.step3)
                        } else {
                            Modifier
                                .widthIn(max = 580.dp)
                                .fillMaxWidth()
                                .heightIn(max = 800.dp)
                                .padding(Space.step6)
                        },
                    )
                    .graphicsLayer {
                        if (!reduced) {
                            val p = shown.value
                            val grow = if (!closing) Motion.SlapScale else Motion.LiftScale
                            val s = grow + (1f - grow) * p
                            scaleX = s
                            scaleY = s
                            rotationZ = -0.9f + (if (!closing) Motion.SlapDegrees else 0f) * (1f - p)
                        }
                    }
                    .taped(putUp)
                    .clickable(interactionSource = rememberInteraction(), indication = null, onClick = {})
                    .ruledPage(top = RuleGap * 2),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(RuleGap * 2)
                        .padding(start = pageMargin, end = Space.step3),
                ) {
                    Text(
                        text = "Tags",
                        style = MaterialTheme.typography.titleLarge,
                        color = ValenColors.Text,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(bottom = 4.dp),
                    )
                    IconTap(
                        icon = Icons.Rounded.Close,
                        label = "Close tags",
                        onClick = { dismissPage() },
                        tint = ValenColors.Text2,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(start = pageMargin, end = Space.step5),
                ) {
                    if (loading) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.step3),
                            modifier = Modifier.height(RuleGap * 2),
                        ) {
                            LiquidWait(modifier = Modifier.size(18.dp))
                            Text("Reading file tags…", style = MaterialTheme.typography.bodyMedium, color = ValenColors.Text2)
                        }
                    } else {
                        Spacer(Modifier.height(Space.step3))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.step4),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val coverSrc = rememberInteraction()
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(88.dp)
                                    .graphicsLayer {
                                        val cs = coverSlap.value
                                        val s = 1.18f - 0.18f * cs
                                        scaleX = s
                                        scaleY = s
                                        rotationZ = (1f - cs) * 4.5f
                                    }
                                    .pasted(seed = track.key.hashCode() + coverVersion, source = coverSrc)
                                    .taped(coverVersion + 1)
                                    .clip(Radii.coverShape)
                                    .background(ValenColors.Container),
                            ) {
                                when {
                                    removeCover -> Icon(
                                        imageVector = Icons.Rounded.MusicNote,
                                        contentDescription = null,
                                        tint = ValenColors.OnContainer.copy(alpha = 0.7f),
                                        modifier = Modifier.size(28.dp),
                                    )
                                    newCoverBytes != null -> AsyncImage(
                                        model = newCoverBytes,
                                        contentDescription = "New cover art",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    !previewCoverUrl.isNullOrBlank() -> ArtworkSquare(
                                        url = previewCoverUrl,
                                        size = 88.dp,
                                    )
                                    else -> Icon(
                                        imageVector = Icons.Rounded.MusicNote,
                                        contentDescription = null,
                                        tint = ValenColors.OnContainer.copy(alpha = 0.7f),
                                        modifier = Modifier.size(28.dp),
                                    )
                                }
                            }

                            Column(
                                verticalArrangement = Arrangement.spacedBy(Space.step2),
                                modifier = Modifier.weight(1f),
                            ) {
                                formatLabel?.takeIf { it.isNotBlank() }?.let { fmt ->
                                    Text(
                                        text = fmt,
                                        style = timeStyle(),
                                        color = ValenColors.Text3,
                                    )
                                }
                                QuietButton(
                                    label = if (lookingUp) "Looking up…" else "Find details",
                                    icon = Icons.Rounded.AutoFixHigh,
                                    small = true,
                                    enabled = !lookingUp && editor != null,
                                    onClick = {
                                        if (editor == null) return@QuietButton
                                        lookingUp = true
                                        error = null
                                        candidateMessage = null
                                        pickedCandidateIdx = -1
                                        scope.launch {
                                            editor.lookupAutoTags(
                                                title = title.ifBlank { track.title },
                                                artist = artist.ifBlank { track.artist },
                                                durationMs = track.durationMs,
                                            ).onSuccess { found ->
                                                candidates = found
                                                if (found.isEmpty()) {
                                                    candidateMessage = "No MusicBrainz matches found."
                                                }
                                            }.onFailure { err ->
                                                error = err.message ?: "Lookup failed."
                                            }
                                            lookingUp = false
                                        }
                                    },
                                )
                                if (fetchingCover) {
                                    Text(
                                        text = "Fetching cover…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ValenColors.Text2,
                                    )
                                } else {
                                    candidateMessage?.let { msg ->
                                        Text(msg, style = MaterialTheme.typography.bodySmall, color = ValenColors.Primary)
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = candidates.isNotEmpty(),
                            enter = expandVertically(Motion.liquid()) + fadeIn(Motion.enter()),
                            exit = shrinkVertically(Motion.liquid()) + fadeOut(Motion.exit()),
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(Space.step2),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = Space.step4, bottom = Space.step2),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "Matches",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ValenColors.Text2,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconTap(
                                        icon = Icons.Rounded.Close,
                                        label = "Dismiss matches",
                                        onClick = { candidates = emptyList() },
                                        tint = ValenColors.Text3,
                                        iconSize = 18.dp,
                                        size = 32.dp,
                                    )
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(Space.step2),
                                    verticalArrangement = Arrangement.spacedBy(Space.step2),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    candidates.take(4).forEachIndexed { idx, candidate ->
                                        MatchSticker(
                                            candidate = candidate,
                                            chosen = pickedCandidateIdx == idx,
                                            seed = candidate.title.hashCode() + idx * 37,
                                            onPick = { applyCandidate(idx, candidate) },
                                            modifier = Modifier.fillMaxWidth(if (compact) 1f else 0.48f),
                                        )
                                    }
                                }
                            }
                        }

                        error?.let {
                            Spacer(Modifier.height(Space.step2))
                            InlineError(it)
                        }

                        Spacer(Modifier.height(Space.step3))

                        RuledTagLine(
                            label = "Title",
                            value = title,
                            rewrite = rewrites["title"],
                            onValueChange = { title = it },
                        )
                        RuledTagLine(
                            label = "Artist",
                            value = artist,
                            rewrite = rewrites["artist"],
                            onValueChange = { artist = it },
                        )
                        RuledTagLine(
                            label = "Album",
                            value = album,
                            rewrite = rewrites["album"],
                            onValueChange = { album = it },
                        )
                        RuledTagLine(
                            label = "Album artist",
                            value = albumArtist,
                            rewrite = rewrites["albumArtist"],
                            onValueChange = { albumArtist = it },
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Space.step3),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            RuledTagLine(
                                label = "Track",
                                value = trackNumber,
                                rewrite = rewrites["track"],
                                labelWidth = 52.dp,
                                onValueChange = { trackNumber = it.take(12) },
                                modifier = Modifier.weight(1f),
                            )
                            RuledTagLine(
                                label = "Disc",
                                value = discNumber,
                                rewrite = rewrites["disc"],
                                labelWidth = 42.dp,
                                onValueChange = { discNumber = it.take(12) },
                                modifier = Modifier.weight(1f),
                            )
                            RuledTagLine(
                                label = "Year",
                                value = year,
                                rewrite = rewrites["year"],
                                labelWidth = 42.dp,
                                onValueChange = { year = it.take(10) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        RuledTagLine(
                            label = "Genre",
                            value = genre,
                            rewrite = rewrites["genre"],
                            onValueChange = { genre = it },
                        )
                        RuledTagLine(
                            label = "Comment",
                            value = comment,
                            rewrite = rewrites["comment"],
                            onValueChange = { comment = it },
                        )

                        Spacer(Modifier.height(RuleGap))
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.step2, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = pageMargin, end = Space.step5, top = Space.step2, bottom = Space.step4),
                ) {
                    QuietButton(label = "Cancel", onClick = { dismissPage() })
                    PrimaryButton(
                        label = if (saving) "Saving…" else "Save",
                        enabled = !loading && !saving && !fetchingCover && editor != null,
                        onClick = ::save,
                    )
                }
            }
        }
    }
}

/**
 * A MusicBrainz match laid out like a slightly crooked sticker on the notebook page.
 * Picking it draws a hand-drawn marker loop around the sticker over [Motion.MarkerMs] (720ms).
 */
@Composable
private fun MatchSticker(
    candidate: TagMatchCandidate,
    chosen: Boolean,
    seed: Int,
    onPick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val source = rememberInteraction()
    val loop = remember { Animatable(if (chosen) 1f else 0f) }
    LaunchedEffect(chosen, reduced) {
        when {
            !chosen -> loop.snapTo(0f)
            reduced -> loop.snapTo(1f)
            else -> loop.animateTo(1f, tween(Motion.MarkerMs, easing = Motion.Standard))
        }
    }
    val turn = remember(seed) { (Random(seed).nextFloat() * 2f - 1f) * 1.4f }
    val primary = ValenColors.Primary
    val detail = remember(candidate) {
        listOfNotNull(
            candidate.artist.takeIf { it.isNotBlank() },
            candidate.year?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }

    val partPath = remember { Path() }
    Box(
        modifier = modifier
            .graphicsLayer { rotationZ = turn }
            .drawWithCache {
                val loopPath = buildStickerLoopPath(size.width, size.height, 4.dp.toPx(), seed)
                val measure = PathMeasure().apply { setPath(loopPath, false) }
                val totalLen = measure.length
                val stroke = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round)
                onDrawWithContent {
                    drawContent()
                    val progress = loop.value
                    if (progress > 0f) {
                        partPath.reset()
                        measure.getSegment(0f, totalLen * progress, partPath, true)
                        drawPath(partPath, primary, style = stroke)
                    }
                }
            },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .pressScale(source)
                .tap(onClick = onPick, shape = Radii.rowShape, source = source, rest = ValenColors.Fill)
                .padding(Space.step2),
        ) {
            ArtworkSquare(url = candidate.coverUrl, size = 40.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = candidate.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = ValenColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (detail.isNotEmpty()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = ValenColors.Text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (candidate.score > 0) {
                Text(
                    text = "${candidate.score}%",
                    style = timeStyle(),
                    color = if (chosen || candidate.score >= 85) primary else ValenColors.Text3,
                )
            }
        }
    }
}

private fun buildStickerLoopPath(width: Float, height: Float, padPx: Float, seed: Int): Path {
    val random = Random(seed * 31 + 7)
    val r = Rect(-padPx, -padPx, width + padPx, height + padPx)
    val path = Path()
    val steps = 48
    for (k in 0..steps) {
        val a = (k / steps.toFloat()) * 1.12f * 2f * PI.toFloat() - 2.2f
        val wobble = 1f + (random.nextFloat() - 0.5f) * 0.025f
        val px = r.center.x + cos(a) * r.width / 2f * wobble
        val py = r.center.y + sin(a) * r.height / 2f * wobble
        if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    return path
}

/**
 * One editable field sitting straight on a ruled notebook line (zero boxes or borders).
 * When a MusicBrainz match rewrites it, the previous text is struck through with the marker
 * ([Motion.StrikeMs]) and the replacement writes itself in at pen's pace ([Motion.WriteLetterMs]).
 */
@Composable
private fun RuledTagLine(
    label: String,
    value: String,
    rewrite: Pair<String, Int>?,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    labelWidth: androidx.compose.ui.unit.Dp = 92.dp,
) {
    val reduced = LocalReducedMotion.current
    val primary = ValenColors.Primary
    val source = rememberInteraction()

    var struckOld by remember { mutableStateOf<String?>(null) }
    val strikeOld = remember { Animatable(0f) }
    val writeReveal = remember { Animatable(1f) }
    val nibWobble = remember { Animatable(0f) }
    var isWriting by remember { mutableStateOf(false) }

    LaunchedEffect(rewrite?.second, reduced) {
        val entry = rewrite ?: return@LaunchedEffect
        if (reduced) {
            struckOld = null
            isWriting = false
            writeReveal.snapTo(1f)
            return@LaunchedEffect
        }
        struckOld = entry.first.takeIf { it.isNotBlank() }
        writeReveal.snapTo(0f)
        if (struckOld != null) {
            strikeOld.snapTo(0f)
            strikeOld.animateTo(1f, tween(Motion.StrikeMs, easing = Motion.Standard))
            delay(120L)
        }
        struckOld = null
        val ms = min(value.length.coerceAtLeast(3) * Motion.WriteLetterMs, Motion.WriteMaxMs)
        isWriting = true
        try {
            writeReveal.animateTo(1f, tween(ms, easing = LinearEasing))
        } finally {
            isWriting = false
        }
    }

    LaunchedEffect(isWriting) {
        if (!isWriting) return@LaunchedEffect
        while (true) {
            nibWobble.animateTo(nibWobble.value + 1f, tween(160, easing = LinearEasing))
        }
    }

    Row(
        verticalAlignment = Alignment.Bottom,
        modifier = modifier
            .fillMaxWidth()
            .height(RuleGap * 1.5f)
            .padding(bottom = 5.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = ValenColors.Text3,
            maxLines = 1,
            modifier = Modifier.width(labelWidth),
        )
        Box(
            contentAlignment = Alignment.BottomStart,
            modifier = Modifier
                .weight(1f)
                .typing(),
        ) {
            val oldText = struckOld
            if (oldText != null) {
                Text(
                    text = oldText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = ValenColors.Text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.drawWithContent {
                        drawContent()
                        val s = strikeOld.value
                        if (s > 0.01f) {
                            val endX = size.width * s
                            val y0 = size.height * 0.58f
                            val y1 = size.height * 0.44f
                            val endY = y0 + (y1 - y0) * s
                            drawLine(
                                color = primary,
                                start = Offset(0f, y0),
                                end = Offset(endX, endY),
                                strokeWidth = 2.2.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                    },
                )
            } else {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = ValenColors.Text),
                    cursorBrush = SolidColor(primary),
                    interactionSource = source,
                    decorationBox = { inner ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .drawWithContent {
                                    val edge = size.width * writeReveal.value
                                    clipRect(right = edge) { this@drawWithContent.drawContent() }
                                    if (isWriting) {
                                        val y = size.height * 0.72f + sin(nibWobble.value * 6.283f) * 1.5.dp.toPx()
                                        drawCircle(primary, 2.5.dp.toPx(), Offset(edge, y))
                                    }
                                },
                        ) {
                            if (value.isEmpty()) {
                                Text(
                                    text = "-",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = ValenColors.Text3.copy(alpha = 0.5f),
                                )
                            }
                            inner()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
