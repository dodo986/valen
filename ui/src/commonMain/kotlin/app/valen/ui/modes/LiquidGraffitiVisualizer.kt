/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.modes

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.valen.ui.artwork.ArtworkTones
import app.valen.ui.components.rememberAudioBeatFrame
import app.valen.ui.isAndroid
import app.valen.ui.theme.LocalLowEndDevice
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import app.valen.ui.theme.ValenColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Tuning profile for the blurred Valen liquid-graffiti audio visualizer on Deck & Drive. */
internal enum class LiquidFluidStyle(
    val vorticity: Float,
    val dyeFade: Float,
    val velFade: Float,
    val basePlayingAlpha: Float,
    val beatAlphaBoost: Float,
    val pausedAlpha: Float,
    val swirlSpeed: Float,
    val blurDp: Float,
) {
    /** Softly blurred, slightly cartoony Valen liquid graffiti drifting behind the vinyl. */
    Deck(
        vorticity = 4.6f,
        dyeFade = 0.978f,
        velFade = 0.972f,
        basePlayingAlpha = 0.36f,
        beatAlphaBoost = 0.20f,
        pausedAlpha = 0.14f,
        swirlSpeed = 0.90f,
        blurDp = 28.dp.value,
    ),

    /** Sweeping, heavily blurred Valen liquid graffiti pulsing behind the Drive stage. */
    Drive(
        vorticity = 5.2f,
        dyeFade = 0.976f,
        velFade = 0.970f,
        basePlayingAlpha = 0.40f,
        beatAlphaBoost = 0.22f,
        pausedAlpha = 0.14f,
        swirlSpeed = 1.08f,
        blurDp = 30.dp.value,
    ),
}

/**
 * Blurred, slightly cartoony Valen liquid-graffiti audio visualizer for Deck and Drive.
 *
 * - Runs a compact, chunky 2D incompressible fluid simulation (`64×36` wide / `36×64` phone) whose
 *   paint is cel-stepped into bold street-art colour bands (matching Valen's graphic graffiti
 *   aesthetic rather than photorealistic smoke) and then heavily blurred (`28–30 dp`) so it melts
 *   calmly into the background behind the vinyl, taped cover, and typography.
 * - Audio reactivity follows Valen's exact [app.valen.ui.components.GraffitiBeatVisualizer] beat
 *   contract: real RMS loudness gating (`gate = rms * 2.8`) quiets the liquid during breakdowns,
 *   fast-attack/liquid-release `bass`/`mid`/`high`/`beat` envelopes drive swirl thrust and glow,
 *   and every discrete `beatCount` kick/snare hit punches a fresh graffiti paint jet & blob burst
 *   straight into the liquid flow.
 * - Coasts cleanly to rest on pause (`0 of 20` idle frames once settled).
 */
@Composable
internal fun LiquidGraffitiVisualizer(
    trackKey: String,
    tones: ArtworkTones,
    playing: Boolean,
    positionMs: () -> Long,
    style: LiquidFluidStyle,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val lowEnd = LocalLowEndDevice.current
    val primary = ValenColors.Primary

    val beatState = rememberAudioBeatFrame(active = playing && !reduced)
    val latestPos by rememberUpdatedState(positionMs)

        val paintA = remember(tones.bright, primary) { craftGraffitiPaint(lerp(tones.bright, primary, 0.58f), hueShiftDeg = 0f, satBoost = 1.32f) }
    val paintB = remember(tones.left, tones.bright) { craftGraffitiPaint(lerp(tones.left, tones.bright, 0.30f), hueShiftDeg = -24f, satBoost = 1.25f) }
    val paintC = remember(tones.right, primary) { craftGraffitiPaint(lerp(tones.right, primary, 0.38f), hueShiftDeg = 28f, satBoost = 1.35f) }

    val latestA by rememberUpdatedState(paintA)
    val latestB by rememberUpdatedState(paintB)
    val latestC by rememberUpdatedState(paintC)

    val trackHash = remember(trackKey) { trackKey.hashCode() }
    val fallbackBpm = remember(trackHash) { 98f + Random(trackHash * 31 + 17).nextInt(32) }

    BoxWithConstraints(modifier = modifier) {
        val portrait = maxHeight > maxWidth
        // keep the grid chunky on purpose, looks more like paint and way cheaper
        val gridW = when {
            lowEnd -> if (portrait) 28 else 48
            isAndroid -> if (portrait) 34 else 58
            else -> if (portrait) 38 else 66
        }
        val gridH = when {
            lowEnd -> if (portrait) 48 else 28
            isAndroid -> if (portrait) 58 else 34
            else -> if (portrait) 66 else 38
        }

        val solver = remember(gridW, gridH) { CartoonyGraffitiFluid(gridW, gridH) }
        val surface = remember(gridW, gridH) { FluidBitmap(gridW, gridH) }
        val blurPasses = if (portrait) 3 else 2
        DisposableEffect(surface) {
            onDispose { surface.close() }
        }
        val frameTick = remember { mutableIntStateOf(0) }

                LaunchedEffect(trackKey, solver) {
            if (frameTick.intValue == 0) {
                solver.warmStart(
                    seed = trackHash,
                    style = style,
                    cA = latestA,
                    cB = latestB,
                    cC = latestC,
                )
            } else {
                solver.injectTrackGust(
                    seed = trackHash,
                    cA = latestA,
                    cB = latestB,
                    cC = latestC,
                )
            }
            solver.renderCelGraffitiTo(surface, blurPasses = blurPasses)
            frameTick.intValue++
        }

                LaunchedEffect(playing, reduced, style, solver) {
            if (reduced) return@LaunchedEffect
                        // nobody can tell the difference past 30fps behind this much blur
            val minFrameGapNs = when {
                lowEnd -> 50_000_000L
                isAndroid -> 40_000_000L
                else -> 32_000_000L
            }
            var lastStepNs = -1L
            var simTime = (abs(trackHash) % 256) * 0.08f
            var coastFrames = if (playing) 0 else 5
            var lastBeatCount = -1
            var lastFallbackBeat = -1

            while (playing || coastFrames > 0) {
                withFrameNanos { now ->
                    if (lastStepNs < 0L) {
                        lastStepNs = now
                        return@withFrameNanos
                    }
                    if (now - lastStepNs < minFrameGapNs) return@withFrameNanos
                    val dt = ((now - lastStepNs) / 1_000_000_000f).coerceIn(0.010f, 0.055f)
                    lastStepNs = now

                    val live = beatState.value
                    val rawBass: Float
                    val rawMid: Float
                    val rawHigh: Float
                    val rawBeat: Float
                    val beatHit: Boolean
                    val gate: Float

                    if (live.live) {
                        val hit = live.beatCount > 0 && live.beatCount != lastBeatCount
                        if (hit) lastBeatCount = live.beatCount
                        gate = (live.rms * 2.8f).coerceIn(0f, 1f)
                        rawBass = live.bass * gate
                        rawMid = live.mid * gate
                        rawHigh = live.high * gate
                        rawBeat = live.beat * gate
                        beatHit = hit && gate > 0.12f
                    } else {
                        val posMs = latestPos()
                        val beatPos = if (posMs > 0L) posMs / (60_000f / fallbackBpm) else simTime * (fallbackBpm / 60f)
                        val bIdx = floor(beatPos).toInt()
                        val bFrac = (beatPos - bIdx).coerceIn(0f, 1f)
                        val hit = bIdx != lastFallbackBeat
                        if (hit) lastFallbackBeat = bIdx
                        val kick = exp(-bFrac * 6.5f)
                        val hat = exp(-(((beatPos * 2f) % 1f) * 9.5f))
                        val phrase = 0.45f + 0.55f * (0.5f + 0.5f * sin(beatPos * 0.25f * PI.toFloat()))
                        gate = phrase.coerceIn(0.25f, 1f)
                        rawBass = (kick * phrase).coerceIn(0f, 1f)
                        rawMid = ((0.25f + 0.55f * sin(beatPos * 0.5f * PI.toFloat()).let { it * it }) * phrase).coerceIn(0f, 1f)
                        rawHigh = (hat * phrase).coerceIn(0f, 1f)
                        rawBeat = kick
                        beatHit = hit
                    }

                                        solver.updateEnvelopes(
                        dt = dt,
                        bass = if (playing) rawBass else 0f,
                        mid = if (playing) rawMid else 0f,
                        high = if (playing) rawHigh else 0f,
                        beat = if (playing) rawBeat else 0f,
                        gate = if (playing) gate else 0f,
                    )

                                        val energyTempo = 0.28f + 1.15f * solver.smoothGate + 0.65f * solver.smoothBass
                    simTime += dt * style.swirlSpeed * energyTempo

                    if (playing) {
                        solver.injectAudioGraffiti(
                            t = simTime,
                            seed = trackHash,
                            beatHit = beatHit,
                            style = style,
                            cA = latestA,
                            cB = latestB,
                            cC = latestC,
                        )
                    } else {
                        coastFrames--
                    }

                                        val fluidDt = dt * (0.55f + 1.15f * solver.smoothBass + 0.55f * solver.smoothBeat)
                    solver.step(dt = fluidDt, style = style)
                    solver.renderCelGraffitiTo(surface, blurPasses = blurPasses)
                    frameTick.intValue++
                }
            }
        }

        val baseAlphaState = animateFloatAsState(
            targetValue = if (playing) style.basePlayingAlpha else style.pausedAlpha,
            animationSpec = tween(
                durationMillis = if (playing) Motion.LightsUpMs else Motion.LightsDownMs,
                easing = Motion.Standard,
            ),
            label = "fluidVisAlpha",
        )

                        // blur on the tiny grid instead of a full-screen RenderEffect so older phones don't melt  z4mv
        Canvas(modifier = Modifier.fillMaxSize()) {
            @Suppress("UNUSED_VARIABLE")
            val tick = frameTick.intValue
            val dstW = size.width.roundToInt().coerceAtLeast(1)
            val dstH = size.height.roundToInt().coerceAtLeast(1)
            val baseAlpha = baseAlphaState.value
                        val liveAlpha = if (playing) {
                (baseAlpha + style.beatAlphaBoost * (solver.smoothBass * 0.65f + solver.smoothBeat * 0.55f))
                    .coerceIn(0.18f, 0.68f)
            } else {
                baseAlpha
            }
            drawImage(
                image = surface.image,
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(dstW, dstH),
                alpha = liveAlpha,
                filterQuality = FilterQuality.Medium,
                blendMode = BlendMode.Screen,
            )
        }
    }
}

/** Shifts hue subtly and lifts chroma so album colours read like bold spray-paint ink. */
private fun craftGraffitiPaint(color: Color, hueShiftDeg: Float, satBoost: Float): Color {
    val r = color.red; val g = color.green; val b = color.blue
    val mx = max(r, max(g, b))
    val mn = min(r, min(g, b))
    val d = mx - mn
    var h = when {
        d < 1e-4f -> 0f
        mx == r -> 60f * (((g - b) / d) % 6f)
        mx == g -> 60f * (((b - r) / d) + 2f)
        else -> 60f * (((r - g) / d) + 4f)
    }
    if (h < 0f) h += 360f
    h = (h + hueShiftDeg + 360f) % 360f
    val s = (if (mx < 1e-4f) 0.52f else (d / mx) * satBoost).coerceIn(0.48f, 0.96f)
    val v = mx.coerceIn(0.68f, 0.98f)

    val c = v * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = v - c
    val (rr, gg, bb) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(rr + m, gg + m, bb + m, 1f)
}

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private class CartoonyGraffitiFluid(
    val w: Int,
    val h: Int,
) {
    private val n = w * h
    private var vx = FloatArray(n)
    private var vy = FloatArray(n)
    private var vx0 = FloatArray(n)
    private var vy0 = FloatArray(n)
    private val curl = FloatArray(n)
    private val div = FloatArray(n)
    private val p = FloatArray(n)
    private val p0 = FloatArray(n)

    private var r = FloatArray(n)
    private var g = FloatArray(n)
    private var b = FloatArray(n)
    private var r0 = FloatArray(n)
    private var g0 = FloatArray(n)
    private var b0 = FloatArray(n)
        private val outR = FloatArray(n)
    private val outG = FloatArray(n)
    private val outB = FloatArray(n)
    private val outA = FloatArray(n)
    private val tmpR = FloatArray(n)
    private val tmpG = FloatArray(n)
    private val tmpB = FloatArray(n)
    private val tmpA = FloatArray(n)
    private val pixels = IntArray(n)

    var smoothBass: Float = 0f
    var smoothMid: Float = 0f
    var smoothHigh: Float = 0f
    var smoothBeat: Float = 0f
    var smoothGate: Float = 0f

    private var prevAx = -1f
    private var prevAy = -1f
    private var prevBx = -1f
    private var prevBy = -1f
    private var beatBurstIdx = 0

    fun updateEnvelopes(dt: Float, bass: Float, mid: Float, high: Float, beat: Float, gate: Float) {
        smoothBass += (bass - smoothBass) * (1f - exp(-dt * (if (bass > smoothBass) 24f else 6.5f)))
        smoothMid += (mid - smoothMid) * (1f - exp(-dt * (if (mid > smoothMid) 18f else 6.0f)))
        smoothHigh += (high - smoothHigh) * (1f - exp(-dt * (if (high > smoothHigh) 24f else 8.0f)))
        smoothBeat += (beat - smoothBeat) * (1f - exp(-dt * (if (beat > smoothBeat) 30f else 7.5f)))
        smoothGate += (gate - smoothGate) * (1f - exp(-dt * (if (gate > smoothGate) 16f else 4.5f)))
    }

    fun warmStart(seed: Int, style: LiquidFluidStyle, cA: Color, cB: Color, cC: Color) {
        vx.fill(0f); vy.fill(0f)
        r.fill(0f); g.fill(0f); b.fill(0f)
        prevAx = -1f; prevBx = -1f
        smoothBass = 0.55f; smoothMid = 0.45f; smoothHigh = 0.40f; smoothBeat = 0.50f; smoothGate = 0.72f
        val baseT = (abs(seed) % 256) * 0.08f
        for (i in 0 until 18) {
            val t = baseT + i * 0.08f
            injectAudioGraffiti(t, seed, beatHit = (i % 5 == 0), style = style, cA = cA, cB = cB, cC = cC)
            step(dt = 0.055f, style = style, projectIterations = 3)
        }
    }

    fun injectTrackGust(seed: Int, cA: Color, cB: Color, cC: Color) {
        val rng = Random(seed)
        val dir = if (seed % 2 == 0) 1f else -1f
        for (k in 0 until 5) {
            val sx = if (dir > 0f) 0.10f + k * 0.06f else 0.90f - k * 0.06f
            val sy = 0.16f + rng.nextFloat() * 0.68f
            val col = when (k % 3) {
                0 -> cA
                1 -> cB
                else -> cC
            }
            splat(
                nx = sx,
                ny = sy,
                fx = dir * (26f + rng.nextFloat() * 14f),
                fy = (rng.nextFloat() - 0.5f) * 18f,
                col = col,
                strength = 1.6f,
                radiusCells = 2.6f,
            )
        }
    }

    fun injectAudioGraffiti(
        t: Float,
        seed: Int,
        beatHit: Boolean,
        style: LiquidFluidStyle,
        cA: Color,
        cB: Color,
        cC: Color,
    ) {
        val ph = (abs(seed) % 100) * 0.0628f
                val loudness = smoothGate.coerceIn(0f, 1f)

                val ax = 0.50f + 0.37f * sin(t * 0.66f + ph) + 0.08f * sin(t * 1.9f + ph)
        val ay = 0.50f + 0.34f * cos(t * 0.52f + ph * 0.7f)
        if (prevAx >= 0f && loudness > 0.05f) {
            val thrust = (4f + 28f * smoothBass + 14f * smoothBeat) * loudness
            val dx = (ax - prevAx) * w * thrust * 0.85f
            val dy = (ay - prevAy) * h * thrust * 0.85f
            splat(
                nx = ax,
                ny = ay,
                fx = dx,
                fy = dy,
                col = cA,
                strength = (0.28f + 1.15f * smoothBass) * loudness,
                radiusCells = 1.8f + 1.5f * smoothBass,
            )
        }
        prevAx = ax; prevAy = ay

                val bx = 0.50f - 0.38f * cos(t * 0.58f + ph * 1.3f)
        val by = 0.50f + 0.35f * sin(t * 0.72f + ph * 0.4f)
        if (prevBx >= 0f && loudness > 0.05f) {
            val thrust = (4f + 24f * smoothMid) * loudness
            val dx = (bx - prevBx) * w * thrust * 0.85f
            val dy = (by - prevBy) * h * thrust * 0.85f
            splat(
                nx = bx,
                ny = by,
                fx = dx,
                fy = dy,
                col = cB,
                strength = (0.24f + 1.05f * smoothMid) * loudness,
                radiusCells = 1.7f + 1.3f * smoothMid,
            )
        }
        prevBx = bx; prevBy = by

                if (beatHit && loudness > 0.12f) {
            beatBurstIdx++
            val angle = beatBurstIdx * 2.39996f + ph // golden-angle distribution around the room
            val sx = 0.50f + 0.33f * cos(angle)
            val sy = 0.50f + 0.30f * sin(angle)
            val punch = (24f + 38f * smoothBass + 18f * smoothBeat) * if (style == LiquidFluidStyle.Drive) 1.2f else 1.0f
            val jetAngle = angle + PI.toFloat() * 0.78f
            val col = when (beatBurstIdx % 3) {
                0 -> cA
                1 -> cC
                else -> cB
            }
                        splat(
                nx = sx,
                ny = sy,
                fx = cos(jetAngle) * punch,
                fy = sin(jetAngle) * punch,
                col = col,
                strength = 1.45f + 0.95f * smoothBass,
                radiusCells = 2.2f + 1.4f * smoothBass,
            )
                        val dropA = jetAngle + 0.55f
            splat(
                nx = (sx + cos(dropA) * 0.08f).coerceIn(0.06f, 0.94f),
                ny = (sy + sin(dropA) * 0.08f).coerceIn(0.06f, 0.94f),
                fx = cos(dropA) * punch * 0.65f,
                fy = sin(dropA) * punch * 0.65f,
                col = cC,
                strength = 1.15f * loudness,
                radiusCells = 1.55f,
            )
        }

                if (smoothHigh > 0.55f && loudness > 0.15f) {
            val ha = t * 4.3f + ph
            val hx = 0.50f + 0.39f * sin(ha)
            val hy = 0.50f + 0.35f * cos(ha * 1.27f)
            splat(
                nx = hx,
                ny = hy,
                fx = cos(ha) * 16f * smoothHigh,
                fy = sin(ha) * 16f * smoothHigh,
                col = cC,
                strength = 0.70f * smoothHigh,
                radiusCells = 1.35f,
            )
        }
    }

    private fun splat(
        nx: Float,
        ny: Float,
        fx: Float,
        fy: Float,
        col: Color,
        strength: Float,
        radiusCells: Float,
    ) {
        val cx = (nx * w).coerceIn(1f, (w - 2).toFloat())
        val cy = (ny * h).coerceIn(1f, (h - 2).toFloat())
        val rad = radiusCells.coerceIn(1.1f, 4.5f)
        val inv2Sig2 = 1f / (2f * rad * rad)
        val x0 = max(1, (cx - rad * 2.2f).toInt())
        val x1 = min(w - 2, (cx + rad * 2.2f).toInt())
        val y0 = max(1, (cy - rad * 2.2f).toInt())
        val y1 = min(h - 2, (cy + rad * 2.2f).toInt())

        for (y in y0..y1) {
            val dy = y - cy
            val row = y * w
            for (x in x0..x1) {
                val dx = x - cx
                val d2 = dx * dx + dy * dy
                val wgt = exp(-d2 * inv2Sig2)
                if (wgt < 0.02f) continue
                val idx = row + x
                vx[idx] = (vx[idx] + fx * wgt).coerceIn(-58f, 58f)
                vy[idx] = (vy[idx] + fy * wgt).coerceIn(-58f, 58f)
                val dye = strength * wgt
                r[idx] = (r[idx] + col.red * dye).coerceAtMost(3.2f)
                g[idx] = (g[idx] + col.green * dye).coerceAtMost(3.2f)
                b[idx] = (b[idx] + col.blue * dye).coerceAtMost(3.2f)
            }
        }
    }

    fun step(dt: Float, style: LiquidFluidStyle, projectIterations: Int = 4) {
        applyVorticity(dt, style.vorticity)
        advect(vx, vx0, vx, vy, dt, style.velFade)
        advect(vy, vy0, vx, vy, dt, style.velFade)
        swapVelocity()
        project(iterations = projectIterations)
        advect(r, r0, vx, vy, dt, style.dyeFade)
        advect(g, g0, vx, vy, dt, style.dyeFade)
        advect(b, b0, vx, vy, dt, style.dyeFade)
        swapDye()
    }

    private fun applyVorticity(dt: Float, strength: Float) {
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                curl[i] = 0.5f * ((vy[i + 1] - vy[i - 1]) - (vx[i + w] - vx[i - w]))
            }
        }
        val eps = 1e-4f
        for (y in 2 until h - 2) {
            val row = y * w
            for (x in 2 until w - 2) {
                val i = row + x
                val gx = abs(curl[i + 1]) - abs(curl[i - 1])
                val gy = abs(curl[i + w]) - abs(curl[i - w])
                val len = hypot(gx, gy) + eps
                val c = curl[i]
                vx[i] += (gy / len) * c * strength * dt
                vy[i] -= (gx / len) * c * strength * dt
            }
        }
    }

    private fun project(iterations: Int) {
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                div[i] = -0.5f * (vx[i + 1] - vx[i - 1] + vy[i + w] - vy[i - w])
                p[i] = 0f
            }
        }
        repeat(iterations) {
            for (y in 1 until h - 1) {
                val row = y * w
                for (x in 1 until w - 1) {
                    val i = row + x
                    p0[i] = (div[i] + p[i - 1] + p[i + 1] + p[i - w] + p[i + w]) * 0.25f
                }
            }
            for (i in 0 until n) p[i] = p0[i]
        }
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                vx[i] -= 0.5f * (p[i + 1] - p[i - 1])
                vy[i] -= 0.5f * (p[i + w] - p[i - w])
            }
        }
        for (x in 0 until w) {
            vx[x] = 0f; vy[x] = 0f
            vx[(h - 1) * w + x] = 0f; vy[(h - 1) * w + x] = 0f
        }
        for (y in 0 until h) {
            val row = y * w
            vx[row] = 0f; vy[row] = 0f
            vx[row + w - 1] = 0f; vy[row + w - 1] = 0f
        }
    }

    private fun advect(
        src: FloatArray,
        dst: FloatArray,
        u: FloatArray,
        v: FloatArray,
        dt: Float,
        dissipation: Float,
    ) {
        val maxX = w - 1.001f
        val maxY = h - 1.001f
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                val px = (x - u[i] * dt).coerceIn(0.5f, maxX)
                val py = (y - v[i] * dt).coerceIn(0.5f, maxY)
                val ix = px.toInt()
                val iy = py.toInt()
                val fx = px - ix
                val fy = py - iy
                val base = iy * w + ix
                val top = src[base] + (src[base + 1] - src[base]) * fx
                val bot = src[base + w] + (src[base + w + 1] - src[base + w]) * fx
                dst[i] = (top + (bot - top) * fy) * dissipation
            }
        }
    }

    private fun swapVelocity() {
        val tvx = vx; vx = vx0; vx0 = tvx
        val tvy = vy; vy = vy0; vy0 = tvy
    }

    private fun swapDye() {
        val tr = r; r = r0; r0 = tr
        val tg = g; g = g0; g0 = tg
        val tb = b; b = b0; b0 = tb
    }

    /**
     * Cel-steps the liquid dye into **3 graphic street-art paint bands** (deep shadow, bold
     * saturated fill, bright glossy highlight core), then applies a fast multi-pass separable
     * 5-tap Gaussian blur directly on the tiny grid so it melts softly into the background on
     * every GPU and Android version with near-zero cost.
     */
    fun renderCelGraffitiTo(surface: FluidBitmap, blurPasses: Int = 2) {
        for (i in 0 until n) {
            val dr = r[i]; val dg = g[i]; val db = b[i]
            val density = max(dr, max(dg, db))
            if (density < 0.08f) {
                outR[i] = 0f; outG[i] = 0f; outB[i] = 0f; outA[i] = 0f
                continue
            }
                        val inv = 1f / density
            val nr = dr * inv
            val ng = dg * inv
            val nb = db * inv

                        val band1 = smoothstep(0.10f, 0.24f, density) // outer paint body silhouette
            val band2 = smoothstep(0.45f, 0.62f, density) // saturated core layer
            val band3 = smoothstep(0.95f, 1.25f, density) // glossy street-paint highlight core

            val shade = 0.42f * band1 + 0.36f * band2 + 0.22f * band3
            val liftWhite = 0.22f * band3 // tiny glossy cartoon highlight on thickest blobs
            val rr = (nr * shade + liftWhite).coerceIn(0f, 1f)
            val gg = (ng * shade + liftWhite).coerceIn(0f, 1f)
            val bb = (nb * shade + liftWhite).coerceIn(0f, 1f)
            val a = (band1 * 0.92f).coerceIn(0f, 1f)

            // premultiplied or the blur gives dark fringes around every blob
            outR[i] = rr * a
            outG[i] = gg * a
            outB[i] = bb * a
            outA[i] = a
        }

        // ASDLKşFJoiase,mf five tap blur straight on the tiny grid, zero allocs
        repeat(blurPasses) {
            blurHorizontal5(outR, tmpR)
            blurHorizontal5(outG, tmpG)
            blurHorizontal5(outB, tmpB)
            blurHorizontal5(outA, tmpA)
            blurVertical5(tmpR, outR)
            blurVertical5(tmpG, outG)
            blurVertical5(tmpB, outB)
            blurVertical5(tmpA, outA)
        }

        val px = pixels
        for (i in 0 until n) {
            val ai = (outA[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            if (ai == 0) {
                px[i] = 0
                continue
            }
            val ri = (outR[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, ai)
            val gi = (outG[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, ai)
            val bi = (outB[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, ai)
            px[i] = (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
        }
        surface.upload(px)
    }

    private fun blurHorizontal5(src: FloatArray, dst: FloatArray) {
        val wm1 = w - 1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val xL2 = if (x >= 2) x - 2 else 0
                val xL1 = if (x >= 1) x - 1 else 0
                val xR1 = if (x + 1 <= wm1) x + 1 else wm1
                val xR2 = if (x + 2 <= wm1) x + 2 else wm1
                dst[row + x] =
                    src[row + xL2] * 0.12f +
                    src[row + xL1] * 0.22f +
                    src[row + x] * 0.32f +
                    src[row + xR1] * 0.22f +
                    src[row + xR2] * 0.12f
            }
        }
    }

    private fun blurVertical5(src: FloatArray, dst: FloatArray) {
        val hm1 = h - 1
        for (y in 0 until h) {
            val rU2 = (if (y >= 2) y - 2 else 0) * w
            val rU1 = (if (y >= 1) y - 1 else 0) * w
            val r0 = y * w
            val rD1 = (if (y + 1 <= hm1) y + 1 else hm1) * w
            val rD2 = (if (y + 2 <= hm1) y + 2 else hm1) * w
            for (x in 0 until w) {
                dst[r0 + x] =
                    src[rU2 + x] * 0.12f +
                    src[rU1 + x] * 0.22f +
                    src[r0 + x] * 0.32f +
                    src[rD1 + x] * 0.22f +
                    src[rD2 + x] * 0.12f
            }
        }
    }
}
