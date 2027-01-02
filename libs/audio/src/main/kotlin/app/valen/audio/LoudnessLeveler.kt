/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tan

/**
 * Real-time ITU-R BS.1770-4 / EBU R128 loudness normalizer targeting [TARGET_LUFS] (`-14.0 LUFS`),
 * matching Spotify and YouTube Music so every source plays at one unified level without blasting
 * loud masters or burying quiet tracks.
 *
 * Operates in two seamlessly blended modes:
 * - **Static metadata / cached mode:** When [setKnownLoudnessDb] supplies a track's loudness
 *   relative to `-14 LUFS` (e.g. YouTube `loudnessDb`, Local ReplayGain/R128 tags, or a cached
 *   measurement from [LoudnessCache]), applies exact static gain from sample 0 with zero pumping.
 * - **Zero-latency real-time EBU R128 tracking:** When metadata is absent (SoundCloud, untagged
 *   local files, live radio, first-time streams), measures K-weighted 400 ms momentary and 3 s
 *   short-term loudness with a `-48 LUFS` silence gate, converges quickly over the first ~2 s of
 *   audible music, and then holds a gentle slow-tracking curve with a `±1.2 dB` deadband so
 *   musical dynamics remain natural.
 *
 * Zero per-buffer heap allocations; safe to run on the audio output thread.
 */
class LoudnessLeveler {
    private var sampleRate = 48_000
    private var channels = 2

    // ITU-R BS.1770-4 Stage 1 (pre-filter high-shelf) & Stage 2 (RLB high-pass) biquads.
    private var s1b0 = 1.0; private var s1b1 = 0.0; private var s1b2 = 0.0
    private var s1a1 = 0.0; private var s1a2 = 0.0
    private var s2b0 = 1.0; private var s2b1 = 0.0; private var s2b2 = 0.0
    private var s2a1 = 0.0; private var s2a2 = 0.0

    private val s1z1 = DoubleArray(2); private val s1z2 = DoubleArray(2)
    private val s2z1 = DoubleArray(2); private val s2z2 = DoubleArray(2)

    // 100 ms energy hops for 400 ms momentary (4 hops) and 3 s short-term (30 hops) windows.
    private var hopFrames = 4_800
    private var hopCount = 0
    private var hopEnergy = 0.0
    private val hopRing = DoubleArray(SHORT_TERM_HOPS)
    private var hopRingPos = 0
    private var hopRingFilled = 0

    // Cumulative gated integrated loudness for the current track.
    private var gatedEnergySum = 0.0
    private var gatedHopCount = 0

    // Static track loudness relative to -14 LUFS (+dB = louder than target, -dB = quieter).
    @Volatile private var knownRelativeDb: Float? = null

    // Smoothed linear gain & peak limiter state.
    private var currentGainDb = 0f
    private var targetGainDb = 0f
    private var smoothedGain = 1f
    private var gainAlpha = 0.002f
    private var limit = 1f
    private var limitRelease = 0.0005f

    init {
        configure(48_000, 2)
    }

    /** Configures filter coefficients and hop timing for [rate] Hz and [channelCount] (1 or 2). */
    fun configure(rate: Int, channelCount: Int) {
        sampleRate = rate.coerceAtLeast(8_000)
        channels = channelCount.coerceIn(1, 2)
        hopFrames = (sampleRate / 10).coerceAtLeast(800) // 100 ms
        gainAlpha = (1f - exp(-1f / (0.015f * sampleRate))).coerceIn(0.0003f, 0.05f)
        limitRelease = (1f - exp(-1f / (0.060f * sampleRate))).coerceIn(0.0001f, 0.02f)
        computeKWeighting(sampleRate.toDouble())
        reset()
    }

    /** Resets filter state, loudness windows, and tracking gain for a new track. */
    fun reset(knownLoudnessDb: Float? = null) {
        s1z1.fill(0.0); s1z2.fill(0.0)
        s2z1.fill(0.0); s2z2.fill(0.0)
        hopCount = 0
        hopEnergy = 0.0
        hopRing.fill(0.0)
        hopRingPos = 0
        hopRingFilled = 0
        gatedEnergySum = 0.0
        gatedHopCount = 0
        knownRelativeDb = knownLoudnessDb?.takeIf { it.isFinite() }
        val initDb = knownRelativeDb?.let { (-it).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB) } ?: 0f
        currentGainDb = initDb
        targetGainDb = initDb
        smoothedGain = dbToLinear(initDb)
        limit = 1f
    }

    /**
     * Updates the known track loudness (dB relative to `-14 LUFS`) without clearing filter memory.
     * Passing `null` switches to real-time gated EBU R128 tracking.
     */
    fun setKnownLoudnessDb(loudnessDb: Float?) {
        val clean = loudnessDb?.takeIf { it.isFinite() }
        knownRelativeDb = clean
        if (clean != null) {
            targetGainDb = (-clean).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
            currentGainDb = targetGainDb
        }
    }

    /** Current applied normalization gain in dB (diagnostic / Signal Path display). */
    val appliedGainDb: Float get() = currentGainDb

    /**
     * Integrated loudness relative to [TARGET_LUFS] measured across gated audio so far, or `null`
     * until at least [MIN_CACHE_HOPS] (4 s) of audible audio have been observed.
     */
    val measuredRelativeDb: Float?
        get() {
            if (gatedHopCount < MIN_CACHE_HOPS) return null
            val meanSq = gatedEnergySum / gatedHopCount
            if (meanSq <= 1e-12) return null
            val lufs = (-0.691 + 10.0 * log10(meanSq)).toFloat()
            return (lufs - TARGET_LUFS).coerceIn(-24f, 18f)
        }

    /**
     * Processes [frames] interleaved frames in [samples] in place.
     * When [applyGain] is `false`, still runs passive K-weighted measurement if desired or bypasses
     * cleanly when not needed.
     */
    fun process(samples: FloatArray, frames: Int, applyGain: Boolean = true) {
        if (frames <= 0) return
        val ch = channels
        val known = knownRelativeDb
        var g = smoothedGain
        val targetLinear = dbToLinear(currentGainDb)
        val alpha = gainAlpha
        var lim = limit
        val limRel = limitRelease

        for (f in 0 until frames) {
            val idx = f * ch
            val rawL = samples[idx].toDouble()
            val rawR = if (ch == 2) samples[idx + 1].toDouble() else rawL

            // K-weighted energy measurement on the pre-gain input signal.
            val kwL = runKWeight(0, rawL)
            val kwR = if (ch == 2) runKWeight(1, rawR) else kwL
            hopEnergy += kwL * kwL + kwR * kwR
            if (++hopCount >= hopFrames) {
                onHopComplete(known)
            }

            if (applyGain) {
                val desired = if (hopCount == 0) dbToLinear(currentGainDb) else targetLinear
                g += (desired - g) * alpha
                var outL = (rawL * g).toFloat()
                var outR = (rawR * g).toFloat()

                // Soft peak protection at -0.54 dBFS so boosted quiet tracks never clip.
                lim += (1f - lim) * limRel
                val peak = max(abs(outL), abs(outR)) * lim
                if (peak > PEAK_LIMIT) lim *= PEAK_LIMIT / peak
                outL *= lim
                outR *= lim

                samples[idx] = outL
                if (ch == 2) samples[idx + 1] = outR
            }
        }
        smoothedGain = g
        limit = lim
    }

    private fun onHopComplete(known: Float?) {
        val meanSq = hopEnergy / hopFrames
        hopEnergy = 0.0
        hopCount = 0

        hopRing[hopRingPos] = meanSq
        hopRingPos = (hopRingPos + 1) % SHORT_TERM_HOPS
        if (hopRingFilled < SHORT_TERM_HOPS) hopRingFilled++

        val hopLufs = if (meanSq > 1e-12) (-0.691 + 10.0 * log10(meanSq)).toFloat() else -120f
        if (hopLufs >= GATE_LUFS) {
            gatedEnergySum += meanSq
            gatedHopCount++
        }

        if (known != null) {
            val staticDb = (-known).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
            targetGainDb = staticDb
            currentGainDb = staticDb
            return
        }

        // Real-time EBU R128 tracking: never react to silence below the absolute gate.
        if (hopLufs < GATE_LUFS || gatedHopCount == 0) return

        // Use momentary 400 ms window for fast early lock-on, blending into integrated + 3 s window.
        val momentarySq = windowMean(MOMENTARY_HOPS)
        val shortTermSq = windowMean(SHORT_TERM_HOPS)
        val integratedSq = gatedEnergySum / gatedHopCount

        val refSq = when {
            gatedHopCount <= EARLY_LOCK_HOPS -> 0.55 * momentarySq + 0.45 * integratedSq
            else -> 0.65 * integratedSq + 0.35 * shortTermSq
        }
        if (refSq <= 1e-12) return

        val refLufs = (-0.691 + 10.0 * log10(refSq)).toFloat()
        val desiredDb = (TARGET_LUFS - refLufs).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        targetGainDb = desiredDb

        val delta = desiredDb - currentGainDb
        val settled = gatedHopCount > EARLY_LOCK_HOPS
        if (settled && abs(delta) < SETTLED_DEADBAND_DB) return

        // Per-100ms-hop slew rate limits (dB per 0.1 s).
        val maxStep = when {
            !settled && delta < 0f -> EARLY_DOWN_DB_PER_HOP   // fast tame for loud masters
            !settled && delta > 0f -> EARLY_UP_DB_PER_HOP     // smooth lift for quiet tracks
            delta < 0f -> SETTLED_DOWN_DB_PER_HOP
            else -> SETTLED_UP_DB_PER_HOP
        }
        currentGainDb = (currentGainDb + delta.coerceIn(-maxStep, maxStep)).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
    }

    private fun windowMean(count: Int): Double {
        val n = minOf(count, hopRingFilled)
        if (n <= 0) return 0.0
        var sum = 0.0
        var idx = hopRingPos - 1
        for (k in 0 until n) {
            if (idx < 0) idx += SHORT_TERM_HOPS
            sum += hopRing[idx]
            idx--
        }
        return sum / n
    }

    private fun runKWeight(ch: Int, x: Double): Double {
        // Stage 1: pre-filter high-shelf (transposed direct form II).
        val y1 = s1b0 * x + s1z1[ch]
        s1z1[ch] = s1b1 * x - s1a1 * y1 + s1z2[ch]
        s1z2[ch] = s1b2 * x - s1a2 * y1
        // Stage 2: RLB high-pass.
        val y2 = s2b0 * y1 + s2z1[ch]
        s2z1[ch] = s2b1 * y1 - s2a1 * y2 + s2z2[ch]
        s2z2[ch] = s2b2 * y1 - s2a2 * y2
        return y2
    }

    private fun computeKWeighting(fs: Double) {
        // ITU-R BS.1770-4 Stage 1 (high-shelf, exact closed-form bilinear transform for any fs).
        val db = 3.999843853973347
        val f0 = 1681.974450955533
        val q1 = 0.7071752369554196
        val k1 = tan(PI * f0 / fs)
        val vh = 10.0.pow(db / 20.0)
        val vb = vh.pow(0.4996667741545416)
        val a01 = 1.0 + k1 / q1 + k1 * k1
        s1b0 = (vh + vb * k1 / q1 + k1 * k1) / a01
        s1b1 = 2.0 * (k1 * k1 - vh) / a01
        s1b2 = (vh - vb * k1 / q1 + k1 * k1) / a01
        s1a1 = 2.0 * (k1 * k1 - 1.0) / a01
        s1a2 = (1.0 - k1 / q1 + k1 * k1) / a01

        // ITU-R BS.1770-4 Stage 2 (RLB 2nd-order high-pass).
        val f2 = 38.13547087602444
        val q2 = 0.5003270373238773
        val k2 = tan(PI * f2 / fs)
        val a02 = 1.0 + k2 / q2 + k2 * k2
        s2b0 = 1.0 / a02
        s2b1 = -2.0 / a02
        s2b2 = 1.0 / a02
        s2a1 = 2.0 * (k2 * k2 - 1.0) / a02
        s2a2 = (1.0 - k2 / q2 + k2 * k2) / a02
    }

    companion object {
        /** Unified streaming target loudness (Spotify Normal / YouTube Music standard). */
        const val TARGET_LUFS = -14.0f
        const val GATE_LUFS = -48.0f
        const val MIN_GAIN_DB = -14.0f
        const val MAX_GAIN_DB = 10.0f
        private const val PEAK_LIMIT = 0.94f

        private const val MOMENTARY_HOPS = 4     // 0.4 s
        private const val SHORT_TERM_HOPS = 30   // 3.0 s
        private const val EARLY_LOCK_HOPS = 20   // 2.0 s of gated audio
        private const val MIN_CACHE_HOPS = 40    // 4.0 s before caching measured loudness
        private const val SETTLED_DEADBAND_DB = 1.2f

        // Per-100ms-hop slew steps: fast lock-on, ultra-gentle settled drift.
        private const val EARLY_DOWN_DB_PER_HOP = 1.2f   // 12 dB/s down
        private const val EARLY_UP_DB_PER_HOP = 0.6f     // 6 dB/s up
        private const val SETTLED_DOWN_DB_PER_HOP = 0.10f // 1.0 dB/s down
        private const val SETTLED_UP_DB_PER_HOP = 0.08f   // 0.8 dB/s up

        /**
         * Converts ReplayGain 1.0 track gain (`-18 LUFS` reference, e.g. `"-7.2 dB"`) into
         * relative loudness dB above [TARGET_LUFS] (`-14 LUFS`).
         *
         * Example: `REPLAYGAIN_TRACK_GAIN = -6 dB` means the track is `-12 LUFS` (+2 dB above `-14`).
         */
        fun fromReplayGainDb(replayGainDb: Float): Float = -(replayGainDb + 4.0f)

        /**
         * Converts RFC 7845 Opus `R128_TRACK_GAIN` (Q7.8 integer relative to `-23 LUFS`) into
         * relative loudness dB above [TARGET_LUFS] (`-14 LUFS`).
         */
        fun fromR128GainQ78(q78: Int): Float = -((q78 / 256.0f) + 9.0f)

        /** Parses a ReplayGain string like `"-6.45 dB"` or `"+2.1 dB"` into relative loudness dB. */
        fun parseReplayGainTag(raw: String?): Float? {
            if (raw.isNullOrBlank()) return null
            val num = raw.trim().removeSuffix("dB").removeSuffix("DB").removeSuffix("db").trim().toFloatOrNull()
                ?: return null
            if (!num.isFinite()) return null
            return fromReplayGainDb(num)
        }

        private fun dbToLinear(db: Float): Float = 10f.pow(db / 20f)
    }
}
