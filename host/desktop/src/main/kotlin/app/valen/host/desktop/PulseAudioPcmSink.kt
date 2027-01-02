/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import app.valen.audio.PcmAudioSink
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.ptr.IntByReference

/**
 * Linux [PcmAudioSink] speaking directly to `libpulse-simple.so.0` (PulseAudio and PipeWire's
 * `pipewire-pulse` server) in native 48 kHz stereo `float32le`.
 *
 * Connecting from inside the Valen process with explicit PulseAudio stream properties ensures
 * Linux audio mixers (PipeWire, PulseAudio, Waybar, Plasma, GNOME) display **Valen** with
 * Valen's icon (`valen`) and `media.role = music` — never `ffplay` with a game icon.
 */
class PulseAudioPcmSink(
    override val sampleRate: Int = 48_000,
    override val channels: Int = 2,
) : PcmAudioSink {

    override val sinkName: String = detectServerLabel()
    override val latencyMs: Long get() = 45L

    private var handle: Pointer? = null
    private var nativeBuf: Memory? = null
    private var nativeBufBytes: Long = 0L

    override fun open(): Boolean {
        if (handle != null) return true
        val pa = pulseSimple ?: return false
        return runCatching {
            applyPulseEnvProperties()
            val spec = PaSampleSpec().apply {
                format = PA_SAMPLE_FLOAT32LE
                rate = sampleRate
                channels = this@PulseAudioPcmSink.channels.toByte()
                write()
            }
            // ~45 ms target playback buffer (48000 * 8 bytes/sec * 0.045 ≈ 17280 bytes).
            val targetBytes = ((sampleRate.toLong() * channels * 4 * 45L) / 1000L).toInt()
            val attr = PaBufferAttr().apply {
                maxlength = -1
                tlength = targetBytes
                prebuf = -1
                minreq = -1
                fragsize = -1
                write()
            }
            val err = IntByReference()
            val ptr = pa.pa_simple_new(
                null,
                "Valen",
                PA_STREAM_PLAYBACK,
                null,
                "Music",
                spec,
                null,
                attr,
                err,
            )
            if (ptr == null) return@runCatching false
            handle = ptr
            true
        }.getOrDefault(false)
    }

    override fun write(samples: FloatArray, frames: Int): Boolean {
        val pa = pulseSimple ?: return false
        val ptr = handle ?: return false
        if (frames <= 0) return true
        val sampleCount = frames * channels
        val bytes = sampleCount.toLong() * 4L
        var mem = nativeBuf
        if (mem == null || nativeBufBytes < bytes) {
            mem?.close()
            mem = Memory(bytes)
            nativeBuf = mem
            nativeBufBytes = bytes
        }
        mem.write(0L, samples, 0, sampleCount)
        val err = IntByReference()
        return runCatching { pa.pa_simple_write(ptr, mem, bytes, err) >= 0 }.getOrDefault(false)
    }

    override fun flush() {
        val pa = pulseSimple ?: return
        val ptr = handle ?: return
        val err = IntByReference()
        runCatching { pa.pa_simple_flush(ptr, err) }
    }

    override fun close() {
        val ptr = handle ?: return
        handle = null
        val pa = pulseSimple
        if (pa != null) {
            val err = IntByReference()
            runCatching { pa.pa_simple_flush(ptr, err) }
            runCatching { pa.pa_simple_free(ptr) }
        }
        nativeBuf?.close()
        nativeBuf = null
        nativeBufBytes = 0L
    }

    @Structure.FieldOrder("format", "rate", "channels")
    class PaSampleSpec : Structure() {
        @JvmField var format: Int = PA_SAMPLE_FLOAT32LE
        @JvmField var rate: Int = 48_000
        @JvmField var channels: Byte = 2
    }

    @Structure.FieldOrder("maxlength", "tlength", "prebuf", "minreq", "fragsize")
    class PaBufferAttr : Structure() {
        @JvmField var maxlength: Int = -1
        @JvmField var tlength: Int = -1
        @JvmField var prebuf: Int = -1
        @JvmField var minreq: Int = -1
        @JvmField var fragsize: Int = -1
    }

    private interface PulseSimpleLib : Library {
        fun pa_simple_new(
            server: String?,
            name: String,
            dir: Int,
            dev: String?,
            streamName: String,
            ss: PaSampleSpec,
            map: Pointer?,
            attr: PaBufferAttr?,
            error: IntByReference?,
        ): Pointer?

        fun pa_simple_write(s: Pointer, data: Pointer, bytes: Long, error: IntByReference?): Int
        fun pa_simple_flush(s: Pointer, error: IntByReference?): Int
        fun pa_simple_free(s: Pointer)
    }

    private interface CLib : Library {
        fun setenv(name: String, value: String, overwrite: Int): Int
    }

    companion object {
        private const val PA_STREAM_PLAYBACK = 1
        private const val PA_SAMPLE_FLOAT32LE = 5

        private val isLinux: Boolean
            get() = System.getProperty("os.name").orEmpty().lowercase().contains("linux")

        private val pulseSimple: PulseSimpleLib? by lazy {
            if (!isLinux) null
            else runCatching { Native.load("pulse-simple", PulseSimpleLib::class.java) }.getOrNull()
        }

        private val cLib: CLib? by lazy {
            if (!isLinux) null
            else runCatching { Native.load("c", CLib::class.java) }.getOrNull()
        }

        /** True when running on Linux and `libpulse-simple` can be loaded. */
        fun isAvailable(): Boolean = pulseSimple != null

        private fun applyPulseEnvProperties() {
            val c = cLib ?: return
            runCatching {
                c.setenv("PULSE_PROP_application.name", "Valen", 1)
                c.setenv("PULSE_PROP_application.id", "app.valen", 1)
                c.setenv("PULSE_PROP_application.icon_name", "valen", 1)
                c.setenv("PULSE_PROP_media.role", "music", 1)
            }
        }

        private fun detectServerLabel(): String {
            val runtime = System.getenv("XDG_RUNTIME_DIR")
            val pipewire = runtime != null && java.io.File(runtime, "pipewire-0").exists()
            return if (pipewire) "Valen Audio · PipeWire" else "Valen Audio · PulseAudio"
        }
    }
}
