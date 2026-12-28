/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.valen.ui.theme.Glass
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalElementBlur
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.Radii
import app.valen.ui.theme.ValenColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * What liquid glass sees through: the pages, recorded once a frame into a layer that every glass
 * shape draws a piece of, blurred and bent at its rim. The chrome is never inside the source, so
 * glass can never see glass — the "never stacked" rule is structural, not a convention.
 *
 * The approach (record the content once, let each glass shape draw the part under itself) is the
 * one Mochy Music's `GlassKit` takes with Android render nodes; this is Valen's own, on Compose's
 * multiplatform graphics layers, so the same glass draws on the desktop. See NOTICE.
 */
@Stable
class Backdrop {
    internal var layer: GraphicsLayer? = null

    /** Where the recorded content sits in the window. */
    internal var origin by mutableStateOf(Offset.Zero)

    /** Bumped each time the content is recorded again, so the glass over it redraws too. */
    internal var frame by mutableIntStateOf(0)

    /** Active glass surfaces currently reading this backdrop. */
    internal var readers = 0
}

/** The backdrop the glass in this part of the tree sees through; null where there is none. */
val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** Records what this draws into [backdrop], and draws it as usual. */
@Composable
fun Modifier.backdropSource(backdrop: Backdrop): Modifier {
    if (!GlassBlur.supported) return this
    val surfaceEpoch = app.valen.ui.rememberSurfaceEpoch()
    val layer = androidx.compose.runtime.key(surfaceEpoch) { rememberGraphicsLayer() }
    DisposableEffect(backdrop, layer) {
        backdrop.layer = layer
        Snapshot.withoutReadObservation { backdrop.frame++ }
        onDispose {
            if (backdrop.layer === layer) backdrop.layer = null
        }
    }
    return this
        .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithContent {
            if (backdrop.readers <= 0 || layer.isReleased || size.width <= 0f || size.height <= 0f) {
                drawContent()
                return@drawWithContent
            }
            try {
                if (backdrop.layer !== layer) backdrop.layer = layer
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
                // Written without being read here, or the source would invalidate itself forever.
                Snapshot.withoutReadObservation { backdrop.frame++ }
            } catch (_: Throwable) {
                // Never leave the screen black if Android HWUI discarded the layer mid-transition.
                drawContent()
            }
        }
}

/**
 * A piece of floating chrome in liquid glass: the page behind it blurred, a little more vivid,
 * bent at the rim like the edge of a lens, and veiled just enough for white text. Light catches
 * the rim from the top and, on a desktop, wherever the pointer rests. With [sweepKey] a band of
 * light crosses the glass once each time the key changes (the player uses the song).
 *
 * [corner] is the rounding the rim's refraction follows; null for a pill (half the height).
 * Where the platform cannot blur, the glass falls back to the near-opaque [ValenColors.GlassFill].
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = Radii.pillShape,
    corner: Dp? = null,
    tint: Color? = null,
    sweepKey: Any? = null,
    orbit: Boolean = false,
    /** A change of it makes the glass gulp (without the band of light): something dropped in. */
    gulpKey: Any? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val backdrop = LocalBackdrop.current
    val reduced = LocalReducedMotion.current
    val compact = LocalChrome.current.compact
    val mobile = compact || app.valen.ui.isAndroid
    val elementBlur = LocalElementBlur.current
    // Under Battery Saver, animations off, or Element Blur disabled, glass uses its solid fill:
    // a live blur is the dearest thing a mid-range phone draws here.
    val clear = backdrop != null && GlassBlur.supported && !reduced && elementBlur
    var position by remember { mutableStateOf(Offset.Zero) }
    var hovered by remember { mutableStateOf(false) }
    val lastPointer = remember { arrayOf(Offset.Zero) }
    val glintState = if (mobile || reduced) {
        null
    } else {
        animateFloatAsState(
            targetValue = if (hovered) 1f else 0f,
            animationSpec = Motion.standard(),
            label = "glassGlint",
        )
    }

    val sweep = remember { Animatable(1f) }
    val gulp = remember { Animatable(0f) }
    var sweepSeen by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(sweepKey) {
        val first = sweepSeen == null
        sweepSeen = sweepKey ?: Unit
        if (first || sweepKey == null || reduced) return@LaunchedEffect
        // A new song: the glass swallows it (a jelly squash that rings out) as light crosses it.
        launch {
            gulp.snapTo(1f)
            gulp.animateTo(0f, Motion.jelly())
        }
        sweep.snapTo(0f)
        sweep.animateTo(1f, tween(Motion.SweepMs, easing = Motion.Standard))
    }
    var gulpSeen by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(gulpKey) {
        val first = gulpSeen == null
        gulpSeen = gulpKey ?: Unit
        if (first || gulpKey == null || reduced) return@LaunchedEffect
        gulp.snapTo(0.75f)
        gulp.animateTo(0f, Motion.jelly())
    }
    // The light goes round [OrbitLaps] times when a song starts (or playing resumes), then rests:
    // following the screen's own frames for those laps only, drawn in its own layer (below). It used to run as an infinite
    // transition for the whole song, a frame at the screen's full rate on every screen with a
    // player, each one redrawing this surface over its blurred backdrop — most of what a phone
    // spent drawing while music played.
    val turn = remember { mutableFloatStateOf(0f) }
    var circling by remember { mutableStateOf(false) }
    val wallVisible = app.valen.ui.LocalWallVisible.current
    LaunchedEffect(orbit && !reduced && wallVisible, sweepKey) {
        circling = orbit && !reduced && wallVisible
        if (!circling) return@LaunchedEffect
        val laps = if (mobile) 1 else OrbitLaps
        if (mobile) {
            // On Android (phones & tablets), step the soft rim light at ~30 Hz for one lap instead
            // of hammering 90-144 Hz frames for 13 seconds on every song start.
            val totalMs = laps * Motion.OrbitMs.toLong()
            var elapsed = 0L
            while (elapsed < totalMs) {
                delay(33L)
                elapsed += 33L
                turn.floatValue = (turn.floatValue + 33f / Motion.OrbitMs) % 1f
            }
        } else {
            // At the screen's own rate (smooth at 120 Hz) for the laps only, then no frames at all.
            val lapsNanos = laps * Motion.OrbitMs * 1_000_000L
            var start = -1L
            var last = -1L
            while (true) {
                val done = withFrameNanos { now ->
                    if (start < 0L) { start = now; last = now }
                    turn.floatValue = (turn.floatValue + (now - last) / (Motion.OrbitMs * 1_000_000f)) % 1f
                    last = now
                    now - start >= lapsNanos
                }
                if (done) break
            }
        }
        circling = false
    }
    val orbitStrengthState = animateFloatAsState(if (circling) 1f else 0f, Motion.tint(), label = "orbitStrength")

    val veil = if (tint == null || tint.alpha <= 0f) {
        ValenColors.GlassVeil
    } else {
        tint.copy(alpha = tint.alpha * 0.5f).compositeOver(ValenColors.GlassVeil)
    }
    val solid = if (tint == null || tint.alpha <= 0f) {
        ValenColors.GlassFill
    } else {
        tint.copy(alpha = tint.alpha * 0.62f).compositeOver(ValenColors.GlassFill)
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                val g = gulp.value
                scaleX = 1f + 0.03f * g
                scaleY = 1f - 0.1f * g
            }
            .onGloballyPositioned { position = it.positionInRoot() }
            .then(
                if (mobile || reduced) {
                    Modifier
                } else {
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull() ?: continue
                                if (change.type != PointerType.Mouse) continue
                                if (event.type == PointerEventType.Exit) {
                                    hovered = false
                                } else {
                                    hovered = true
                                    lastPointer[0] = change.position
                                }
                            }
                        }
                    }
                },
            )
            .clip(shape)
            .then(if (clear) Modifier else Modifier.background(solid)),
    ) {
        if (clear) {
            GlassBackdrop(
                backdrop = backdrop,
                position = { position },
                corner = corner,
                veil = veil,
            )
        }
        content()
        // The light sits in its own layer: a frame of the sweep, the pointer's glint or the orbit
        // redraws only this, never the blurred page behind it or the content under it. Drawn in
        // the Box's own pass it re-ran the whole blur at the display's rate for the sweep's 1.2 s.
        Spacer(
            Modifier
                .matchParentSize()
                .graphicsLayer()
                .drawWithCache {
                    val outline = shape.createOutline(size, layoutDirection, this)
                    val measure = if (orbit) {
                        PathMeasure().apply { setPath(Path().apply { addOutline(outline) }, true) }
                    } else null
                    val h = size.height.coerceAtLeast(1f)
                    val reach = (64.dp.toPx() / h).coerceIn(0.08f, 0.5f)
                    val rim = Brush.verticalGradient(
                        0f to ValenColors.GlassSpecular,
                        reach to Color.Transparent,
                        1f - reach to Color.Transparent,
                        1f to ValenColors.GlassSpecular.copy(alpha = 0.32f),
                    )
                    val sheenDepth = minOf(h * 0.55f, 120.dp.toPx()).coerceAtLeast(1f)
                    val sheen = Brush.verticalGradient(
                        0f to ValenColors.GlassSheen,
                        1f to Color.Transparent,
                        startY = 0f,
                        endY = sheenDepth,
                    )
                    onDrawBehind {
                        val g = glintState?.value ?: 0f
                        val o = orbitStrengthState.value
                        drawGlassLight(
                            outline,
                            glint = if (g > 0f) lastPointer[0] else null,
                            glintStrength = g,
                            sweep = sweep.value,
                            cachedRim = rim,
                            cachedSheen = sheen,
                        )
                        if (o > 0f && measure != null) drawOrbit(outline, measure, turn.floatValue, o)
                    }
                },
        )
    }
}


/**
 * A self-contained piece of liquid glass for cards living inside a screen's `backdropSource`
 * (like the Home hero). Instead of reading `LocalBackdrop` — which would see the card itself —
 * it blurs and refracts its own [backdropContent] (for example zoomed artwork and a soft wash)
 * through the same [GlassBlur] + [LensShader] chain and [drawGlassLight] rim, sheen, pointer
 * glint, and song-change sweep used by the floating chrome.
 *
 * Where the platform cannot blur (Android < 12, software Skia, Element Blur off, or reduced
 * motion), it renders [fallback] behind [veil] and keeps the quiet hairline and specular rim.
 */
@Composable
fun GlassBackdropCard(
    modifier: Modifier = Modifier,
    shape: Shape = Radii.cardShape,
    corner: Dp = Radii.card * 0.62f,
    blur: Dp = Glass.blur,
    veil: Color = ValenColors.GlassVeil,
    sweepKey: Any? = null,
    onHoverChanged: ((Boolean) -> Unit)? = null,
    fallback: @Composable BoxScope.() -> Unit = {},
    backdropContent: @Composable BoxScope.() -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val compact = LocalChrome.current.compact
    val mobile = compact || app.valen.ui.isAndroid
    val elementBlur = LocalElementBlur.current
    // On Android, GlassBackdropCard lives inside Wall's backdropSource; running a nested
    // RenderEffect blur inside a full-screen GraphicsLayer doubles Mali GPU fillrate and stalls
    // scrolling. Use the smooth tonal fallback behind the frosted veil + specular rim instead.
    val clear = GlassBlur.supported && !reduced && elementBlur && !app.valen.ui.isAndroid
    val density = LocalDensity.current

    var hovered by remember { mutableStateOf(false) }
    val pointerPos = remember { mutableStateOf(Offset.Zero) }
    val onHoverRef = rememberUpdatedState(onHoverChanged)
    DisposableEffect(Unit) {
        onDispose {
            if (hovered) {
                hovered = false
                onHoverRef.value?.invoke(false)
            }
        }
    }
    val glintState = if (mobile || reduced) {
        null
    } else {
        animateFloatAsState(
            targetValue = if (hovered) 1f else 0f,
            animationSpec = Motion.standard(),
            label = "glassCardGlint",
        )
    }

    val sweep = remember { Animatable(1f) }
    var sweepSeen by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(sweepKey) {
        val first = sweepSeen == null
        sweepSeen = sweepKey ?: Unit
        if (first || sweepKey == null || reduced) return@LaunchedEffect
        sweep.snapTo(0f)
        sweep.animateTo(1f, tween(Motion.SweepMs, easing = Motion.Standard))
    }

    val blurPx = with(density) { blur.toPx() }
    val bendPx = with(density) { Glass.refraction.toPx() }
    val depthPx = with(density) { Glass.rimDepth.toPx() }
    val cornerPx = with(density) { corner.toPx() }
    val bleed = (blurPx * 1.25f + bendPx).roundToInt()
    val downscale = GlassBlur.downscale.coerceAtLeast(1f)
    val surfaceEpoch = app.valen.ui.rememberSurfaceEpoch()
    val cache = remember(surfaceEpoch) { EffectCache() }

    Box(
        modifier = modifier
            .then(
                if (mobile && onHoverChanged == null) {
                    Modifier
                } else if (app.valen.ui.isAndroid) {
                    Modifier
                } else {
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull() ?: continue
                                if (change.type != PointerType.Mouse) continue
                                val inside = change.position.x in 0f..size.width.toFloat() &&
                                    change.position.y in 0f..size.height.toFloat()
                                when (event.type) {
                                    PointerEventType.Exit -> {
                                        if (hovered) {
                                            hovered = false
                                            onHoverRef.value?.invoke(false)
                                        }
                                    }
                                    PointerEventType.Scroll -> {
                                        if (inside) {
                                            pointerPos.value = change.position
                                            if (!hovered) {
                                                hovered = true
                                                onHoverRef.value?.invoke(true)
                                            }
                                        } else if (hovered) {
                                            hovered = false
                                            onHoverRef.value?.invoke(false)
                                        }
                                    }
                                    PointerEventType.Enter,
                                    PointerEventType.Move,
                                    PointerEventType.Press,
                                    PointerEventType.Release,
                                    -> {
                                        if (inside) {
                                            pointerPos.value = change.position
                                            if (!hovered) {
                                                hovered = true
                                                onHoverRef.value?.invoke(true)
                                            }
                                        } else if (hovered && event.type == PointerEventType.Move) {
                                            hovered = false
                                            onHoverRef.value?.invoke(false)
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                        }
                    }
                },
            )
            .clip(shape)
            .background(ValenColors.GlassFill),
    ) {
        if (clear) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .layout { measurable, constraints ->
                        val fullW = constraints.maxWidth + bleed * 2
                        val fullH = constraints.maxHeight + bleed * 2
                        val scaledW = (fullW / downscale).roundToInt().coerceAtLeast(1)
                        val scaledH = (fullH / downscale).roundToInt().coerceAtLeast(1)
                        val placeable = measurable.measure(Constraints.fixed(scaledW, scaledH))
                        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-bleed, -bleed) }
                    }
                    .graphicsLayer {
                        scaleX = downscale
                        scaleY = downscale
                        transformOrigin = TransformOrigin(0f, 0f)
                        val innerW = (size.width * downscale) - bleed * 2f
                        val innerH = (size.height * downscale) - bleed * 2f
                        val radius = cornerPx.coerceAtMost(minOf(innerW, innerH) / 2f)
                        renderEffect = cache.get(
                            size = size,
                            inset = bleed / downscale,
                            radius = radius / downscale,
                            blur = blurPx / downscale,
                            depth = depthPx / downscale,
                            bend = bendPx / downscale,
                        )
                    },
                content = backdropContent,
            )
        } else {
            Box(Modifier.matchParentSize(), content = fallback)
        }
        Spacer(Modifier.matchParentSize().drawBehind { drawRect(veil) })
        content()
        Spacer(
            Modifier
                .matchParentSize()
                .graphicsLayer()
                .drawWithCache {
                    val outline = shape.createOutline(size, layoutDirection, this)
                    val h = size.height.coerceAtLeast(1f)
                    val reach = (64.dp.toPx() / h).coerceIn(0.08f, 0.5f)
                    val rim = Brush.verticalGradient(
                        0f to ValenColors.GlassSpecular,
                        reach to Color.Transparent,
                        1f - reach to Color.Transparent,
                        1f to ValenColors.GlassSpecular.copy(alpha = 0.32f),
                    )
                    val sheenDepth = minOf(h * 0.55f, 120.dp.toPx()).coerceAtLeast(1f)
                    val sheen = Brush.verticalGradient(
                        0f to ValenColors.GlassSheen,
                        1f to Color.Transparent,
                        startY = 0f,
                        endY = sheenDepth,
                    )
                    onDrawBehind {
                        val g = glintState?.value ?: 0f
                        drawGlassLight(
                            outline,
                            glint = if (g > 0f) pointerPos.value else null,
                            glintStrength = g,
                            sweep = sweep.value,
                            cachedRim = rim,
                            cachedSheen = sheen,
                        )
                    }
                },
        )
    }
}

/** How many times the light goes round when a song starts before it rests. */
private const val OrbitLaps = 2

/** The blurred, bent page under one glass shape, laid out past the shape so the blur has room. */
@Composable
internal fun BoxScope.GlassBackdrop(
    backdrop: Backdrop,
    position: () -> Offset,
    corner: Dp?,
    veil: Color,
    refract: Boolean = true,
) {
    val density = LocalDensity.current
    val blur = with(density) { Glass.blur.toPx() }
    val bend = with(density) { Glass.refraction.toPx() }
    val depth = with(density) { Glass.rimDepth.toPx() }
    val cornerPx = corner?.let { with(density) { it.toPx() } }
    // The blur sigma is blur / 2f; 2.5σ (~1.25 * blur) plus bend covers the blur tail and rim refraction.
    val bleed = (blur * 1.25f + bend).roundToInt()
    val surfaceEpoch = app.valen.ui.rememberSurfaceEpoch()
    val cache = remember(surfaceEpoch) { EffectCache() }
    DisposableEffect(backdrop, surfaceEpoch) {
        backdrop.readers++
        Snapshot.withoutReadObservation { backdrop.frame++ }
        onDispose { backdrop.readers = (backdrop.readers - 1).coerceAtLeast(0) }
    }
    // The page is sampled at most every [Glass.backdropStep] while it moves: a pour or a scroll
    // redraws the wall every frame, and following each one re-blurred the whole backdrop behind
    // every piece of chrome at the display's full rate — the dearest thing a phone draws here.
    // Behind this blur a slower sample reads the same; the first change and the last always land.
    var seen by remember { mutableIntStateOf(backdrop.frame) }
    LaunchedEffect(backdrop) {
        var last = TimeSource.Monotonic.markNow() - Glass.backdropStep
        snapshotFlow { backdrop.frame }.collect {
            val wait = Glass.backdropStep - last.elapsedNow()
            if (wait > Duration.ZERO) delay(wait)
            val latest = backdrop.frame
            if (seen != latest) seen = latest
            last = TimeSource.Monotonic.markNow()
        }
    }
    val downscale = GlassBlur.downscale.coerceAtLeast(1f)
    Spacer(
        Modifier
            .matchParentSize()
            .layout { measurable, constraints ->
                val fullW = constraints.maxWidth + bleed * 2
                val fullH = constraints.maxHeight + bleed * 2
                val scaledW = (fullW / downscale).roundToInt().coerceAtLeast(1)
                val scaledH = (fullH / downscale).roundToInt().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(scaledW, scaledH))
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-bleed, -bleed) }
            }
            .graphicsLayer {
                scaleX = downscale
                scaleY = downscale
                transformOrigin = TransformOrigin(0f, 0f)
                val innerW = (size.width * downscale) - bleed * 2f
                val innerH = (size.height * downscale) - bleed * 2f
                val radius = (cornerPx ?: (innerH / 2f)).coerceAtMost(minOf(innerW, innerH) / 2f)
                renderEffect = cache.get(
                    size = size,
                    inset = bleed / downscale,
                    radius = radius / downscale,
                    blur = blur / downscale,
                    depth = if (refract) depth / downscale else 0f,
                    bend = if (refract) bend / downscale else 0f,
                )
            }
            .drawBehind {
                val layer = backdrop.layer ?: return@drawBehind
                if (layer.isReleased || size.width <= 0f || size.height <= 0f) return@drawBehind
                @Suppress("UNUSED_VARIABLE")
                val frame = seen
                val shift = backdrop.origin - (position() - Offset(bleed.toFloat(), bleed.toFloat()))
                runCatching {
                    clipRect(0f, 0f, size.width, size.height) {
                        scale(1f / downscale, 1f / downscale, Offset.Zero) {
                            translate(shift.x, shift.y) { drawLayer(layer) }
                        }
                    }
                }
            },
    )
    // The veil is a flat colour over the blurred page, drawn plain: through the lens it cost an
    // offscreen pass per frame (a saveLayer for the vibrancy) that the effect chain now carries.
    // A caller combining multiple blur strips inside one clipped shape can pass Color.Transparent
    // and draw a single unified veil over all of them.
    if (veil != Color.Transparent) {
        Spacer(Modifier.matchParentSize().drawBehind { drawRect(veil) })
    }
}

/** The last glass effect, kept while the shape's size and rounding stay the same. */
private class EffectCache {
    private val lens = GlassBlur.effect()
    private var lastW = Float.NaN
    private var lastH = Float.NaN
    private var lastInset = Float.NaN
    private var lastRadius = Float.NaN
    private var lastBlur = Float.NaN
    private var lastDepth = Float.NaN
    private var lastBend = Float.NaN
    private var effect: RenderEffect? = null

    fun get(size: Size, inset: Float, radius: Float, blur: Float, depth: Float, bend: Float): RenderEffect? {
        if (size.width != lastW || size.height != lastH || inset != lastInset ||
            radius != lastRadius || blur != lastBlur || depth != lastDepth || bend != lastBend
        ) {
            lastW = size.width
            lastH = size.height
            lastInset = inset
            lastRadius = radius
            lastBlur = blur
            lastDepth = depth
            lastBend = bend
            effect = lens?.apply(
                width = size.width,
                height = size.height,
                inset = inset,
                corner = radius,
                blur = blur,
                depth = depth,
                bend = bend,
                dispersion = Glass.dispersion,
                vibrancy = Glass.vibrancy,
            )
        }
        return effect
    }
}

/**
 * Light on glass: the hairline, a highlight along the rim that is brightest at the top (and a
 * faint one at the bottom, where light inside the glass comes back out), a soft sheen across the
 * top, the pointer's glint and the sweep of a new song.
 */
internal fun DrawScope.drawGlassLight(
    outline: Outline,
    glint: Offset? = null,
    glintStrength: Float = 0f,
    sweep: Float = 1f,
    cachedRim: Brush? = null,
    cachedSheen: Brush? = null,
) {
    val hair = 1.dp.toPx()
    drawOutline(outline, ValenColors.GlassEdge, style = Stroke(hair * 2f))

    val h = size.height.coerceAtLeast(1f)
    val rim = cachedRim ?: run {
        val reach = (64.dp.toPx() / h).coerceIn(0.08f, 0.5f)
        Brush.verticalGradient(
            0f to ValenColors.GlassSpecular,
            reach to Color.Transparent,
            1f - reach to Color.Transparent,
            1f to ValenColors.GlassSpecular.copy(alpha = 0.32f),
        )
    }
    drawOutline(outline, rim, style = Stroke(hair * 2.4f))

    val sheen = cachedSheen ?: run {
        val sheenDepth = minOf(h * 0.55f, 120.dp.toPx()).coerceAtLeast(1f)
        Brush.verticalGradient(
            0f to ValenColors.GlassSheen,
            1f to Color.Transparent,
            startY = 0f,
            endY = sheenDepth,
        )
    }
    drawRect(sheen)

    if (glint != null && glintStrength > 0f) {
        val radius = Glass.glintReach.toPx()
        val light = Brush.radialGradient(
            0f to ValenColors.GlassSpecular.copy(alpha = glintStrength),
            1f to Color.Transparent,
            center = glint,
            radius = radius,
        )
        drawOutline(outline, light, style = Stroke(hair * 3f))
        drawRect(
            Brush.radialGradient(
                0f to ValenColors.GlassSheen.copy(alpha = ValenColors.GlassSheen.alpha * glintStrength),
                1f to Color.Transparent,
                center = glint,
                radius = radius * 0.8f,
            ),
        )
    }

    if (sweep < 1f) {
        val band = max(size.width * 0.22f, 120.dp.toPx())
        val x = -band + (size.width + band * 2f) * sweep
        val fade = if (sweep < 0.15f) sweep / 0.15f else if (sweep > 0.85f) (1f - sweep) / 0.15f else 1f
        val light = Brush.linearGradient(
            0f to Color.Transparent,
            0.5f to ValenColors.GlassSheen.copy(alpha = 0.16f * fade),
            1f to Color.Transparent,
            start = Offset(x - band, 0f),
            end = Offset(x + band * 0.6f, size.height),
        )
        drawRect(light)
        val edge = Brush.linearGradient(
            0f to Color.Transparent,
            0.5f to ValenColors.GlassSpecular.copy(alpha = 0.9f * fade),
            1f to Color.Transparent,
            start = Offset(x - band * 0.5f, 0f),
            end = Offset(x + band * 0.5f, 0f),
        )
        drawOutline(outline, edge, style = Stroke(hair * 2.4f))
    }
}

/**
 * A point of light travelling round the rim, the way light runs round the edge of a glass that
 * is turned slowly in the hand: two of them, half a turn apart, the second fainter.
 */
private fun DrawScope.drawOrbit(outline: Outline, measure: PathMeasure, phase: Float, strength: Float) {
    val length = measure.length
    if (length <= 0f) return
    val reach = minOf(size.height * 1.6f, 140.dp.toPx()).coerceAtLeast(1f)
    val strokeWidth = 1.dp.toPx() * 3f
    drawOrbitPoint(outline, measure, length, reach, strokeWidth, phase, strength, 0f, 1f)
    drawOrbitPoint(outline, measure, length, reach, strokeWidth, phase, strength, 0.5f, 0.45f)
}

private fun DrawScope.drawOrbitPoint(
    outline: Outline,
    measure: PathMeasure,
    length: Float,
    reach: Float,
    strokeWidth: Float,
    phase: Float,
    strength: Float,
    offset: Float,
    power: Float,
) {
    val at = measure.getPosition(((phase + offset) % 1f) * length)
    val light = Brush.radialGradient(
        0f to ValenColors.GlassSpecular.copy(alpha = strength * power),
        0.5f to ValenColors.GlassSpecular.copy(alpha = 0.25f * strength * power),
        1f to Color.Transparent,
        center = at,
        radius = reach,
    )
    drawOutline(outline, light, style = Stroke(strokeWidth))
}

/**
 * The droplet that marks where you are inside a glass panel: a smaller, brighter lens with its
 * own rim light, curved dome sheen, internal caustic return, and directional meniscus glow.
 * [stretch] draws it out along its path; [pinch] curves its side walls inward like surface tension;
 * [bulge] gives a volume-preserving settle squash when landing; [leadBias] (-1..1) gathers liquid
 * light toward the leading end; and [glint] highlights the rim under the pointer.
 */
internal fun DrawScope.drawDroplet(
    rect: Rect,
    stretch: Float = 0f,
    vertical: Boolean = true,
    alpha: Float = 1f,
    pinch: Float = 0f,
    bulge: Float = 0f,
    leadBias: Float = 0f,
    glint: Offset? = null,
    lift: Float = 0f,
) {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    if (clampedAlpha <= 0f || rect.width <= 0f || rect.height <= 0f) return
    val grow = 1f + stretch
    val thin = 1f - stretch * 0.22f
    val swellPx = 3.dp.toPx() * lift.coerceIn(0f, 1f)
    var w = (if (vertical) rect.width * thin else rect.width * grow) + swellPx
    var h = (if (vertical) rect.height * grow else rect.height * thin) + swellPx
    if (bulge != 0f) {
        if (vertical) {
            w *= (1f + Motion.DropletBulgeX * bulge)
            h *= (1f - Motion.DropletBulgeY * bulge)
        } else {
            w *= (1f - Motion.DropletBulgeY * bulge)
            h *= (1f + Motion.DropletBulgeX * bulge)
        }
    }
    val c = rect.center
    val r = Rect(c.x - w / 2f, c.y - h / 2f, c.x + w / 2f, c.y + h / 2f)
    val base = ValenColors.GlassLens
    val fillBrush = Brush.verticalGradient(
        0f to base.copy(alpha = (base.alpha * 0.92f * clampedAlpha).coerceAtMost(1f)),
        0.5f to base.copy(alpha = (base.alpha * 1.08f * clampedAlpha).coerceAtMost(1f)),
        1f to base.copy(alpha = (base.alpha * 0.88f * clampedAlpha).coerceAtMost(1f)),
        startY = r.top,
        endY = r.bottom,
    )
    val bias = leadBias.coerceIn(-1f, 1f)
    val liftAmount = lift.coerceIn(0f, 1f)
    val glowAlpha = ((0.16f + 0.14f * kotlin.math.abs(bias) + 0.08f * liftAmount) * clampedAlpha).coerceAtMost(1f)
    val glowCenter = if (vertical) {
        Offset(r.center.x, r.center.y + bias * (r.height * 0.32f))
    } else {
        Offset(r.center.x + bias * (r.width * 0.32f), r.center.y)
    }
    val glowRadius = maxOf(r.width, r.height) * 0.62f
    val glowBrush = Brush.radialGradient(
        0f to ValenColors.Primary.copy(alpha = glowAlpha),
        1f to Color.Transparent,
        center = glowCenter,
        radius = glowRadius.coerceAtLeast(1f),
    )
    val domeBrush = Brush.verticalGradient(
        0f to ValenColors.GlassSheen.copy(alpha = (ValenColors.GlassSheen.alpha * 1.7f * clampedAlpha).coerceAtMost(1f)),
        0.52f to Color.Transparent,
        startY = r.top,
        endY = r.bottom,
    )
    val causticBrush = Brush.verticalGradient(
        0.78f to Color.Transparent,
        1f to ValenColors.GlassSpecular.copy(alpha = 0.18f * clampedAlpha),
        startY = r.top,
        endY = r.bottom,
    )
    val rimBrush = Brush.verticalGradient(
        0f to ValenColors.GlassSpecular.copy(alpha = (0.85f + 0.12f * liftAmount).coerceAtMost(1f) * clampedAlpha),
        0.35f to ValenColors.GlassEdge.copy(alpha = 0.6f * clampedAlpha),
        0.75f to ValenColors.GlassEdge.copy(alpha = 0.6f * clampedAlpha),
        1f to ValenColors.GlassSpecular.copy(alpha = 0.38f * clampedAlpha),
        startY = r.top,
        endY = r.bottom,
    )
    val hair = 1.15.dp.toPx()

    // Simple unpinched pills (resting/hovered pills) avoid Path allocation and clipPath.
    if (pinch < 0.005f) {
        val radius = minOf(r.width, r.height) / 2f
        val cr = CornerRadius(radius, radius)
        drawRoundRect(fillBrush, r.topLeft, r.size, cr)
        drawRoundRect(glowBrush, r.topLeft, r.size, cr)
        drawRoundRect(domeBrush, r.topLeft, r.size, cr)
        drawRoundRect(causticBrush, r.topLeft, r.size, cr)
        drawRoundRect(rimBrush, r.topLeft, r.size, cr, style = Stroke(hair))
        if (glint != null) {
            val glintRadius = 72.dp.toPx()
            drawRoundRect(
                Brush.radialGradient(
                    0f to ValenColors.GlassSpecular.copy(alpha = 0.72f * clampedAlpha),
                    1f to Color.Transparent,
                    center = glint,
                    radius = glintRadius,
                ),
                topLeft = r.topLeft,
                size = r.size,
                cornerRadius = cr,
                style = Stroke(1.6.dp.toPx()),
            )
        }
        return
    }

    val path = liquidCapsulePath(r, vertical, pinch)
    drawPath(path, fillBrush)
    clipPath(path) {
        drawRect(glowBrush, topLeft = r.topLeft, size = r.size)
        drawRect(domeBrush, topLeft = r.topLeft, size = r.size)
        drawRect(causticBrush, topLeft = r.topLeft, size = r.size)
    }
    drawPath(path, rimBrush, style = Stroke(hair))
    if (glint != null) {
        val glintRadius = 72.dp.toPx()
        drawPath(
            path,
            Brush.radialGradient(
                0f to ValenColors.GlassSpecular.copy(alpha = 0.72f * clampedAlpha),
                1f to Color.Transparent,
                center = glint,
                radius = glintRadius,
            ),
            style = Stroke(1.6.dp.toPx()),
        )
    }
}

private fun DrawScope.liquidCapsulePath(r: Rect, vertical: Boolean, pinch: Float): Path {
    val p = pinch.coerceIn(0f, Motion.DropletPinchMax)
    if (p < 0.005f) {
        val radius = minOf(r.width, r.height) / 2f
        return Path().apply { addRoundRect(RoundRect(r, CornerRadius(radius, radius))) }
    }
    val t = (p / Motion.DropletPinchMax).coerceIn(0f, 1f)
    if (!vertical) {
        val capR = minOf(r.height * 0.5f, lerp(r.width * 0.5f, minOf(r.width * 0.34f, 24.dp.toPx()), t))
        val xLeft = r.left + capR
        val xRight = r.right - capR
        val halfWall = (xRight - xLeft) * 0.5f
        val inset = minOf(r.height * 0.5f * p, 10.dp.toPx())
        if (halfWall <= 0.5f || inset <= 0.25f) {
            val radius = minOf(r.width, r.height) / 2f
            return Path().apply { addRoundRect(RoundRect(r, CornerRadius(radius, radius))) }
        }
        val cx = r.center.x
        val d = capR * 2f
        return Path().apply {
            moveTo(xLeft, r.top)
            cubicTo(
                xLeft + halfWall * 0.45f, r.top,
                cx - halfWall * 0.45f, r.top + inset,
                cx, r.top + inset,
            )
            cubicTo(
                cx + halfWall * 0.45f, r.top + inset,
                xRight - halfWall * 0.45f, r.top,
                xRight, r.top,
            )
            arcTo(Rect(r.right - d, r.top, r.right, r.top + d), -90f, 90f, false)
            lineTo(r.right, r.bottom - capR)
            arcTo(Rect(r.right - d, r.bottom - d, r.right, r.bottom), 0f, 90f, false)
            cubicTo(
                xRight - halfWall * 0.45f, r.bottom,
                cx + halfWall * 0.45f, r.bottom - inset,
                cx, r.bottom - inset,
            )
            cubicTo(
                cx - halfWall * 0.45f, r.bottom - inset,
                xLeft + halfWall * 0.45f, r.bottom,
                xLeft, r.bottom,
            )
            arcTo(Rect(r.left, r.bottom - d, r.left + d, r.bottom), 90f, 90f, false)
            lineTo(r.left, r.top + capR)
            arcTo(Rect(r.left, r.top, r.left + d, r.top + d), 180f, 90f, false)
            close()
        }
    }
    val capR = minOf(r.width * 0.5f, lerp(r.height * 0.5f, minOf(r.height * 0.34f, 24.dp.toPx()), t))
    val yTop = r.top + capR
    val yBot = r.bottom - capR
    val halfWall = (yBot - yTop) * 0.5f
    val inset = minOf(r.width * 0.5f * p, 14.dp.toPx())
    if (halfWall <= 0.5f || inset <= 0.25f) {
        val radius = minOf(r.width, r.height) / 2f
        return Path().apply { addRoundRect(RoundRect(r, CornerRadius(radius, radius))) }
    }
    val cy = r.center.y
    val d = capR * 2f
    return Path().apply {
        moveTo(r.left + capR, r.top)
        lineTo(r.right - capR, r.top)
        arcTo(Rect(r.right - d, r.top, r.right, r.top + d), -90f, 90f, false)
        cubicTo(
            r.right, yTop + halfWall * 0.45f,
            r.right - inset, cy - halfWall * 0.45f,
            r.right - inset, cy,
        )
        cubicTo(
            r.right - inset, cy + halfWall * 0.45f,
            r.right, yBot - halfWall * 0.45f,
            r.right, yBot,
        )
        arcTo(Rect(r.right - d, r.bottom - d, r.right, r.bottom), 0f, 90f, false)
        lineTo(r.left + capR, r.bottom)
        arcTo(Rect(r.left, r.bottom - d, r.left + d, r.bottom), 90f, 90f, false)
        cubicTo(
            r.left, yBot - halfWall * 0.45f,
            r.left + inset, cy + halfWall * 0.45f,
            r.left + inset, cy,
        )
        cubicTo(
            r.left + inset, cy - halfWall * 0.45f,
            r.left, yTop + halfWall * 0.45f,
            r.left, yTop,
        )
        arcTo(Rect(r.left, r.top, r.left + d, r.top + d), 180f, 90f, false)
        close()
    }
}

/**
 * The platform half of liquid glass: whether this device can blur what is behind a layer, and
 * one blur-then-bend effect per glass surface. The effect is built once and its uniforms moved
 * as the surface resizes — rebuilding it per frame (a menu's height spring) compiled the lens
 * shader again on every frame of the animation.
 */
internal expect object GlassBlur {
    val supported: Boolean
    val downscale: Float

    fun effect(): GlassEffect?
}

/** One glass surface's effect; [apply] is called again as its size or rounding changes. */
internal interface GlassEffect {
    fun apply(
        width: Float,
        height: Float,
        inset: Float,
        corner: Float,
        blur: Float,
        depth: Float,
        bend: Float,
        dispersion: Float,
        vibrancy: Float,
    ): RenderEffect?
}

/**
 * The rim of the lens. Inside a band [depth] deep along the edge of the rounded rectangle
 * [rect], what is drawn is taken from further out along the edge's normal — up to [bend] at the
 * very edge, easing off toward the middle — so the page appears to curve over the rim the way it
 * does through the edge of a thick lens. Red and blue are taken a little further and a little
 * nearer than green, for a hint of prism. The middle of the glass is left untouched.
 *
 * One source for both platforms: Skia's SkSL on the desktop, AGSL on Android 13 and later.
 */
internal const val LensShader = """
uniform shader content;
uniform float4 rect;
uniform float radius;
uniform float depth;
uniform float bend;
uniform float disperse;

float box(float2 p, float2 c, float2 h, float r) {
    float2 q = abs(p - c) - h + float2(r, r);
    return length(max(q, float2(0.0, 0.0))) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 p) {
    float2 c = (rect.xy + rect.zw) * 0.5;
    float2 h = (rect.zw - rect.xy) * 0.5;
    float d = box(p, c, h, radius);
    if (d >= 0.0 || d < -depth) {
        return content.eval(p);
    }
    float t = 1.0 + d / depth;
    float k = t * t * t;
    float2 g = float2(
        box(p + float2(1.0, 0.0), c, h, radius) - box(p - float2(1.0, 0.0), c, h, radius),
        box(p + float2(0.0, 1.0), c, h, radius) - box(p - float2(0.0, 1.0), c, h, radius)
    );
    float len = length(g);
    if (len < 0.0001) {
        return content.eval(p);
    }
    float2 o = (g / len) * bend * k;
    half4 base = content.eval(p + o);
    half red = content.eval(p + o * (1.0 + disperse)).r;
    half blue = content.eval(p + o * (1.0 - disperse)).b;
    return half4(red, base.g, blue, base.a);
}
"""
