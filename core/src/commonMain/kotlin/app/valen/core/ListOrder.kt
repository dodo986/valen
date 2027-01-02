/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import java.text.Normalizer

/** How a playlist's songs are shown: in the list's own order, or sorted by metadata, plays, or service. */
enum class ListOrder {
    Own,
    Title,
    Artist,
    Album,
    Length,
    PlayCount,
    Recent,
    Source,
    DateAdded,
    ;

    /** What the order's chip says, chosen ([reversed] or not) or not chosen at all. */
    fun label(chosen: Boolean, reversed: Boolean): String = when (this) {
        Own -> if (chosen && reversed) "Reversed order" else "Playlist order"
        Length -> when {
            !chosen -> "Length"
            reversed -> "Longest first"
            else -> "Shortest first"
        }
        PlayCount -> when {
            !chosen -> "Plays"
            reversed -> "Most played"
            else -> "Least played"
        }
        Recent -> when {
            !chosen -> "Recent"
            reversed -> "Recently played"
            else -> "Least recent"
        }
        Source -> when {
            !chosen -> "Service"
            reversed -> "Service Z–A"
            else -> "Service A–Z"
        }
        DateAdded -> when {
            !chosen -> "Date added"
            reversed -> "Newest added"
            else -> "Oldest added"
        }
        else -> {
            val name = name
            when {
                !chosen -> name
                reversed -> "$name Z–A"
                else -> "$name A–Z"
            }
        }
    }
}

/**
 * The songs of a list as they are shown. [find] keeps those whose title, artist, album or service
 * holds every word typed, whatever their case or accents; [order] sorts them, and [reversed] turns
 * the sort round (the list's own order reversed is its newest additions first). Each song keeps its
 * place in the list ([IndexedValue.index]): two copies of one song are told apart by it, and a
 * sort's ties keep the list's own order.
 */
fun arrangeSongs(
    tracks: List<Track>,
    order: ListOrder,
    reversed: Boolean = false,
    find: String = "",
    stats: ListeningStats? = null,
    providerFilter: ProviderId? = null,
): List<IndexedValue<Track>> {
    val words = fold(find).split(' ').filter { it.isNotEmpty() }
    val kept = tracks.withIndex().filter { (_, t) ->
        if (providerFilter != null && t.provider != providerFilter) return@filter false
        if (words.isEmpty()) return@filter true
        val text = fold("${t.title} ${t.artist} ${t.album.orEmpty()} ${t.provider.label}")
        words.all { it in text }
    }
    val log = stats?.log?.value
    val playsByRec = rememberStatsPlays(log)
    val recentDayByKey = rememberStatsRecentDay(log)
    fun playsOf(t: Track): Int = log?.songs?.get(t.key)?.plays ?: playsByRec[recordingKey(t.title, t.artist)] ?: 0
    fun lastPlayedOf(t: Track): Long = recentDayByKey[t.key] ?: log?.songs?.get(t.key)?.first ?: 0L
    val sorted = when (order) {
        ListOrder.Own, ListOrder.DateAdded -> kept
        ListOrder.Title -> kept.sortedWith(compareBy({ fold(it.value.title) }, { it.index }))
        ListOrder.Artist -> kept.sortedWith(compareBy({ fold(it.value.artist) }, { fold(it.value.album.orEmpty()) }, { it.index }))
        ListOrder.Album -> kept.sortedWith(compareBy({ it.value.album.isNullOrBlank() }, { fold(it.value.album.orEmpty()) }, { it.index }))
        // A song whose length is not known goes last, either way round.
        ListOrder.Length -> kept.sortedWith(compareBy({ it.value.durationMs <= 0 }, { it.value.durationMs }, { it.index }))
        ListOrder.PlayCount -> kept.sortedWith(compareBy({ playsOf(it.value) }, { it.index }))
        ListOrder.Recent -> kept.sortedWith(compareBy({ lastPlayedOf(it.value) }, { it.index }))
        ListOrder.Source -> kept.sortedWith(compareBy({ fold(it.value.provider.label) }, { fold(it.value.title) }, { it.index }))
    }
    if (!reversed) return sorted
    return when (order) {
        ListOrder.Length -> sorted.sortedWith(compareBy({ it.value.durationMs <= 0 }, { -it.value.durationMs }, { it.index }))
        ListOrder.PlayCount -> sorted.sortedWith(compareBy({ -playsOf(it.value) }, { it.index }))
        ListOrder.Recent -> sorted.sortedWith(compareBy({ -lastPlayedOf(it.value) }, { it.index }))
        else -> sorted.asReversed()
    }
}

/** Lower case, accents taken off, every run of spaces one: "Beyoncé" and "beyonce" are one word. */
private fun fold(text: String): String =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        .replace(Marks, "")
        .replace(Spaces, " ")
        .trim()

private val Marks = Regex("\\p{M}+")
private val Spaces = Regex("\\s+")

internal fun rememberStatsPlays(log: ListeningLog?): Map<String, Int> {
    if (log == null) return emptyMap()
    val out = HashMap<String, Int>()
    for (s in log.songs.values) {
        val rk = recordingKey(s.title, s.artist)
        if (rk.isNotEmpty()) out[rk] = (out[rk] ?: 0) + s.plays
    }
    return out
}

internal fun rememberStatsRecentDay(log: ListeningLog?): Map<String, Long> {
    if (log == null) return emptyMap()
    val out = HashMap<String, Long>()
    for ((dayStr, day) in log.daily) {
        val dayNum = dayStr.toLongOrNull() ?: continue
        val dayMs = dayNum * 86_400_000L
        for (songKey in day.songs.keys) {
            val prev = out[songKey] ?: 0L
            if (dayMs > prev) out[songKey] = dayMs
        }
    }
    return out
}
