/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RadialGradientShader
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.dp
import app.valen.core.Lyrics
import app.valen.core.LyricsTiming
import app.valen.ui.theme.LocalChrome
import app.valen.ui.theme.LocalLowEndDevice
import app.valen.ui.theme.LocalReducedMotion
import app.valen.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlin.time.TimeSource
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Where [StageGraffitiBackdrop] lives on a Now Playing screen:
 * - [BOTTOM_WASH]: subtle glowing liquid paint horizon tucked cleanly along the bottom edge
 *   (used by Classic stage so it never overlaps lyrics or artwork).
 * - [BLUR_INTEGRATED]: high-saturation, organic liquid paint plumes meant to be rendered inside
 *   `ImmersiveBlurredBackdrop`'s own GPU blur pass so the beat-reactive fluid melts seamlessly
 *   into the frosted backdrop with zero crisp edges crossing the cover art's feathered transition.
 * - [BEHIND_TV]: sprayed liquid paint mural on the bedroom wall behind the 90s CRT TV in Room.
 */
enum class StageBackdropPlacement {
    BOTTOM_WASH,
    BLUR_INTEGRATED,
    BEHIND_TV,
}

private class LiquidDripSlot(
    val xFrac: Float,
    val baseRadiusDp: Float,
    val maxLenScale: Float,
    val phaseSeed: Float,
) {
    /** Accumulated liquid paint volume (0..1+) feeding this meniscus drip. */
    var volume: Float = 0.15f + (phaseSeed % 0.45f)
    /** Current attached drip length as a fraction of max drip length (0..1). */
    var lenFrac: Float = 0.18f + (phaseSeed % 0.30f)
    /** Velocity of attached drip stretching or elastic recoil after pinch-off. */
    var lenVel: Float = 0f
    /** True while the stub is elastically recoiling upward right after a drop pinches off. */
    var recoiling: Boolean = false

    // Detached falling liquid droplet (seamlessly spawns from exact bulb tip on pinch-off)
    var dropActive: Boolean = false
    var dropXFrac: Float = xFrac
    var dropYNorm: Float = 0f // pixels fallen below anchor (normalized by canvas height at draw)
    var dropFallPx: Float = 0f
    var dropVyPx: Float = 0f
    var dropRadiusPx: Float = 0f
    var dropStartY: Float = 0f
    var dropMaxFallPx: Float = 0f
    var splashPhase: Float = -1f // -1 = falling, 0..1 = spreading wet bead / fading out
}

private class LiquidCrestDrop {
    var active: Boolean = false
    var xFrac: Float = 0.5f
    var vxFrac: Float = 0f
    var yOffsetPx: Float = 0f // negative = above crest
    var vyPx: Float = 0f
    var radiusPx: Float = 2f
    var alpha: Float = 0f
}

/**
 * Continuous 60/120fps stateful 1D spring-coupled liquid paint & meniscus drip physics engine.
 * Zero per-frame heap allocations; eliminates abrupt popping shapes in favor of true fluid motion.
 */
private class GlowPainter(accent: Color) {
    private val brightTint = Color(
        red = (accent.red * 0.65f + 0.35f).coerceIn(0f, 1f),
        green = (accent.green * 0.65f + 0.35f).coerceIn(0f, 1f),
        blue = (accent.blue * 0.65f + 0.35f).coerceIn(0f, 1f),
        alpha = 1f,
    )
    private val accentPaint = Paint().apply {
        shader = RadialGradientShader(
            center = Offset.Zero,
            radius = 1f,
            colors = listOf(accent, accent.copy(alpha = 0.36f), Color.Transparent),
            colorStops = listOf(0f, 0.52f, 1f),
        )
    }
    private val brightPaint = Paint().apply {
        shader = RadialGradientShader(
            center = Offset.Zero,
            radius = 1f,
            colors = listOf(brightTint, accent.copy(alpha = 0.36f), Color.Transparent),
            colorStops = listOf(0f, 0.52f, 1f),
        )
    }

    fun draw(scope: DrawScope, cx: Float, cy: Float, radius: Float, alpha: Float, bright: Boolean = false) {
        val a = alpha.coerceIn(0f, 1f)
        if (a <= 0.004f || radius <= 0.5f) return
        val paint = if (bright) brightPaint else accentPaint
        paint.alpha = a
        scope.drawIntoCanvas { canvas ->
            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(radius, radius)
            canvas.drawCircle(Offset.Zero, 1f, paint)
            canvas.restore()
        }
    }
}

private class LiquidPaintSim(
    trackHash: Int,
    nodeCount: Int,
    dripCount: Int,
    mistCount: Int = 5,
) {
    val nodes = nodeCount
    val y = FloatArray(nodeCount)
    val vy = FloatArray(nodeCount)
    val nextVy = FloatArray(nodeCount)
    val thick = FloatArray(nodeCount) { 1f }

    val drips: List<LiquidDripSlot>
    val crestDrops: List<LiquidCrestDrop> = List(6) { LiquidCrestDrop() }
    val mistXFrac: FloatArray
    val mistPhase: FloatArray

    var smoothBass: Float = 0f
    var smoothMid: Float = 0f
    var smoothHigh: Float = 0f
    var smoothBeat: Float = 0f
    var timeSec: Float = 0f
    var lastBeatCount: Int = -1
    private var nextCrestDropIdx = 0
    private var rngState: Int = trackHash xor 0x3C6EF372

    init {
        val r = Random(trackHash xor 0x51A7)
        drips = List(dripCount) { i ->
            val slotSpan = 0.78f / dripCount.coerceAtLeast(1)
            val start = 0.11f + i * slotSpan
            LiquidDripSlot(
                xFrac = (start + r.nextFloat() * slotSpan * 0.65f).coerceIn(0.09f, 0.91f),
                baseRadiusDp = 2.4f + r.nextFloat() * 1.4f,
                maxLenScale = 0.72f + r.nextFloat() * 0.42f,
                phaseSeed = r.nextFloat() * 3.14f,
            )
        }
        val mCount = mistCount.coerceAtLeast(1)
        val mStep = if (mCount > 1) 0.72f / (mCount - 1) else 0f
        mistXFrac = FloatArray(mCount) { i -> (0.14f + i * mStep + (r.nextFloat() - 0.5f) * 0.05f).coerceIn(0.08f, 0.92f) }
        mistPhase = FloatArray(mCount) { r.nextFloat() * 6.28f }
    }

    private fun nextRand(): Float {
        var x = rngState
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        rngState = x
        return (x and 0x7FFFFFFF) / 2147483647f
    }

    fun step(
        dtRaw: Float,
        bass: Float,
        mid: Float,
        high: Float,
        beat: Float,
        beatHit: Boolean,
        active: Boolean,
        bottomPoolMode: Boolean,
        density: Float,
        maxDripLenPx: Float,
        gravityPx: Float,
        bulbScale: Float = 1f,
    ) {
        val dt = dtRaw.coerceIn(0.002f, 0.032f)
        timeSec += dt

        // Smooth audio bands with fast attack, fluid liquid release
        val targetBass = if (active) bass else 0f
        val targetMid = if (active) mid else 0f
        val targetHigh = if (active) high else 0f
        val targetBeat = if (active) beat else 0f

        smoothBass += (targetBass - smoothBass) * (1f - exp(-dt * (if (targetBass > smoothBass) 22f else 6.5f)))
        smoothMid += (targetMid - smoothMid) * (1f - exp(-dt * (if (targetMid > smoothMid) 18f else 6.0f)))
        smoothHigh += (targetHigh - smoothHigh) * (1f - exp(-dt * (if (targetHigh > smoothHigh) 24f else 8.0f)))
        smoothBeat += (targetBeat - smoothBeat) * (1f - exp(-dt * (if (targetBeat > smoothBeat) 28f else 7.5f)))

        // 1. Apply smooth Gaussian fluid impulses from real audio bands (NO sharp jagged jumps!)
        if (active) {
            val bassCenter = 0.24f + 0.10f * sin(timeSec * 0.85f)
            val midCenter = 0.52f + 0.12f * cos(timeSec * 1.15f)
            val highCenter = 0.78f + 0.08f * sin(timeSec * 1.6f)
            val impulseScale = if (beatHit) 1.55f else 1f

            for (i in 1 until nodes - 1) {
                val t = i / (nodes - 1).toFloat()
                val gBass = exp(-((t - bassCenter) * (t - bassCenter)) / 0.038f)
                val gMid = exp(-((t - midCenter) * (t - midCenter)) / 0.042f)
                val gHigh = exp(-((t - highCenter) * (t - highCenter)) / 0.032f)

                val drive = (gBass * (smoothBass * 1.25f + smoothBeat * 0.75f) * impulseScale +
                    gMid * smoothMid * 1.05f +
                    gHigh * smoothHigh * 0.85f)

                // Upward surge in bottom-pool mode; organic alternating liquid wave in ribbon mode
                val waveDir = if (bottomPoolMode) {
                    -(0.65f + 0.35f * sin(t * PI.toFloat() * 3f + timeSec * 2.4f))
                } else {
                    sin(t * PI.toFloat() * 2.6f - timeSec * 2.8f)
                }
                vy[i] += waveDir * drive * 28f * dt

                // On a detected beat hit, push a clean smooth traveling liquid swell
                if (beatHit) {
                    val swellCenter = 0.18f + nextRand() * 0.64f
                    val gHit = exp(-((t - swellCenter) * (t - swellCenter)) / 0.025f)
                    val dir = if (bottomPoolMode) -1f else if (nextRand() > 0.45f) -1f else 1f
                    vy[i] += dir * gHit * (2.6f + smoothBass * 2.4f)
                }

                // Liquid thickness swells smoothly where paint pools
                val targetThick = 0.88f + 0.46f * (gBass * smoothBass + gMid * smoothMid * 0.6f)
                thick[i] += (targetThick - thick[i]) * (1f - exp(-dt * 8f))
            }
        }

        // 2. 1D shallow-water spring-coupled fluid wave integration (two sub-steps for stability)
        val subDt = dt * 0.5f
        val tension = 46f
        val restore = 18f
        val damping = 5.4f
        repeat(2) {
            for (i in 1 until nodes - 1) {
                val neighborAvg = (y[i - 1] + y[i + 1]) * 0.5f
                val force = (neighborAvg - y[i]) * tension - y[i] * restore
                nextVy[i] = (vy[i] + force * subDt) * exp(-damping * subDt)
            }
            for (i in 1 until nodes - 1) {
                vy[i] = nextVy[i]
                y[i] = (y[i] + vy[i] * subDt).coerceIn(-1.25f, 1.25f)
            }
            y[0] = 0f
            vy[0] = 0f
            y[nodes - 1] = 0f
            vy[nodes - 1] = 0f
        }

        // 3. Viscous liquid meniscus drips + seamless pinch-off falling drops (ribbon / behind-TV modes)
        if (!bottomPoolMode && maxDripLenPx > 2f) {
            val beatKick = if (beatHit) 1f else 0f
            for (slot in drips) {
                // Attached meniscus lifecycle
                if (slot.recoiling) {
                    // Elastic spring recoil back up into the liquid ribbon after pinch-off
                    val recoilTarget = 0.10f
                    val f = (recoilTarget - slot.lenFrac) * 42f
                    slot.lenVel = (slot.lenVel + f * dt) * exp(-9.5f * dt)
                    slot.lenFrac = (slot.lenFrac + slot.lenVel * dt).coerceIn(0.06f, 1f)
                    if (abs(slot.lenFrac - recoilTarget) < 0.04f && abs(slot.lenVel) < 0.15f) {
                        slot.recoiling = false
                        slot.volume = 0.08f
                    }
                } else {
                    // Viscous filling & gravity creep driven by real bass + beat energy
                    val flowRate = if (active) {
                        0.09f + smoothBass * 0.52f + smoothBeat * 0.35f + beatKick * (0.28f + 0.18f * nextRand())
                    } else {
                        0f
                    }
                    slot.volume = (slot.volume + flowRate * dt).coerceIn(0f, 1.4f)

                    // Heavy liquid stretches slowly at first, accelerates slightly as bulb gets heavy
                    if (slot.volume > 0.22f && active) {
                        val gravPull = (slot.volume - 0.18f) * (0.42f + smoothBass * 0.55f)
                        slot.lenVel = (slot.lenVel + gravPull * dt) * exp(-4.8f * dt)
                        slot.lenFrac = (slot.lenFrac + slot.lenVel * dt).coerceIn(0.08f, 1.05f)
                    } else if (!active) {
                        slot.lenVel *= exp(-6f * dt)
                    }

                    // Pinch-off! Only detach if no active drop already falling from this slot
                    val readyToPinch = active && !slot.dropActive &&
                        (slot.lenFrac >= 0.94f || (beatHit && slot.lenFrac >= 0.72f && smoothBass > 0.42f && nextRand() > 0.45f))
                    if (readyToPinch) {
                        // Seamless handoff: falling droplet spawns at the EXACT bulb center & radius
                        val tipR = slot.baseRadiusDp * density * bulbScale * (0.78f + 0.30f * slot.lenFrac.coerceIn(0f, 1f))
                        slot.dropActive = true
                        slot.dropXFrac = slot.xFrac
                        slot.dropFallPx = (maxDripLenPx * slot.maxLenScale * slot.lenFrac - tipR).coerceAtLeast(tipR)
                        slot.dropVyPx = (16f + slot.lenVel * 40f) * density
                        slot.dropRadiusPx = tipR
                        slot.splashPhase = -1f

                        // Stub recoils smoothly back into the paint body
                        slot.recoiling = true
                        slot.lenFrac = (slot.lenFrac * 0.48f).coerceAtLeast(0.14f)
                        slot.lenVel = -1.8f
                    }
                }

                // Detached falling liquid droplet physics
                if (slot.dropActive) {
                    if (slot.splashPhase < 0f) {
                        slot.dropVyPx += gravityPx * dt
                        slot.dropFallPx += slot.dropVyPx * dt
                        if (slot.dropMaxFallPx > 0f && slot.dropFallPx >= slot.dropMaxFallPx) {
                            slot.dropFallPx = slot.dropMaxFallPx
                            slot.splashPhase = 0f
                        }
                    } else {
                        slot.splashPhase += dt / 0.42f
                        if (slot.splashPhase >= 1f) {
                            slot.dropActive = false
                            slot.splashPhase = -1f
                        }
                    }
                }
            }
        }

        // 4. Bottom-pool liquid crest droplets (smooth parabolic arc up from wave peaks & back in)
        if (bottomPoolMode) {
            if (active && beatHit && smoothBass > 0.35f) {
                val d = crestDrops[nextCrestDropIdx]
                nextCrestDropIdx = (nextCrestDropIdx + 1) % crestDrops.size
                d.active = true
                d.xFrac = 0.14f + nextRand() * 0.72f
                d.vxFrac = (nextRand() - 0.5f) * 0.045f
                d.yOffsetPx = 0f
                d.vyPx = -(42f + smoothBass * 58f + nextRand() * 24f) * density
                d.radiusPx = (2.2f + nextRand() * 2.4f) * density
                d.alpha = 0f
            }
            val g = 185f * density
            for (d in crestDrops) {
                if (!d.active) continue
                d.vyPx += g * dt
                d.yOffsetPx += d.vyPx * dt
                d.xFrac = (d.xFrac + d.vxFrac * dt).coerceIn(0.05f, 0.95f)
                // Smooth fade in while rising, fade out seamlessly as it returns into the pool
                if (d.vyPx < 0f) {
                    d.alpha = (d.alpha + dt * 6f).coerceAtMost(1f)
                } else {
                    d.alpha = (d.alpha - dt * 2.2f).coerceAtLeast(0f)
                }
                if (d.yOffsetPx >= 4f * density || d.alpha <= 0.01f) {
                    d.active = false
                }
            }
        }
    }

    /** Exact linear-quadratic surface height evaluation at [xFrac] matching the drawn curve. */
    fun evalWaveAt(xFrac: Float): Float {
        val pos = xFrac.coerceIn(0f, 1f) * (nodes - 1)
        val i0 = floor(pos).toInt().coerceIn(0, nodes - 2)
        val frac = pos - i0
        val y0 = y[i0]
        val y1 = y[i0 + 1]
        // Smoothstep blend matches our midpoint quadratic Bézier curve seamlessly
        val s = frac * frac * (3f - 2f * frac)
        return y0 + (y1 - y0) * s
    }

    fun evalThickAt(xFrac: Float): Float {
        val pos = xFrac.coerceIn(0f, 1f) * (nodes - 1)
        val i0 = floor(pos).toInt().coerceIn(0, nodes - 2)
        val frac = pos - i0
        return thick[i0] + (thick[i0 + 1] - thick[i0]) * frac
    }
}

private fun extractOnsetTimestamps(lyrics: Lyrics?): LongArray {
    if (lyrics == null || lyrics.timing == LyricsTiming.None || lyrics.lines.isEmpty()) return LongArray(0)
    val list = ArrayList<Long>(lyrics.lines.size * 4)
    for (line in lyrics.lines) {
        if (line.words.isNotEmpty()) {
            for (w in line.words) list.add(w.startMs)
        } else {
            list.add(line.startMs)
        }
    }
    list.sort()
    return LongArray(list.size) { list[it] }
}

private fun latestOnsetDeltaMs(onsets: LongArray, posMs: Long): Long {
    if (onsets.isEmpty()) return Long.MAX_VALUE
    var lo = 0
    var hi = onsets.size - 1
    var found = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (onsets[mid] <= posMs) {
            found = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return if (found >= 0) posMs - onsets[found] else Long.MAX_VALUE
}

/**
 * Pure liquid-paint Graffiti Beat Visualizer for the Mini Player (zero EQ bars, zero rigid pins).
 *
 * Uses a real 60/120fps spring-coupled liquid paint surface + viscous cubic-Bézier meniscus drips
 * that continuously fill, stretch, neck down, pinch off falling liquid teardrops at the exact bulb
 * tip, and elastically recoil back into the ribbon — locked to live audio via [LocalAudioBeat].
 */
@Composable
fun GraffitiBeatVisualizer(
    trackKey: String,
    lyrics: Lyrics?,
    clock: LongState,
    playing: Boolean,
    accent: Color,
    intenseDrips: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val lowEnd = LocalLowEndDevice.current
    val compact = LocalChrome.current.compact
    val active = playing && !reduced && !lowEnd
    val beatState = rememberAudioBeatFrame(active = active)
    val energy by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = Motion.press(),
        label = "graffitiEnergy",
    )
    val trackHash = remember(trackKey) { trackKey.hashCode() }
    val onsets = remember(lyrics) { extractOnsetTimestamps(lyrics) }
    val bpm = remember(trackHash) { 98f + Random(trackHash * 31 + 17).nextInt(32) }
    val sim = remember(trackKey, intenseDrips) {
        LiquidPaintSim(trackHash = trackHash, nodeCount = 22, dripCount = if (intenseDrips) 6 else 4)
    }

    val frameTick = remember { mutableLongStateOf(0L) }
    val latestActive = rememberUpdatedState(active)
    val latestClock = rememberUpdatedState(clock)
    val latestOnsets = rememberUpdatedState(onsets)
    val density = androidx.compose.ui.platform.LocalDensity.current.density

    LaunchedEffect(sim, active, compact, density) {
        if (!active) return@LaunchedEffect
        var lastNs = 0L
        var lastFallbackBeat = -1
        fun tickFrame(nowNs: Long) {
            val dt = if (lastNs == 0L) 0.016f else ((nowNs - lastNs) / 1_000_000_000f)
            lastNs = nowNs

            val beat = beatState.value
            val maxDripPx = (if (intenseDrips) 17f else 11f) * density
            val gravityPx = 155f * density

            if (beat.live) {
                val hit = beat.beatCount > 0 && beat.beatCount != sim.lastBeatCount
                if (hit) sim.lastBeatCount = beat.beatCount
                val gate = (beat.rms * 2.8f).coerceIn(0f, 1f)
                sim.step(
                    dtRaw = dt,
                    bass = beat.bass * gate,
                    mid = beat.mid * gate,
                    high = beat.high * gate,
                    beat = beat.beat * gate,
                    beatHit = hit && gate > 0.12f,
                    active = latestActive.value,
                    bottomPoolMode = false,
                    density = density,
                    maxDripLenPx = maxDripPx,
                    gravityPx = gravityPx,
                )
            } else {
                val posMs = latestClock.value.longValue
                val beatPos = posMs / (60_000f / bpm)
                val bIdx = floor(beatPos).toInt()
                val bFrac = (beatPos - bIdx).coerceIn(0f, 1f)
                val hit = bIdx != lastFallbackBeat
                if (hit) lastFallbackBeat = bIdx
                val kick = exp(-bFrac * 6.5f)
                val onsetDt = latestOnsetDeltaMs(latestOnsets.value, posMs)
                val vocal = if (onsetDt in 0L..260L) exp(-onsetDt / 85f) else 0f
                sim.step(
                    dtRaw = dt,
                    bass = kick,
                    mid = (vocal * 0.85f + kick * 0.45f).coerceIn(0f, 1f),
                    high = exp(-(((beatPos * 2f) % 1f) * 10f)),
                    beat = kick,
                    beatHit = hit,
                    active = latestActive.value,
                    bottomPoolMode = false,
                    density = density,
                    maxDripLenPx = maxDripPx,
                    gravityPx = gravityPx,
                )
            }
            frameTick.longValue = nowNs
        }
        if (compact || app.valen.ui.isAndroid) {
            // Cap Android (phones & tablets) visualizer to ~30 fps instead of driving 90-144 fps redraws.
            val origin = TimeSource.Monotonic.markNow()
            while (true) {
                delay(33L)
                tickFrame(origin.elapsedNow().inWholeNanoseconds)
            }
        } else {
            while (true) {
                withFrameNanos(::tickFrame)
            }
        }
    }

    val bodyPath = remember { Path() }
    val sheenPath = remember { Path() }
    val dripPath = remember { Path() }
    val glow = remember(accent) { GlowPainter(accent) }

    Canvas(modifier = modifier.clip(RectangleShape)) {
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick.longValue
        drawLiquidRibbonCanvas(
            sim = sim,
            accent = accent,
            glow = glow,
            energy = energy,
            intenseDrips = intenseDrips,
            ambientAlpha = 1f,
            ribbonYFrac = if (intenseDrips) 0.38f else 0.46f,
            maxWaveAmpPx = (size.height * 0.22f).coerceAtLeast(3.dp.toPx()),
            baseThicknessPx = (if (intenseDrips) 7.5f else 5.5f).dp.toPx(),
            maxDripLenPx = (if (intenseDrips) 17f else 11f).dp.toPx(),
            softFadeDrops = false,
            bodyPath = bodyPath,
            sheenPath = sheenPath,
            dripPath = dripPath,
        )
    }
}

/**
 * Atmospheric Liquid-Paint Graffiti Backdrop for Now Playing scenes:
 * - [StageBackdropPlacement.BOTTOM_WASH] (Classic & Immersive): subtle glowing liquid paint pool
 *   anchored strictly along the bottom edge so lyrics and cover art stay 100% crisp and clear.
 * - [StageBackdropPlacement.BEHIND_TV] (Room): liquid sprayed graffiti mural on the midnight
 *   bedroom wall behind the 90s CRT TV with smooth realistic meniscus drips.
 */
@Composable
fun StageGraffitiBackdrop(
    trackKey: String,
    positionMs: () -> Long,
    playing: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    placement: StageBackdropPlacement = StageBackdropPlacement.BOTTOM_WASH,
    intensity: Float = 1f,
) {
    val reduced = LocalReducedMotion.current
    val lowEnd = LocalLowEndDevice.current
    val compact = LocalChrome.current.compact
    val mobile = compact || app.valen.ui.isAndroid
    val active = playing && !reduced && !lowEnd
    val beatState = rememberAudioBeatFrame(active = active)
    val energy by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = Motion.press(),
        label = "stageGraffitiEnergy",
    )
    val trackHash = remember(trackKey) { trackKey.hashCode() }
    val bpm = remember(trackHash) { 98f + Random(trackHash * 31 + 17).nextInt(32) }
    val bottomMode = placement == StageBackdropPlacement.BOTTOM_WASH || placement == StageBackdropPlacement.BLUR_INTEGRATED
    val sim = remember(trackKey, placement, mobile) {
        LiquidPaintSim(
            trackHash = trackHash,
            nodeCount = if (mobile) 16 else 26,
            dripCount = if (bottomMode) 0 else if (mobile) 4 else 7,
            mistCount = if (mobile) 3 else 5,
        )
    }

    val frameTick = remember { mutableLongStateOf(0L) }
    val latestActive = rememberUpdatedState(active)
    val latestPos = rememberUpdatedState(positionMs)
    val density = androidx.compose.ui.platform.LocalDensity.current.density

    LaunchedEffect(sim, active, bottomMode, mobile, density) {
        if (!active) return@LaunchedEffect
        var lastNs = 0L
        var lastFallbackBeat = -1
        fun tickFrame(nowNs: Long) {
            val dt = if (lastNs == 0L) 0.016f else ((nowNs - lastNs) / 1_000_000_000f)
            lastNs = nowNs

            val beat = beatState.value
            val maxDripPx = 44f * density
            val gravityPx = 220f * density

            if (beat.live) {
                val hit = beat.beatCount > 0 && beat.beatCount != sim.lastBeatCount
                if (hit) sim.lastBeatCount = beat.beatCount
                val gate = (beat.rms * 2.8f).coerceIn(0f, 1f)
                sim.step(
                    dtRaw = dt,
                    bass = beat.bass * gate,
                    mid = beat.mid * gate,
                    high = beat.high * gate,
                    beat = beat.beat * gate,
                    beatHit = hit && gate > 0.14f,
                    active = latestActive.value,
                    bottomPoolMode = bottomMode,
                    density = density,
                    maxDripLenPx = maxDripPx,
                    gravityPx = gravityPx,
                    bulbScale = if (bottomMode) 1f else 1.45f,
                )
            } else {
                val posMs = latestPos.value()
                val beatPos = posMs / (60_000f / bpm)
                val bIdx = floor(beatPos).toInt()
                val bFrac = (beatPos - bIdx).coerceIn(0f, 1f)
                val hit = bIdx != lastFallbackBeat
                if (hit) lastFallbackBeat = bIdx
                val kick = exp(-bFrac * 6.5f)
                sim.step(
                    dtRaw = dt,
                    bass = kick,
                    mid = kick * 0.72f,
                    high = exp(-(((beatPos * 2f) % 1f) * 10f)),
                    beat = kick,
                    beatHit = hit,
                    active = latestActive.value,
                    bottomPoolMode = bottomMode,
                    density = density,
                    maxDripLenPx = maxDripPx,
                    gravityPx = gravityPx,
                    bulbScale = if (bottomMode) 1f else 1.45f,
                )
            }
            frameTick.longValue = nowNs
        }
        if (mobile) {
            // Calm 20 fps cadence on Android (phones & tablets) with cached shaders so Stage stays smooth.
            val origin = TimeSource.Monotonic.markNow()
            while (true) {
                delay(50L)
                tickFrame(origin.elapsedNow().inWholeNanoseconds)
            }
        } else {
            while (true) {
                withFrameNanos(::tickFrame)
            }
        }
    }

    val bodyPath = remember { Path() }
    val sheenPath = remember { Path() }
    val dripPath = remember { Path() }
    val glow = remember(accent) { GlowPainter(accent) }

    Canvas(modifier = modifier.clip(RectangleShape)) {
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick.longValue
        when (placement) {
            StageBackdropPlacement.BOTTOM_WASH -> {
                drawBottomLiquidWash(
                    sim = sim,
                    accent = accent,
                    glow = glow,
                    energy = energy * intensity.coerceIn(0.2f, 1.2f),
                    bodyPath = bodyPath,
                    sheenPath = sheenPath,
                    dripPath = dripPath,
                )
            }
            StageBackdropPlacement.BLUR_INTEGRATED -> {
                drawBlurIntegratedLiquid(
                    sim = sim,
                    accent = accent,
                    glow = glow,
                    energy = energy * intensity.coerceIn(0.2f, 1.4f),
                    bodyPath = bodyPath,
                )
            }
            StageBackdropPlacement.BEHIND_TV -> {
                // Room TV backdrop: smooth sprayed liquid mural on the bedroom wall behind the CRT
                drawLiquidRibbonCanvas(
                    sim = sim,
                    accent = accent,
                    glow = glow,
                    energy = energy * intensity.coerceIn(0.2f, 1.2f),
                    intenseDrips = true,
                    ambientAlpha = 0.44f,
                    ribbonYFrac = 0.56f,
                    maxWaveAmpPx = (size.height * 0.085f).coerceIn(22.dp.toPx(), 64.dp.toPx()),
                    baseThicknessPx = 18.dp.toPx(),
                    maxDripLenPx = 44.dp.toPx(),
                    softFadeDrops = true,
                    bodyPath = bodyPath,
                    sheenPath = sheenPath,
                    dripPath = dripPath,
                )
            }
        }
    }
}

/**
 * Rich, soft-edged liquid paint plumes rendered directly inside Immersive's blurred backdrop pass.
 * Designed to be diffused by `LyricsBlur` so the blurred background itself breathes, swells, and
 * pulses with glowing beat-reactive liquid color — zero crisp edges crossing the cover art fade.
 */
private fun DrawScope.drawBlurIntegratedLiquid(
    sim: LiquidPaintSim,
    accent: Color,
    glow: GlowPainter,
    energy: Float,
    bodyPath: Path,
) {
    val w = size.width
    val h = size.height
    if (w <= 4f || h <= 4f) return

    val nodes = sim.nodes
    val bass = sim.smoothBass * energy
    val mid = sim.smoothMid * energy
    val high = sim.smoothHigh * energy
    val beat = sim.smoothBeat * energy

    val brightTint = Color(
        red = (accent.red * 0.65f + 0.35f).coerceIn(0f, 1f),
        green = (accent.green * 0.65f + 0.35f).coerceIn(0f, 1f),
        blue = (accent.blue * 0.65f + 0.35f).coerceIn(0f, 1f),
        alpha = 1f,
    )

    // 1. Broad beat-reactive liquid paint plumes drifting in the blurred backdrop (weighted right & lower)
    for (c in sim.mistXFrac.indices) {
        val t = sim.mistXFrac[c]
        // Bias plumes gently across the lower & right lyrics-backdrop canvas so the cover side stays natural
        val xFrac = 0.24f + t * 0.74f
        val driftX = sin(sim.timeSec * (0.55f + c * 0.14f) + sim.mistPhase[c]) * (w * 0.06f)
        val waveLift = sim.evalWaveAt(t) * h * 0.14f * (0.4f + 0.6f * energy)
        val cx = (w * xFrac + driftX).coerceIn(0f, w)
        val bandEnergy = when (c % 3) {
            0 -> bass * 1.15f + beat * 0.45f
            1 -> mid * 1.05f + bass * 0.35f
            else -> high * 0.95f + beat * 0.55f
        }.coerceIn(0f, 1.3f)
        val cy = (h * (0.76f - 0.14f * bandEnergy) + waveLift).coerceIn(h * 0.32f, h * 0.96f)
        val rad = (minOf(w, h) * (0.28f + 0.20f * bandEnergy)).coerceAtLeast(16f)
        val coreAlpha = ((0.16f + 0.34f * bandEnergy) * (0.35f + 0.65f * energy)).coerceIn(0f, 0.56f)
        glow.draw(this, cx, cy, rad, coreAlpha, bright = (c % 2 != 0))
    }

    // 2. Smooth rising fluid paint horizon (blurred optically into a seamless chromatic glow wave)
    val baseCrestY = h * 0.84f
    val maxLift = h * 0.22f
    bodyPath.reset()
    bodyPath.moveTo(0f, h)
    var prevX = 0f
    var prevY = (baseCrestY + sim.y[0] * maxLift * 0.5f).coerceIn(h * 0.52f, h)
    bodyPath.lineTo(prevX, prevY)
    for (i in 1 until nodes) {
        val t = i / (nodes - 1).toFloat()
        val x = w * t
        // Softly taper upward energy on the far-left cover edge, bloom fuller under the right lyrics wall
        val rightWeight = (0.35f + 0.65f * t)
        val swell = sim.y[i] * maxLift * rightWeight * (0.4f + 0.6f * energy)
        val lift = (bass * 0.65f + mid * 0.35f + beat * 0.30f) * maxLift * 0.55f * rightWeight
        val y = (baseCrestY + swell - lift).coerceIn(h * 0.48f, h)
        val mx = (prevX + x) * 0.5f
        val my = (prevY + y) * 0.5f
        bodyPath.quadraticTo(prevX, prevY, mx, my)
        prevX = x
        prevY = y
    }
    bodyPath.lineTo(w, prevY)
    bodyPath.lineTo(w, h)
    bodyPath.close()

    val waveAlpha = ((0.22f + 0.32f * bass + 0.16f * beat) * (0.3f + 0.7f * energy)).coerceIn(0f, 0.58f)
    drawPath(
        path = bodyPath,
        brush = Brush.verticalGradient(
            colors = listOf(
                brightTint.copy(alpha = waveAlpha),
                accent.copy(alpha = waveAlpha * 0.78f),
                accent.copy(alpha = waveAlpha * 0.22f),
            ),
            startY = h * 0.50f,
            endY = h,
        ),
    )
}

/**
 * Subtle, non-intrusive liquid paint pool rising softly along the bottom edge of Immersive and
 * Classic Now Playing stages — completely clear of the lyrics and album artwork.
 */
private fun DrawScope.drawBottomLiquidWash(
    sim: LiquidPaintSim,
    accent: Color,
    glow: GlowPainter,
    energy: Float,
    bodyPath: Path,
    sheenPath: Path,
    dripPath: Path,
) {
    val w = size.width
    val h = size.height
    if (w <= 4f || h <= 4f || !w.isFinite() || !h.isFinite()) return

    val nodes = sim.nodes
    val baseCrestY = h * 0.905f
    val minLift = minOf(26.dp.toPx(), h * 0.5f)
    val maxLift = (h * 0.095f).coerceIn(minLift, maxOf(minLift, 88.dp.toPx()))
    val bass = (sim.smoothBass * energy).coerceIn(0f, 1.5f)
    val mid = (sim.smoothMid * energy).coerceIn(0f, 1.5f)
    val minCrestY = h * 0.78f
    val maxCrestY = (h - 4.dp.toPx()).coerceAtLeast(minCrestY)
    val minDropBaseY = h * 0.80f
    val maxDropBaseY = (h - 6.dp.toPx()).coerceAtLeast(minDropBaseY)
    val minDropY = h * 0.68f
    val maxDropY = (h - 2.dp.toPx()).coerceAtLeast(minDropY)

    // 1. Soft upward-breathing aerosol mist along bottom horizon (never reaches lyrics)
    for (c in sim.mistXFrac.indices) {
        val cx = w * sim.mistXFrac[c]
        val drift = sin(sim.timeSec * 0.7f + sim.mistPhase[c]) * 24.dp.toPx()
        val cy = h * 0.96f
        val rad = (h * (0.17f + 0.07f * bass)).coerceIn(72.dp.toPx(), 240.dp.toPx())
        glow.draw(this, cx + drift, cy, rad, (0.14f + 0.12f * bass).coerceIn(0f, 0.28f))
    }

    // Helper for smooth liquid wave y along bottom edge
    fun crestY(i: Int, liftScale: Float, phaseShift: Float): Float {
        val t = i / (nodes - 1).toFloat()
        val env = 0.35f + 0.65f * sin(t * PI.toFloat())
        val idleUndulate = sin(t * PI.toFloat() * 2.5f + sim.timeSec * 0.9f + phaseShift) * 5.dp.toPx()
        val wave = sim.y[i] * maxLift * liftScale * (0.45f + 0.55f * energy)
        val bassLift = (bass * 0.55f + mid * 0.25f) * maxLift * 0.45f * env
        return (baseCrestY + idleUndulate + wave - bassLift).coerceIn(minCrestY, maxCrestY)
    }

    // 2. Back translucent liquid swell layer (adds real liquid depth)
    bodyPath.reset()
    bodyPath.moveTo(0f, h)
    var prevX = 0f
    var prevY = crestY(0, 0.85f, 1.2f) - 8.dp.toPx()
    bodyPath.lineTo(prevX, prevY)
    for (i in 1 until nodes) {
        val x = w * (i / (nodes - 1).toFloat())
        val y = crestY(i, 0.85f, 1.2f) - 8.dp.toPx()
        val mx = (prevX + x) * 0.5f
        val my = (prevY + y) * 0.5f
        bodyPath.quadraticTo(prevX, prevY, mx, my)
        prevX = x
        prevY = y
    }
    bodyPath.lineTo(w, prevY)
    bodyPath.lineTo(w, h)
    bodyPath.close()
    drawPath(
        path = bodyPath,
        brush = Brush.verticalGradient(
            colors = listOf(
                accent.copy(alpha = (0.14f + 0.08f * bass).coerceIn(0f, 1f)),
                accent.copy(alpha = 0.05f),
                Color.Transparent,
            ),
            startY = h * 0.78f,
            endY = h,
        ),
    )

    // 3. Primary glossy liquid paint pool along the bottom edge
    bodyPath.reset()
    sheenPath.reset()
    bodyPath.moveTo(0f, h)
    prevX = 0f
    prevY = crestY(0, 1.0f, 0f)
    bodyPath.lineTo(prevX, prevY)
    sheenPath.moveTo(prevX, prevY + 2.dp.toPx())
    for (i in 1 until nodes) {
        val x = w * (i / (nodes - 1).toFloat())
        val y = crestY(i, 1.0f, 0f)
        val mx = (prevX + x) * 0.5f
        val my = (prevY + y) * 0.5f
        bodyPath.quadraticTo(prevX, prevY, mx, my)
        sheenPath.quadraticTo(prevX, prevY + 2.dp.toPx(), mx, my + 2.dp.toPx())
        prevX = x
        prevY = y
    }
    bodyPath.lineTo(w, prevY)
    bodyPath.lineTo(w, h)
    bodyPath.close()
    sheenPath.lineTo(w, prevY + 2.dp.toPx())

    drawPath(
        path = bodyPath,
        brush = Brush.verticalGradient(
            colors = listOf(
                accent.copy(alpha = (0.24f + 0.12f * bass).coerceIn(0f, 1f)),
                accent.copy(alpha = (0.14f + 0.06f * bass).coerceIn(0f, 1f)),
                accent.copy(alpha = 0.04f),
            ),
            startY = h * 0.80f,
            endY = h,
        ),
    )
    // Soft glossy liquid meniscus gleam right along the surface crest
    drawPath(
        path = sheenPath,
        color = Color.White.copy(alpha = (0.12f + 0.14f * (bass * 0.6f + sim.smoothBeat * 0.4f)).coerceIn(0f, 1f)),
        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    // 4. Smooth arcing liquid droplets lifting gently off wave crests & falling back into the pool
    for (d in sim.crestDrops) {
        if (!d.active || d.alpha <= 0.02f) continue
        val dx = w * d.xFrac
        val baseY = (baseCrestY + sim.evalWaveAt(d.xFrac) * maxLift * (0.45f + 0.55f * energy) - bass * maxLift * 0.3f)
            .coerceIn(minDropBaseY, maxDropBaseY)
        val dy = (baseY + d.yOffsetPx).coerceIn(minDropY, maxDropY)
        val r = d.radiusPx
        val a = (d.alpha * 0.34f * energy).coerceIn(0f, 0.40f)
        drawLiquidTeardrop(
            cx = dx,
            cy = dy,
            radius = r,
            vyPx = d.vyPx,
            color = accent.copy(alpha = a),
            highlightAlpha = a * 0.75f,
            out = dripPath,
        )
    }
}

/**
 * Cohesive filled liquid paint ribbon + true cubic-Bézier meniscus drips + seamless falling drops.
 * Used in both the Mini Player strip and the Room TV bedroom-wall backdrop.
 */
private fun DrawScope.drawLiquidRibbonCanvas(
    sim: LiquidPaintSim,
    accent: Color,
    glow: GlowPainter,
    energy: Float,
    intenseDrips: Boolean,
    ambientAlpha: Float,
    ribbonYFrac: Float,
    maxWaveAmpPx: Float,
    baseThicknessPx: Float,
    maxDripLenPx: Float,
    softFadeDrops: Boolean,
    bodyPath: Path,
    sheenPath: Path,
    dripPath: Path,
) {
    val w = size.width
    val h = size.height
    if (w <= 4f || h <= 4f || !w.isFinite() || !h.isFinite()) return

    val safeAmbient = ambientAlpha.coerceIn(0f, 1f)
    val nodes = sim.nodes
    val midY = h * ribbonYFrac
    val bass = (sim.smoothBass * energy).coerceIn(0f, 1.5f)
    val mid = (sim.smoothMid * energy).coerceIn(0f, 1.5f)
    val beat = (sim.smoothBeat * energy).coerceIn(0f, 1.5f)
    val marginX = (w * 0.025f).coerceIn(2.dp.toPx(), 18.dp.toPx())
    val spanW = (w - marginX * 2f).coerceAtLeast(10f)
    val minCenterY = minOf(baseThicknessPx, h * 0.5f)
    val maxCenterY = maxOf(minCenterY, h * 0.72f)

    fun xAt(t: Float): Float = marginX + spanW * t.coerceIn(0f, 1f)

    fun centerYAt(t: Float): Float {
        val env = sin(t.coerceIn(0f, 1f) * PI.toFloat())
        val idle = sin(t * PI.toFloat() * 2.4f + sim.timeSec * 0.65f) * (maxWaveAmpPx * 0.18f) * env
        val dyn = sim.evalWaveAt(t) * maxWaveAmpPx * (0.28f + 0.72f * env) * (0.25f + 0.75f * energy)
        return (midY + idle + dyn).coerceIn(minCenterY, maxCenterY)
    }

    fun halfThickAt(t: Float): Float {
        val env = sin(t.coerceIn(0f, 1f) * PI.toFloat()).coerceAtLeast(0.08f)
        val taper = sqrt(env)
        val swell = sim.evalThickAt(t) * (0.85f + 0.35f * bass + 0.20f * beat)
        return (baseThicknessPx * 0.5f * taper * swell).coerceAtLeast(1.2.dp.toPx())
    }

    // 1. Soft breathing aerosol glow clouds behind the paint body
    for (c in sim.mistXFrac.indices) {
        val t = sim.mistXFrac[c]
        val cx = xAt(t)
        val cy = centerYAt(t)
        val cloudR = (baseThicknessPx * 3.8f * (0.85f + 0.45f * bass)).coerceAtLeast(16.dp.toPx())
        val a = ((0.14f + 0.16f * bass) * safeAmbient).coerceIn(0f, 1f)
        glow.draw(this, cx, cy, cloudR, a)
    }

    // 2. Closed filled glossy liquid paint body (smooth Bezier top crest + sagging lower belly)
    bodyPath.reset()
    sheenPath.reset()

    // Upper edge left -> right
    var prevX = xAt(0f)
    var prevTopY = centerYAt(0f) - halfThickAt(0f)
    bodyPath.moveTo(prevX, centerYAt(0f))
    bodyPath.quadraticTo(prevX, prevTopY, xAt(0.5f / (nodes - 1)), prevTopY)
    sheenPath.moveTo(xAt(0.08f), centerYAt(0.08f) - halfThickAt(0.08f) * 0.45f)

    for (i in 1 until nodes) {
        val t = i / (nodes - 1).toFloat()
        val x = xAt(t)
        val topY = centerYAt(t) - halfThickAt(t)
        val mx = (prevX + x) * 0.5f
        val my = (prevTopY + topY) * 0.5f
        bodyPath.quadraticTo(prevX, prevTopY, mx, my)
        if (t in 0.08f..0.92f) {
            val sY = topY + halfThickAt(t) * 0.55f
            val prevSY = prevTopY + halfThickAt(((i - 1) / (nodes - 1).toFloat())) * 0.55f
            sheenPath.quadraticTo(prevX, prevSY, mx, (prevSY + sY) * 0.5f)
        }
        prevX = x
        prevTopY = topY
    }
    // Rounded right paint tip
    val endX = xAt(1f)
    val endCy = centerYAt(1f)
    bodyPath.quadraticTo(endX, prevTopY, endX, endCy)

    // Lower belly right -> left
    var prevBotY = centerYAt(1f) + halfThickAt(1f)
    bodyPath.quadraticTo(endX, prevBotY, xAt(1f - 0.5f / (nodes - 1)), prevBotY)
    prevX = endX
    for (i in nodes - 2 downTo 0) {
        val t = i / (nodes - 1).toFloat()
        val x = xAt(t)
        // Slight organic belly sag where liquid pools downward
        val botY = centerYAt(t) + halfThickAt(t) * (1.06f + 0.12f * bass)
        val mx = (prevX + x) * 0.5f
        val my = (prevBotY + botY) * 0.5f
        bodyPath.quadraticTo(prevX, prevBotY, mx, my)
        prevX = x
        prevBotY = botY
    }
    bodyPath.quadraticTo(xAt(0f), prevBotY, xAt(0f), centerYAt(0f))
    bodyPath.close()

    // Soft dark wall drop-shadow (very subtle, blends naturally into the wall)
    val shadowColor = Color(0xFF050508).copy(alpha = (0.36f * safeAmbient).coerceIn(0f, 1f))
    drawPath(path = bodyPath, color = shadowColor, style = Stroke(width = 3.dp.toPx()))

    // Rich glossy liquid fill
    val deepAccent = Color(
        red = (accent.red * 0.62f).coerceIn(0f, 1f),
        green = (accent.green * 0.62f).coerceIn(0f, 1f),
        blue = (accent.blue * 0.62f).coerceIn(0f, 1f),
        alpha = (0.92f * safeAmbient).coerceIn(0f, 1f),
    )
    val brightCore = Color(
        red = (accent.red * 0.72f + 0.28f).coerceIn(0f, 1f),
        green = (accent.green * 0.72f + 0.28f).coerceIn(0f, 1f),
        blue = (accent.blue * 0.72f + 0.28f).coerceIn(0f, 1f),
        alpha = (0.96f * safeAmbient).coerceIn(0f, 1f),
    )
    val gradStartY = (midY - maxWaveAmpPx - baseThicknessPx).coerceAtLeast(0f)
    val gradEndY = (midY + maxWaveAmpPx + baseThicknessPx).coerceAtMost(h).coerceAtLeast(gradStartY + 1f)
    drawPath(
        path = bodyPath,
        brush = Brush.verticalGradient(
            colors = listOf(brightCore, accent.copy(alpha = (0.94f * safeAmbient).coerceIn(0f, 1f)), deepAccent),
            startY = gradStartY,
            endY = gradEndY,
        ),
    )

    // Single soft internal liquid wet-gloss sheen curve
    drawPath(
        path = sheenPath,
        color = Color.White.copy(alpha = ((0.30f + 0.26f * (mid * 0.6f + beat * 0.4f)) * safeAmbient).coerceIn(0f, 1f)),
        style = Stroke(width = (baseThicknessPx * 0.20f).coerceIn(1.2.dp.toPx(), 3.2.dp.toPx()), cap = StrokeCap.Round),
    )

    // 3. Physically integrated viscous meniscus drips + seamlessly pinched-off falling teardrops
    for (slot in sim.drips) {
        val ax = xAt(slot.xFrac)
        // Exact bottom belly y at this x (tucked slightly inside so meniscus joins seamlessly!)
        val bellyY = centerYAt(slot.xFrac) + halfThickAt(slot.xFrac) * (0.96f + 0.10f * bass)
        val localMaxLen = (maxDripLenPx * slot.maxLenScale).coerceAtMost((h - bellyY - 3.dp.toPx()).coerceAtLeast(4.dp.toPx()))
        val dripLen = (localMaxLen * slot.lenFrac).coerceIn(minOf(2.dp.toPx(), localMaxLen), localMaxLen)
        val bulbR = (slot.baseRadiusDp.dp.toPx() * (if (softFadeDrops) 1.45f else 1.0f) * (0.78f + 0.30f * slot.lenFrac.coerceIn(0f, 1f)))
            .coerceAtMost(baseThicknessPx * 0.45f)

        // Smooth necking: thick meniscus while pooling, gracefully thinning right before pinch-off
        val neckFactor = if (slot.recoiling) {
            0.55f
        } else {
            (0.68f - 0.44f * ((slot.lenFrac - 0.45f) / 0.55f).coerceIn(0f, 1f)).coerceIn(0.22f, 0.68f)
        }

        drawLiquidMeniscusDrip(
            ax = ax,
            ay = bellyY - 1.5.dp.toPx(),
            length = dripLen,
            bulbR = bulbR,
            neckFactor = neckFactor,
            topColor = accent.copy(alpha = (0.94f * safeAmbient).coerceIn(0f, 1f)),
            tipColor = deepAccent,
            highlightAlpha = (0.58f * safeAmbient).coerceIn(0f, 1f),
            out = dripPath,
        )

        // Update fall budget for detached droplets (mini player hits bottom; Room fades gently mid-fall)
        slot.dropMaxFallPx = if (softFadeDrops) {
            (localMaxLen + 72.dp.toPx()).coerceAtMost((h - bellyY - 6.dp.toPx()).coerceAtLeast(localMaxLen + 10.dp.toPx()))
        } else {
            (h - bellyY - 2.dp.toPx()).coerceAtLeast(localMaxLen + 4.dp.toPx())
        }

        if (slot.dropActive && intenseDrips) {
            val dropY = (bellyY + slot.dropFallPx).coerceAtMost(h - 1.5.dp.toPx())
            val r = slot.dropRadiusPx.coerceAtLeast(1.8.dp.toPx())
            if (slot.splashPhase < 0f) {
                // Smooth fade near the end of fall in open-wall Room mode (zero abrupt pop-out!)
                val fallProgress = ((slot.dropFallPx - localMaxLen) / (slot.dropMaxFallPx - localMaxLen).coerceAtLeast(1f)).coerceIn(0f, 1f)
                val openFade = if (softFadeDrops) {
                    val u = ((fallProgress - 0.55f) / 0.45f).coerceIn(0f, 1f)
                    1f - u * u * (3f - 2f * u)
                } else {
                    1f
                }
                val a = (0.94f * ambientAlpha * openFade).coerceIn(0f, 1f)
                if (a > 0.015f) {
                    drawLiquidTeardrop(
                        cx = ax,
                        cy = dropY,
                        radius = r * (0.82f + 0.18f * openFade),
                        vyPx = slot.dropVyPx,
                        color = accent.copy(alpha = a),
                        highlightAlpha = 0.65f * a,
                        out = dripPath,
                    )
                }
            } else if (!softFadeDrops) {
                // Soft settling wet liquid bead along the bottom edge of the mini player strip
                val p = slot.splashPhase.coerceIn(0f, 1f)
                val easeOut = 1f - p * p
                val puddleW = r * (2.2f + 2.0f * p)
                val puddleH = r * (1.1f * (1f - 0.65f * p))
                val a = (0.82f * ambientAlpha * easeOut).coerceIn(0f, 1f)
                if (a > 0.015f) {
                    drawOval(
                        color = accent.copy(alpha = a),
                        topLeft = Offset(ax - puddleW * 0.5f, (h - puddleH - 0.5.dp.toPx()).coerceAtLeast(0f)),
                        size = Size(puddleW, puddleH),
                    )
                }
            }
        }
    }
}

/**
 * Draws a physically connected liquid meniscus drip with concave wide funnel shoulders flaring
 * directly out of the paint ribbon, a graceful viscous waist, a plump rounded tip bulb, and a
 * curved wet specular highlight.
 */
private fun DrawScope.drawLiquidMeniscusDrip(
    ax: Float,
    ay: Float,
    length: Float,
    bulbR: Float,
    neckFactor: Float,
    topColor: Color,
    tipColor: Color,
    highlightAlpha: Float,
    out: Path,
) {
    if (length <= 1f || bulbR <= 0.5f) return
    val shoulder = bulbR * 1.95f
    val waist = (bulbR * neckFactor).coerceAtLeast(0.75.dp.toPx())
    val bulbCy = (ay + length - bulbR).coerceAtLeast(ay + bulbR * 0.45f)
    val k = 0.56f

    out.reset()
    out.moveTo(ax - shoulder, ay)
    // Concave funnel shoulder -> viscous neck -> left flank of bulb
    out.cubicTo(
        ax - shoulder * 0.42f, ay + length * 0.08f,
        ax - waist, ay + length * 0.50f,
        ax - bulbR, bulbCy,
    )
    // Smooth plump rounded bulb bottom
    out.cubicTo(
        ax - bulbR, bulbCy + bulbR * k,
        ax - bulbR * k, bulbCy + bulbR * 1.05f,
        ax, bulbCy + bulbR * 1.05f,
    )
    out.cubicTo(
        ax + bulbR * k, bulbCy + bulbR * 1.05f,
        ax + bulbR, bulbCy + bulbR * k,
        ax + bulbR, bulbCy,
    )
    // Right flank of bulb -> viscous neck -> concave funnel shoulder
    out.cubicTo(
        ax + waist, ay + length * 0.50f,
        ax + shoulder * 0.42f, ay + length * 0.08f,
        ax + shoulder, ay,
    )
    out.close()

    drawPath(
        path = out,
        brush = Brush.verticalGradient(
            colors = listOf(topColor, topColor, tipColor),
            startY = ay,
            endY = bulbCy + bulbR,
        ),
    )

    // Soft glossy wet-liquid crescent shine tucked inside the upper-left of the bulb
    if (bulbR >= 1.5.dp.toPx() && highlightAlpha > 0.02f) {
        drawCircle(
            color = Color.White.copy(alpha = highlightAlpha),
            radius = bulbR * 0.28f,
            center = Offset(ax - bulbR * 0.30f, bulbCy - bulbR * 0.20f),
        )
    }
}

/**
 * Draws a plump, volume-preserving falling liquid teardrop (gentle tapered liquid tail pointing
 * upward, rounded glossy bottom bulb — never a stiff ruler stick).
 */
private fun DrawScope.drawLiquidTeardrop(
    cx: Float,
    cy: Float,
    radius: Float,
    vyPx: Float,
    color: Color,
    highlightAlpha: Float,
    out: Path,
) {
    val velNorm = (abs(vyPx) / 220.dp.toPx()).coerceIn(0f, 1f)
    val rx = radius * (1f - 0.14f * velNorm)
    val ry = radius * (1f + 0.18f * velNorm)
    val tail = radius * (1.25f + 0.85f * velNorm)
    val dir = if (vyPx < -10f) 1f else -1f // tail trails behind direction of motion
    val tipY = cy + dir * tail
    val k = 0.56f

    out.reset()
    out.moveTo(cx, tipY)
    out.cubicTo(
        cx - rx * 0.25f, cy + dir * tail * 0.42f,
        cx - rx, cy + dir * ry * 0.45f,
        cx - rx, cy,
    )
    out.cubicTo(
        cx - rx, cy - dir * ry * k,
        cx - rx * k, cy - dir * ry,
        cx, cy - dir * ry,
    )
    out.cubicTo(
        cx + rx * k, cy - dir * ry,
        cx + rx, cy - dir * ry * k,
        cx + rx, cy,
    )
    out.cubicTo(
        cx + rx, cy + dir * ry * 0.45f,
        cx + rx * 0.25f, cy + dir * tail * 0.42f,
        cx, tipY,
    )
    out.close()

    drawPath(path = out, color = color)
    if (radius >= 1.5.dp.toPx() && highlightAlpha > 0.02f) {
        drawCircle(
            color = Color.White.copy(alpha = highlightAlpha),
            radius = rx * 0.26f,
            center = Offset(cx - rx * 0.28f, cy - dir * ry * 0.15f),
        )
    }
}

/**
 * Miniature liquid wave + glossy hanging paint drop for compact corner badges.
 */
@Composable
fun GraffitiMiniPulse(
    trackKey: String,
    clock: LongState,
    playing: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalReducedMotion.current
    val lowEnd = LocalLowEndDevice.current
    val active = playing && !reduced && !lowEnd
    val beatState = rememberAudioBeatFrame(active = active)
    val energy by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = Motion.press(),
        label = "miniGraffitiEnergy",
    )
    val bpm = remember(trackKey) { 98f + Random(trackKey.hashCode() * 31 + 17).nextInt(32) }
    val wavePath = remember { Path() }
    val dripPath = remember { Path() }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 2f || h <= 2f) return@Canvas
        val beat = beatState.value
        val kick = if (beat.live) {
            (beat.bass * 0.72f + beat.beat * 0.55f).coerceIn(0f, 1.15f) * energy
        } else {
            val beatPos = clock.longValue / (60_000f / bpm)
            val beatFrac = beatPos - floor(beatPos)
            exp(-beatFrac * 6.5f) * energy
        }
        val midY = h * 0.42f
        val amp = h * 0.26f * (0.25f + 0.75f * kick)

        wavePath.reset()
        wavePath.moveTo(w * 0.06f, midY)
        wavePath.cubicTo(w * 0.28f, midY - amp * 1.4f, w * 0.46f, midY + amp * 1.4f, w * 0.68f, midY - amp * 0.7f)
        wavePath.quadraticTo(w * 0.84f, midY + amp * 0.5f, w * 0.94f, midY)

        drawPath(
            path = wavePath,
            color = accent.copy(alpha = 0.85f),
            style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawLiquidMeniscusDrip(
            ax = w * 0.56f,
            ay = midY + amp * 0.45f,
            length = (3.dp.toPx() + h * 0.34f * (0.3f + 0.7f * kick)).coerceAtMost(h - midY),
            bulbR = 1.6.dp.toPx(),
            neckFactor = 0.48f,
            topColor = accent,
            tipColor = accent,
            highlightAlpha = 0.65f,
            out = dripPath,
        )
    }
}
