/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.random.Random

/**
 * Cross-platform [PcmAudioSink] backed by OpenJDK's `javax.sound.sampled.SourceDataLine`
 * (`48 kHz`, 16-bit signed little-endian stereo, TPDF dithered from float32).
 *
 * On Windows this runs directly inside `Valen.exe`, so Windows Volume Mixer natively displays
 * **Valen** with Valen's icon instead of `ffplay.exe`. On Linux it serves as the automatic
 * fallback whenever `libpulse-simple` is unavailable.
 */
class JavaSoundPcmSink(
    override val sinkName: String = defaultSinkName(),
    override val sampleRate: Int = 48_000,
    override val channels: Int = 2,
) : PcmAudioSink {

    private var line: SourceDataLine? = null
    private var pcmBytes = ByteArray(0)
    private val rng = Random(0x56414C4E)

    override val latencyMs: Long get() = 60L

    override fun open(): Boolean {
        if (line?.isOpen == true) {
            if (line?.isRunning != true) line?.start()
            return true
        }
        return runCatching {
            val format = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)
            val info = DataLine.Info(SourceDataLine::class.java, format)
            val opened = AudioSystem.getLine(info) as SourceDataLine
            // ~85 ms buffer (4096 stereo 16-bit frames = 16384 bytes): click-free yet snappy.
            opened.open(format, 4096 * channels * 2)
            opened.start()
            line = opened
            true
        }.getOrDefault(false)
    }

    override fun write(samples: FloatArray, frames: Int): Boolean {
        val out = line ?: return false
        if (frames <= 0) return true
        val sampleCount = frames * channels
        val byteCount = sampleCount * 2
        if (pcmBytes.size < byteCount) pcmBytes = ByteArray(byteCount)
        val buf = pcmBytes
        var bi = 0
        for (i in 0 until sampleCount) {
            val clamped = samples[i].coerceIn(-1f, 1f)
            // Subtle triangular TPDF dither (±0.5 LSB) eliminates 16-bit quantization distortion.
            val dither = (rng.nextFloat() - rng.nextFloat()) * 0.5f
            val s16 = (clamped * 32767f + dither).toInt().coerceIn(-32768, 32767)
            buf[bi++] = (s16 and 0xFF).toByte()
            buf[bi++] = ((s16 ushr 8) and 0xFF).toByte()
        }
        return runCatching {
            if (!out.isRunning) out.start()
            out.write(buf, 0, byteCount)
            true
        }.getOrDefault(false)
    }

    override fun flush() {
        val out = line ?: return
        runCatching {
            out.stop()
            out.flush()
        }
    }

    override fun close() {
        val out = line ?: return
        line = null
        runCatching {
            out.stop()
            out.flush()
            out.close()
        }
    }

    companion object {
        private fun defaultSinkName(): String {
            val os = System.getProperty("os.name").orEmpty().lowercase()
            return when {
                "win" in os -> "Valen Audio · WASAPI"
                "mac" in os -> "Valen Audio · CoreAudio"
                else -> "Valen Audio"
            }
        }
    }
}
