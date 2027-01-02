/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.sound

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.valen.core.AudioSignalInfo
import app.valen.core.SignalPathSnapshot
import app.valen.core.SignalVerdict
import app.valen.ui.LocalSignalPathHost
import app.valen.ui.components.rememberInteraction
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.getDrawableResourceBytes
import org.jetbrains.compose.resources.rememberResourceEnvironment
import valen.ui.generated.resources.Res
import valen.ui.generated.resources.can_body
import valen.ui.generated.resources.can_cap_body
import valen.ui.generated.resources.can_cap_detail
import valen.ui.generated.resources.can_detail
import valen.ui.generated.resources.can_shadow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Normalized projection geometry exported by `tools/can/render_can.py`. */
private object CanGeom {
    const val CenterX = 0.5f
    const val RadiusX = 0.30793f
    const val LabelTop = 0.37495f
    const val LabelBottom = 0.86307f
    const val LabelTopEdge = 0.37137f
    const val LabelBottomEdge = 0.82883f
    const val NozzleX = 0.53789f
    const val NozzleY = 0.11012f
    const val NozzleCutoffY = 0.24f
}

private data class CanImages(
    val body: ImageBitmap,
    val detail: ImageBitmap,
    val capBody: ImageBitmap,
    val capDetail: ImageBitmap,
    val shadow: ImageBitmap,
)

private data class CanLabelData(
    val codec: String,
    val rateLine: String,
    val bitrateLine: String,
    val verdictWord: String,
    val key: String,
)

private fun labelDataFor(snapshot: SignalPathSnapshot): CanLabelData {
    val info = snapshot.info
    val codec = when {
        info.codec.isNullOrBlank() -> "PCM"
        info.codec!!.contains("/") -> info.codec!!.substringBefore('/').trim().uppercase()
        else -> info.codec!!.trim().uppercase()
    }.take(6)
    val rateLine = buildList {
        info.sampleRateHz?.takeIf { it > 0 }?.let { add(AudioSignalInfo.formatSampleRate(it)) }
        info.bitDepth?.takeIf { it > 0 && info.lossless }?.let { add("${it}b") }
    }.joinToString(" · ").ifEmpty { "44.1 kHz" }
    val bitrateLine = when {
        snapshot.verdict == SignalVerdict.LIVE -> info.bitrateKbps?.takeIf { it > 0 }?.let { "$it kbps" } ?: "stream"
        info.lossless -> "lossless"
        info.bitrateKbps != null && info.bitrateKbps!! > 0 -> "${info.bitrateKbps} kbps"
        snapshot.verdict == SignalVerdict.PROTECTED -> "Web Player"
        else -> info.channelLabel()
    }
    val verdictWord = when (snapshot.verdict) {
        SignalVerdict.BIT_CLEAN -> "Bit-perfect"
        SignalVerdict.SHAPED -> "Shaped"
        SignalVerdict.LOSSY_CLEAN -> "Clean"
        SignalVerdict.PROTECTED -> "Protected"
        SignalVerdict.LIVE -> "Live"
    }
    return CanLabelData(
        codec = codec,
        rateLine = rateLine,
        bitrateLine = bitrateLine,
        verdictWord = verdictWord,
        key = "$codec|$rateLine|$bitrateLine|$verdictWord",
    )
}

private data class SpraySpeck(
    val angleRad: Float,
    val speed: Float,
    val radiusDp: Float,
    val alpha: Float,
    val delayFrac: Float,
)

private val PuffSpecks: List<SpraySpeck> = List(54) { idx ->
    val rng = Random(idx * 9137 + 42)
        val deg = -14f + rng.nextFloat() * 40f
    SpraySpeck(
        angleRad = (deg * PI / 180.0).toFloat(),
        speed = 0.28f + rng.nextFloat() * 0.85f,
        radiusDp = 0.75f + rng.nextFloat() * 1.45f,
        alpha = 0.42f + rng.nextFloat() * 0.50f,
        delayFrac = rng.nextFloat() * 0.14f,
    )
}

private val HoverOverspray: List<SpraySpeck> = List(16) { idx ->
    val rng = Random(idx * 3571 + 19)
    val deg = -26f + rng.nextFloat() * 52f
    SpraySpeck(
        angleRad = (deg * PI / 180.0).toFloat(),
        speed = 0.12f + rng.nextFloat() * 0.34f,
        radiusDp = 0.65f + rng.nextFloat() * 0.95f,
        alpha = 0.30f + rng.nextFloat() * 0.42f,
        delayFrac = 0f,
    )
}

/**
 * A raymarched 3D aerosol spray paint can standing in the stage's top-left corner, carrying the
 * live stream's audio quality printed on its cylindrical paper label.
 *
 * - Tinted at runtime with [ValenColors.Primary], like the Profile CRT TV.
 * - Still at rest (requests zero frames once settled).
 * - Dims with the stage lights when paused.
 * - Pointer hover leans up to 4°, turns the label 18° under fixed studio lighting, and gathers
 *   fine overspray at the nozzle.
 * - A new song with the same quality rattles the can twice before use; a quality change peels
 *   the old label off and slaps the new one on.
 * - Protected (DRM) playback slaps the protective overcap back on.
 * - Pressing depresses the nozzle, sprays a puff of primary paint specks toward the stage, and
 *   peels the label off to unroll the Signal Path paper strip.
 */
private object CanImageCache {
    @Volatile
    var cached: CanImages? = null
}

@Composable
fun SprayCan(
    snapshot: SignalPathSnapshot,
    trackKey: String?,
    playing: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val scope = rememberCoroutineScope()
    val host = LocalSignalPathHost.current
    val resEnv = rememberResourceEnvironment()
    val measurer = rememberTextMeasurer()

    var images by remember { mutableStateOf(CanImageCache.cached) }
    LaunchedEffect(Unit) {
        if (images == null) {
            val decoded = withContext(Dispatchers.Default) {
                CanImageCache.cached ?: CanImages(
                    body = getDrawableResourceBytes(resEnv, Res.drawable.can_body).decodeToImageBitmap(),
                    detail = getDrawableResourceBytes(resEnv, Res.drawable.can_detail).decodeToImageBitmap(),
                    capBody = getDrawableResourceBytes(resEnv, Res.drawable.can_cap_body).decodeToImageBitmap(),
                    capDetail = getDrawableResourceBytes(resEnv, Res.drawable.can_cap_detail).decodeToImageBitmap(),
                    shadow = getDrawableResourceBytes(resEnv, Res.drawable.can_shadow).decodeToImageBitmap(),
                ).also { CanImageCache.cached = it }
            }
            images = decoded
        }
    }

    val isProtected = snapshot.verdict == SignalVerdict.PROTECTED
    val currentLabel = remember(snapshot) { labelDataFor(snapshot) }

        val source = rememberInteraction()
    val hovered = if (compact) false else source.collectIsHoveredAsState().value
    val pressed by source.collectIsPressedAsState()
    var pointerXFrac by remember { mutableStateOf(0.5f) }
    var canCenterInRoot by remember { mutableStateOf<Offset?>(null) }

    val leanDegState = animateFloatAsState(
        targetValue = if (!hovered || reduced) 0f else ((pointerXFrac - 0.5f) * 8f).coerceIn(-4f, 4f),
        animationSpec = Motion.lean(),
        label = "canLean",
    )
    val labelTurnFracState = animateFloatAsState(
        targetValue = if (!hovered || reduced) 0f else 1f,
        animationSpec = Motion.lean(),
        label = "canLabelTurn",
    )
    val hoverSprayAlphaState = animateFloatAsState(
        targetValue = if (!hovered || reduced || isProtected) 0f else 1f,
        animationSpec = Motion.standard(),
        label = "canHoverSpray",
    )
    val lightsAlphaState = animateFloatAsState(
        targetValue = if (playing) 1f else Motion.PausedLight,
        animationSpec = tween(
            durationMillis = if (playing) Motion.LightsUpMs else Motion.LightsDownMs,
            easing = Motion.Standard,
        ),
        label = "canLights",
    )
    val pressScaleState = animateFloatAsState(
        targetValue = if (pressed) Motion.PressedScale else 1f,
        animationSpec = Motion.squish(),
        label = "canPressScale",
    )

        val shakeAngle = remember { Animatable(0f) }
    val shakeY = remember { Animatable(0f) }
    val catchScale = remember { Animatable(1f) }
    val nozzleDepress = remember { Animatable(0f) }
    val puffProgress = remember { Animatable(0f) }
    var puffActive by remember { mutableStateOf(false) }

        val capProgress = remember { Animatable(if (isProtected) 1f else 0f) }
    LaunchedEffect(isProtected, reduced) {
        if (reduced) {
            capProgress.snapTo(if (isProtected) 1f else 0f)
        } else if (isProtected) {
            capProgress.animateTo(1f, tween(240, easing = Motion.Kinetic))
        } else {
            capProgress.animateTo(0f, tween(Motion.ExitMs, easing = Motion.Exit))
        }
    }

        var lastTrackKey by remember { mutableStateOf(trackKey) }
    var shownLabel by remember { mutableStateOf(currentLabel) }
    var peelingLabel by remember { mutableStateOf<CanLabelData?>(null) }
    val peelProgress = remember { Animatable(0f) }
    val slapProgress = remember { Animatable(1f) }
    var labelNonce by remember { mutableIntStateOf(0) }

    suspend fun triggerShake() {
        if (reduced) return
        repeat(2) {
            coroutineScope {
                launch { shakeAngle.animateTo(-5f, tween(65, easing = Motion.Standard)) }
                launch { shakeY.animateTo(-3f, tween(65, easing = Motion.Standard)) }
            }
            coroutineScope {
                launch { shakeAngle.animateTo(5f, tween(75, easing = Motion.Standard)) }
                launch { shakeY.animateTo(2.5f, tween(75, easing = Motion.Standard)) }
            }
        }
        coroutineScope {
            launch { shakeAngle.animateTo(0f, Motion.squish()) }
            launch { shakeY.animateTo(0f, Motion.squish()) }
        }
    }

    suspend fun triggerPress() {
        if (!reduced) {
            if (!isProtected) {
                puffActive = true
                puffProgress.snapTo(0f)
                coroutineScope {
                    launch {
                        nozzleDepress.animateTo(1f, tween(75, easing = Motion.Standard))
                        delay(110L)
                        nozzleDepress.animateTo(0f, Motion.squish())
                    }
                    launch {
                        puffProgress.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
                        puffActive = false
                    }
                    launch {
                        delay(140L)
                        host.openFrom(canCenterInRoot)
                    }
                }
            } else {
                // capped for drm, still open the sheet so they know why
                coroutineScope {
                    launch {
                        catchScale.animateTo(0.95f, tween(70))
                        catchScale.animateTo(1f, Motion.squish())
                    }
                    launch {
                        delay(110L)
                        host.openFrom(canCenterInRoot)
                    }
                }
            }
        } else {
            host.openFrom(canCenterInRoot)
        }
    }

    LaunchedEffect(trackKey, currentLabel.key) {
        val songChanged = lastTrackKey != null && trackKey != null && trackKey != lastTrackKey
        val qualityChanged = currentLabel.key != shownLabel.key
        lastTrackKey = trackKey

        if (qualityChanged) {
            val prev = shownLabel
            shownLabel = currentLabel
            labelNonce++
            if (!reduced) {
                peelingLabel = prev
                peelProgress.snapTo(0f)
                slapProgress.snapTo(0f)
                coroutineScope {
                    launch {
                        peelProgress.animateTo(1f, tween(260, easing = Motion.Exit))
                        peelingLabel = null
                    }
                    launch {
                        delay(90L)
                        slapProgress.animateTo(1f, tween(Motion.SlapMs, easing = Motion.Kinetic))
                    }
                }
            } else {
                peelingLabel = null
                slapProgress.snapTo(1f)
            }
        } else if (songChanged) {
            delay(280L)
            triggerShake()
        }
    }

        LaunchedEffect(host.catchCount) {
        if (host.catchCount > 0 && !reduced) {
            catchScale.snapTo(1.06f)
            catchScale.animateTo(1f, Motion.squish())
        }
    }

    val canW: Dp = if (compact) 32.dp else 72.dp
    val canH: Dp = if (compact) 62.dp else 140.dp
    val primary = ValenColors.Primary
    val surface = ValenColors.Surface
    val textCol = ValenColors.Text
    val text2 = ValenColors.Text2
    val text3 = ValenColors.Text3
    val hairline = ValenColors.Hairline

    val codecStyle = MaterialTheme.typography.titleLarge.copy(
        fontSize = if (compact) 6.5.sp else 13.5.sp,
        lineHeight = if (compact) 7.sp else 14.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.03).sp,
    )
    val metaStyle = MaterialTheme.typography.bodySmall.copy(
        fontSize = if (compact) 4.4.sp else 6.8.sp,
        lineHeight = if (compact) 5.sp else 8.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
    )
    val verdictStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = if (compact) 4.4.sp else 6.8.sp,
        lineHeight = if (compact) 5.sp else 8.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val brandStyle = MaterialTheme.typography.titleSmall.copy(
        fontSize = if (compact) 3.8.sp else 5.8.sp,
        lineHeight = if (compact) 4.2.sp else 6.6.sp,
    )

        val labelOnCanAlphaState = animateFloatAsState(
        targetValue = if (host.open) 0.14f else 1f,
        animationSpec = Motion.fade(),
        label = "labelOnCan",
    )
    val density = androidx.compose.ui.platform.LocalDensity.current
    val maxLabelW = remember(canW, density) {
        with(density) { (canW.toPx() * CanGeom.RadiusX * 1.56f).roundToInt().coerceAtLeast(10) }
    }
    val shownMeasured = remember(shownLabel.key, maxLabelW, compact, codecStyle, metaStyle, verdictStyle, brandStyle) {
        measureCanLabel(shownLabel, compact, maxLabelW, measurer, codecStyle, metaStyle, verdictStyle, brandStyle)
    }
    val peelingMeasured = remember(peelingLabel?.key, maxLabelW, compact, codecStyle, metaStyle, verdictStyle, brandStyle) {
        peelingLabel?.let { measureCanLabel(it, compact, maxLabelW, measurer, codecStyle, metaStyle, verdictStyle, brandStyle) }
    }

    Box(
        modifier = modifier
            .size(canW, canH)
            .onGloballyPositioned { coords ->
                val p = coords.positionInRoot()
                canCenterInRoot = Offset(p.x + coords.size.width * 0.5f, p.y + coords.size.height * 0.55f)
            }
            .hoverable(source)
            .pointerInput(compact) {
                if (compact) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent()
                        if (ev.type == PointerEventType.Move || ev.type == PointerEventType.Enter) {
                            val x = ev.changes.firstOrNull()?.position?.x ?: continue
                            pointerXFrac = (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        }
                    }
                }
            }
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = { scope.launch { triggerPress() } },
            )
            .semantics {
                role = Role.Button
                contentDescription = "Audio quality ${shownLabel.codec}, ${shownLabel.rateLine}, ${shownLabel.verdictWord}. Inspect signal path"
            },
    ) {
        val loaded = images
        val bodyTint = remember(primary) { ColorFilter.tint(primary, BlendMode.Modulate) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = lightsAlphaState.value
                    val totalScale = pressScaleState.value * catchScale.value
                    scaleX = totalScale
                    scaleY = totalScale
                    rotationZ = leanDegState.value + shakeAngle.value
                    translationY = shakeY.value.dp.toPx()
                    transformOrigin = TransformOrigin(0.5f, 0.88f)
                }
                .drawWithCache {
                    val w = size.width
                    val h = size.height
                    val cx = w * CanGeom.CenterX
                    val rx = w * CanGeom.RadiusX
                    val yTopCenter = h * CanGeom.LabelTop
                    val yBotCenter = h * CanGeom.LabelBottom
                    val yTopEdge = h * CanGeom.LabelTopEdge
                    val yBotEdge = h * CanGeom.LabelBottomEdge
                    val labelPath = cylinderBandPath(cx, rx, yTopEdge, yTopCenter, yBotEdge, yBotCenter)
                    val topEdgePath = arcEdgePath(cx, rx, yTopEdge + 1f, yTopCenter + 1f)
                    val botEdgePath = arcEdgePath(cx, rx, yBotEdge - 1f, yBotCenter - 1f)
                    val edgeStroke = androidx.compose.ui.graphics.drawscope.Stroke(0.9.dp.toPx())
                    val studioShade = Brush.horizontalGradient(
                        0.00f to Color.Black.copy(alpha = 0.56f),
                        0.14f to Color.Black.copy(alpha = 0.18f),
                        0.32f to Color.White.copy(alpha = 0.10f),
                        0.55f to Color.Transparent,
                        0.84f to Color.Black.copy(alpha = 0.24f),
                        1.00f to Color.Black.copy(alpha = 0.62f),
                        startX = cx - rx,
                        endX = cx + rx,
                    )
                    val dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1))

                    onDrawBehind {
                        if (loaded == null) return@onDrawBehind
                        val labelOnCanAlpha = labelOnCanAlphaState.value
                        val labelTurnFrac = labelTurnFracState.value
                        val hoverSprayAlpha = hoverSprayAlphaState.value

                                                drawImage(
                            image = loaded.shadow,
                            dstOffset = IntOffset(0, (h * 0.025f).roundToInt()),
                            dstSize = dstSize,
                        )

                                                drawImage(
                            image = loaded.body,
                            dstSize = dstSize,
                            colorFilter = bodyTint,
                        )

                                                if (labelOnCanAlpha > 0.01f) {
                            clipPath(labelPath) {
                                                                drawRect(
                                    color = surface.copy(alpha = 0.96f * labelOnCanAlpha),
                                    topLeft = Offset(cx - rx, yTopEdge - 2f),
                                    size = Size(rx * 2f, (yBotCenter - yTopEdge) + 4f),
                                )
                                                                drawPath(topEdgePath, color = Color.White.copy(alpha = 0.14f * labelOnCanAlpha), style = edgeStroke)
                                drawPath(botEdgePath, color = Color.White.copy(alpha = 0.10f * labelOnCanAlpha), style = edgeStroke)

                                                                val turnShiftPx = labelTurnFrac * rx * 0.22f

                                                                val slap = slapProgress.value
                                val slapScale = 1f + (Motion.SlapScale - 1f) * (1f - slap)
                                val slapRot = Motion.SlapDegrees * (1f - slap)
                                withTransform({
                                    translate(left = turnShiftPx)
                                    if (slap < 0.999f) {
                                        scale(slapScale, slapScale, pivot = Offset(cx, (yTopCenter + yBotCenter) * 0.5f))
                                        rotate(slapRot, pivot = Offset(cx, (yTopCenter + yBotCenter) * 0.5f))
                                    }
                                }) {
                                    drawMeasuredCanLabel(
                                        measured = shownMeasured,
                                        cx = cx,
                                        rx = rx,
                                        yTop = yTopCenter,
                                        yBot = yBotCenter,
                                        compact = compact,
                                        alpha = labelOnCanAlpha * slap.coerceIn(0f, 1f),
                                        primary = primary,
                                        textCol = textCol,
                                        text2 = text2,
                                        text3 = text3,
                                        hairline = hairline,
                                    )
                                }

                                                                val prevMeasured = peelingMeasured
                                if (prevMeasured != null) {
                                    val peel = peelProgress.value
                                    val peelAlpha = (1f - peel).coerceIn(0f, 1f) * labelOnCanAlpha
                                    withTransform({
                                        translate(left = turnShiftPx + peel * rx * 0.18f, top = -peel * (yBotCenter - yTopCenter) * 0.12f)
                                        rotate(degrees = 7f * peel, pivot = Offset(cx + rx * 0.6f, yTopCenter))
                                    }) {
                                        drawMeasuredCanLabel(
                                            measured = prevMeasured,
                                            cx = cx,
                                            rx = rx,
                                            yTop = yTopCenter,
                                            yBot = yBotCenter,
                                            compact = compact,
                                            alpha = peelAlpha,
                                            primary = primary,
                                            textCol = textCol,
                                            text2 = text2,
                                            text3 = text3,
                                            hairline = hairline,
                                        )
                                    }
                                }

                                                                drawRect(
                                    brush = studioShade,
                                    topLeft = Offset(cx - rx, yTopEdge - 2f),
                                    size = Size(rx * 2f, (yBotCenter - yTopEdge) + 4f),
                                )
                            }
                        }

                                                val depressPx = nozzleDepress.value * (if (compact) 1.1.dp.toPx() else 2.2.dp.toPx())
                        val cutY = h * CanGeom.NozzleCutoffY
                        if (depressPx > 0.05f) {
                            clipRect(left = 0f, top = cutY, right = w, bottom = h) {
                                drawImage(image = loaded.detail, dstSize = dstSize)
                            }
                            clipRect(left = 0f, top = 0f, right = w, bottom = cutY + depressPx) {
                                withTransform({ translate(top = depressPx) }) {
                                    drawImage(image = loaded.detail, dstSize = dstSize)
                                }
                            }
                        } else {
                            drawImage(image = loaded.detail, dstSize = dstSize)
                        }

                                                val capP = capProgress.value
                        if (capP > 0.01f) {
                            val capDrop = (1f - capP) * (-22.dp.toPx())
                            withTransform({ translate(top = capDrop) }) {
                                drawImage(
                                    image = loaded.capBody,
                                    dstSize = dstSize,
                                    alpha = capP.coerceIn(0f, 1f),
                                    colorFilter = bodyTint,
                                )
                                drawImage(
                                    image = loaded.capDetail,
                                    dstSize = dstSize,
                                    alpha = capP.coerceIn(0f, 1f),
                                )
                            }
                        }

                                                val nozzleOrigin = Offset(w * CanGeom.NozzleX, h * CanGeom.NozzleY + depressPx)
                        if (hoverSprayAlpha > 0.01f) {
                            val reach = if (compact) 16.dp.toPx() else 34.dp.toPx()
                            HoverOverspray.forEach { sp ->
                                val dist = sp.speed * reach * hoverSprayAlpha
                                val px = nozzleOrigin.x + cos(sp.angleRad) * dist
                                val py = nozzleOrigin.y + sin(sp.angleRad) * dist
                                drawCircle(
                                    color = primary.copy(alpha = sp.alpha * hoverSprayAlpha),
                                    radius = sp.radiusDp.dp.toPx(),
                                    center = Offset(px, py),
                                )
                            }
                        }
                        if (puffActive) {
                            val p = puffProgress.value
                            val maxReach = if (compact) 54.dp.toPx() else 128.dp.toPx()
                            PuffSpecks.forEach { sp ->
                                val localT = ((p - sp.delayFrac) / (1f - sp.delayFrac)).coerceIn(0f, 1f)
                                if (localT <= 0f) return@forEach
                                val dragT = 1f - (1f - localT) * (1f - localT) * (1f - localT)
                                val dist = sp.speed * maxReach * dragT
                                val fade = (1f - localT).coerceIn(0f, 1f)
                                val px = nozzleOrigin.x + cos(sp.angleRad) * dist
                                val py = nozzleOrigin.y + sin(sp.angleRad) * dist
                                drawCircle(
                                    color = primary.copy(alpha = sp.alpha * fade),
                                    radius = (sp.radiusDp * (0.75f + 0.45f * dragT)).dp.toPx(),
                                    center = Offset(px, py),
                                )
                            }
                        }
                    }
                },
        )
    }
}

private fun cylinderBandPath(
    cx: Float,
    rx: Float,
    yTopEdge: Float,
    yTopCenter: Float,
    yBotEdge: Float,
    yBotCenter: Float,
): Path {
    val steps = 20
    val sagTop = yTopCenter - yTopEdge
    val sagBot = yBotCenter - yBotEdge
    return Path().apply {
        for (i in 0..steps) {
            val f = i.toFloat() / steps
            val nx = -1f + 2f * f
            val x = cx + nx * rx
            val cz = kotlin.math.sqrt((1f - nx * nx).coerceAtLeast(0f))
            val y = yTopEdge + sagTop * cz
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        for (i in steps downTo 0) {
            val f = i.toFloat() / steps
            val nx = -1f + 2f * f
            val x = cx + nx * rx
            val cz = kotlin.math.sqrt((1f - nx * nx).coerceAtLeast(0f))
            val y = yBotEdge + sagBot * cz
            lineTo(x, y)
        }
        close()
    }
}

private fun arcEdgePath(
    cx: Float,
    rx: Float,
    yEdge: Float,
    yCenter: Float,
): Path {
    val steps = 16
    val sag = yCenter - yEdge
    return Path().apply {
        for (i in 0..steps) {
            val f = i.toFloat() / steps
            val nx = -1f + 2f * f
            val x = cx + nx * rx
            val cz = kotlin.math.sqrt((1f - nx * nx).coerceAtLeast(0f))
            val y = yEdge + sag * cz
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
    }
}

private class MeasuredCanLabel(
    val codec: androidx.compose.ui.text.TextLayoutResult,
    val rate: androidx.compose.ui.text.TextLayoutResult?,
    val bitrate: androidx.compose.ui.text.TextLayoutResult?,
    val verdict: androidx.compose.ui.text.TextLayoutResult,
    val brand: androidx.compose.ui.text.TextLayoutResult?,
)

private fun measureCanLabel(
    label: CanLabelData,
    compact: Boolean,
    maxTextW: Int,
    measurer: TextMeasurer,
    codecStyle: TextStyle,
    metaStyle: TextStyle,
    verdictStyle: TextStyle,
    brandStyle: TextStyle,
): MeasuredCanLabel {
    val constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxTextW)
    val codecLayout = measurer.measure(label.codec, codecStyle, maxLines = 1, overflow = TextOverflow.Clip, constraints = constraints)
    val verdictLayout = measurer.measure(label.verdictWord, verdictStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = constraints)
    if (compact) {
        return MeasuredCanLabel(codecLayout, null, null, verdictLayout, null)
    }
    return MeasuredCanLabel(
        codec = codecLayout,
        rate = measurer.measure(label.rateLine, metaStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = constraints),
        bitrate = measurer.measure(label.bitrateLine, metaStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = constraints),
        verdict = verdictLayout,
        brand = measurer.measure("valen", brandStyle, maxLines = 1, constraints = constraints),
    )
}

private fun DrawScope.drawMeasuredCanLabel(
    measured: MeasuredCanLabel,
    cx: Float,
    rx: Float,
    yTop: Float,
    yBot: Float,
    compact: Boolean,
    alpha: Float,
    primary: Color,
    textCol: Color,
    text2: Color,
    text3: Color,
    hairline: Color,
) {
    if (alpha <= 0.01f) return
    val lh = (yBot - yTop).coerceAtLeast(1f)
    val leftX = cx - rx * 0.78f

        val swatchW = rx * 0.34f
    val swatchH = (lh * 0.055f).coerceAtLeast(2.dp.toPx())
    drawRoundRect(
        color = primary.copy(alpha = alpha),
        topLeft = Offset(leftX, yTop + lh * 0.09f),
        size = Size(swatchW, swatchH),
        cornerRadius = CornerRadius(swatchH * 0.5f, swatchH * 0.5f),
    )

        drawText(
        textLayoutResult = measured.codec,
        color = textCol.copy(alpha = 0.96f * alpha),
        topLeft = Offset(leftX, yTop + lh * 0.20f),
    )

    if (!compact) {
        measured.rate?.let {
            drawText(
                textLayoutResult = it,
                color = text2.copy(alpha = 0.85f * alpha),
                topLeft = Offset(leftX, yTop + lh * 0.43f),
            )
        }
        measured.bitrate?.let {
            drawText(
                textLayoutResult = it,
                color = text2.copy(alpha = 0.68f * alpha),
                topLeft = Offset(leftX, yTop + lh * 0.545f),
            )
        }

                val ruleY = yTop + lh * 0.68f
        drawLine(
            color = hairline.copy(alpha = 0.24f * alpha),
            start = Offset(leftX, ruleY),
            end = Offset(cx + rx * 0.72f, ruleY),
            strokeWidth = 0.75.dp.toPx(),
        )

        drawText(
            textLayoutResult = measured.verdict,
            color = primary.copy(alpha = 0.94f * alpha),
            topLeft = Offset(leftX, yTop + lh * 0.725f),
        )

        measured.brand?.let {
            drawText(
                textLayoutResult = it,
                color = text3.copy(alpha = 0.55f * alpha),
                topLeft = Offset(leftX, yTop + lh * 0.86f),
            )
        }
    } else {
        drawText(
            textLayoutResult = measured.verdict,
            color = primary.copy(alpha = 0.92f * alpha),
            topLeft = Offset(leftX, yTop + lh * 0.62f),
        )
    }
}

/**
 * Interactive showcase version of [SprayCan] used by the Beta 6 What's New sheet. Reuses the exact
 * raymarched 3D can layers, curved cylindrical paper label geometry, studio shading, and paint
 * specks without requiring a live [SignalPathSnapshot] or opening the stage Signal Path host.
 */
@Composable
internal fun DemoSprayCan(
    codec: String = "FLAC",
    rateLine: String = "96 kHz · 24b",
    bitrateLine: String = "lossless",
    verdictWord: String = "Bit-perfect",
    shakeAngle: () -> Float,
    nozzleDepress: () -> Float,
    puffProgress: () -> Float,
    puffActive: () -> Boolean,
    compact: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val resEnv = rememberResourceEnvironment()
    val measurer = rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current

    var images by remember { mutableStateOf(CanImageCache.cached) }
    LaunchedEffect(Unit) {
        if (images == null) {
            images = withContext(Dispatchers.Default) {
                CanImageCache.cached ?: CanImages(
                    body = getDrawableResourceBytes(resEnv, Res.drawable.can_body).decodeToImageBitmap(),
                    detail = getDrawableResourceBytes(resEnv, Res.drawable.can_detail).decodeToImageBitmap(),
                    capBody = getDrawableResourceBytes(resEnv, Res.drawable.can_cap_body).decodeToImageBitmap(),
                    capDetail = getDrawableResourceBytes(resEnv, Res.drawable.can_cap_detail).decodeToImageBitmap(),
                    shadow = getDrawableResourceBytes(resEnv, Res.drawable.can_shadow).decodeToImageBitmap(),
                ).also { CanImageCache.cached = it }
            }
        }
    }

    val source = rememberInteraction()
    val hovered = if (compact) false else source.collectIsHoveredAsState().value
    val pressed by source.collectIsPressedAsState()
    val hoverLean = animateFloatAsState(if (hovered && !reduced) 4f else 0f, Motion.lean(), label = "demoCanLean")
    val hoverTurn = animateFloatAsState(if (hovered && !reduced) 1f else 0f, Motion.lean(), label = "demoCanTurn")
    val hoverSpray = animateFloatAsState(if (hovered && !reduced) 1f else 0f, Motion.standard(), label = "demoCanSpray")
    val pressScale = animateFloatAsState(if (pressed) Motion.PressedScale else 1f, Motion.squish(), label = "demoCanPress")

    val canW: Dp = if (compact) 84.dp else 108.dp
    val canH: Dp = if (compact) 164.dp else 210.dp
    val primary = ValenColors.Primary
    val surface = ValenColors.Surface
    val textCol = ValenColors.Text
    val text2 = ValenColors.Text2
    val text3 = ValenColors.Text3
    val hairline = ValenColors.Hairline

    val codecStyle = MaterialTheme.typography.titleLarge.copy(
        fontSize = if (compact) 12.sp else 16.sp,
        lineHeight = if (compact) 13.sp else 17.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.03).sp,
    )
    val metaStyle = MaterialTheme.typography.bodySmall.copy(
        fontSize = if (compact) 5.8.sp else 8.2.sp,
        lineHeight = if (compact) 6.8.sp else 9.5.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
    )
    val verdictStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = if (compact) 6.2.sp else 8.4.sp,
        lineHeight = if (compact) 7.2.sp else 9.6.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val brandStyle = MaterialTheme.typography.titleSmall.copy(
        fontSize = if (compact) 5.4.sp else 7.2.sp,
        lineHeight = if (compact) 6.2.sp else 8.sp,
    )

    val label = remember(codec, rateLine, bitrateLine, verdictWord) {
        CanLabelData(codec, rateLine, bitrateLine, verdictWord, "$codec|$rateLine|$bitrateLine|$verdictWord")
    }
    val maxLabelW = remember(canW, density) {
        with(density) { (canW.toPx() * CanGeom.RadiusX * 1.56f).roundToInt().coerceAtLeast(10) }
    }
    val measured = remember(label.key, maxLabelW, codecStyle, metaStyle, verdictStyle, brandStyle) {
        measureCanLabel(label, compact = false, maxTextW = maxLabelW, measurer = measurer, codecStyle = codecStyle, metaStyle = metaStyle, verdictStyle = verdictStyle, brandStyle = brandStyle)
    }

    val loaded = images
    val bodyTint = remember(primary) { ColorFilter.tint(primary, BlendMode.Modulate) }

    Box(
        modifier = modifier
            .size(canW, canH)
            .hoverable(source)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onTap,
            )
            .semantics {
                role = Role.Button
                contentDescription = "Spray can preview. Tap to replay spray and signal path unroll"
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = pressScale.value
                    scaleX = s
                    scaleY = s
                    rotationZ = shakeAngle() + hoverLean.value
                    transformOrigin = TransformOrigin(0.5f, 0.88f)
                }
                .drawWithCache {
                    val w = size.width
                    val h = size.height
                    val cx = w * CanGeom.CenterX
                    val rx = w * CanGeom.RadiusX
                    val yTopCenter = h * CanGeom.LabelTop
                    val yBotCenter = h * CanGeom.LabelBottom
                    val yTopEdge = h * CanGeom.LabelTopEdge
                    val yBotEdge = h * CanGeom.LabelBottomEdge
                    val labelPath = cylinderBandPath(cx, rx, yTopEdge, yTopCenter, yBotEdge, yBotCenter)
                    val topEdgePath = arcEdgePath(cx, rx, yTopEdge + 1f, yTopCenter + 1f)
                    val botEdgePath = arcEdgePath(cx, rx, yBotEdge - 1f, yBotCenter - 1f)
                    val edgeStroke = androidx.compose.ui.graphics.drawscope.Stroke(0.9.dp.toPx())
                    val studioShade = Brush.horizontalGradient(
                        0.00f to Color.Black.copy(alpha = 0.56f),
                        0.14f to Color.Black.copy(alpha = 0.18f),
                        0.32f to Color.White.copy(alpha = 0.10f),
                        0.55f to Color.Transparent,
                        0.84f to Color.Black.copy(alpha = 0.24f),
                        1.00f to Color.Black.copy(alpha = 0.62f),
                        startX = cx - rx,
                        endX = cx + rx,
                    )
                    val dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1))

                    onDrawBehind {
                        if (loaded == null) return@onDrawBehind
                        drawImage(loaded.shadow, dstOffset = IntOffset(0, (h * 0.025f).roundToInt()), dstSize = dstSize)
                        drawImage(loaded.body, dstSize = dstSize, colorFilter = bodyTint)

                        clipPath(labelPath) {
                            drawRect(
                                color = surface.copy(alpha = 0.96f),
                                topLeft = Offset(cx - rx, yTopEdge - 2f),
                                size = Size(rx * 2f, (yBotCenter - yTopEdge) + 4f),
                            )
                            drawPath(topEdgePath, color = Color.White.copy(alpha = 0.14f), style = edgeStroke)
                            drawPath(botEdgePath, color = Color.White.copy(alpha = 0.10f), style = edgeStroke)

                            withTransform({ translate(left = hoverTurn.value * rx * 0.20f) }) {
                                drawMeasuredCanLabel(
                                    measured = measured,
                                    cx = cx,
                                    rx = rx,
                                    yTop = yTopCenter,
                                    yBot = yBotCenter,
                                    compact = false,
                                    alpha = 1f,
                                    primary = primary,
                                    textCol = textCol,
                                    text2 = text2,
                                    text3 = text3,
                                    hairline = hairline,
                                )
                            }

                            drawRect(
                                brush = studioShade,
                                topLeft = Offset(cx - rx, yTopEdge - 2f),
                                size = Size(rx * 2f, (yBotCenter - yTopEdge) + 4f),
                            )
                        }

                        val depressPx = nozzleDepress() * 2.4.dp.toPx()
                        val cutY = h * CanGeom.NozzleCutoffY
                        if (depressPx > 0.05f) {
                            clipRect(left = 0f, top = cutY, right = w, bottom = h) { drawImage(loaded.detail, dstSize = dstSize) }
                            clipRect(left = 0f, top = 0f, right = w, bottom = cutY + depressPx) {
                                withTransform({ translate(top = depressPx) }) { drawImage(loaded.detail, dstSize = dstSize) }
                            }
                        } else {
                            drawImage(loaded.detail, dstSize = dstSize)
                        }

                        val nozzleOrigin = Offset(w * CanGeom.NozzleX, h * CanGeom.NozzleY + depressPx)
                        val hs = hoverSpray.value
                        if (hs > 0.01f) {
                            val reach = 32.dp.toPx()
                            HoverOverspray.forEach { sp ->
                                val dist = sp.speed * reach * hs
                                drawCircle(
                                    color = primary.copy(alpha = sp.alpha * hs),
                                    radius = sp.radiusDp.dp.toPx(),
                                    center = Offset(nozzleOrigin.x + cos(sp.angleRad) * dist, nozzleOrigin.y + sin(sp.angleRad) * dist),
                                )
                            }
                        }
                        if (puffActive()) {
                            val p = puffProgress()
                            val maxReach = 136.dp.toPx()
                            PuffSpecks.forEach { sp ->
                                val localT = ((p - sp.delayFrac) / (1f - sp.delayFrac)).coerceIn(0f, 1f)
                                if (localT <= 0f) return@forEach
                                val dragT = 1f - (1f - localT) * (1f - localT) * (1f - localT)
                                val dist = sp.speed * maxReach * dragT
                                val fade = (1f - localT).coerceIn(0f, 1f)
                                drawCircle(
                                    color = primary.copy(alpha = sp.alpha * fade),
                                    radius = (sp.radiusDp * (0.75f + 0.45f * dragT)).dp.toPx(),
                                    center = Offset(nozzleOrigin.x + cos(sp.angleRad) * dist, nozzleOrigin.y + sin(sp.angleRad) * dist),
                                )
                            }
                        }
                    }
                },
        )
    }
}
