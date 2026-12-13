/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.core.AutoEqCatalog
import app.valen.core.AutoEqFitter
import app.valen.core.AutoEqHeadphone
import app.valen.core.AutoEqHeadphoneEntry
import app.valen.core.AutoEqTuning
import app.valen.core.ParametricPreset
import app.valen.core.ParametricPresets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URLEncoder

enum class HeadphoneForm { OverEar, InEar, Earbud }

data class AutoEqEntry(
    val name: String,
    val source: String,
    val rig: String?,
    val path: String,
    val form: HeadphoneForm,
) {
    val sourceLabel: String get() = if (rig != null) "$source · $rig" else source
}

data class AutoEqModel(
    val name: String,
    val entries: List<AutoEqEntry>,
) {
    internal val searchKey: String = normalizeAutoEq(name)
    internal val compactKey: String = searchKey.replace(" ", "")
    val form: HeadphoneForm get() = entries.first().form
}

class AutoEqMeasurement(
    val entry: AutoEqEntry,
    val frequencies: DoubleArray,
    val raw: DoubleArray,
    val target: DoubleArray,
    val preset: ParametricPreset,
)

/**
 * Fetches & caches the `jaakkopasanen/AutoEq` headphone index (~9,000 models) and per-model
 * measured curves + ParametricEQ presets using Valen's shared [OkHttpClient].
 */
class AutoEqRepository(
    private val dir: File,
    private val http: OkHttpClient,
) : AutoEqCatalog {
    private val indexMutex = Mutex()
    @Volatile private var models: List<AutoEqModel>? = null
    private val entriesById = java.util.concurrent.ConcurrentHashMap<String, AutoEqEntry>()

    override suspend fun search(query: String, limit: Int): List<AutoEqHeadphone> {
        val all = models()
        val matched = if (query.isBlank()) all.take(limit) else search(all, query).take(limit)
        return matched.map { m ->
            AutoEqHeadphone(
                name = m.name,
                form = m.form.name,
                entries = m.entries.map { e ->
                    entriesById[e.path] = e
                    AutoEqHeadphoneEntry(id = e.path, source = e.source, rig = e.rig)
                },
            )
        }
    }

    override suspend fun presetFor(entryId: String, tuning: AutoEqTuning): ParametricPreset {
        val entry = entriesById[entryId] ?: models().firstNotNullOfOrNull { m -> m.entries.firstOrNull { it.path == entryId } }
            ?: throw IOException("Unknown AutoEQ entry")
        val m = measurement(entry)
        return AutoEqFitter.correction(
            name = entry.name,
            frequencies = m.frequencies,
            raw = m.raw,
            target = m.target,
            defaultPreset = m.preset,
            tuning = tuning,
        )
    }

    suspend fun models(refresh: Boolean = false): List<AutoEqModel> = indexMutex.withLock {
        if (!refresh) models?.let { return it }
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            val file = File(dir, "INDEX.md")
            val stale = !file.exists() || System.currentTimeMillis() - file.lastModified() > INDEX_MAX_AGE_MS
            val text = if (refresh || stale) {
                runCatching { download("$RESULTS_BASE/INDEX.md") }
                    .onSuccess { file.writeText(it) }
                    .getOrNull() ?: file.takeIf { it.exists() }?.readText()
                    ?: throw IOException("Couldn't reach the AutoEq database")
            } else {
                file.readText()
            }
            parseIndex(text).also { models = it }
        }
    }

    suspend fun measurement(entry: AutoEqEntry): AutoEqMeasurement = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val folder = entry.path.substringAfterLast('/')
        val base = "$RESULTS_BASE/" + entry.path.split('/').joinToString("/") { encodePathSegment(it) }
        val cacheKey = entry.path.hashCode().toUInt().toString(16)
        val csv = cached("$cacheKey.csv") { download("$base/${encodePathSegment("$folder.csv")}") }
        val txt = cached("$cacheKey.txt") { download("$base/${encodePathSegment("$folder ParametricEQ.txt")}") }
        parseMeasurement(entry, csv, txt)
    }

    private inline fun cached(name: String, fetch: () -> String): String {
        val file = File(dir, name)
        if (file.exists() && file.length() > 0) return file.readText()
        return fetch().also { file.writeText(it) }
    }

    private fun download(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", "Valen/1.0").build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("AutoEq ${response.code} for $url")
            return response.body.string()
        }
    }

    companion object {
        private const val RESULTS_BASE = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results"
        private const val INDEX_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

        fun search(all: List<AutoEqModel>, query: String): List<AutoEqModel> {
            val q = normalizeAutoEq(query)
            if (q.isBlank()) return all
            val words = q.split(' ').filter { it.isNotEmpty() }
            val compact = q.replace(" ", "")
            return all.filter { model ->
                words.all { model.searchKey.contains(it) } || model.compactKey.contains(compact)
            }.sortedBy { if (it.searchKey.startsWith(q) || it.compactKey.startsWith(compact)) 0 else 1 }
        }

        internal fun parseIndex(text: String): List<AutoEqModel> {
            val entries = ArrayList<AutoEqEntry>(9000)
            text.lineSequence().forEach { line ->
                if (!line.startsWith("- [")) return@forEach
                val nameEnd = line.indexOf("](./")
                if (nameEnd < 0) return@forEach
                val pathEnd = line.indexOf(") by ", nameEnd)
                if (pathEnd < 0) return@forEach
                val name = line.substring(3, nameEnd)
                val path = percentDecode(line.substring(nameEnd + 4, pathEnd))
                val by = line.substring(pathEnd + 5).trim()
                val on = by.indexOf(" on ")
                val source = if (on >= 0) by.substring(0, on) else by
                val rig = if (on >= 0) by.substring(on + 4) else null
                val rigFolder = path.split('/').getOrNull(1).orEmpty().lowercase()
                val form = when {
                    "earbud" in rigFolder -> HeadphoneForm.Earbud
                    "in-ear" in rigFolder -> HeadphoneForm.InEar
                    else -> HeadphoneForm.OverEar
                }
                entries += AutoEqEntry(name, source, rig, path, form)
            }
            return entries
                .groupBy { it.name }
                .map { (name, list) -> AutoEqModel(name, list) }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }

        internal fun parseMeasurement(entry: AutoEqEntry, csv: String, txt: String): AutoEqMeasurement {
            val lines = csv.lineSequence().filter { it.isNotBlank() }.toList()
            val header = lines.first().split(',').map { it.trim().lowercase() }
            val fi = header.indexOf("frequency")
            val ri = header.indexOf("raw")
            val ti = header.indexOf("target")
            if (fi < 0 || ri < 0) throw IOException("Unreadable AutoEq measurement")
            val rows = lines.drop(1).mapNotNull { row ->
                val cells = row.split(',')
                val f = cells.getOrNull(fi)?.toDoubleOrNull() ?: return@mapNotNull null
                val r = cells.getOrNull(ri)?.toDoubleOrNull() ?: return@mapNotNull null
                val t = if (ti >= 0) cells.getOrNull(ti)?.toDoubleOrNull() ?: 0.0 else 0.0
                Triple(f, r, t)
            }
            return AutoEqMeasurement(
                entry = entry,
                frequencies = DoubleArray(rows.size) { rows[it].first },
                raw = DoubleArray(rows.size) { rows[it].second },
                target = DoubleArray(rows.size) { rows[it].third },
                preset = ParametricPresets.parseAutoEq(txt, entry.name),
            )
        }
    }
}

private fun encodePathSegment(segment: String): String =
    URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

internal fun percentDecode(text: String): String {
    if ('%' !in text) return text
    val bytes = ByteArrayOutputStream(text.length)
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (ch == '%' && i + 2 <= text.lastIndex) {
            val hex = text.substring(i + 1, i + 3).toIntOrNull(16)
            if (hex != null) {
                bytes.write(hex)
                i += 3
                continue
            }
        }
        bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
        i++
    }
    return bytes.toString(Charsets.UTF_8.name())
}

internal fun normalizeAutoEq(text: String): String {
    val out = StringBuilder(text.length)
    var space = true
    for (ch in text) {
        if (ch.isLetterOrDigit()) {
            out.append(ch.lowercaseChar())
            space = false
        } else if (!space) {
            out.append(' ')
            space = true
        }
    }
    return out.trimEnd().toString()
}
