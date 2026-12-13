/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/**
 * CSV import/export compatible with TuneMyMusic, Exportify, and Valen's own playlist CSV.
 */
object CsvTransfer {
    private const val HEADER = "Title,Artist,Album,DurationMs"

    fun export(playlist: Playlist): String = buildString {
        appendLine(HEADER)
        for (track in playlist.tracks) {
            append(escape(track.title))
            append(',')
            append(escape(track.artist))
            append(',')
            append(escape(track.album.orEmpty()))
            append(',')
            append(track.durationMs)
            appendLine()
        }
    }

    fun parse(name: String, csv: String): ReadPlaylist {
        val lines = parseRows(csv).filter { row -> row.any { it.isNotBlank() } }
        if (lines.isEmpty()) return ReadPlaylist(name = name, tracks = emptyList())

        val firstLower = lines.first().map { it.trim().lowercase() }
        val hasHeader = firstLower.any {
            it in setOf("title", "track", "track name", "song", "name")
        }
        val header = if (hasHeader) firstLower else listOf("title", "artist", "album", "durationms")
        val dataRows = if (hasHeader) lines.drop(1) else lines

        val titleIdx = header.indexOfFirst { it in setOf("title", "track", "track name", "song", "name") }.takeIf { it >= 0 } ?: 0
        val artistIdx = header.indexOfFirst { it in setOf("artist", "artist name", "artists", "artist(s)") }.takeIf { it >= 0 } ?: 1
        val albumIdx = header.indexOfFirst { it in setOf("album", "album name") }
        val durIdx = header.indexOfFirst { it in setOf("durationms", "duration_ms", "duration", "track duration (ms)") }

        val tracks = dataRows.mapIndexedNotNull { idx, cols ->
            val title = cols.getOrNull(titleIdx)?.trim().orEmpty()
            val artist = cols.getOrNull(artistIdx)?.trim().orEmpty()
            if (title.isBlank()) return@mapIndexedNotNull null
            val album = if (albumIdx >= 0) cols.getOrNull(albumIdx)?.trim()?.takeIf { it.isNotEmpty() } else null
            val durRaw = if (durIdx >= 0) cols.getOrNull(durIdx)?.trim()?.toLongOrNull() ?: 0L else 0L
            val durMs = if (durRaw in 1L..3_600L) durRaw * 1000L else durRaw
            Track(
                provider = ProviderId.LOCAL,
                id = "csv:$idx:${title.hashCode()}",
                title = title,
                artist = artist.ifBlank { "Unknown Artist" },
                album = album,
                durationMs = durMs,
            )
        }
        return ReadPlaylist(
            name = name.ifBlank { "Imported CSV" },
            tracks = tracks,
            blocked = tracks.map { it.key }.toSet(),
        )
    }

    private fun escape(value: String): String {
        val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        if (!needsQuotes) return value
        return buildString {
            append('"')
            for (ch in value) {
                if (ch == '"') append("\"\"") else append(ch)
            }
            append('"')
        }
    }

    private fun parseRows(csv: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < csv.length) {
            val ch = csv[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < csv.length && csv[i + 1] == '"') {
                        cell.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        row += cell.toString()
                        cell.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < csv.length && csv[i + 1] == '\n') i++
                        row += cell.toString()
                        cell.setLength(0)
                        rows += row
                        row = ArrayList()
                    }
                    '\n' -> {
                        row += cell.toString()
                        cell.setLength(0)
                        rows += row
                        row = ArrayList()
                    }
                    else -> cell.append(ch)
                }
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row += cell.toString()
            rows += row
        }
        return rows
    }
}
