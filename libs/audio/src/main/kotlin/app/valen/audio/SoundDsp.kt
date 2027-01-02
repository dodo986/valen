/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.core.BASS_HZ
import app.valen.core.EQ_BANDS
import app.valen.core.EQ_Q
import app.valen.core.EqFilterType
import app.valen.core.ParametricBand
import app.valen.core.SoundEffects
import app.valen.core.TREBLE_HZ
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Valen's sound effects as plain arithmetic on samples, for a player that hands its PCM over
 * (Android's ExoPlayer): the same settings as the FFmpeg graph, in the same order — preamp, the
 * cuts, shelves and bands (the same RBJ filters, from [ParametricBand.coefficients]), the parametric
 * EQ, compressor, echo, reverb, width, 8D, a limiter. Speed and pitch are the player's own.
 *
 * The reverb is algorithmic (a Freeverb-style network of combs and all-passes, sized by the room
 * and darkened by its tone) rather than the desktop's convolution: a four-second convolution per
 * sample is more than a phone should spend on it.
 *
 * Not thread-safe across [process] calls; [set] may be called from any thread and is picked up at
 * the start of the next [process].
 */
class SoundDsp {
    private val pending = java.util.concurrent.atomic.AtomicReference<SoundEffects?>(SoundEffects.FLAT)
    @Volatile private var wantFlat = true
    @Volatile private var wantNormalize = false
    private var e: SoundEffects = SoundEffects.FLAT
    private var flat = true

    private var rate = 48_000
    private var channels = 2

    private val leveler = LoudnessLeveler()
    private var filters: Array<Filter> = emptyArray()
    private var gain = 1f
    private var targetGain = 1f
    private var gainStep = 0.002f
    @Volatile private var trackLoudnessDb: Float? = null

    // Crossfeed (Bauer headphone crossfeed: low-passed opposite channel blended in).
    private var crossfeedAmount = 0f
    private var crossfeedFeed = 0f
    private var crossfeedLp = 0f
    private var crossfeedL = 0f
    private var crossfeedR = 0f

    // Compressor (evaluated at control rate every CONTROL_STRIDE frames with linear gain smoothing).
    private var compressing = false
    private var thresholdDb = 0f
    private var ratio = 1f
    private var makeup = 1f
    private var envelopeDb = -120f
    private var attackBlock = 0f
    private var releaseBlock = 0f
    private var compCounter = 0
    private var compPeak = 0f
    private var compGain = 1f
    private var compGainStep = 0f

    // Echo: a delay line per channel, darkened a little every time round.
    private var echoLine = Array(2) { FloatArray(1) }
    private var echoPos = 0
    private var echoLength = 1
    private val echoTone = FloatArray(2)
    private var echoToneCoef = 0f

    // Reverb.
    private var reverb: Freeverb? = null

    // 8D (evaluated at control rate every CONTROL_STRIDE frames).
    private var phase = 0.0
    private var panCounter = 0
    private var panLL = 1f
    private var panLR = 0f
    private var panRL = 0f
    private var panRR = 1f

    // Limiter.
    private var limit = 1f
    private var limitRelease = 0f

    /** The format samples arrive in; everything is set up again for it. */
    fun configure(sampleRate: Int, channelCount: Int) {
        rate = sampleRate.coerceAtLeast(8_000)
        channels = channelCount.coerceIn(1, 2)
        leveler.configure(rate, channels)
        leveler.reset(trackLoudnessDb)
        // Everything is laid out again for the new rate: the newest settings if some are waiting.
        pending.compareAndSet(null, e)
        envelopeDb = -120f
        compCounter = 0
        compPeak = 0f
        compGain = 1f
        compGainStep = 0f
        limit = 1f
        phase = 0.0
        panCounter = 0
        panLL = 1f; panLR = 0f; panRL = 0f; panRR = 1f
    }

    /** Clears filter, echo, reverb, and envelope memory (e.g., on seek or flush). */
    fun reset() {
        leveler.reset(trackLoudnessDb)
        filters.forEach { it.reset() }
        echoLine.forEach { it.fill(0f) }
        echoPos = 0
        echoTone.fill(0f)
        reverb?.reset()
        envelopeDb = -120f
        compCounter = 0
        compPeak = 0f
        compGain = 1f
        compGainStep = 0f
        limit = 1f
        phase = 0.0
        panCounter = 0
        panLL = 1f; panLR = 0f; panRL = 0f; panRR = 1f
        crossfeedL = 0f
        crossfeedR = 0f
    }

    /** Optional per-track loudness metadata in dB (e.g. YouTube loudnessDb or ReplayGain). */
    fun setTrackLoudness(loudnessDb: Float?) {
        trackLoudnessDb = loudnessDb
        leveler.setKnownLoudnessDb(loudnessDb)
        pending.compareAndSet(null, e)
    }

    /** Resets loudness tracking for a new track (gapless included). */
    fun onTrackChanged(loudnessDb: Float?) {
        trackLoudnessDb = loudnessDb
        leveler.reset(loudnessDb)
        pending.compareAndSet(null, e)
    }

    /** Live toggle for the -11 LUFS leveler. */
    fun setNormalizeLoudness(enabled: Boolean) {
        wantNormalize = enabled
    }

    /** New settings ([SoundEffects.effective] is taken here: off is flat). */
    fun set(effects: SoundEffects) {
        val next = effects.effective()
        wantFlat = next.isFlat
        pending.set(next)
    }

    /** Whether anything at all is done to the samples now (read on every buffer: no work in it). */
    val active: Boolean get() = !wantFlat || wantNormalize

    /**
     * Processes [frames] interleaved frames of [samples] in place ([channels] per frame, the
     * values about ±1). Flat settings leave them exactly as they were unless loudness unification
     * is enabled.
     */
    fun process(samples: FloatArray, frames: Int) {
        pending.getAndSet(null)?.let { apply(it) }
        val doNormalize = wantNormalize || e.normalizeVolume
        if (doNormalize) {
            leveler.process(samples, frames, applyGain = true)
        }
        if (flat) return
        val n = channels
        for (f in 0 until frames) {
            val i = f * n
            gain += (targetGain - gain) * gainStep
            var l = samples[i] * gain
            var r = if (n == 2) samples[i + 1] * gain else l
            for (filter in filters) {
                l = filter.run(0, l)
                if (n == 2) r = filter.run(1, r)
            }
            if (n == 1) r = l
            if (compressing) {
                val level = max(abs(l), abs(r))
                if (level > compPeak) compPeak = level
                if (compCounter <= 0) {
                    val db = if (compPeak > 1e-6f) 20f * log10(compPeak) else -120f
                    compPeak = 0f
                    val coef = if (db > envelopeDb) attackBlock else releaseBlock
                    envelopeDb = db + coef * (envelopeDb - db)
                    val over = envelopeDb - thresholdDb
                    val reduce = when {
                        over <= -KNEE_DB / 2 -> 0f
                        over >= KNEE_DB / 2 -> over * (1f - 1f / ratio)
                        else -> (1f - 1f / ratio) * (over + KNEE_DB / 2) * (over + KNEE_DB / 2) / (2 * KNEE_DB)
                    }
                    val target = 10f.pow(-reduce / 20f) * makeup
                    compGainStep = (target - compGain) * (1f / CONTROL_STRIDE)
                    compCounter = CONTROL_STRIDE
                }
                compGain += compGainStep
                compCounter--
                l *= compGain
                r *= compGain
            }
            if (e.echo >= 0.005f) {
                val back = echoLine[0][echoPos]
                val backR = echoLine[1][echoPos]
                echoTone[0] += echoToneCoef * (back - echoTone[0])
                echoTone[1] += echoToneCoef * (backR - echoTone[1])
                echoLine[0][echoPos] = l + echoTone[0] * e.echoRepeats
                echoLine[1][echoPos] = r + echoTone[1] * e.echoRepeats
                if (++echoPos >= echoLength) echoPos = 0
                val scale = 1f / (1f + 0.6f * e.echo)
                l = (l + back * e.echo) * scale
                r = (r + backR * e.echo) * scale
            }
            reverb?.let { room ->
                room.run(l, r)
                val dry = 1f - 0.35f * e.reverb
                l = l * dry + room.outL
                r = r * dry + room.outR
            }
            if (n == 2 && crossfeedAmount >= 0.005f) {
                crossfeedL += crossfeedLp * (l - crossfeedL)
                crossfeedR += crossfeedLp * (r - crossfeedR)
                val nl = l + crossfeedR * crossfeedFeed
                val nr = r + crossfeedL * crossfeedFeed
                l = nl
                r = nr
            }
            if (e.mono && n == 2) {
                val m = (l + r) * 0.5f
                l = m
                r = m
            }
            if (n == 2 && !e.mono && abs(e.width - 1f) >= 0.01f) {
                val mid = (l + r) * 0.5f
                val side = (l - r) * 0.5f * e.width
                l = mid + side
                r = mid - side
            }
            if (n == 2 && e.rotate > 0f) {
                // The Web Audio stereo panner, swept by a slow sine: the same 8D as the page engine.
                if (panCounter <= 0) {
                    phase += 2.0 * PI * CONTROL_STRIDE / (e.rotate * rate)
                    if (phase > 2 * PI) phase -= 2 * PI
                    val pan = (0.85 * sin(phase)).toFloat()
                    if (pan <= 0f) {
                        val x = (pan + 1f) * (PI.toFloat() / 2f)
                        panLL = 1f
                        panLR = cos(x)
                        panRL = 0f
                        panRR = sin(x)
                    } else {
                        val x = pan * (PI.toFloat() / 2f)
                        panLL = cos(x)
                        panLR = 0f
                        panRL = sin(x)
                        panRR = 1f
                    }
                    panCounter = CONTROL_STRIDE
                }
                panCounter--
                val nl = l * panLL + r * panLR
                val nr = l * panRL + r * panRR
                l = nl
                r = nr
            }
            // Nothing leaves louder than the limit: the gain drops at once and comes back slowly.
            if (e.peakLimiter) {
                limit += (1f - limit) * limitRelease
                val peak = max(abs(l), abs(r)) * limit
                if (peak > LIMIT) limit *= LIMIT / peak
                l *= limit
                r *= limit
            } else {
                limit = 1f
            }
            samples[i] = l
            if (n == 2) samples[i + 1] = r
        }
    }

    private fun apply(next: SoundEffects) {
        val s = next.normalized()
        e = s
        flat = s.isFlat
        if (flat) {
            filters = emptyArray()
            gain = 1f
            targetGain = 1f
            compressing = false
            reverb = null
            crossfeedAmount = 0f
            crossfeedL = 0f
            crossfeedR = 0f
            limit = 1f
            return
        }
        val sr = rate.toFloat()
        val list = mutableListOf<Filter>()
        if (s.lowCut > 0f) list += Filter(ParametricBand(EqFilterType.HIGH_PASS, s.lowCut, 0f, 0.7071f), sr)
        if (s.highCut > 0f) list += Filter(ParametricBand(EqFilterType.LOW_PASS, s.highCut, 0f, 0.7071f), sr)
        if (abs(s.bass) >= 0.05f) list += Filter(ParametricBand(EqFilterType.LOW_SHELF, BASS_HZ, s.bass, 0.7071f), sr)
        if (abs(s.treble) >= 0.05f) list += Filter(ParametricBand(EqFilterType.HIGH_SHELF, TREBLE_HZ, s.treble, 0.7071f), sr)
        s.bands.forEachIndexed { i, g -> if (abs(g) >= 0.05f) list += Filter(ParametricBand(EqFilterType.PEAKING, EQ_BANDS[i], g, EQ_Q), sr) }
        val parametric = s.parametricEq.normalized()
        if (parametric.enabled) parametric.bands.filter { it.active }.forEach { list += Filter(it, sr) }
        // A filter still in the chain keeps its memory, so a change in one band does not click in the others.
        val old = filters
        filters = list.map { f -> old.firstOrNull { it.same(f) }?.let { f.carryOn(it) } ?: f }.toTypedArray()
        // Loudness normalization is handled by [leveler] before the EQ stage.
        val preampDb = s.preamp + (if (parametric.enabled) parametric.preamp else 0f) + s.outputHeadroomDb(sr)
        targetGain = 10f.pow(preampDb / 20f)
        gainStep = (1f - exp(-1f / (0.012f * sr))).coerceIn(0.0005f, 0.05f)
        if (filters.isEmpty() && old.isEmpty()) gain = targetGain

        crossfeedAmount = s.crossfeed
        crossfeedFeed = 0.45f * s.crossfeed
        crossfeedLp = 1f - exp(-2f * PI.toFloat() * 700f / sr)

        compressing = s.evenOut >= 0.005f
        thresholdDb = -10f - 18f * s.evenOut
        ratio = 1.5f + 6.5f * s.evenOut
        makeup = 10f.pow((-thresholdDb * (1f - 1f / ratio) * 0.55f) / 20f)
        attackBlock = exp(-CONTROL_STRIDE.toFloat() / (0.008f * sr))
        releaseBlock = exp(-CONTROL_STRIDE.toFloat() / (0.18f * sr))
        compCounter = 0
        panCounter = 0

        val length = (s.echoMs / 1000f * sr).roundToInt().coerceAtLeast(1)
        if (length != echoLength || echoLine[0].size != length) {
            echoLength = length
            echoLine = Array(2) { FloatArray(length) }
            echoPos = 0
        }
        echoToneCoef = 1f - exp(-2f * PI.toFloat() * 6000f / sr)

        reverb = if (s.reverb >= 0.005f) {
            (reverb?.takeIf { it.rate == rate } ?: Freeverb(rate)).also { it.set(s.room, s.brightness, s.reverb) }
        } else null
        limitRelease = 1f - exp(-1f / (0.06f * sr))
    }

    /** One RBJ biquad, two channels of memory (transposed direct form II). */
    private class Filter(val band: ParametricBand, private val sr: Float) {
        private val b0: Double
        private val b1: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private val z1 = DoubleArray(2)
        private val z2 = DoubleArray(2)

        init {
            val c = band.coefficients(sr)
            b0 = c.b0 / c.a0; b1 = c.b1 / c.a0; b2 = c.b2 / c.a0; a1 = c.a1 / c.a0; a2 = c.a2 / c.a0
        }

        /** The same kind of filter at the same place (its gain or Q may have changed). */
        fun same(other: Filter) = sr == other.sr && band.type == other.band.type && abs(band.frequency - other.band.frequency) < 0.5f

        /** This filter, going on from [old]'s memory. */
        fun carryOn(old: Filter): Filter {
            old.z1.copyInto(z1)
            old.z2.copyInto(z2)
            return this
        }

        fun run(ch: Int, x: Float): Float {
            val y = b0 * x + z1[ch]
            z1[ch] = b1 * x - a1 * y + z2[ch]
            z2[ch] = b2 * x - a2 * y
            return y.toFloat()
        }

        fun reset() {
            z1.fill(0.0)
            z2.fill(0.0)
        }
    }

    /** Eight combs and four all-passes per side, the right side a little longer (Freeverb's tuning). */
    private class Freeverb(val rate: Int) {
        private val scale = rate / 44_100f
        private val combs = Array(2) { side -> Array(COMBS.size) { i -> Comb(((COMBS[i] + side * SPREAD) * scale).roundToInt()) } }
        private val passes = Array(2) { side -> Array(PASSES.size) { i -> AllPass(((PASSES[i] + side * SPREAD) * scale).roundToInt()) } }
        private var wet = 0f
        var outL = 0f
            private set
        var outR = 0f
            private set

        fun set(room: Float, brightness: Float, amount: Float) {
            val feedback = 0.7f + 0.28f * room
            val damp = 0.15f + 0.65f * (1f - brightness)
            combs.forEach { side -> side.forEach { it.feedback = feedback; it.damp = damp } }
            wet = amount * 1.15f * 3f / COMBS.size
        }

        fun run(l: Float, r: Float) {
            val input = (l + r) * 0.015f
            var ol = 0f
            var or = 0f
            for (c in combs[0]) ol += c.run(input)
            for (c in combs[1]) or += c.run(input)
            for (a in passes[0]) ol = a.run(ol)
            for (a in passes[1]) or = a.run(or)
            outL = ol * wet
            outR = or * wet
        }

        fun reset() {
            combs.forEach { side -> side.forEach { it.reset() } }
            passes.forEach { side -> side.forEach { it.reset() } }
            outL = 0f
            outR = 0f
        }

        private class Comb(size: Int) {
            private val line = FloatArray(size.coerceAtLeast(1))
            private var pos = 0
            private var low = 0f
            var feedback = 0.84f
            var damp = 0.2f
            fun run(x: Float): Float {
                val y = line[pos]
                low = y * (1f - damp) + low * damp
                line[pos] = x + low * feedback
                if (++pos >= line.size) pos = 0
                return y
            }
            fun reset() { line.fill(0f); pos = 0; low = 0f }
        }

        private class AllPass(size: Int) {
            private val line = FloatArray(size.coerceAtLeast(1))
            private var pos = 0
            fun run(x: Float): Float {
                val y = line[pos]
                line[pos] = x + y * 0.5f
                if (++pos >= line.size) pos = 0
                return y - x
            }
            fun reset() { line.fill(0f); pos = 0 }
        }

        private companion object {
            val COMBS = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
            val PASSES = intArrayOf(556, 441, 341, 225)
            const val SPREAD = 23
        }
    }

    private companion object {
        const val CONTROL_STRIDE = 16
        const val KNEE_DB = 4f
        const val LIMIT = 0.95f
    }
}
