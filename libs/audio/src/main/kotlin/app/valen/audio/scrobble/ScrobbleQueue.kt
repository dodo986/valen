/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio.scrobble

import app.valen.core.ScrobbleService
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class QueuedScrobble(
    val service: ScrobbleService,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationSec: Int = 0,
    val timestampSec: Long,
)

/** Persistent bounded (50-track) offline queue for failed or offline scrobbles. */
class ScrobbleQueue(
    private val file: File,
    private val maxEntries: Int = 50,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val items = ArrayList<QueuedScrobble>()

    init {
        load()
    }

    @Synchronized
    fun size(): Int = items.size

    @Synchronized
    fun snapshot(): List<QueuedScrobble> = items.toList()

    @Synchronized
    fun enqueueInMemory(entry: QueuedScrobble) {
        items += entry
        while (items.size > maxEntries) {
            items.removeAt(0)
        }
    }

    @Synchronized
    fun enqueue(entry: QueuedScrobble) {
        enqueueInMemory(entry)
        save()
    }

    @Synchronized
    fun persist() {
        save()
    }

    @Synchronized
    fun removeAll(sent: List<QueuedScrobble>) {
        if (sent.isEmpty()) return
        val sentSet = sent.toSet()
        items.removeAll { it in sentSet }
        save()
    }

    private fun load() {
        if (!file.exists()) return
        runCatching {
            val loaded = json.decodeFromString<List<QueuedScrobble>>(file.readText())
            items.clear()
            items.addAll(loaded.takeLast(maxEntries))
        }
    }

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(items))
            tmp.renameTo(file)
        }
    }
}
