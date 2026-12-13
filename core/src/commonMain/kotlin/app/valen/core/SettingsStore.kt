/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import java.io.File
import kotlinx.serialization.json.Json

/**
 * Persistence is given to us by the platform (a file on both): core stays free of platform-specific
 * roots so the same module serves Android and desktop.
 */
class SettingsStore private constructor(
    private val file: SafeJsonFile?,
    private val read: () -> String?,
    private val write: (String) -> Unit,
    async: Boolean = false,
) {
    private val asyncWriter = if (async && file != null) AsyncJsonWriter(file) else null

    constructor(
        read: () -> String?,
        write: (String) -> Unit,
    ) : this(file = null, read = read, write = write, async = false)

    constructor(file: File, async: Boolean = false) : this(file = SafeJsonFile(file), read = { null }, write = {}, async = async)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
        coerceInputValues = true
    }

    private val positionFile: File? = file?.file?.parentFile?.let { File(it, "position.json") }
    @Volatile private var lastPositionWritten: String? = null

    private fun decode(text: String): AppSettings =
        json.decodeFromString<AppSettings>(text).let { s ->
            s.copy(
                favouriteSongs = s.favouriteSongs.map(Track::withLargestArtwork),
                session = s.session?.let { saved ->
                    saved.copy(
                        queue = saved.queue.map(Track::withLargestArtwork),
                        unshuffled = saved.unshuffled?.map(Track::withLargestArtwork),
                    )
                },
            )
        }

    fun load(): AppSettings {
        val target = file
        val loaded = if (target != null) target.load(::decode) { AppSettings() }
        else runCatching { read()?.let(::decode) }.getOrNull() ?: AppSettings()
        val pos = loadPosition()
        val s = loaded.session
        if (pos != null && s != null && pos.first == s.index && pos.second > 0L) {
            return loaded.copy(session = s.copy(positionMs = pos.second))
        }
        return loaded
    }

    fun save(settings: AppSettings) {
        val writer = asyncWriter
        if (writer != null) {
            writer.enqueue { json.encodeToString(settings) }
            return
        }
        val encoded = json.encodeToString(settings)
        val target = file
        if (target != null) {
            runCatching { target.save(encoded) }.onFailure {
                System.err.println("valen: could not save ${target.file.name}: ${it.message}")
            }
        } else {
            runCatching { write(encoded) }
        }
    }

    fun flush() {
        asyncWriter?.flush()
    }

    /** Lightweight single-file position save so 10s playback ticks avoid double-fsyncing full settings.json. */
    fun savePosition(index: Int, positionMs: Long) {
        val target = positionFile ?: return
        val payload = "{\"index\":$index,\"positionMs\":$positionMs}"
        if (payload == lastPositionWritten) return
        lastPositionWritten = payload
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(payload)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun loadPosition(): Pair<Int, Long>? {
        val target = positionFile ?: return null
        if (!target.isFile) return null
        return runCatching {
            val text = target.readText()
            val idx = Regex("\"index\"\\s*:\\s*(-?\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: return null
            val pos = Regex("\"positionMs\"\\s*:\\s*(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: return null
            idx to pos
        }.getOrNull()
    }
}
