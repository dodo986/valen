/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.LinkedHashMap

/**
 * Lightweight persistent LRU cache of measured track loudness (dB relative to `-14 LUFS`).
 *
 * Once a track without embedded loudness tags (SoundCloud, untagged local files, YouTube tracks
 * lacking metadata) plays for at least 4 seconds of audible audio, [LoudnessLeveler] records its
 * integrated loudness here so every future play starts at exact `-14 LUFS` from sample 0.
 */
class LoudnessCache(
    private val file: File?,
    private val maxEntries: Int = 4_000,
) {
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }
    private val map = object : LinkedHashMap<String, Float>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?): Boolean =
            size > maxEntries
    }

    init {
        load()
    }

    fun get(key: String?): Float? {
        if (key.isNullOrBlank()) return null
        synchronized(lock) { return map[key] }
    }

    fun put(key: String?, relativeDb: Float) {
        if (key.isNullOrBlank() || !relativeDb.isFinite()) return
        val rounded = (relativeDb * 10f).toInt() / 10f
        val changed = synchronized(lock) {
            val prev = map[key]
            if (prev != null && kotlin.math.abs(prev - rounded) < 0.2f) false
            else {
                map[key] = rounded
                true
            }
        }
        if (changed) save()
    }

    private fun load() {
        val f = file ?: return
        if (!f.isFile) return
        runCatching {
            val decoded = json.decodeFromString<Map<String, Float>>(f.readText())
            synchronized(lock) {
                for ((k, v) in decoded) {
                    if (v.isFinite()) map[k] = v
                }
            }
        }
    }

    private fun save() {
        val f = file ?: return
        val snapshot = synchronized(lock) { LinkedHashMap(map) }
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(json.encodeToString(snapshot))
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
