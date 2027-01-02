/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where the decoded audio bytes for the current track are coming from. */
@Serializable
enum class SignalSourceType(val label: String) {
    STREAM("Network stream"),
    CACHED("Disk cache"),
    DOWNLOADED("Offline file"),
    LOCAL_FILE("Local file"),
    LIVE_RADIO("Live broadcast"),
    DRM_PLAYER("Protected web player"),
}

/**
 * Live measured audio telemetry reported by the active audio sink (`FfplayPlayer`,
 * `ExoAudioPlayer`, `LocalProvider`, or `SpotifyProvider`).
 */
@Serializable
data class AudioSignalInfo(
    val codec: String? = null,
    val container: String? = null,
    val bitrateKbps: Int? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val channels: Int? = null,
    val sampleFormat: String? = null,
    val lossless: Boolean = false,
    val sourceType: SignalSourceType = SignalSourceType.STREAM,
    val outputSink: String? = null,
    val loudnessDb: Float? = null,
) {
    /** Compact badge text for the player chrome, e.g. "Opus · 48 kHz" or "FLAC · 24-bit · 96 kHz". */
    fun compactLabel(): String {
        val parts = mutableListOf<String>()
        codec?.takeIf { it.isNotBlank() }?.let { parts += it }
        if (lossless && bitDepth != null && bitDepth > 0) {
            parts += "${bitDepth}-bit"
        }
        if (sampleRateHz != null && sampleRateHz > 0) {
            parts += formatSampleRate(sampleRateHz)
        } else if (bitrateKbps != null && bitrateKbps > 0) {
            parts += "$bitrateKbps kbps"
        }
        return if (parts.isNotEmpty()) parts.joinToString(" · ") else sourceType.label
    }

    fun channelLabel(): String = when (channels) {
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        null -> "Stereo"
        else -> "$channels ch"
    }

    companion object {
        fun formatSampleRate(hz: Int): String {
            if (hz <= 0) return ""
            val khz = hz / 1000.0
            val rounded = (khz * 10.0).roundToInt() / 10.0
            return if (rounded == rounded.toInt().toDouble()) {
                "${rounded.toInt()} kHz"
            } else {
                "$rounded kHz"
            }
        }

        fun normalizeCodecName(raw: String?): String? {
            val s = raw?.trim()?.lowercase()?.ifEmpty { return null } ?: return null
            return when {
                "flac" in s -> "FLAC"
                "alac" in s -> "ALAC"
                "opus" in s -> "Opus"
                "vorbis" in s -> "Vorbis"
                "mp3" in s || "mp4a.6b" in s || "mpeg" in s -> "MP3"
                "aac" in s || "mp4a" in s -> "AAC"
                "pcm" in s || "wav" in s -> "PCM"
                "wavpack" in s || s == "wv" -> "WavPack"
                "ape" in s -> "APE"
                else -> raw.trim().uppercase()
            }
        }

        fun isLosslessCodec(codec: String?): Boolean {
            val c = codec?.lowercase().orEmpty()
            return c == "flac" || c == "alac" || c == "pcm" || c == "wav" || c == "wavpack" || c == "ape" || c == "aiff"
        }
    }
}

enum class SignalStageKind {
    SOURCE,
    DECODER,
    DSP,
    NORMALIZATION,
    RESAMPLE,
    OUTPUT,
    PROTECTED,
}

enum class SignalNodeState {
    /** Untouched / lossless pass-through. */
    CLEAN,
    /** Actively shaping the signal (EQ, speed, reverb, normalization, etc.). */
    SHAPED,
    /** Lossy codec or resampling step. */
    LOSSY,
    /** Opaque / DRM-protected playback chain. */
    PROTECTED,
}

data class SignalStage(
    val title: String,
    val detail: String,
    val spec: String? = null,
    val kind: SignalStageKind,
    val state: SignalNodeState,
    /** Optional Sound Notebook tab index (0..4) to jump to when clicked. */
    val soundTab: Int? = null,
)

enum class SignalVerdict(val title: String, val summary: String) {
    BIT_CLEAN("Bit-clean", "Lossless source with no processing applied."),
    LOSSY_CLEAN("Clean path", "Stream decoded straight to output with effects bypassed."),
    SHAPED("Shaped", "Audio passes through Valen's Sound Notebook DSP chain."),
    PROTECTED("Protected path", "Decoded and output inside Spotify's DRM player."),
    LIVE("Live stream", "Continuous broadcast stream with real-time decode."),
}

data class SignalPathSnapshot(
    val verdict: SignalVerdict,
    val info: AudioSignalInfo,
    val stages: List<SignalStage>,
    val effectsActive: Boolean,
    val effectiveEffects: SoundEffects,
    val volume: Float,
    val crossfadeMs: Int,
)

/** Builds the live, factual signal chain from the active track, measured stream telemetry, and DSP state. */
object SignalPathBuilder {
    fun build(
        track: Track?,
        signal: AudioSignalInfo?,
        effects: SoundEffects,
        effectSupport: EffectSupport?,
        volume: Float,
        crossfadeMs: Int,
        castDeviceName: String? = null,
        isLive: Boolean = false,
        keptOffline: Boolean = false,
    ): SignalPathSnapshot {
        val eff = effects.effective()
        val drm = effectSupport is EffectSupport.None && track?.provider == ProviderId.SPOTIFY
        val info = signal ?: defaultInfoFor(track, drm, isLive, keptOffline)
        val stages = mutableListOf<SignalStage>()

        // 1. Source node
        val sourceTitle = when {
            isLive || info.sourceType == SignalSourceType.LIVE_RADIO -> "Live radio stream"
            keptOffline || info.sourceType == SignalSourceType.DOWNLOADED -> "Offline download"
            info.sourceType == SignalSourceType.LOCAL_FILE || track?.provider == ProviderId.LOCAL -> "Local storage"
            info.sourceType == SignalSourceType.CACHED -> "Local stream cache"
            else -> track?.provider?.label ?: "Stream source"
        }
        val sourceSpecs = buildList {
            info.container?.let { add(it) }
            info.codec?.let { add(it) }
            info.bitrateKbps?.takeIf { it > 0 }?.let { add("$it kbps") }
        }
        stages += SignalStage(
            title = sourceTitle,
            detail = buildString {
                append(info.sourceType.label)
                if (info.lossless) append(" · lossless")
            },
            spec = sourceSpecs.joinToString(" · ").ifEmpty { null },
            kind = SignalStageKind.SOURCE,
            state = when {
                drm -> SignalNodeState.PROTECTED
                info.lossless -> SignalNodeState.CLEAN
                else -> SignalNodeState.LOSSY
            },
        )

        // 2. Decode node
        if (drm) {
            stages += SignalStage(
                title = "Widevine EME decoder",
                detail = "Encrypted media extensions inside Web Player",
                spec = info.codec ?: "AAC / Vorbis",
                kind = SignalStageKind.PROTECTED,
                state = SignalNodeState.PROTECTED,
            )
        } else {
            val decodeSpec = buildList {
                info.sampleRateHz?.takeIf { it > 0 }?.let { add(AudioSignalInfo.formatSampleRate(it)) }
                info.bitDepth?.takeIf { it > 0 }?.let { add("${it}-bit") }
                add(info.channelLabel())
                info.sampleFormat?.takeIf { it.isNotBlank() }?.let { add(it) }
            }.joinToString(" · ").ifEmpty { "32-bit float PCM" }
            stages += SignalStage(
                title = "${info.codec ?: "Audio"} decoder",
                detail = if (info.lossless) "Bit-exact PCM unpack" else "Decoded to floating-point PCM",
                spec = decodeSpec,
                kind = SignalStageKind.DECODER,
                state = if (info.lossless) SignalNodeState.CLEAN else SignalNodeState.LOSSY,
            )
        }

        // 3. Active DSP stages (only when not DRM and effects apply)
        var anyProcessing = false
        if (!drm) {
            if (eff.normalizeVolume) {
                anyProcessing = true
                val gainStr = info.loudnessDb?.let { l ->
                    val delta = (-11f - l).coerceIn(-10f, 11f)
                    val sign = if (delta >= 0f) "+" else ""
                    "$sign${(delta * 10f).roundToInt() / 10f} dB"
                } ?: "Target -11 LUFS"
                stages += SignalStage(
                    title = "Loudness normalization",
                    detail = info.loudnessDb?.let { "Measured ${(it * 10f).roundToInt() / 10f} dB" } ?: "ReplayGain / track loudness",
                    spec = gainStr,
                    kind = SignalStageKind.NORMALIZATION,
                    state = SignalNodeState.SHAPED,
                    soundTab = 4,
                )
            }

            if (eff.parametricEq.active) {
                anyProcessing = true
                val activeCount = eff.parametricEq.bands.count { it.active }
                stages += SignalStage(
                    title = "Parametric equalizer",
                    detail = "RBJ biquad filter bank",
                    spec = "$activeCount ${if (activeCount == 1) "band" else "bands"}" +
                        if (abs(eff.parametricEq.preamp) > 0.05f) " · preamp ${formatDb(eff.parametricEq.preamp)}" else "",
                    kind = SignalStageKind.DSP,
                    state = SignalNodeState.SHAPED,
                    soundTab = 1,
                )
            }

            val hasGraphicEq = eff.bands.any { abs(it) > 0.05f } || abs(eff.bass) > 0.05f || abs(eff.treble) > 0.05f ||
                eff.lowCut > 0f || eff.highCut > 0f || abs(eff.preamp) > 0.05f
            if (hasGraphicEq) {
                anyProcessing = true
                val parts = mutableListOf<String>()
                if (eff.bands.any { abs(it) > 0.05f }) parts += "10-band EQ"
                if (abs(eff.bass) > 0.05f) parts += "Bass ${formatDb(eff.bass)}"
                if (abs(eff.treble) > 0.05f) parts += "Treble ${formatDb(eff.treble)}"
                if (eff.lowCut > 0f) parts += "HPF ${eff.lowCut.roundToInt()} Hz"
                if (eff.highCut > 0f) parts += "LPF ${eff.highCut.roundToInt()} Hz"
                stages += SignalStage(
                    title = "Tone & equalizer",
                    detail = "Sound Notebook filter stage",
                    spec = parts.joinToString(" · "),
                    kind = SignalStageKind.DSP,
                    state = SignalNodeState.SHAPED,
                    soundTab = 1,
                )
            }

            if (abs(eff.speed - 1f) > 0.005f || abs(eff.pitch) > 0.05f || eff.vinyl) {
                anyProcessing = true
                val parts = mutableListOf<String>()
                if (abs(eff.speed - 1f) > 0.005f) parts += "${((eff.speed * 100f).roundToInt() / 100f)}×"
                if (abs(eff.pitch) > 0.05f) parts += "${if (eff.pitch > 0) "+" else ""}${(eff.pitch * 10f).roundToInt() / 10f} st"
                if (eff.vinyl) parts += "Turntable linked"
                stages += SignalStage(
                    title = "Time & pitch",
                    detail = if (eff.vinyl) "Sample-rate pitch/speed link" else "Independent time-stretch",
                    spec = parts.joinToString(" · "),
                    kind = SignalStageKind.RESAMPLE,
                    state = SignalNodeState.SHAPED,
                    soundTab = 2,
                )
            }

            val hasSpace = eff.reverb > 0.01f || eff.echo > 0.01f || abs(eff.width - 1f) > 0.02f ||
                eff.rotate > 0f || eff.crossfeed > 0.01f || eff.mono
            if (hasSpace) {
                anyProcessing = true
                val parts = mutableListOf<String>()
                if (eff.reverb > 0.01f) parts += "Reverb ${(eff.reverb * 100).roundToInt()}%"
                if (eff.echo > 0.01f) parts += "Echo ${(eff.echo * 100).roundToInt()}%"
                if (eff.rotate > 0f) parts += "8D ${eff.rotate.roundToInt()}s"
                if (abs(eff.width - 1f) > 0.02f) parts += "Width ${(eff.width * 100).roundToInt()}%"
                if (eff.crossfeed > 0.01f) parts += "Crossfeed ${(eff.crossfeed * 100).roundToInt()}%"
                if (eff.mono) parts += "Mono sum"
                stages += SignalStage(
                    title = "Spatial processing",
                    detail = "Stereo field & acoustic space",
                    spec = parts.joinToString(" · "),
                    kind = SignalStageKind.DSP,
                    state = SignalNodeState.SHAPED,
                    soundTab = 3,
                )
            }

            if (eff.evenOut > 0.01f || eff.skipSilence) {
                anyProcessing = true
                val parts = mutableListOf<String>()
                if (eff.evenOut > 0.01f) parts += "Dynamics ${(eff.evenOut * 100).roundToInt()}%"
                if (eff.skipSilence) parts += "Skip silence"
                stages += SignalStage(
                    title = "Dynamics",
                    detail = "Envelope & silence detection",
                    spec = parts.joinToString(" · "),
                    kind = SignalStageKind.DSP,
                    state = SignalNodeState.SHAPED,
                    soundTab = 4,
                )
            }

            if (!anyProcessing) {
                stages += SignalStage(
                    title = "DSP bypassed",
                    detail = "Sound Notebook flat · zero filter stages",
                    spec = "Unity gain",
                    kind = SignalStageKind.DSP,
                    state = SignalNodeState.CLEAN,
                    soundTab = 0,
                )
            } else if (eff.peakLimiter) {
                stages += SignalStage(
                    title = "True-peak limiter",
                    detail = "Headroom protection before output",
                    spec = "-1.0 dBFS ceiling",
                    kind = SignalStageKind.DSP,
                    state = SignalNodeState.SHAPED,
                    soundTab = 4,
                )
            }
        }

        // 4. Output stage
        val outputTitle = castDeviceName?.let { "Cast · $it" }
            ?: info.outputSink
            ?: if (drm) "Spotify Web Player output" else "System audio output"
        val volPct = (volume.coerceIn(0f, 1f) * 100f).roundToInt()
        val outputSpec = buildList {
            info.sampleRateHz?.takeIf { it > 0 }?.let { add(AudioSignalInfo.formatSampleRate(it)) }
            add("Gain $volPct%")
            if (crossfadeMs > 0 && !isLive) add("Crossfade ${crossfadeMs / 1000}s")
        }.joinToString(" · ")
        stages += SignalStage(
            title = outputTitle,
            detail = if (castDeviceName != null) "Network renderer" else "Hardware audio sink",
            spec = outputSpec,
            kind = SignalStageKind.OUTPUT,
            state = when {
                drm -> SignalNodeState.PROTECTED
                anyProcessing -> SignalNodeState.SHAPED
                info.lossless -> SignalNodeState.CLEAN
                else -> SignalNodeState.LOSSY
            },
        )

        val verdict = when {
            isLive || info.sourceType == SignalSourceType.LIVE_RADIO -> SignalVerdict.LIVE
            drm -> SignalVerdict.PROTECTED
            anyProcessing -> SignalVerdict.SHAPED
            info.lossless -> SignalVerdict.BIT_CLEAN
            else -> SignalVerdict.LOSSY_CLEAN
        }

        return SignalPathSnapshot(
            verdict = verdict,
            info = info,
            stages = stages,
            effectsActive = anyProcessing,
            effectiveEffects = eff,
            volume = volume,
            crossfadeMs = crossfadeMs,
        )
    }

    private fun defaultInfoFor(track: Track?, drm: Boolean, isLive: Boolean, keptOffline: Boolean): AudioSignalInfo {
        if (track == null) return AudioSignalInfo()
        return when {
            isLive -> AudioSignalInfo(
                codec = "Live Stream",
                sourceType = SignalSourceType.LIVE_RADIO,
            )
            drm -> AudioSignalInfo(
                codec = "AAC / Vorbis",
                container = "Web Player",
                sampleRateHz = 44_100,
                channels = 2,
                sourceType = SignalSourceType.DRM_PLAYER,
                outputSink = "Spotify Web Player",
            )
            track.provider == ProviderId.LOCAL -> {
                val ext = track.id.substringAfterLast('.', "").lowercase()
                val codec = AudioSignalInfo.normalizeCodecName(ext)
                AudioSignalInfo(
                    codec = codec,
                    container = ext.uppercase().ifEmpty { null },
                    lossless = AudioSignalInfo.isLosslessCodec(codec),
                    sourceType = SignalSourceType.LOCAL_FILE,
                )
            }
            keptOffline -> AudioSignalInfo(
                sourceType = SignalSourceType.DOWNLOADED,
            )
            else -> AudioSignalInfo(
                codec = if (track.provider == ProviderId.YOUTUBE_MUSIC) "Opus" else "MP3 / AAC",
                sampleRateHz = 48_000,
                channels = 2,
                sourceType = SignalSourceType.STREAM,
            )
        }
    }

    private fun formatDb(v: Float): String {
        val rounded = (v * 10f).roundToInt() / 10f
        val sign = if (rounded > 0f) "+" else ""
        return "$sign${rounded} dB"
    }
}
