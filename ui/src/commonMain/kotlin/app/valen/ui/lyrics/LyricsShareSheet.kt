/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.lyrics

import app.valen.ui.components.tap

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.valen.core.LyricLine
import app.valen.core.LyricsState
import app.valen.core.OfflineShelf
import app.valen.core.PlaybackCoordinator
import app.valen.core.ProviderId
import app.valen.core.Track
import app.valen.ui.artwork.ArtworkTones
import app.valen.ui.artwork.rememberSettledTones
import app.valen.ui.components.Artwork
import app.valen.ui.components.FilterPill
import app.valen.ui.components.IconTap
import app.valen.ui.components.PrimaryButton
import app.valen.ui.components.QuietButton
import app.valen.ui.components.SegmentedFilter
import app.valen.ui.components.Tag
import app.valen.ui.components.taped
import app.valen.ui.components.wallGrain
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalElementBlur
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PosterFormat(val label: String) {
    IMAGE("Image"),
    GIF("GIF"),
    VIDEO("Video"),
}

private enum class PosterTheme(val label: String) {
    WALL("Wall"),
    GLASS("Glass"),
    ZINE("Zine"),
    NOIR("Noir"),
}

private enum class PosterAspect(val label: String, val ratio: Float) {
    CARD("4:5", 0.80f),
    SQUARE("1:1", 1.00f),
    STORY("9:16", 9f / 16f),
}

private enum class PosterBrush(val label: String, val scribble: Scribble?) {
    CROWN("Crown", Scribble.Crown),
    ARROW("Arrow", Scribble.ArrowTag),
    UNDERLINE("Underline", Scribble.Underline),
    LOOP("Loop", Scribble.Loop),
    SPRAY("Spray", Scribble.SprayHalo),
    SWIPE("Swipe", Scribble.Swipe),
    SLASH("Slash", Scribble.DripSlash),
    ERASE("Erase", null),
}

private val PosterInkPresets = listOf(
    null,
    Color(0xFFFF6B5B),
    Color(0xFFC4F249),
    Color(0xFF4DE2F4),
    Color(0xFFB888FF),
    Color(0xFFF6C65B),
    Color(0xFFF2EDE2),
)

internal data class MergedPosterWord(
    val key: String,
    val text: String,
    val charStart: Int,
    val charEnd: Int,
    val startMs: Long,
    val endMs: Long,
    val scribble: Scribble?,
    val seed: Int,
)

internal data class MergedPosterLine(
    val lineIndex: Int,
    val fullText: String,
    val words: List<MergedPosterWord>,
)

/**
 * Merges syllable-split [LyricLine.words] (`space == false`) into intact whole words so
 * words like `being` or `subtle` render with natural spacing while preserving timing and marks.
 */
internal fun mergeLyricWords(
    lineIdx: Int,
    line: LyricLine,
    lineMarks: List<Mark?>,
    overrides: Map<String, Scribble?>,
    showMarks: Boolean,
): MergedPosterLine {
    if (line.words.isEmpty()) {
        val rawWords = line.text.split(Regex("\\s+")).filter { it.isNotBlank() }
        val lineStart = if (line.endMs > line.startMs) line.startMs else 0L
        val lineSpan = if (line.endMs > line.startMs) (line.endMs - line.startMs) else 1_000L
        val step = (lineSpan / rawWords.size.coerceAtLeast(1)).coerceAtLeast(120L)
        val sb = StringBuilder()
        val out = ArrayList<MergedPosterWord>(rawWords.size)
        rawWords.forEachIndexed { wi, raw ->
            if (sb.isNotEmpty()) sb.append(' ')
            val cStart = sb.length
            sb.append(raw)
            val cEnd = sb.length
            val key = "$lineIdx:$wi"
            val scribble = if (showMarks) overrides[key] else null
            val wStart = lineStart + wi * step
            val wEnd = (wStart + step).coerceAtLeast(wStart + 1L)
            out += MergedPosterWord(key, raw, cStart, cEnd, wStart, wEnd, scribble, key.hashCode() * 31)
        }
        return MergedPosterLine(lineIdx, sb.toString(), out)
    }

    val words = line.words
    val sb = StringBuilder()
    val merged = ArrayList<MergedPosterWord>(words.size)
    var i = 0
    var groupIdx = 0
    while (i < words.size) {
        if (words[i].text.isBlank()) {
            i++
            continue
        }
        if (sb.isNotEmpty()) sb.append(' ')
        val cStart = sb.length
        var startMs = words[i].startMs
        var endMs = words[i].endMs
        var pickedMark: Mark? = lineMarks.getOrNull(i)
        sb.append(words[i].text)
        var last = words[i]
        var j = i + 1
        while (!last.space && j < words.size) {
            val next = words[j]
            sb.append(next.text)
            if (next.startMs < startMs) startMs = next.startMs
            if (next.endMs > endMs) endMs = next.endMs
            if (pickedMark == null) pickedMark = lineMarks.getOrNull(j)
            last = next
            j++
        }
        val cEnd = sb.length
        val wordText = sb.substring(cStart, cEnd)
        val key = "$lineIdx:$groupIdx"
        val scribble = if (!showMarks) {
            null
        } else if (overrides.containsKey(key)) {
            overrides[key]
        } else {
            pickedMark?.kind
        }
        val seed = pickedMark?.seed ?: (key.hashCode() * 31)
        merged += MergedPosterWord(
            key = key,
            text = wordText,
            charStart = cStart,
            charEnd = cEnd,
            startMs = startMs,
            endMs = endMs.coerceAtLeast(startMs + 1L),
            scribble = scribble,
            seed = seed,
        )
        groupIdx++
        i = j
    }
    return MergedPosterLine(lineIdx, sb.toString(), merged)
}

/**
 * Valen Lyric Poster Studio:
 * Calm, native Valen workspace for creating static PNG or looping animated GIF lyric posters
 * with authentic Valen graffiti marks ([markWords] + [scribbleInk]).
 */
@Composable
fun LyricsShareSheet(
    track: Track,
    coordinator: PlaybackCoordinator,
    onClose: () -> Unit,
) {
    val lyricsState by produceState<LyricsState?>(
        initialValue = coordinator.lyrics.known(track),
        track.key,
    ) {
        value = coordinator.lyrics.lyricsFor(track)
    }
    val rawFound = (lyricsState as? LyricsState.Found)?.lyrics
    // Same estimated word intervals the stage uses: line-timed lyrics get words (and so pen
    // marks) instead of falling through with no words to mark.
    val found = remember(rawFound) { rawFound?.withAnimationTiming() }
    val indexedLines = remember(found) {
        found?.lines?.mapIndexedNotNull { idx, line ->
            if (line.text.isNotBlank()) idx to line else null
        }.orEmpty()
    }

    val settings by coordinator.settings.collectAsState()
    val translateLang = settings.lyricsTranslateLang
    val translations by produceState<List<String>?>(initialValue = null, found, track.key, translateLang) {
        val translator = coordinator.lyricsTranslator
        val lyrics = found
        value = if (lyrics == null || translateLang.isNullOrBlank() || translator == null) {
            null
        } else {
            translator.translate(lyrics.lines.map { it.text }, translateLang, cacheKey = "${track.key}|$translateLang")
        }
    }

    val selectedIndices = remember(track.key) { mutableStateListOf<Int>() }
    var autoPicked by remember(track.key) { mutableStateOf(false) }
    LaunchedEffect(track.key, indexedLines.size) {
        if (!autoPicked && indexedLines.isNotEmpty()) {
            autoPicked = true
            val posMs = coordinator.nowPlaying.value?.takeIf { it.track?.key == track.key }?.positionMs ?: 0L
            val activePos = indexedLines.indexOfLast { (_, line) -> line.startMs <= posMs }.takeIf { it >= 0 } ?: 0
            val count = minOf(3, indexedLines.size - activePos).coerceAtLeast(1)
            for (k in 0 until count) {
                selectedIndices.add(indexedLines[activePos + k].first)
            }
        }
    }

    var format by remember { mutableStateOf(capturePosterFormat()) }
    var theme by remember { mutableStateOf(PosterTheme.WALL) }
    var aspect by remember { mutableStateOf(PosterAspect.CARD) }
    var inkPresetIndex by remember { mutableIntStateOf(0) }
    var activeBrush by remember { mutableStateOf(PosterBrush.CROWN) }
    var showTranslation by remember { mutableStateOf(false) }
    var showMarks by remember { mutableStateOf(true) }
    var markSeedOffset by remember(track.key) { mutableIntStateOf(0) }
    val wordOverrides = remember(track.key) { mutableStateMapOf<String, Scribble?>() }

    val songMarks = remember(found, track.key, markSeedOffset, settings.lyricsPenFrequency) {
        if (found != null) {
            markWords(found, track.key.hashCode() + markSeedOffset * 131, settings.lyricsPenFrequency)
        } else {
            emptyList()
        }
    }

    val posterLines = remember(selectedIndices.toList(), indexedLines) {
        val byIndex = indexedLines.toMap()
        selectedIndices.distinct().sorted().mapNotNull { idx -> byIndex[idx]?.let { idx to it } }
    }

    val mergedLines = remember(posterLines, songMarks, wordOverrides.toMap(), showMarks) {
        posterLines.map { (lineIdx, line) ->
            mergeLyricWords(lineIdx, line, songMarks.getOrNull(lineIdx).orEmpty(), wordOverrides, showMarks)
        }
    }

    var liveProgress by remember { mutableFloatStateOf(0f) }
    var captureProgress by remember { mutableStateOf<Float?>(null) }
    var liveTimeMs by remember { mutableStateOf(0L) }
    var captureTimeMs by remember { mutableStateOf<Long?>(null) }

    // The slice of the song a video covers: the chosen words, with a lead-in and a tail.
    val videoWindow = remember(mergedLines) { PosterVideo.windowOf(mergedLines) }

    LaunchedEffect(format, mergedLines.size, videoWindow) {
        when (format) {
            PosterFormat.IMAGE -> {
                liveProgress = 1f
                return@LaunchedEffect
            }
            PosterFormat.GIF -> {
                val cycleMs = 4_200L
                var elapsed = 0f
                var lastNanos = 0L
                while (true) {
                    withFrameNanos { nanos ->
                        if (lastNanos != 0L) {
                            val dt = ((nanos - lastNanos) / 1_000_000f).coerceIn(0f, 50f)
                            elapsed = (elapsed + dt) % cycleMs
                            // Sweep across 3.0 s, hold finished poster for 1.2 s
                            liveProgress = (elapsed / 3_000f).coerceIn(0f, 1f)
                        }
                        lastNanos = nanos
                    }
                }
            }
            PosterFormat.VIDEO -> {
                // The preview runs at the song's own pace: the whole window, round and round.
                val cycleMs = videoWindow.lengthMs
                var elapsed = 0f
                var lastNanos = 0L
                while (true) {
                    withFrameNanos { nanos ->
                        if (lastNanos != 0L) {
                            val dt = ((nanos - lastNanos) / 1_000_000f).coerceIn(0f, 50f)
                            elapsed = (elapsed + dt) % cycleMs
                            liveTimeMs = videoWindow.startMs + elapsed.toLong()
                        }
                        lastNanos = nanos
                    }
                }
            }
        }
    }

    val effectiveAnimProgress: Float? = when {
        captureProgress != null -> captureProgress
        format == PosterFormat.GIF -> liveProgress
        else -> null
    }

    // Where the words are drawn from: the song's clock for a video (live or captured), null for the
    // image, and the GIF's own ordinal sweep when it is the GIF.
    val timedAnim: TimedAnim? = when {
        captureTimeMs != null -> TimedAnim(videoWindow, captureTimeMs!!)
        format == PosterFormat.VIDEO -> TimedAnim(videoWindow, liveTimeMs)
        else -> null
    }

    val exporter = rememberPosterExporter()
    val posterLayer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    var exportBusy by remember { mutableStateOf(false) }
    var exportStatus by remember { mutableStateOf<String?>(null) }

    val tones = rememberSettledTones(track.artworkUrl)
    val accentColor = PosterInkPresets[inkPresetIndex] ?: ValenColors.Primary
    val fileBase = remember(track.key) { sanitizePosterFileName(track.title, track.artist) }
    val chrome = LocalChrome.current

    // A machine without FFmpeg is never offered the video (the segment is hidden there anyway).
    LaunchedEffect(format, exporter.canVideo) {
        if (format == PosterFormat.VIDEO && !exporter.canVideo) format = PosterFormat.IMAGE
    }

    val formatOptions = remember(exporter.canVideo) {
        if (exporter.canVideo) PosterFormat.entries else PosterFormat.entries.filter { it != PosterFormat.VIDEO }
    }

    fun runExport(saveNotCopy: Boolean, shareMode: Boolean = false) {
        if (exportBusy) return
        exportBusy = true
        scope.launch {
            if (format == PosterFormat.IMAGE) {
                val bmp = runCatching { posterLayer.toImageBitmap() }.getOrNull()
                if (bmp == null) {
                    exportBusy = false
                    exportStatus = "Could not capture poster"
                    return@launch
                }
                val msg = when {
                    shareMode -> {
                        val ok = exporter.shareImage(bmp, "${track.title} · ${track.artist}", fileBase)
                        if (ok) "Opened share sheet" else "Could not share image"
                    }
                    saveNotCopy -> {
                        val saved = exporter.saveImage(bmp, fileBase)
                        if (saved != null) "Saved to $saved" else "Could not save PNG"
                    }
                    else -> {
                        val ok = exporter.copyImage(bmp)
                        if (ok) "Image copied to clipboard" else "Could not copy image"
                    }
                }
                exportBusy = false
                exportStatus = msg
                coordinator.confirm(msg)
            } else if (format == PosterFormat.VIDEO) {
                // A video poster: the same reveal, timed to the song, over the song's own audio.
                val audioPath = when (track.provider) {
                    ProviderId.LOCAL -> track.id
                    else -> coordinator.offline?.let { shelf ->
                        awaitSongAudio(shelf, track) { status -> exportStatus = status }
                    }
                }
                if (audioPath == null) {
                    exportBusy = false
                    exportStatus = "Could not get the song's audio for the video"
                    return@launch
                }
                val fps = PosterVideo.FPS
                val totalFrames = PosterVideo.frameCount(videoWindow, fps)
                val pngs = ArrayList<ByteArray>(totalFrames)
                val captureOk = runCatching {
                    for (i in 0 until totalFrames) {
                        captureTimeMs = PosterVideo.frameTimeMs(videoWindow, i, fps)
                        exportStatus = "Capturing frame ${i + 1}/$totalFrames…"
                        // Wait two frames so Compose layout & GraphicsLayer record the new time
                        withFrameNanos { }
                        withFrameNanos { }
                        val bmp = posterLayer.toImageBitmap()
                        pngs.add(exporter.pngBytes(bmp) ?: error("a frame could not be encoded"))
                    }
                    true
                }.getOrDefault(false)
                captureTimeMs = null
                if (!captureOk || pngs.isEmpty()) {
                    exportBusy = false
                    exportStatus = "Could not capture video frames"
                    return@launch
                }
                exportStatus = "Encoding video…"
                val mp4 = exporter.encodeVideoPoster(pngs, fps, videoWindow, audioPath, track.title, track.artist)
                val msg = when {
                    mp4 == null -> "Could not encode the video"
                    shareMode -> {
                        val ok = exporter.shareVideo(mp4, "${track.title} · ${track.artist}", fileBase)
                        if (ok) "Opened share sheet" else "Could not share video"
                    }
                    saveNotCopy -> {
                        val saved = exporter.saveVideo(mp4, fileBase)
                        if (saved != null) "Saved to $saved" else "Could not save video"
                    }
                    else -> {
                        val ok = exporter.copyVideo(mp4, fileBase)
                        if (ok) "Video copied to clipboard" else "Could not copy video"
                    }
                }
                exportBusy = false
                exportStatus = msg
                coordinator.confirm(msg)
            } else {
                // Capture 34 deterministic frames across the lyric & graffiti reveal
                val totalFrames = 34
                val scaledFrames = ArrayList<GifEncoder.ScaledFrame>(totalFrames)
                val delaysCs = IntArray(totalFrames) { i -> if (i == totalFrames - 1) 110 else 8 }
                val captureOk = runCatching {
                    for (i in 0 until totalFrames) {
                        val p = when {
                            i >= 28 -> 0.90f + ((i - 28).toFloat() / 5f) * 0.10f
                            else -> (i.toFloat() / 27f) * 0.88f
                        }.coerceIn(0f, 1f)
                        captureProgress = p
                        exportStatus = "Capturing ${i + 1}/$totalFrames…"
                        // Wait two frames so Compose layout & GraphicsLayer record the updated progress
                        withFrameNanos { }
                        withFrameNanos { }
                        val bmp = posterLayer.toImageBitmap()
                        val argb = exporter.extractArgbPixels(bmp)
                        val scaled = withContext(Dispatchers.Default) {
                            GifEncoder.downscaleArgb(argb, bmp.width, bmp.height, maxWidth = 420)
                        }
                        scaledFrames.add(scaled)
                    }
                    true
                }.getOrDefault(false)
                captureProgress = null
                if (!captureOk || scaledFrames.isEmpty()) {
                    exportBusy = false
                    exportStatus = "Could not capture GIF frames"
                    return@launch
                }
                exportStatus = "Encoding GIF…"
                val gifBytes = withContext(Dispatchers.Default) {
                    GifEncoder.encode(scaledFrames, delaysCs)
                }
                val msg = when {
                    shareMode -> {
                        val ok = exporter.shareGif(gifBytes, "${track.title} · ${track.artist}", fileBase)
                        if (ok) "Opened share sheet" else "Could not share GIF"
                    }
                    saveNotCopy -> {
                        val saved = exporter.saveGif(gifBytes, fileBase)
                        if (saved != null) "Saved to $saved" else "Could not save GIF"
                    }
                    else -> {
                        val ok = exporter.copyGif(gifBytes, fileBase)
                        if (ok) "GIF copied to clipboard" else "Could not copy GIF"
                    }
                }
                exportBusy = false
                exportStatus = msg
                coordinator.confirm(msg)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                horizontal = if (chrome.compact) Space.step3 else Space.step5,
                vertical = if (chrome.compact) Space.step3 else Space.step4,
            ),
    ) {
        // Clean Valen header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = Modifier.fillMaxWidth().padding(bottom = Space.step4),
        ) {
            IconTap(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                label = "Close poster",
                onClick = onClose,
                tint = ValenColors.Text,
                iconSize = 24.dp,
            )
            Column(Modifier.weight(1f)) {
                Text("Poster", style = MaterialTheme.typography.headlineMedium, color = ValenColors.Text)
                Text(
                    "${track.title} · ${track.artist}",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 760.dp
            if (wide) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Space.step10),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    // Left: live poster floating directly on Valen's stage
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.weight(0.50f).fillMaxHeight(),
                    ) {
                        PosterPreviewStage(
                            track = track,
                            tones = tones,
                            theme = theme,
                            aspect = aspect,
                            accentColor = accentColor,
                            mergedLines = mergedLines,
                            translations = if (showTranslation) translations else null,
                            animProgress = effectiveAnimProgress,
                            timed = timedAnim,
                            onWordTap = { wordKey ->
                                showMarks = true
                                val current = wordOverrides[wordKey]
                                if (activeBrush.scribble == null || current == activeBrush.scribble) {
                                    wordOverrides[wordKey] = null
                                } else {
                                    wordOverrides[wordKey] = activeBrush.scribble
                                }
                            },
                            posterLayer = posterLayer,
                        )
                        Spacer(Modifier.height(Space.step3))
                        Text(
                            text = posterPreviewCaption(format),
                            style = MaterialTheme.typography.bodySmall,
                            color = ValenColors.Text3,
                        )
                    }

                    // Right: calm Valen controls
                    Column(
                        verticalArrangement = Arrangement.spacedBy(Space.step3),
                        modifier = Modifier
                            .weight(0.50f)
                            .widthIn(max = 460.dp)
                            .fillMaxHeight(),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(Space.step4),
                            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        ) {
                            StudioControls(
                                format = format,
                                formatOptions = formatOptions,
                                onFormat = { format = it },
                                theme = theme,
                                onTheme = { theme = it },
                                aspect = aspect,
                                onAspect = { aspect = it },
                                inkPresetIndex = inkPresetIndex,
                                onInkPreset = { inkPresetIndex = it },
                                activeBrush = activeBrush,
                                onBrush = {
                                    activeBrush = it
                                    if (it.scribble != null) showMarks = true
                                },
                                showMarks = showMarks,
                                onToggleMarks = { showMarks = !showMarks },
                                onRemixMarks = {
                                    showMarks = true
                                    wordOverrides.clear()
                                    markSeedOffset++
                                },
                                onResetMarks = {
                                    showMarks = true
                                    wordOverrides.clear()
                                    markSeedOffset = 0
                                },
                                hasTranslation = !translations.isNullOrEmpty(),
                                showTranslation = showTranslation,
                                onToggleTranslation = { showTranslation = !showTranslation },
                                indexedLines = indexedLines,
                                selectedIndices = selectedIndices,
                                onToggleLine = { idx ->
                                    if (idx in selectedIndices) selectedIndices.remove(idx)
                                    else if (selectedIndices.size < 6) selectedIndices.add(idx)
                                },
                                onJumpCurrentVerse = {
                                    if (indexedLines.isNotEmpty()) {
                                        val posMs = coordinator.nowPlaying.value?.takeIf { it.track?.key == track.key }?.positionMs ?: 0L
                                        val activePos = indexedLines.indexOfLast { (_, line) -> line.startMs <= posMs }.takeIf { it >= 0 } ?: 0
                                        selectedIndices.clear()
                                        val count = minOf(3, indexedLines.size - activePos).coerceAtLeast(1)
                                        for (k in 0 until count) selectedIndices.add(indexedLines[activePos + k].first)
                                    }
                                },
                            )
                        }

                        ExportActionBar(
                            format = format,
                            canNativeShare = exporter.canNativeShare,
                            busy = exportBusy,
                            status = exportStatus,
                            onCopy = { runExport(saveNotCopy = false) },
                            onDownload = { runExport(saveNotCopy = true) },
                            onShare = { runExport(saveNotCopy = false, shareMode = true) },
                        )
                    }
                }
            } else {
                // Compact / phone layout
                Column(
                    verticalArrangement = Arrangement.spacedBy(Space.step3),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(Space.step4),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    ) {
                        PosterPreviewStage(
                            track = track,
                            tones = tones,
                            theme = theme,
                            aspect = aspect,
                            accentColor = accentColor,
                            mergedLines = mergedLines,
                            translations = if (showTranslation) translations else null,
                            animProgress = effectiveAnimProgress,
                            timed = timedAnim,
                            onWordTap = { wordKey ->
                                showMarks = true
                                val current = wordOverrides[wordKey]
                                if (activeBrush.scribble == null || current == activeBrush.scribble) {
                                    wordOverrides[wordKey] = null
                                } else {
                                    wordOverrides[wordKey] = activeBrush.scribble
                                }
                            },
                            posterLayer = posterLayer,
                            compact = true,
                        )
                        Text(
                            text = posterPreviewCaption(format),
                            style = MaterialTheme.typography.bodySmall,
                            color = ValenColors.Text3,
                        )
                        StudioControls(
                            format = format,
                            formatOptions = formatOptions,
                            onFormat = { format = it },
                            theme = theme,
                            onTheme = { theme = it },
                            aspect = aspect,
                            onAspect = { aspect = it },
                            inkPresetIndex = inkPresetIndex,
                            onInkPreset = { inkPresetIndex = it },
                            activeBrush = activeBrush,
                            onBrush = {
                                activeBrush = it
                                if (it.scribble != null) showMarks = true
                            },
                            showMarks = showMarks,
                            onToggleMarks = { showMarks = !showMarks },
                            onRemixMarks = {
                                showMarks = true
                                wordOverrides.clear()
                                markSeedOffset++
                            },
                            onResetMarks = {
                                showMarks = true
                                wordOverrides.clear()
                                markSeedOffset = 0
                            },
                            hasTranslation = !translations.isNullOrEmpty(),
                            showTranslation = showTranslation,
                            onToggleTranslation = { showTranslation = !showTranslation },
                            indexedLines = indexedLines,
                            selectedIndices = selectedIndices,
                            onToggleLine = { idx ->
                                if (idx in selectedIndices) selectedIndices.remove(idx)
                                else if (selectedIndices.size < 6) selectedIndices.add(idx)
                            },
                            onJumpCurrentVerse = {
                                if (indexedLines.isNotEmpty()) {
                                    val posMs = coordinator.nowPlaying.value?.takeIf { it.track?.key == track.key }?.positionMs ?: 0L
                                    val activePos = indexedLines.indexOfLast { (_, line) -> line.startMs <= posMs }.takeIf { it >= 0 } ?: 0
                                    selectedIndices.clear()
                                    val count = minOf(3, indexedLines.size - activePos).coerceAtLeast(1)
                                    for (k in 0 until count) selectedIndices.add(indexedLines[activePos + k].first)
                                }
                            },
                        )
                    }

                    ExportActionBar(
                        format = format,
                        canNativeShare = exporter.canNativeShare,
                        busy = exportBusy,
                        status = exportStatus,
                        onCopy = { runExport(saveNotCopy = false) },
                        onDownload = { runExport(saveNotCopy = true) },
                        onShare = { runExport(saveNotCopy = false, shareMode = true) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PosterPreviewStage(
    track: Track,
    tones: ArtworkTones,
    theme: PosterTheme,
    aspect: PosterAspect,
    accentColor: Color,
    mergedLines: List<MergedPosterLine>,
    translations: List<String>?,
    animProgress: Float?,
    timed: TimedAnim? = null,
    onWordTap: (String) -> Unit,
    posterLayer: GraphicsLayer,
    compact: Boolean = false,
) {
    val blurOn = LyricsBlur.supported && LocalElementBlur.current
    val blurPx = with(LocalDensity.current) { 18.dp.toPx() }.coerceAtMost(30f)
    val blurEffect = remember(blurOn, blurPx) { if (blurOn) LyricsBlur.effect(blurPx) else null }

    val cardTextColor = if (theme == PosterTheme.ZINE) Color(0xFF151519) else Color(0xFFF6F6F8)
    val cardSubColor = if (theme == PosterTheme.ZINE) Color(0xFF56565E) else Color(0xFFB5B5BE)

    val maxCardWidth = when (aspect) {
        PosterAspect.STORY -> if (compact) 232.dp else 284.dp
        PosterAspect.CARD -> if (compact) 296.dp else 360.dp
        PosterAspect.SQUARE -> if (compact) 304.dp else 380.dp
    }

    val cardBaseBg = when (theme) {
        PosterTheme.WALL -> lerp(Color(0xFF111116), tones.left, 0.24f)
        PosterTheme.GLASS -> Color(0xFF121218)
        PosterTheme.ZINE -> Color(0xFFF2EDE2)
        PosterTheme.NOIR -> Color(0xFF0A0A0D)
    }

    val lineFontSize = when {
        mergedLines.size >= 5 -> 16.sp
        mergedLines.size >= 3 -> 19.sp
        else -> 22.sp
    }
    val lineStyle = MaterialTheme.typography.headlineSmall.copy(
        fontSize = lineFontSize,
        lineHeight = lineFontSize * 1.34f,
        fontWeight = FontWeight.Bold,
    )

    val totalWords = remember(mergedLines) { mergedLines.sumOf { it.words.size }.coerceAtLeast(1) }

    Box(
        modifier = Modifier
            .widthIn(max = maxCardWidth)
            .fillMaxWidth()
            .aspectRatio(aspect.ratio)
            .clip(RoundedCornerShape(18.dp))
            .drawWithContent {
                posterLayer.record {
                    this@drawWithContent.drawContent()
                }
                drawLayer(posterLayer)
            }
            .background(cardBaseBg)
            .clipToBounds(),
    ) {
        when (theme) {
            PosterTheme.WALL -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                0f to accentColor.copy(alpha = 0.22f),
                                0.55f to tones.right.copy(alpha = 0.16f),
                                1f to Color.Transparent,
                            ),
                        )
                        .wallGrain(),
                )
            }
            PosterTheme.GLASS -> {
                Artwork(
                    url = track.artworkUrl,
                    shape = RectangleShape,
                    contentDescription = null,
                    measure = false,
                    animate = false,
                    decodeSize = 64.dp,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = 1.25f
                            scaleY = 1.25f
                            alpha = 0.72f
                            renderEffect = blurEffect
                        },
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.34f),
                                0.5f to Color.Black.copy(alpha = 0.48f),
                                1f to Color.Black.copy(alpha = 0.68f),
                            ),
                        ),
                )
            }
            PosterTheme.ZINE -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                0f to Color(0xFFF6F1E6),
                                1f to Color(0xFFE9E1D2),
                            ),
                        )
                        .wallGrain(),
                )
            }
            PosterTheme.NOIR -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to accentColor.copy(alpha = 0.14f),
                                0.45f to Color(0xFF0A0A0D),
                                1f to Color(0xFF070709),
                            ),
                        ),
                )
            }
        }

        Column(
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Artwork(
                    url = track.artworkUrl,
                    shape = RoundedCornerShape(8.dp),
                    contentDescription = track.title,
                    decodeSize = 128.dp,
                    modifier = Modifier
                        .size(52.dp)
                        .graphicsLayer {
                            rotationZ = if (theme == PosterTheme.WALL || theme == PosterTheme.ZINE) -2.2f else 0f
                        }
                        .then(
                            if (theme == PosterTheme.WALL || theme == PosterTheme.ZINE) {
                                Modifier.taped(track.key, already = true)
                            } else {
                                Modifier
                            },
                        ),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = cardTextColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = cardSubColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            ) {
                if (mergedLines.isEmpty()) {
                    Text(
                        text = "${track.title}\n— ${track.artist}",
                        style = lineStyle,
                        color = cardTextColor,
                    )
                } else {
                    var wordOrdinal = 0
                    mergedLines.forEach { merged ->
                        val startOrdinal = wordOrdinal
                        wordOrdinal += merged.words.size
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            PosterTextLine(
                                merged = merged,
                                lineWordOffset = startOrdinal,
                                totalWords = totalWords,
                                animProgress = animProgress,
                                timed = timed,
                                style = lineStyle,
                                textColor = cardTextColor,
                                markColor = accentColor,
                                onWordTap = onWordTap,
                            )
                            val tr = translations?.getOrNull(merged.lineIndex)
                            if (!tr.isNullOrBlank() && tr != merged.fullText) {
                                Text(
                                    text = tr,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cardSubColor,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = track.album?.takeIf { it.isNotBlank() && it != track.title }.orEmpty(),
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.4.sp),
                    color = cardSubColor.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                Tag(
                    ink = if (theme == PosterTheme.ZINE) Color(0xFF151519) else cardTextColor.copy(alpha = 0.9f),
                    mist = accentColor.copy(alpha = 0.7f),
                    animate = false,
                    modifier = Modifier.width(54.dp),
                )
            }
        }
    }
}

@Composable
private fun PosterTextLine(
    merged: MergedPosterLine,
    lineWordOffset: Int,
    totalWords: Int,
    animProgress: Float?,
    timed: TimedAnim? = null,
    style: TextStyle,
    textColor: Color,
    markColor: Color,
    onWordTap: (String) -> Unit,
) {
    var layout by remember(merged.fullText) { mutableStateOf<TextLayoutResult?>(null) }
    val density = LocalDensity.current.density

    Text(
        text = merged.fullText,
        style = style,
        color = Color.Transparent,
        onTextLayout = { layout = it },
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(merged) {
                detectTapGestures { pos ->
                    val res = layout ?: return@detectTapGestures
                    val offset = res.getOffsetForPosition(pos)
                    val hit = merged.words.firstOrNull { offset in it.charStart..it.charEnd }
                    if (hit != null) onWordTap(hit.key)
                }
            }
            .drawWithContent {
                val res = layout
                if (res == null) {
                    drawContent()
                    return@drawWithContent
                }
                val em = style.fontSize.toPx()
                val inks = ArrayList<Pair<ScribbleInk, Float>>(merged.words.size)

                for (idx in merged.words.indices) {
                    val word = merged.words[idx]
                    val kind = word.scribble ?: continue
                    if (word.charStart >= word.charEnd || word.charEnd > merged.fullText.length) continue
                    val firstBox = res.getBoundingBox(word.charStart)
                    val firstLine = res.getLineForOffset(word.charStart)
                    var endOffset = word.charEnd - 1
                    while (endOffset > word.charStart && res.getLineForOffset(endOffset) != firstLine) {
                        endOffset--
                    }
                    val lastBox = res.getBoundingBox(endOffset)
                    val left = minOf(firstBox.left, lastBox.left)
                    val right = maxOf(firstBox.right, lastBox.right).coerceAtLeast(left + em * 0.4f)
                    val baseline = res.getLineBaseline(firstLine)
                    val ink = scribbleInk(
                        kind = kind,
                        box = WordBox(left, right, baseline, em),
                        seed = word.seed,
                        density = density,
                        drip = 0.65f,
                    )
                    val markProg = when {
                        // The video: a mark is written just as its word is sung.
                        timed != null -> PosterVideo.markInk(timed, word.endMs)
                        animProgress == null -> 1f
                        else -> {
                            val wordEnd = (lineWordOffset + idx + 1).toFloat() / totalWords.toFloat()
                            ((animProgress - wordEnd * 0.78f) / 0.18f).coerceIn(0f, 1f)
                        }
                    }
                    if (markProg > 0f) {
                        inks.add(ink to markProg)
                    }
                }

                for ((ink, prog) in inks) {
                    if (ink.kind.behind) ink.draw(this, prog, markColor.copy(alpha = 0.88f))
                }

                if (timed != null) {
                    // The video is word-timed: each word rises into dim ink just before its own
                    // turn, fills across its own sung span, and its pen mark writes as it lands —
                    // the card moves with the words, not once per line.
                    for (word in merged.words) {
                        if (word.charStart >= word.charEnd || word.charEnd > merged.fullText.length) continue
                        val appear = PosterVideo.wordAppear(timed, word.startMs)
                        if (appear <= 0f) continue
                        val prog = PosterVideo.wordReveal(timed, word.startMs, word.endMs)
                        val firstBox = res.getBoundingBox(word.charStart)
                        val lastBox = res.getBoundingBox(word.charEnd - 1)
                        val firstLine = res.getLineForOffset(word.charStart)
                        val lastLine = res.getLineForOffset(word.charEnd - 1)
                        val left = minOf(firstBox.left, lastBox.left)
                        val right = maxOf(firstBox.right, lastBox.right)
                        val top = res.getLineTop(firstLine) - em * 0.2f
                        val bottom = res.getLineBottom(lastLine) + em * 0.25f
                        // The dim ink rises into place; by the time the fill starts, it is at rest.
                        val dy = (1f - appear) * (1f - appear) * em * 0.3f
                        translate(top = dy) {
                            clipRect(left - 2f, top, right + 2f, bottom) {
                                drawText(res, color = textColor.copy(alpha = 0.34f * appear))
                            }
                        }
                        if (prog > 0f) {
                            val span = (right - left).coerceAtLeast(1f)
                            val edgeX = left + span * prog
                            clipRect(left - 2f, top, (edgeX + 2f).coerceAtMost(right + 4f), bottom) {
                                drawText(res, color = textColor)
                            }
                        }
                    }
                } else {
                    // The image is drawn whole; the GIF sweeps across the line's own loop.
                    val lineProg = if (animProgress != null) {
                        val lineStartFrac = (lineWordOffset.toFloat() / totalWords) * 0.78f
                        val lineEndFrac = ((lineWordOffset + merged.words.size).toFloat() / totalWords) * 0.78f
                        if (lineEndFrac > lineStartFrac) {
                            ((animProgress - lineStartFrac) / (lineEndFrac - lineStartFrac)).coerceIn(0f, 1f)
                        } else {
                            1f
                        }
                    } else {
                        null
                    }

                    if (lineProg == null) {
                        drawText(res, color = textColor)
                    } else {
                        drawText(res, color = textColor.copy(alpha = 0.34f))
                        if (lineProg > 0f) {
                            for (row in 0 until res.lineCount) {
                                val rLeft = res.getLineLeft(row)
                                val rRight = res.getLineRight(row)
                                val rTop = res.getLineTop(row) - em * 0.15f
                                val rBot = res.getLineBottom(row) + em * 0.2f
                                val rowSpan = (rRight - rLeft).coerceAtLeast(1f)
                                val rowStart = row.toFloat() / res.lineCount
                                val rowEnd = (row + 1).toFloat() / res.lineCount
                                val rowProg = ((lineProg - rowStart) / (rowEnd - rowStart)).coerceIn(0f, 1f)
                                if (rowProg <= 0f) continue
                                val edgeX = rLeft + rowSpan * rowProg
                                clipRect(rLeft - 2f, rTop, (edgeX + 2f).coerceAtMost(rRight + 4f), rBot) {
                                    drawText(res, color = textColor)
                                }
                            }
                        }
                    }
                }

                for ((ink, prog) in inks) {
                    if (!ink.kind.behind) ink.draw(this, prog, markColor.copy(alpha = 0.95f))
                }
            },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudioControls(
    format: PosterFormat,
    formatOptions: List<PosterFormat>,
    onFormat: (PosterFormat) -> Unit,
    theme: PosterTheme,
    onTheme: (PosterTheme) -> Unit,
    aspect: PosterAspect,
    onAspect: (PosterAspect) -> Unit,
    inkPresetIndex: Int,
    onInkPreset: (Int) -> Unit,
    activeBrush: PosterBrush,
    onBrush: (PosterBrush) -> Unit,
    showMarks: Boolean,
    onToggleMarks: () -> Unit,
    onRemixMarks: () -> Unit,
    onResetMarks: () -> Unit,
    hasTranslation: Boolean,
    showTranslation: Boolean,
    onToggleTranslation: () -> Unit,
    indexedLines: List<Pair<Int, LyricLine>>,
    selectedIndices: List<Int>,
    onToggleLine: (Int) -> Unit,
    onJumpCurrentVerse: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.step3), modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.step1), modifier = Modifier.weight(1f)) {
            Text("Format", style = MaterialTheme.typography.labelMedium, color = ValenColors.Text2)
            SegmentedFilter(
                options = formatOptions,
                selected = format,
                onSelect = onFormat,
                label = { it.label },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.step1), modifier = Modifier.weight(1f)) {
            Text("Frame", style = MaterialTheme.typography.labelMedium, color = ValenColors.Text2)
            SegmentedFilter(
                options = PosterAspect.entries,
                selected = aspect,
                onSelect = onAspect,
                label = { it.label },
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(Space.step1), modifier = Modifier.fillMaxWidth()) {
        Text("Look", style = MaterialTheme.typography.labelMedium, color = ValenColors.Text2)
        SegmentedFilter(
            options = PosterTheme.entries,
            selected = theme,
            onSelect = onTheme,
            label = { it.label },
        )
    }

    // Marker ink swatches
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.step2),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Ink", style = MaterialTheme.typography.labelMedium, color = ValenColors.Text2)
        Spacer(Modifier.width(Space.step1))
        PosterInkPresets.forEachIndexed { idx, preset ->
            val swatch = preset ?: ValenColors.Primary
            val selected = inkPresetIndex == idx
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) ValenColors.Text else ValenColors.Hairline,
                        shape = CircleShape,
                    )
                    .padding(3.dp)
                    .clip(CircleShape)
                    .background(swatch)
                    .clickable { onInkPreset(idx) },
            )
        }
    }

    // Graffiti marks glassy panel
    GlassyPanel {
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier.fillMaxWidth().padding(Space.step3),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Graffiti marks", style = MaterialTheme.typography.titleSmall, color = ValenColors.Text)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.step1)) {
                    FilterPill(
                        label = if (showMarks) "On" else "Off",
                        selected = showMarks,
                        onClick = onToggleMarks,
                    )
                    FilterPill(label = "Remix", selected = false, onClick = onRemixMarks)
                    FilterPill(label = "Song", selected = false, onClick = onResetMarks)
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.step2),
                verticalArrangement = Arrangement.spacedBy(Space.step2),
            ) {
                PosterBrush.entries.forEach { brush ->
                    FilterPill(
                        label = brush.label,
                        selected = activeBrush == brush,
                        onClick = { onBrush(brush) },
                    )
                }
            }
        }
    }

    // Lines glassy panel
    GlassyPanel {
        Column(
            verticalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier.fillMaxWidth().padding(Space.step3),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Lines (${selectedIndices.size}/6)",
                    style = MaterialTheme.typography.titleSmall,
                    color = ValenColors.Text,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Space.step2)) {
                    if (hasTranslation) {
                        FilterPill(
                            label = "Translation",
                            selected = showTranslation,
                            onClick = onToggleTranslation,
                        )
                    }
                    if (indexedLines.isNotEmpty()) {
                        QuietButton(
                            label = "Current verse",
                            icon = Icons.Rounded.Refresh,
                            small = true,
                            onClick = onJumpCurrentVerse,
                        )
                    }
                }
            }
            if (indexedLines.isEmpty()) {
                Text(
                    "No synced lines found yet. The poster will feature the title and taped cover.",
                    style = MaterialTheme.typography.bodySmall,
                    color = ValenColors.Text3,
                )
            } else {
                androidx.compose.foundation.lazy.LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp),
                ) {
                    items(indexedLines.size, key = { i -> "poster_line_${indexedLines[i].first}" }) { i ->
                        val (idx, line) = indexedLines[i]
                        val chosen = idx in selectedIndices
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .tap(
                                    onClick = { onToggleLine(idx) },
                                    shape = Radii.rowShape,
                                    rest = if (chosen) Color.White.copy(alpha = 0.09f) else Color.Transparent,
                                )
                                .padding(horizontal = Space.step2, vertical = Space.step2),
                        ) {
                            Box(
                                Modifier
                                    .width(2.5.dp)
                                    .height(16.dp)
                                    .clip(Radii.pillShape)
                                    .background(if (chosen) ValenColors.Primary else Color.Transparent),
                            )
                            Spacer(Modifier.width(Space.step2))
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (chosen) ValenColors.Primary else ValenColors.Text2,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassyPanel(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radii.rowShape)
            .background(Color.White.copy(alpha = 0.055f))
            .border(1.dp, Color.White.copy(alpha = 0.11f), Radii.rowShape),
    ) {
        content()
    }
}

@Composable
private fun ExportActionBar(
    format: PosterFormat,
    canNativeShare: Boolean,
    busy: Boolean,
    status: String?,
    onCopy: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.step2), modifier = Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color.White.copy(alpha = 0.08f)),
        )
        if (!status.isNullOrBlank()) {
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = ValenColors.Primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Space.step2),
            modifier = Modifier.fillMaxWidth(),
        ) {
            QuietButton(
                label = when {
                    busy -> "Working…"
                    format == PosterFormat.GIF -> "Copy GIF"
                    format == PosterFormat.VIDEO -> "Copy video"
                    else -> "Copy image"
                },
                icon = Icons.Rounded.ContentCopy,
                onClick = onCopy,
                modifier = Modifier.weight(1f),
            )
            PrimaryButton(
                label = when {
                    busy -> "Saving…"
                    format == PosterFormat.GIF -> "Save GIF"
                    format == PosterFormat.VIDEO -> "Save video"
                    else -> "Save PNG"
                },
                icon = Icons.Rounded.Download,
                onClick = onDownload,
                modifier = Modifier.weight(1f),
            )
            if (canNativeShare) {
                QuietButton(
                    label = "Share",
                    icon = Icons.Rounded.Share,
                    onClick = onShare,
                )
            }
        }
    }
}

private fun posterPreviewCaption(format: PosterFormat): String = when (format) {
    PosterFormat.GIF -> "Looping preview · Tap any word to mark it"
    PosterFormat.VIDEO -> "Looping preview, timed to the song · Tap any word to mark it"
    PosterFormat.IMAGE -> "Tap any word to mark it"
}

/**
 * The format the studio opens on. Only the desktop's `--screenshot` pass asks: `VALEN_CAPTURE_POSTER`
 * as `video` or `gif` opens the studio on that format, so a video poster can be looked at without a
 * hand at the mouse. Unset, the studio opens on the image, as it always did.
 */
private fun capturePosterFormat(): PosterFormat = when (System.getenv("VALEN_CAPTURE_POSTER")?.lowercase()) {
    "video" -> PosterFormat.VIDEO
    "gif" -> PosterFormat.GIF
    else -> PosterFormat.IMAGE
}

/**
 * The song's audio for a video poster: the file this device keeps for it, fetched by itself when it
 * is not kept yet (the song menu's Download, by another door). Null when nothing can be kept of it
 * — no downloadable copy, a refusal, or a wait that never ends.
 */
private suspend fun awaitSongAudio(
    shelf: OfflineShelf,
    track: Track,
    onStatus: (String) -> Unit,
): String? {
    shelf.fileFor(track)?.let { return it }
    onStatus("Fetching the song's audio…")
    shelf.keepSong(track)
    var seenWorking = false
    val deadline = System.currentTimeMillis() + 180_000L
    while (System.currentTimeMillis() < deadline) {
        delay(400)
        shelf.fileFor(track)?.let { return it }
        val state = shelf.state.value
        if (track.key in state.unavailable) return null
        val working = track.key in state.fetching || track.key in state.waiting || track.key in state.singles
        if (working) {
            seenWorking = true
        } else if (seenWorking) {
            // It was being fetched and is no longer, with no file to show for it.
            return null
        }
    }
    return null
}
