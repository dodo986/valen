/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.sound

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.valen.core.AudioSignalInfo
import app.valen.core.SignalNodeState
import app.valen.core.SignalPathSnapshot
import app.valen.core.SignalSourceType
import app.valen.core.SignalStage
import app.valen.core.SignalVerdict
import app.valen.core.SoundEffects
import app.valen.core.Track
import app.valen.ui.SystemBack
import app.valen.ui.components.IconTap
import app.valen.ui.components.rememberInteraction
import app.valen.ui.components.tap
import app.valen.ui.components.taped
import app.valen.ui.theme.Layout
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.Space
import app.valen.ui.theme.ValenColors
import app.valen.ui.theme.timeStyle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

private val ScrimColor = Color.Black.copy(alpha = 0.62f)

/** One plain-worded station along the unrolled label's marker path. */
private data class PaperStation(
    val key: String,
    val label: String,
    val value: String,
    val shaped: Boolean,
    val protected: Boolean = false,
    val soundTab: Int? = null,
    val showMiniEq: Boolean = false,
)

private fun buildPaperStations(snapshot: SignalPathSnapshot, track: Track?): List<PaperStation> {
    val info = snapshot.info
    val out = mutableListOf<PaperStation>()

    val fromValue = when (info.sourceType) {
        SignalSourceType.LOCAL_FILE -> "Local file"
        SignalSourceType.DOWNLOADED -> "A downloaded copy"
        SignalSourceType.CACHED -> "${track?.provider?.label ?: "Stream"} · cached"
        SignalSourceType.LIVE_RADIO -> "Live radio"
        SignalSourceType.DRM_PLAYER -> track?.provider?.label ?: "Spotify"
        SignalSourceType.STREAM -> track?.provider?.label ?: "Stream"
    }
    out += PaperStation(
        key = "from",
        label = "From",
        value = fromValue,
        shaped = false,
        protected = snapshot.verdict == SignalVerdict.PROTECTED,
    )

    if (snapshot.verdict == SignalVerdict.PROTECTED) {
        out += PaperStation(
            key = "protected",
            label = "Player",
            value = "Spotify plays this inside its own protected player, so Valen can't touch the sound.",
            shaped = false,
            protected = true,
        )
        return out
    }

    val codec = info.codec?.substringBefore('/')?.trim()?.uppercase()?.takeIf { it.isNotBlank() } ?: "Audio"
    val decodedValue = when {
        info.lossless && info.bitDepth != null && info.bitDepth!! > 0 -> "$codec ${info.bitDepth}-bit PCM"
        info.lossless -> "$codec lossless PCM"
        else -> "$codec to 32-bit float"
    }
    out += PaperStation(
        key = "decoded",
        label = "Decoded",
        value = decodedValue,
        shaped = false,
    )

    // active sound notebook effects only, no bypassed clutter
    snapshot.stages.forEach { stage ->
        if (stage.kind != app.valen.core.SignalStageKind.DSP && stage.kind != app.valen.core.SignalStageKind.NORMALIZATION) {
            return@forEach
        }
        val titleLower = stage.title.lowercase()
        when {
            stage.kind == app.valen.core.SignalStageKind.NORMALIZATION || "loudness" in titleLower -> out += PaperStation(
                key = "loudness",
                label = "Loudness",
                value = stage.spec ?: "−14 LUFS",
                shaped = true,
                soundTab = stage.soundTab ?: 4,
            )
            "tone" in titleLower || "equalizer" in titleLower || "eq" in titleLower -> out += PaperStation(
                key = "tone",
                label = "Tone",
                value = stage.spec ?: "Equalizer active",
                shaped = true,
                soundTab = stage.soundTab ?: 1,
                showMiniEq = true,
            )
            "time" in titleLower || "speed" in titleLower || "pitch" in titleLower -> out += PaperStation(
                key = "time",
                label = "Time",
                value = stage.spec ?: "Speed adjusted",
                shaped = true,
                soundTab = stage.soundTab ?: 2,
            )
            "spatial" in titleLower || "space" in titleLower || "reverb" in titleLower -> out += PaperStation(
                key = "space",
                label = "Space",
                value = stage.spec ?: "Spatial active",
                shaped = true,
                soundTab = stage.soundTab ?: 3,
            )
            "limiter" in titleLower || "dynamics" in titleLower -> out += PaperStation(
                key = "limiter",
                label = "Limiter",
                value = stage.spec ?: "−1 dBFS",
                shaped = true,
                soundTab = stage.soundTab ?: 4,
            )
            else -> out += PaperStation(
                key = stage.title,
                label = stage.title,
                value = stage.spec ?: stage.detail,
                shaped = stage.state == SignalNodeState.SHAPED,
                soundTab = stage.soundTab,
            )
        }
    }

    val sinkName = info.outputSink?.substringBefore('·')?.trim()?.takeIf { it.isNotBlank() } ?: "Valen audio"
    val outValue = buildString {
        append("$sinkName · your speakers")
        if (snapshot.crossfadeMs > 0 && snapshot.verdict != SignalVerdict.LIVE) {
            append(" · ${snapshot.crossfadeMs / 1000}s crossfade")
        }
    }
    out += PaperStation(
        key = "out",
        label = "Out",
        value = outValue,
        shaped = false,
    )

    return out
}

/**
 * The spray can's label unrolled into a taped ruled-paper strip across the dimmed room.
 *
 * - Opens by peeling from [anchorCenter] (the 3D spray can), flying to center-stage on
 *   [Motion.Flight] (420ms), unrolling left-to-right on desktop (top-to-bottom on phone) with
 *   a shaded cylindrical paper curl riding the advancing edge, then slapping warm masking tape
 *   onto the top corners.
 * - Left side: big Inter codec print, tabular sample/depth/bitrate line, and a hand-stamped
 *   verdict ink ring stamped from 130% → 100% with fine ink specks.
 * - Right side: one continuous vertical marker line drawn at pen's pace (720ms) with overspray
 *   and one drip; each station writes itself at pen's pace, active Tone shows a miniature
 *   notebook EQ sketch, and live edits strike out the old value and rewrite it in place.
 * - Closes by rolling back up (260ms) and flying back onto the can, triggering [onReturned].
 */
@Composable
fun SignalPathSheet(
    visible: Boolean,
    snapshot: SignalPathSnapshot,
    track: Track?,
    anchorCenter: Offset?,
    onOpenSoundTab: (Int) -> Unit,
    onClose: () -> Unit,
    onReturned: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val focus = remember { FocusRequester() }

    val flight = remember { Animatable(0f) }
    val unroll = remember { Animatable(0f) }
    val stamp = remember { Animatable(0f) }
    val penLine = remember { Animatable(0f) }
    val penDrip = remember { Animatable(0f) }
    var tapeKey by remember { mutableIntStateOf(0) }
    var mounted by remember { mutableStateOf(visible) }

    LaunchedEffect(visible, reduced) {
        if (visible) {
            mounted = true
            tapeKey++
            if (reduced) {
                flight.snapTo(1f)
                unroll.snapTo(1f)
                stamp.snapTo(1f)
                penLine.snapTo(1f)
                penDrip.snapTo(1f)
            } else {
                flight.snapTo(0f)
                unroll.snapTo(0f)
                stamp.snapTo(0f)
                penLine.snapTo(0f)
                penDrip.snapTo(0f)
                coroutineScope {
                    launch { flight.animateTo(1f, tween(420, easing = Motion.Flight)) }
                    launch {
                        delay(80L)
                        unroll.animateTo(1f, tween(480, easing = Motion.Enter))
                    }
                }
                coroutineScope {
                    launch {
                        stamp.animateTo(1f, tween(Motion.SlapMs, easing = Motion.Kinetic))
                    }
                    launch {
                        delay(60L)
                        penLine.animateTo(1f, tween(Motion.MarkerMs, easing = Motion.Standard))
                        penDrip.animateTo(1f, tween(Motion.DripMs, easing = Motion.Enter))
                    }
                }
            }
        } else if (mounted) {
            if (reduced) {
                flight.snapTo(0f)
                unroll.snapTo(0f)
            } else {
                coroutineScope {
                    launch { unroll.animateTo(0f, tween(260, easing = Motion.Exit)) }
                    launch {
                        delay(90L)
                        flight.animateTo(0f, tween(260, easing = Motion.Exit))
                    }
                }
            }
            mounted = false
            onReturned()
        }
    }

    if (!mounted) return

    SystemBack(enabled = visible) { onClose() }
    LaunchedEffect(mounted) {
        if (mounted) runCatching { focus.requestFocus() }
    }

    val stations = remember(snapshot, track?.key) { buildPaperStations(snapshot, track) }
    val codec = remember(snapshot.info) {
        val raw = snapshot.info.codec?.substringBefore('/')?.trim()?.uppercase()
        if (raw.isNullOrBlank()) "PCM" else raw
    }
    val specLine = remember(snapshot.info, snapshot.verdict) {
        buildList {
            snapshot.info.sampleRateHz?.takeIf { it > 0 }?.let { add(AudioSignalInfo.formatSampleRate(it)) }
            snapshot.info.bitDepth?.takeIf { it > 0 }?.let { add("${it}-bit") }
            when {
                snapshot.info.lossless -> add("lossless")
                snapshot.info.bitrateKbps != null && snapshot.info.bitrateKbps!! > 0 -> add("${snapshot.info.bitrateKbps} kbps")
                snapshot.verdict == SignalVerdict.PROTECTED -> add("Web Player")
            }
        }.joinToString(" · ").ifEmpty { "44.1 kHz" }
    }
    val verdictWord = when (snapshot.verdict) {
        SignalVerdict.BIT_CLEAN -> "Bit-perfect"
        SignalVerdict.SHAPED -> "Shaped"
        SignalVerdict.LOSSY_CLEAN -> "Clean"
        SignalVerdict.PROTECTED -> "Protected"
        SignalVerdict.LIVE -> "Live"
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.Escape) {
                    onClose()
                    true
                } else {
                    false
                }
            }
            .drawBehind {
                val a = flight.value.coerceIn(0f, 1f)
                if (a > 0f) drawRect(ScrimColor.copy(alpha = ScrimColor.alpha * a))
            }
            .clickable(
                interactionSource = rememberInteraction(),
                indication = null,
                onClick = onClose,
            ),
    ) {
        val density = LocalDensity.current
        val compact = maxWidth < Layout.railFrom
        val rootW = with(density) { maxWidth.toPx() }
        val rootH = with(density) { maxHeight.toPx() }

                val origin = anchorCenter ?: Offset(rootW * 0.14f, rootH * 0.16f)
        val target = Offset(rootW * 0.5f, rootH * 0.5f)
        val arcLiftPx = with(density) { (-34.dp).toPx() }
                val showTape by remember(reduced) { derivedStateOf { reduced || unroll.value > 0.78f } }

        val surfaceColor = ValenColors.Surface
        val primary = ValenColors.Primary
        val text3 = ValenColors.Text3

        Box(
            contentAlignment = if (compact) Alignment.BottomCenter else Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    horizontal = if (compact) Space.step4 else Space.step8,
                    vertical = if (compact) Space.step6 else Space.step6,
                ),
        ) {
            Box(
                modifier = Modifier
                    .then(
                        if (compact) {
                            Modifier.fillMaxWidth().heightIn(max = 720.dp)
                        } else {
                            Modifier.widthIn(max = 840.dp).fillMaxWidth().heightIn(max = 580.dp)
                        },
                    )
                    .graphicsLayer {
                        val f = flight.value.coerceIn(0f, 1f)
                        if (!reduced) {
                            val arcLift = sin(f * PI).toFloat() * arcLiftPx
                            translationX = (origin.x - target.x) * (1f - f)
                            translationY = (origin.y - target.y) * (1f - f) + arcLift
                            val flightScale = 0.24f + 0.76f * f
                            scaleX = flightScale
                            scaleY = flightScale
                            rotationZ = (-1.1f * f) + (-7f * (1f - f))
                        }
                        alpha = (f * 2.2f).coerceIn(0f, 1f)
                    }
                                        .then(if (showTape) Modifier.taped(tapeKey) else Modifier)
                    .clickable(
                        interactionSource = rememberInteraction(),
                        indication = null,
                        onClick = {},
                    )
                                        .drawWithContent {
                        val u = unroll.value.coerceIn(0f, 1f)
                        if (u <= 0.005f) return@drawWithContent
                        if (!compact) {
                            val edgeX = size.width * u
                            clipRect(left = 0f, top = 0f, right = edgeX, bottom = size.height) {
                                this@drawWithContent.drawContent()
                            }
                            if (u < 0.992f) {
                                val curlW = (28.dp.toPx() * (1f - u * 0.45f)).coerceAtLeast(10.dp.toPx())
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        0f to Color.Transparent,
                                        1f to Color.Black.copy(alpha = 0.46f),
                                        startX = (edgeX - curlW * 1.4f).coerceAtLeast(0f),
                                        endX = edgeX,
                                    ),
                                    topLeft = Offset((edgeX - curlW * 1.4f).coerceAtLeast(0f), 0f),
                                    size = Size(curlW * 1.4f, size.height),
                                )
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        0.0f to Color.Black.copy(alpha = 0.45f),
                                        0.35f to surfaceColor.copy(alpha = 0.98f),
                                        0.68f to Color.White.copy(alpha = 0.14f),
                                        1.0f to Color.Black.copy(alpha = 0.55f),
                                        startX = edgeX - curlW * 0.3f,
                                        endX = edgeX + curlW * 0.7f,
                                    ),
                                    topLeft = Offset(edgeX - curlW * 0.3f, 0f),
                                    size = Size(curlW, size.height),
                                )
                            }
                        } else {
                            val edgeY = size.height * u
                            clipRect(left = 0f, top = 0f, right = size.width, bottom = edgeY) {
                                this@drawWithContent.drawContent()
                            }
                            if (u < 0.992f) {
                                val curlH = (26.dp.toPx() * (1f - u * 0.45f)).coerceAtLeast(10.dp.toPx())
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        1f to Color.Black.copy(alpha = 0.46f),
                                        startY = (edgeY - curlH * 1.4f).coerceAtLeast(0f),
                                        endY = edgeY,
                                    ),
                                    topLeft = Offset(0f, (edgeY - curlH * 1.4f).coerceAtLeast(0f)),
                                    size = Size(size.width, curlH * 1.4f),
                                )
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0.0f to Color.Black.copy(alpha = 0.45f),
                                        0.35f to surfaceColor.copy(alpha = 0.98f),
                                        0.68f to Color.White.copy(alpha = 0.14f),
                                        1.0f to Color.Black.copy(alpha = 0.55f),
                                        startY = edgeY - curlH * 0.3f,
                                        endY = edgeY + curlH * 0.7f,
                                    ),
                                    topLeft = Offset(0f, edgeY - curlH * 0.3f),
                                    size = Size(size.width, curlH),
                                )
                            }
                        }
                    }
                    .ruledPage(top = RuleGap * 2)
                    .semantics { contentDescription = "Signal path" },
            ) {
                if (!compact) {
                                        Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .padding(
                                start = MarginAt + Space.step4,
                                end = Space.step6,
                                top = Space.step5,
                                bottom = Space.step6,
                            ),
                    ) {
                                                Column(
                            verticalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .weight(0.84f)
                                .fillMaxHeight()
                                .padding(end = Space.step6, top = Space.step2),
                        ) {
                            Column {
                                Text(
                                    text = "Signal path",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ValenColors.Text3,
                                )
                                Spacer(Modifier.height(Space.step2))
                                Text(
                                    text = codec,
                                    style = MaterialTheme.typography.displaySmall.copy(
                                        fontSize = 44.sp,
                                        lineHeight = 46.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = (-0.03).em,
                                    ),
                                    color = ValenColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(Space.step2))
                                Text(
                                    text = specLine,
                                    style = timeStyle(large = true),
                                    color = ValenColors.Text2,
                                    maxLines = 2,
                                )
                                if (track != null) {
                                    Spacer(Modifier.height(Space.step3))
                                    Text(
                                        text = "${track.title} · ${track.artist}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ValenColors.Text3,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            Spacer(Modifier.height(Space.step6))

                                                        VerdictInkStamp(
                                word = verdictWord,
                                verdict = snapshot.verdict,
                                progressProvider = { stamp.value },
                                modifier = Modifier.padding(bottom = Space.step1),
                            )
                        }

                                                Box(
                            modifier = Modifier
                                .weight(1.22f)
                                .verticalScroll(rememberScrollState())
                                .padding(top = Space.step2),
                        ) {
                            MarkerPathList(
                                stations = stations,
                                effects = snapshot.effectiveEffects,
                                penProgressProvider = { penLine.value },
                                dripProgressProvider = { penDrip.value },
                                isProtected = snapshot.verdict == SignalVerdict.PROTECTED,
                                isShaped = snapshot.verdict == SignalVerdict.SHAPED,
                                onOpenSoundTab = onOpenSoundTab,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                } else {
                                        Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(
                                start = MarginAt + Space.step3,
                                end = Space.step5,
                                top = Space.step5,
                                bottom = Space.step6,
                            ),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(end = Space.step8),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Signal path",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ValenColors.Text3,
                                )
                                Spacer(Modifier.height(Space.step1))
                                Text(
                                    text = codec,
                                    style = MaterialTheme.typography.displaySmall.copy(
                                        fontSize = 36.sp,
                                        lineHeight = 38.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = (-0.03).em,
                                    ),
                                    color = ValenColors.Text,
                                    maxLines = 1,
                                )
                                Spacer(Modifier.height(Space.step1))
                                Text(
                                    text = specLine,
                                    style = timeStyle(large = true),
                                    color = ValenColors.Text2,
                                )
                            }
                            VerdictInkStamp(
                                word = verdictWord,
                                verdict = snapshot.verdict,
                                progressProvider = { stamp.value },
                                compact = true,
                            )
                        }
                        if (track != null) {
                            Spacer(Modifier.height(Space.step2))
                            Text(
                                text = "${track.title} · ${track.artist}",
                                style = MaterialTheme.typography.bodySmall,
                                color = ValenColors.Text3,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(Space.step5))
                        MarkerPathList(
                            stations = stations,
                            effects = snapshot.effectiveEffects,
                            penProgressProvider = { penLine.value },
                            dripProgressProvider = { penDrip.value },
                            isProtected = snapshot.verdict == SignalVerdict.PROTECTED,
                            isShaped = snapshot.verdict == SignalVerdict.SHAPED,
                            onOpenSoundTab = onOpenSoundTab,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                                IconTap(
                    icon = Icons.Rounded.Close,
                    label = "Close signal path",
                    onClick = onClose,
                    tint = text3,
                    iconSize = 20.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = Space.step3, end = Space.step3),
                )
            }
        }
    }
}

/**
 * Physical rubber ink stamp: a hand-drawn ring in the primary tone (or quiet ink for Protected)
 * turned -4°, stamped from 130% → 100% on the kinetic curve with a light scatter of ink specks.
 */
@Composable
private fun VerdictInkStamp(
    word: String,
    verdict: SignalVerdict,
    progressProvider: () -> Float,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val ink = when (verdict) {
        SignalVerdict.PROTECTED -> ValenColors.Text2
        SignalVerdict.BIT_CLEAN -> ValenColors.Success
        else -> ValenColors.Primary
    }
    val stampSize = if (compact) 86.dp else 108.dp
    val specks = remember(word) {
        val rng = Random(word.hashCode() * 73 + 11)
        List(14) {
            Triple(
                rng.nextFloat() * (2f * PI.toFloat()),
                0.86f + rng.nextFloat() * 0.28f,
                0.7f + rng.nextFloat() * 1.1f,
            )
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(stampSize)
            .graphicsLayer {
                val p = progressProvider().coerceIn(0f, 1f)
                val s = 1.30f - 0.30f * p
                scaleX = s
                scaleY = s
                rotationZ = -4f - 5f * (1f - p)
                alpha = (p * 1.5f).coerceIn(0f, 1f)
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val p = progressProvider().coerceIn(0f, 1f)
            val c = Offset(size.width * 0.5f, size.height * 0.5f)
            val r = size.minDimension * 0.44f
                        drawArc(
                color = ink.copy(alpha = 0.86f),
                startAngle = -14f,
                sweepAngle = 342f,
                useCenter = false,
                topLeft = Offset(c.x - r, c.y - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round),
            )
                        val ir = r * 0.84f
            drawCircle(
                color = ink.copy(alpha = 0.38f),
                radius = ir,
                center = c,
                style = Stroke(width = 0.9.dp.toPx()),
            )
                        specks.forEach { (ang, radFrac, dotDp) ->
                val sx = c.x + cos(ang) * r * radFrac
                val sy = c.y + sin(ang) * r * radFrac
                drawCircle(
                    color = ink.copy(alpha = 0.42f * p),
                    radius = dotDp.dp.toPx(),
                    center = Offset(sx, sy),
                )
            }
        }
        Text(
            text = word,
            style = (if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium).copy(
                fontWeight = FontWeight.SemiBold,
            ),
            color = ink,
            maxLines = 1,
        )
    }
}

/**
 * The vertical marker pen path running through all active stations, drawn at pen's pace with
 * overspray at its start and one drip at its end.
 */
@Composable
private fun MarkerPathList(
    stations: List<PaperStation>,
    effects: SoundEffects,
    penProgressProvider: () -> Float,
    dripProgressProvider: () -> Float,
    isProtected: Boolean,
    isShaped: Boolean,
    onOpenSoundTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = ValenColors.Primary
    val cleanInk = ValenColors.Text2
    val mutedPencil = ValenColors.Text3
    val lineColor = when {
        isProtected -> mutedPencil
        isShaped -> primary
        else -> cleanInk
    }

    val startOverspray = remember {
        val rng = Random(2027)
        List(10) {
            Triple(
                (rng.nextFloat() - 0.5f) * 14f,
                rng.nextFloat() * 14f,
                0.7f + rng.nextFloat() * 1.1f,
            )
        }
    }
    val markerPath = remember { Path() }

    Box(modifier = modifier.height(IntrinsicSize.Min)) {
                Box(
            modifier = Modifier
                .width(32.dp)
                .fillMaxHeight()
                .drawWithCache {
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx()))
                    val strokeStyle = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    onDrawBehind {
                        val penProgress = penProgressProvider()
                        val dripProgress = dripProgressProvider()
                        val cx = size.width * 0.5f
                        val topY = 14.dp.toPx()
                        val botY = (size.height - 16.dp.toPx()).coerceAtLeast(topY + 10.dp.toPx())
                        val drawnEndY = topY + (botY - topY) * penProgress.coerceIn(0f, 1f)

                        if (penProgress > 0.01f) {
                            if (isProtected) {
                                drawLine(
                                    color = mutedPencil.copy(alpha = 0.72f),
                                    start = Offset(cx, topY),
                                    end = Offset(cx, drawnEndY),
                                    strokeWidth = 1.6.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    pathEffect = dashEffect,
                                )
                            } else {
                                startOverspray.forEach { (ox, oy, rDp) ->
                                    drawCircle(
                                        color = lineColor.copy(alpha = 0.36f * penProgress.coerceAtMost(1f)),
                                        radius = rDp.dp.toPx(),
                                        center = Offset(cx + ox.dp.toPx(), topY + oy.dp.toPx()),
                                    )
                                }
                                markerPath.reset()
                                markerPath.moveTo(cx, topY)
                                val segs = 12
                                for (i in 1..segs) {
                                    val f = i.toFloat() / segs
                                    val y = topY + (drawnEndY - topY) * f
                                    val wobble = sin(f * PI * 3.0).toFloat() * 0.9.dp.toPx()
                                    markerPath.lineTo(cx + wobble, y)
                                }
                                drawPath(
                                    path = markerPath,
                                    color = lineColor.copy(alpha = 0.88f),
                                    style = strokeStyle,
                                )
                                if (dripProgress > 0.01f) {
                                    val dripLen = 12.dp.toPx() * dripProgress.coerceIn(0f, 1f)
                                    drawLine(
                                        color = lineColor.copy(alpha = 0.78f),
                                        start = Offset(cx, botY),
                                        end = Offset(cx, botY + dripLen),
                                        strokeWidth = 2.0.dp.toPx(),
                                        cap = StrokeCap.Round,
                                    )
                                    drawCircle(
                                        color = lineColor.copy(alpha = 0.88f),
                                        radius = 2.1.dp.toPx(),
                                        center = Offset(cx, botY + dripLen),
                                    )
                                }
                            }
                        }
                    }
                },
        )

                Column(
            verticalArrangement = Arrangement.spacedBy(Space.step3),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 36.dp),
        ) {
            stations.forEachIndexed { idx, station ->
                val triggerAt = if (stations.size <= 1) 0f else (idx.toFloat() / stations.size) * 0.82f
                val reached by remember(triggerAt) { derivedStateOf { penProgressProvider() >= triggerAt } }
                PaperStationRow(
                    station = station,
                    reached = reached,
                    effects = effects,
                    onClick = station.soundTab?.let { tab -> { onOpenSoundTab(tab) } },
                )
            }
        }
    }
}

/**
 * One station along the unrolled strip: writes its value at pen's pace with a nib dot when reached,
 * and if the value changes live (while the label is open), strikes out the old value with an
 * uphill marker stroke and rewrites the new one in place.
 */
@Composable
private fun PaperStationRow(
    station: PaperStation,
    reached: Boolean,
    effects: SoundEffects,
    onClick: (() -> Unit)?,
) {
    val reduced = LocalReducedMotion.current
    val write = remember { Animatable(if (reduced) 1f else 0f) }
    var shownValue by remember { mutableStateOf(station.value) }
    var oldValue by remember { mutableStateOf<String?>(null) }
    val strikeOld = remember { Animatable(0f) }
    var version by remember { mutableIntStateOf(0) }

    LaunchedEffect(station.value) {
        if (station.value != shownValue) {
            oldValue = shownValue
            shownValue = station.value
            version++
        }
    }

    LaunchedEffect(reached, version, reduced) {
        if (!reached) return@LaunchedEffect
        if (reduced) {
            write.snapTo(1f)
            oldValue = null
            return@LaunchedEffect
        }
        if (oldValue != null) {
            strikeOld.snapTo(0f)
            strikeOld.animateTo(1f, tween(Motion.StrikeMs, easing = Motion.Standard))
        }
        write.snapTo(0f)
        val ms = min(shownValue.length * Motion.WriteLetterMs, Motion.WriteMaxMs).coerceAtLeast(160)
        write.animateTo(1f, tween(ms, easing = LinearEasing))
        if (oldValue != null) {
            delay(Motion.StruckHoldMs)
            oldValue = null
        }
    }

    val primary = ValenColors.Primary
    val ink = when {
        station.protected -> ValenColors.Text2
        station.shaped -> primary
        else -> ValenColors.Text
    }
    val rowMod = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .tap(onClick = onClick, shape = Radii.rowShape)
            .padding(horizontal = Space.step2, vertical = 4.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.step2, vertical = 4.dp)
    }

    Column(modifier = rowMod) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = station.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (station.shaped) primary.copy(alpha = 0.85f) else ValenColors.Text3,
                    maxLines = 1,
                )
                Spacer(Modifier.height(2.dp))
                                val struck = oldValue
                if (struck != null) {
                    Text(
                        text = struck,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ValenColors.Text3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.drawWithContent {
                            drawContent()
                            val sp = strikeOld.value.coerceIn(0f, 1f)
                            if (sp > 0.01f) {
                                drawLine(
                                    color = primary,
                                    start = Offset(0f, size.height * 0.62f),
                                    end = Offset(size.width * sp, size.height * 0.36f),
                                    strokeWidth = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                            }
                        },
                    )
                }
                                Text(
                    text = shownValue,
                    style = if (station.protected) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                    color = ink,
                    maxLines = if (station.protected) 3 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.drawWithContent {
                        val wp = write.value.coerceIn(0f, 1f)
                        if (wp <= 0.005f) return@drawWithContent
                        val edgeX = size.width * wp
                        clipRect(left = 0f, top = 0f, right = edgeX, bottom = size.height) {
                            this@drawWithContent.drawContent()
                        }
                        if (wp < 0.99f && !station.protected) {
                            drawCircle(
                                color = if (station.shaped) primary else ValenColors.Text,
                                radius = 2.6.dp.toPx(),
                                center = Offset(edgeX, size.height * 0.52f),
                            )
                        }
                    },
                )
            }
            if (onClick != null) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "Open in Sound Notebook",
                    tint = ValenColors.Text3,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        if (station.showMiniEq && reached) {
            Spacer(Modifier.height(Space.step2))
            MiniEqSketch(
                effects = effects,
                penProvider = { write.value },
                modifier = Modifier.fillMaxWidth().height(46.dp),
            )
        }
    }
}

/**
 * Compact read-only copy of the Sound Notebook's `EqSketch`: one primary marker curve shaded at
 * 13% to the 0 dB pencil line over faint ±6 dB guides. No axes, no chart frame.
 */
@Composable
private fun MiniEqSketch(
    effects: SoundEffects,
    penProvider: () -> Float,
    modifier: Modifier = Modifier,
) {
    val primary = ValenColors.Primary
    val guide = ValenColors.Text3
    val normalized = remember(effects) { effects.normalized() }
    val samples = remember(normalized) {
        val count = 48
        val minLog = ln(31f)
        val maxLog = ln(16_000f)
        FloatArray(count) { i ->
            val f = kotlin.math.exp(minLog + (maxLog - minLog) * (i.toFloat() / (count - 1)))
            normalized.responseDb(f, 48_000f).coerceIn(-12f, 12f)
        }
    }

    Box(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val midY = h * 0.5f
            fun yForDb(db: Float) = midY - (db / 12f) * (h * 0.42f)

            val curve = Path()
            val fill = Path()
            samples.forEachIndexed { i, db ->
                val x = w * (i.toFloat() / (samples.size - 1))
                val y = yForDb(db)
                if (i == 0) {
                    curve.moveTo(x, y)
                    fill.moveTo(x, midY)
                    fill.lineTo(x, y)
                } else {
                    curve.lineTo(x, y)
                    fill.lineTo(x, y)
                }
            }
            fill.lineTo(w, midY)
            fill.close()
            val stroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val yPos6 = yForDb(6f)
            val yNeg6 = yForDb(-6f)

            onDrawBehind {
                                drawLine(guide.copy(alpha = 0.45f), Offset(0f, midY), Offset(w, midY), 1.dp.toPx())
                drawLine(guide.copy(alpha = 0.18f), Offset(0f, yPos6), Offset(w, yPos6), 0.8.dp.toPx())
                drawLine(guide.copy(alpha = 0.18f), Offset(0f, yNeg6), Offset(w, yNeg6), 0.8.dp.toPx())

                val revealW = w * penProvider().coerceIn(0f, 1f)
                if (revealW <= 1f) return@onDrawBehind

                clipRect(left = 0f, top = 0f, right = revealW, bottom = h) {
                    drawPath(fill, color = primary.copy(alpha = 0.13f))
                    drawPath(curve, color = primary, style = stroke)
                }
            }
        },
    )
}
