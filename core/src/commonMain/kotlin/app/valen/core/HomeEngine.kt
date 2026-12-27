/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlin.random.Random

/** Kind of curated mix offered on Home. */
enum class HomeMixKind { Daily, Discovery, TimeOfDay, Artist, Mood }

/** A mix recipe shown on Home and built on demand when tapped. */
data class HomeMixRecipe(
    val id: String,
    val kind: HomeMixKind,
    val number: String?,
    val title: String,
    val subtitle: String,
    val seeds: List<String>,
    val artworkUrls: List<String>,
    val spec: SmartSpec,
)

/** A quick-pick mood tile in Home's mood tuner widget. */
data class HomeMood(
    val id: String,
    val label: String,
    val subtitle: String,
    val iconKey: String,
    val spec: SmartSpec,
)

/** A sound / genre sticker in Home's Explore section. */
data class ExploreGenre(
    val name: String,
    val subtitle: String,
    val iconKey: String,
)

/** Listening pulse summary shown in Home's pulse widget. */
data class HomePulse(
    val todayMs: Long,
    val weekMs: Long,
    val last7Days: List<Long>,
    val streakDays: Int,
    val totalPlays: Int,
    val topArtist: String?,
    val topArtistArt: String?,
    val peakHour: Int?,
)

/** One tile in Home's quick-access grid. */
sealed interface QuickAccessItem {
    val id: String

    data class SavedPlaylist(val playlist: Playlist) : QuickAccessItem {
        override val id: String get() = "saved:${playlist.id}"
    }

    data class AccountPlaylist(val ref: PlaylistRef) : QuickAccessItem {
        override val id: String get() = "account:${ref.sourceKey}"
    }

    data class Mix(val recipe: HomeMixRecipe) : QuickAccessItem {
        override val id: String get() = "mix:${recipe.id}"
    }

    data class Artist(val name: String, val artworkUrl: String?) : QuickAccessItem {
        override val id: String get() = "artist:${artistKey(name)}"
    }

    data class Action(val actionId: String, val title: String, val subtitle: String) : QuickAccessItem {
        override val id: String get() = "action:$actionId"
    }
}

/**
 * Pure, deterministic generator for Home's widgets, daily mixes, editorial artist mixes, mood
 * tuner, rediscoveries, persistent recents, and quick-access grid. Runs entirely on local state
 * (zero network) so Frame 1 on Home is always fast and populated for both new and existing users.
 */
object HomeEngine {
    /** Diverse starter artists for brand-new users and empty-taste exploration. */
    val StarterArtists: List<String> = listOf(
        "Daft Punk",
        "Tame Impala",
        "Frank Ocean",
        "Radiohead",
        "Kendrick Lamar",
        "Billie Eilish",
        "Arctic Monkeys",
        "Gorillaz",
        "SZA",
        "Fred again..",
        "Lana Del Rey",
        "Tyler, The Creator",
        "Mitski",
        "Joji",
        "Burial",
        "Linkin Park",
    )

    /** Tactile genre/sound stickers shown in Explore by sound (sorted by taste at runtime). */
    val ExploreGenres: List<ExploreGenre> = listOf(
        ExploreGenre("Indie rock", "Guitars & hazy rooms", "graphic_eq"),
        ExploreGenre("Alternative", "Left-of-centre cuts", "blur_on"),
        ExploreGenre("Shoegaze", "Walls of reverb & fuzz", "blur_on"),
        ExploreGenre("Post-punk", "Cold bass & sharp drums", "album"),
        ExploreGenre("Midwest emo", "Twinkly riffs & confession", "graphic_eq"),
        ExploreGenre("Punk", "Fast, loud & raw", "whatshot"),
        ExploreGenre("Electronic", "Synths & late clubs", "bolt"),
        ExploreGenre("Hip hop", "Drums & verses", "headphones"),
        ExploreGenre("Lo-fi", "Tape hiss & study", "nightlight"),
        ExploreGenre("Bedroom pop", "Lo-fi hooks & tape warmth", "nightlight"),
        ExploreGenre("Rock", "Loud amps & riffs", "album"),
        ExploreGenre("R&B", "Warm bass & vocals", "favorite"),
        ExploreGenre("Ambient", "Slow drift & space", "spa"),
        ExploreGenre("Metal", "Heavy & fast", "whatshot"),
        ExploreGenre("Hyperpop", "Glitch & bright hooks", "auto_awesome"),
        ExploreGenre("Breakcore", "Chopped breaks & chaos", "whatshot"),
    )

    /** Returns [ExploreGenres] ranked so sounds closest to the listener's taste appear first. */
    fun exploreGenresFor(taste: Taste, log: ListeningLog): List<ExploreGenre> =
        GenreCatalog.sortedForTaste(taste, log, ExploreGenres)

    /** Builds Daily Mixes, Discovery Mix, and Time-of-Day Mix deterministically for [today] and [hour]. */
    fun dailyMixes(
        taste: Taste,
        log: ListeningLog,
        favouriteSongs: List<Track>,
        today: Long,
        hour: Int,
    ): List<HomeMixRecipe> {
        val topArtists = taste.topArtists(12)
        val rng = Random(today * 31 + 986)

        if (topArtists.size < 2) {
            return starterDailyMixes(hour)
        }

        val pool = topArtists.toMutableList()
        if (pool.size > 3) {
            val head = pool.first()
            val tail = pool.drop(1).shuffled(rng)
            pool.clear()
            pool.add(head)
            pool.addAll(tail)
        }

        val clusters = ArrayList<List<String>>(3)
        val clusterCount = minOf(3, maxOf(1, (pool.size + 1) / 2))
        val chunkSize = (pool.size / clusterCount).coerceIn(2, 4)
        var cursor = 0
        for (i in 0 until clusterCount) {
            val end = if (i == clusterCount - 1) minOf(pool.size, cursor + 4) else minOf(pool.size, cursor + chunkSize)
            if (cursor < end) {
                clusters += pool.subList(cursor, end).toList()
                cursor = end
            } else if (pool.isNotEmpty()) {
                val shifted = pool.drop(i % pool.size) + pool.take(i % pool.size)
                clusters += shifted.take(minOf(3, pool.size))
            }
        }

        val out = ArrayList<HomeMixRecipe>(5)
        clusters.forEachIndexed { i, seeds ->
            val num = "0${i + 1}"
            val subtitle = when {
                seeds.size >= 3 -> "${seeds[0]}, ${seeds[1]} and more"
                seeds.size == 2 -> "${seeds[0]} and ${seeds[1]}"
                else -> seeds.firstOrNull().orEmpty()
            }
            val art = collectArtwork(seeds, log, favouriteSongs, limit = 4)
            out += HomeMixRecipe(
                id = "daily-$num",
                kind = HomeMixKind.Daily,
                number = num,
                title = "Daily mix $num",
                subtitle = subtitle,
                seeds = seeds,
                artworkUrls = art,
                spec = SmartSpec(
                    sources = setOf(SmartSource.Artists),
                    artists = seeds,
                    size = 30,
                    discovery = 0.45f + i * 0.05f,
                ),
            )
        }

        val discoveryArt = collectArtwork(topArtists.take(6), log, favouriteSongs, limit = 4)
        out += HomeMixRecipe(
            id = "discovery",
            kind = HomeMixKind.Discovery,
            number = null,
            title = "Discovery mix",
            subtitle = "Fresh voices near ${topArtists.first()}",
            seeds = topArtists.take(4),
            artworkUrls = discoveryArt,
            spec = SmartSpec(
                sources = setOf(SmartSource.Favourites, SmartSource.MostPlayed),
                size = 30,
                discovery = 0.92f,
            ),
        )

        val window = timeWindow(hour)
        val windowArtists = artistsForHourRange(log, today, window.hours, taste)
            .ifEmpty { topArtists.take(3) }
        val timeArt = collectArtwork(windowArtists, log, favouriteSongs, limit = 4)
        out += HomeMixRecipe(
            id = "time-${window.id}",
            kind = HomeMixKind.TimeOfDay,
            number = null,
            title = window.title,
            subtitle = "${windowArtists.take(2).joinToString(", ")} · ${window.genres.first()}",
            seeds = windowArtists.take(3),
            artworkUrls = timeArt,
            spec = SmartSpec(
                sources = setOf(SmartSource.Favourites, SmartSource.MostPlayed, SmartSource.Genres),
                genres = window.genres,
                size = 30,
                discovery = 0.55f,
            ),
        )

        return out
    }

    /** Tall editorial "$artist mix" recipes (up to 4) rotated gently by [today]. */
    fun artistMixes(
        taste: Taste,
        log: ListeningLog,
        favouriteSongs: List<Track>,
        today: Long,
    ): List<HomeMixRecipe> {
        val base = taste.topArtists(8)
        val chosen = if (base.isNotEmpty()) {
            val shift = if (base.size > 4) Math.floorMod(today, base.size.toLong()).toInt() else 0
            val rotated = base.drop(shift) + base.take(shift)
            rotated.take(4)
        } else {
            val shift = Math.floorMod(today, StarterArtists.size.toLong()).toInt()
            val rotated = StarterArtists.drop(shift) + StarterArtists.take(shift)
            rotated.take(4)
        }
        return chosen.map { artist ->
            val key = artistKey(artist)
            val art = collectArtwork(listOf(artist), log, favouriteSongs, limit = 1)
            val subtitle = if (base.isNotEmpty()) {
                "Sounds like $artist and close peers"
            } else {
                "Popular cuts & similar artists"
            }
            HomeMixRecipe(
                id = "artist-$key",
                kind = HomeMixKind.Artist,
                number = null,
                title = "$artist mix",
                subtitle = subtitle,
                seeds = listOf(artist),
                artworkUrls = art,
                spec = SmartSpec(
                    sources = setOf(SmartSource.Artists),
                    artists = listOf(artist),
                    size = 30,
                    discovery = 0.6f,
                ),
            )
        }
    }

    /** Curated 4 moods for the Mood Tuner widget, adapted to [hour] and whether the user has taste data. */
    fun moods(hour: Int, hasTaste: Boolean): List<HomeMood> {
        val late = hour >= 21 || hour < 5
        val sourcesWithTaste = if (hasTaste) {
            setOf(SmartSource.Favourites, SmartSource.MostPlayed, SmartSource.Genres)
        } else {
            setOf(SmartSource.Genres)
        }
        return listOf(
            HomeMood(
                id = "mood-focus",
                label = "Focus",
                subtitle = "Lo-fi & ambient",
                iconKey = "headphones",
                spec = SmartSpec(
                    sources = setOf(SmartSource.Genres),
                    genres = listOf("Lo-fi", "Ambient"),
                    size = 25,
                    discovery = 0.65f,
                ),
            ),
            HomeMood(
                id = "mood-energy",
                label = "High energy",
                subtitle = "Pulse & drive",
                iconKey = "bolt",
                spec = SmartSpec(
                    sources = sourcesWithTaste,
                    genres = listOf("Electronic", "House", "Hip hop"),
                    size = 25,
                    discovery = 0.55f,
                ),
            ),
            HomeMood(
                id = if (late) "mood-night" else "mood-chill",
                label = if (late) "Late night" else "Chill",
                subtitle = if (late) "Soft & unhurried" else "Easy listening",
                iconKey = "nightlight",
                spec = SmartSpec(
                    sources = sourcesWithTaste,
                    genres = listOf("R&B", "Indie", "Ambient"),
                    size = 25,
                    discovery = 0.5f,
                ),
            ),
            if (hasTaste) {
                HomeMood(
                    id = "mood-comfort",
                    label = "Comfort",
                    subtitle = "Only familiar cuts",
                    iconKey = "favorite",
                    spec = SmartSpec(
                        sources = setOf(SmartSource.Favourites, SmartSource.MostPlayed),
                        size = 25,
                        discovery = 0.08f,
                    ),
                )
            } else {
                HomeMood(
                    id = "mood-fresh",
                    label = "Fresh finds",
                    subtitle = "New sounds now",
                    iconKey = "auto_awesome",
                    spec = SmartSpec(
                        sources = setOf(SmartSource.Genres),
                        genres = listOf("Indie", "Electronic", "Alternative"),
                        size = 25,
                        discovery = 0.95f,
                    ),
                )
            },
        )
    }

    /**
     * Forgotten favourites: songs heard genuinely in the past that have not been played in the
     * last 10 days. Requires at least 5 logged days so new listeners aren't shown yesterday's songs.
     */
    fun rediscover(
        log: ListeningLog,
        taste: Taste,
        today: Long,
        limit: Int = 12,
    ): List<Track> {
        if (log.daily.size < 5) return emptyList()
        val recentKeys = HashSet<String>()
        for (age in 0 until 10) {
            val day = log.daily[(today - age).toString()] ?: continue
            recentKeys.addAll(day.songs.keys)
        }
        return log.songs.entries.asSequence()
            .filter { (key, song) ->
                if (key in recentKeys) return@filter false
                if (song.genMs * 2 > song.ms) return@filter false
                val realPlays = (song.plays - song.genPlays).coerceAtLeast(0)
                if (realPlays < 2 && song.ms - song.genMs < 180_000L) return@filter false
                if ((log.skips[key] ?: 0) >= song.plays.coerceAtLeast(1)) return@filter false
                true
            }
            .sortedByDescending { (_, song) -> song.ms - song.genMs }
            .mapNotNull { (key, song) ->
                val track = song.track(key) ?: return@mapNotNull null
                if (taste.hidden(track) || taste.dislikes(track.artist)) return@mapNotNull null
                track
            }
            .distinctBy { recordingKey(it.title, it.artist) }
            .take(limit)
            .toList()
    }

    /**
     * Persistent recently played tracks: current session history first, then recent tracks from
     * [ListeningLog.daily] newest-day-first so the shelf survives restarts and idle launches.
     */
    fun recentTracks(
        queue: List<Track>,
        index: Int,
        log: ListeningLog,
        currentKey: String?,
        limit: Int = 12,
    ): List<Track> {
        val out = ArrayList<Track>(limit)
        val seenRec = HashSet<String>()
        fun accept(track: Track) {
            if (out.size >= limit) return
            if (currentKey != null && track.key == currentKey) return
            val rec = recordingKey(track.title, track.artist)
            if (rec in seenRec) return
            seenRec += rec
            out += track
        }

        if (index > 0 && queue.isNotEmpty()) {
            val upto = index.coerceAtMost(queue.size)
            for (i in upto - 1 downTo 0) {
                accept(queue[i])
                if (out.size >= limit) return out
            }
        }

        val orderedDays = log.daily.entries
            .mapNotNull { (dayStr, day) -> dayStr.toLongOrNull()?.let { it to day } }
            .sortedByDescending { it.first }
        for ((_, day) in orderedDays) {
            val dayKeys = day.songs.entries.sortedByDescending { it.value }.map { it.key }
            for (key in dayKeys) {
                val track = log.songs[key]?.track(key) ?: continue
                accept(track)
                if (out.size >= limit) return out
            }
        }
        return out
    }

    /** Listening pulse for the last 7 days, streak, peak hour, and top artist. */
    fun pulse(log: ListeningLog, today: Long): HomePulse {
        val todayMs = maxOf(log.daily[today.toString()]?.ms ?: 0L, log.days[today.toString()] ?: 0L)
        val last7 = (6 downTo 0).map { offset ->
            val d = (today - offset).toString()
            maxOf(log.daily[d]?.ms ?: 0L, log.days[d] ?: 0L)
        }
        val weekMs = last7.sum()

        var streak = 0
        val start = if (todayMs >= STREAK_MIN_DAY_MS) today else today - 1
        var cursor = start
        while (true) {
            val d = cursor.toString()
            val ms = maxOf(log.daily[d]?.ms ?: 0L, log.days[d] ?: 0L)
            if (ms < STREAK_MIN_DAY_MS) break
            streak++
            cursor--
            if (streak >= 365) break
        }

        val artistWeek = HashMap<String, Long>()
        val hourWeek = LongArray(24)
        for (offset in 0..6) {
            val day = log.daily[(today - offset).toString()] ?: continue
            for ((key, ms) in day.songs) {
                val artist = log.songs[key]?.artist ?: continue
                artistWeek[artist] = (artistWeek[artist] ?: 0L) + ms
            }
            for ((h, ms) in day.hours) {
                if (h in 0..23) hourWeek[h] += ms
            }
        }
        val topArtist = artistWeek.maxByOrNull { it.value }?.key
            ?: log.topArtists(1).firstOrNull()?.first
        val topArtistArt = topArtist?.let { log.artworkFor(it) }
        val peakHour = if (hourWeek.sum() > 0L) hourWeek.indices.maxByOrNull { hourWeek[it] } else null

        return HomePulse(
            todayMs = todayMs,
            weekMs = weekMs,
            last7Days = last7,
            streakDays = streak,
            totalPlays = log.plays,
            topArtist = topArtist,
            topArtistArt = topArtistArt,
            peakHour = peakHour,
        )
    }

    /**
     * Quick-access grid tiles: Liked songs first, then saved & account playlists, Daily Mix, top
     * artist, and balanced starter actions when a new user has fewer than 4 items.
     */
    fun quickAccess(
        saved: List<Playlist>,
        accountRefs: List<PlaylistRef>,
        log: ListeningLog,
        dailyMixes: List<HomeMixRecipe>,
        topArtists: List<String>,
        artistArtwork: Map<String, String?>,
        limit: Int = 8,
    ): List<QuickAccessItem> {
        val out = ArrayList<QuickAccessItem>(limit)
        val liked = saved.firstOrNull { it.isLiked && it.tracks.isNotEmpty() }
        if (liked != null) {
            out += QuickAccessItem.SavedPlaylist(liked)
        }
        val sortedSaved = saved
            .filter { it.id != liked?.id && it.tracks.isNotEmpty() }
            .sortedWith(
                compareByDescending<Playlist> { log.playlists[it.name] ?: 0L }
                    .thenByDescending { it.addedAt },
            )
        for (playlist in sortedSaved.take(4)) {
            if (out.size >= limit) break
            out += QuickAccessItem.SavedPlaylist(playlist)
        }
        for (ref in accountRefs.take(2)) {
            if (out.size >= limit) break
            out += QuickAccessItem.AccountPlaylist(ref)
        }
        for (mix in dailyMixes.take(2)) {
            if (out.size >= limit) break
            if (out.size < 4 || out.none { it is QuickAccessItem.Mix }) {
                out += QuickAccessItem.Mix(mix)
            }
        }
        val leadArtist = topArtists.firstOrNull()
        if (leadArtist != null && out.size < limit && out.size < 6) {
            out += QuickAccessItem.Artist(leadArtist, artistArtwork[leadArtist] ?: log.artworkFor(leadArtist))
        }

        fun addAction(actionId: String, title: String, subtitle: String) {
            if (out.size < 4 && out.none { it is QuickAccessItem.Action && it.actionId == actionId }) {
                out += QuickAccessItem.Action(actionId, title, subtitle)
            }
        }

        if (out.size < 4) {
            if (saved.isEmpty() && accountRefs.isEmpty()) {
                addAction("new-mix", "New smart mix", "Build by taste")
                addAction("import", "Import playlist", "Paste a link")
            }
            for (mix in dailyMixes) {
                if (out.size >= 4) break
                if (out.none { it is QuickAccessItem.Mix && it.recipe.id == mix.id }) {
                    out += QuickAccessItem.Mix(mix)
                }
            }
            addAction("new-mix", "New smart mix", "Build by taste")
            addAction("import", "Import playlist", "Paste a link")
            addAction("search", "Search music", "All services")
        }

        val capped = out.take(limit)
        // Avoid a lone trailing tile in a 2-column phone grid when > 2 tiles are present.
        return if (capped.size > 2 && capped.size % 2 == 1) capped.dropLast(1) else capped
    }

    private fun starterDailyMixes(hour: Int): List<HomeMixRecipe> {
        val window = timeWindow(hour)
        return listOf(
            HomeMixRecipe(
                id = "daily-01",
                kind = HomeMixKind.Daily,
                number = "01",
                title = "Daily mix 01",
                subtitle = "Daft Punk, Tame Impala and more",
                seeds = listOf("Daft Punk", "Tame Impala", "Fred again.."),
                artworkUrls = emptyList(),
                spec = SmartSpec(
                    sources = setOf(SmartSource.Artists),
                    artists = listOf("Daft Punk", "Tame Impala", "Fred again.."),
                    size = 25,
                    discovery = 0.5f,
                ),
            ),
            HomeMixRecipe(
                id = "daily-02",
                kind = HomeMixKind.Daily,
                number = "02",
                title = "Daily mix 02",
                subtitle = "Frank Ocean, SZA, Kendrick Lamar",
                seeds = listOf("Frank Ocean", "SZA", "Kendrick Lamar"),
                artworkUrls = emptyList(),
                spec = SmartSpec(
                    sources = setOf(SmartSource.Artists),
                    artists = listOf("Frank Ocean", "SZA", "Kendrick Lamar"),
                    size = 25,
                    discovery = 0.5f,
                ),
            ),
            HomeMixRecipe(
                id = "daily-03",
                kind = HomeMixKind.Daily,
                number = "03",
                title = "Daily mix 03",
                subtitle = "Radiohead, Arctic Monkeys, Mitski",
                seeds = listOf("Radiohead", "Arctic Monkeys", "Mitski"),
                artworkUrls = emptyList(),
                spec = SmartSpec(
                    sources = setOf(SmartSource.Artists),
                    artists = listOf("Radiohead", "Arctic Monkeys", "Mitski"),
                    size = 25,
                    discovery = 0.5f,
                ),
            ),
            HomeMixRecipe(
                id = "time-${window.id}",
                kind = HomeMixKind.TimeOfDay,
                number = null,
                title = window.title,
                subtitle = "${window.genres.joinToString(", ")} selection",
                seeds = emptyList(),
                artworkUrls = emptyList(),
                spec = SmartSpec(
                    sources = setOf(SmartSource.Genres),
                    genres = window.genres,
                    size = 25,
                    discovery = 0.7f,
                ),
            ),
        )
    }

    private fun collectArtwork(
        artists: List<String>,
        log: ListeningLog,
        favouriteSongs: List<Track>,
        limit: Int,
    ): List<String> {
        val urls = ArrayList<String>(limit)
        val seen = HashSet<String>()
        for (artist in artists) {
            val key = artistKey(artist)
            log.artworkFor(artist)?.let { url ->
                if (seen.add(url)) urls += url
            }
            if (urls.size >= limit) return urls
            favouriteSongs.firstOrNull {
                it.artworkUrl != null && Taste.creditsOf(it.artist).contains(key)
            }?.artworkUrl?.let { url ->
                if (seen.add(url)) urls += url
            }
            if (urls.size >= limit) return urls
        }
        if (urls.size < limit && artists.isNotEmpty()) {
            val artistKeys = artists.map(::artistKey).toSet()
            log.songs.values.asSequence()
                .filter { it.artworkUrl != null && Taste.creditsOf(it.artist).any { c -> c in artistKeys } }
                .sortedByDescending { it.ms }
                .forEach { song ->
                    val url = song.artworkUrl ?: return@forEach
                    if (seen.add(url)) urls += url
                    if (urls.size >= limit) return urls
                }
        }
        return urls
    }

    private fun artistsForHourRange(
        log: ListeningLog,
        today: Long,
        hours: IntRange,
        taste: Taste,
    ): List<String> {
        val scores = HashMap<String, Long>()
        for (offset in 0 until 14) {
            val day = log.daily[(today - offset).toString()] ?: continue
            val windowMs = hours.sumOf { day.hours[it] ?: 0L }
            if (windowMs <= 0L) continue
            val totalDay = day.ms.coerceAtLeast(1L).toDouble()
            val share = (windowMs / totalDay).coerceIn(0.0, 1.0)
            for ((key, songMs) in day.songs) {
                val song = log.songs[key] ?: continue
                val real = (songMs - (day.genSongs[key] ?: 0L)).coerceAtLeast(0L)
                if (real <= 0L) continue
                val clean = Taste.cleanName(artistsIn(song.artist).firstOrNull() ?: song.artist)
                if (clean.isEmpty() || taste.dislikes(clean)) continue
                scores[clean] = (scores[clean] ?: 0L) + (real * share).toLong()
            }
        }
        return scores.entries.sortedByDescending { it.value }.map { it.key }.take(4)
    }

    private data class TimeWindow(val id: String, val title: String, val hours: IntRange, val genres: List<String>)

    private fun timeWindow(hour: Int): TimeWindow = when (hour) {
        in 5..11 -> TimeWindow("morning", "Morning mix", 5..11, listOf("Indie", "Pop"))
        in 12..17 -> TimeWindow("afternoon", "Afternoon mix", 12..17, listOf("Electronic", "Alternative"))
        in 18..22 -> TimeWindow("evening", "Evening mix", 18..22, listOf("R&B", "Indie"))
        else -> TimeWindow("night", "Late night mix", 0..4, listOf("Lo-fi", "Ambient"))
    }

    private const val STREAK_MIN_DAY_MS = 60_000L
}
