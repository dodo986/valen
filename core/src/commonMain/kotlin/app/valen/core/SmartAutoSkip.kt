/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/** Reason why [SmartAutoSkip] automatically skipped an upcoming track. */
data class AutoSkipDecision(val reason: String, val fromUserRule: Boolean = false)

/**
 * Evaluates both:
 * 1. **Always-on queue hygiene** (back-to-back duplicates, hidden/disliked tracks, repeatedly
 *    early-skipped songs, session skip streaks, and AI slop / foreign drift in generated queues).
 * 2. **Quick Auto Skip dropdown rules** ([AutoSkipConfig]): user-toggled categories (Acoustic,
 *    Acapella, Covers, Instrumental, Remixes, Live, Sped up, Slowed down, Radio/Censored,
 *    Christmas, Liked, Not liked), skipped genres, and specific skipped songs.
 */
object SmartAutoSkip {
    const val MAX_CONSECUTIVE_SKIPS = 12

    private val ACOUSTIC = Regex("""(?i)\b(acoustic|unplugged|stripped|stripped\s+version)\b""")
    private val ACAPELLA = Regex("""(?i)\b(acapella|a\s+cappella|vocals?\s+only)\b""")
    private val COVER = Regex("""(?i)\b(cover|covered\s+by|tribute\s+to)\b""")
    private val INSTRUMENTAL = Regex("""(?i)\b(instrumental|karaoke|backing\s+track|minus\s+one|beat\s+only)\b""")
    private val REMIX = Regex("""(?i)\b(remix|rmx|rework|vip\s+mix|club\s+mix|bootleg|mashup|edit\s+mix|\bflip\b)\b""")
    private val LIVE = Regex("""(?i)(?:\blive\s+(?:at|from|in|on|session|version|recording|performance|concert)\b|\((?:live|concert)\)|\[(?:live|concert)\]|\s-\s*live$)""")
    private val SPED_UP = Regex("""(?i)\b(sped\s*up|speed\s*up|nightcore|fast\s+version)\b""")
    private val SLOWED_DOWN = Regex("""(?i)\b(slowed|slowed\s*\+\s*reverb|chopped\s*(?:&|and)?\s*screwed|reverb\s+version)\b""")
    private val RADIO_CENSORED = Regex("""(?i)\b(radio\s+edit|clean\s+version|clean\s+edit|censored|edited\s+version|\(clean\)|\[clean\])\b""")
    private val CHRISTMAS = Regex("""(?i)\b(christmas|xmas|x-mas|jingle\s+bells|silent\s+night|santa\s+claus|feliz\s+navidad|winter\s+wonderland|mistletoe|sleigh\s+ride|holiday\s+edition|noel|yuletide)\b""")

    /** Evaluates user-configured Auto Skip dropdown rules ([AutoSkipConfig]). */
    fun matchUserRules(
        track: Track,
        config: AutoSkipConfig,
        taste: Taste,
        likedRecordingKeys: Set<String> = emptySet(),
        sourceFrom: String? = null,
    ): AutoSkipDecision? {
        if (!config.enabled) return null
        val rec = recordingKey(track.title, track.artist)

        // 1. Specific skipped songs.
        if (rec.isNotEmpty() && config.skippedSongs.any { it.recordingKey == rec }) {
            return AutoSkipDecision("Auto Skip · song", fromUserRule = true)
        }

        val haystack = buildString {
            append(track.title)
            if (!track.album.isNullOrBlank()) {
                append(' ')
                append(track.album)
            }
        }
        val fullHaystack = "$haystack ${track.artist} ${sourceFrom.orEmpty()}"

        // 2. Category rules (Spicetify-style quick toggles).
        for (rule in config.rules) {
            val hit = when (rule) {
                AutoSkipRule.ACOUSTIC -> ACOUSTIC.containsMatchIn(haystack)
                AutoSkipRule.ACAPELLA -> ACAPELLA.containsMatchIn(haystack)
                AutoSkipRule.COVERS -> COVER.containsMatchIn(haystack) || taste.isCover(track)
                AutoSkipRule.INSTRUMENTAL -> INSTRUMENTAL.containsMatchIn(haystack)
                AutoSkipRule.REMIXES -> REMIX.containsMatchIn(haystack)
                AutoSkipRule.LIVE -> LIVE.containsMatchIn(haystack)
                AutoSkipRule.SPED_UP -> SPED_UP.containsMatchIn(haystack)
                AutoSkipRule.SLOWED_DOWN -> SLOWED_DOWN.containsMatchIn(haystack)
                AutoSkipRule.RADIO_CENSORED -> RADIO_CENSORED.containsMatchIn(haystack)
                AutoSkipRule.CHRISTMAS -> CHRISTMAS.containsMatchIn(fullHaystack)
                AutoSkipRule.LIKED -> rec.isNotEmpty() && rec in likedRecordingKeys
                AutoSkipRule.NOT_LIKED -> rec.isNotEmpty() && rec !in likedRecordingKeys
            }
            if (hit) return AutoSkipDecision("Auto Skip · ${rule.label}", fromUserRule = true)
        }

        // 3. Skipped genres (matches genre name or its catalog keywords against title/artist/album/source).
        if (config.skippedGenres.isNotEmpty()) {
            val lower = fullHaystack.lowercase()
            for (genre in config.skippedGenres) {
                val needle = genre.trim().lowercase()
                if (needle.isEmpty()) continue
                if (matchesGenre(lower, needle, track)) {
                    return AutoSkipDecision("Auto Skip · $genre", fromUserRule = true)
                }
            }
        }
        return null
    }

    private val wordBoundaryCache = java.util.concurrent.ConcurrentHashMap<String, Regex>()

    private fun wordBoundaryRegex(term: String): Regex {
        if (wordBoundaryCache.size > 256) wordBoundaryCache.clear()
        return wordBoundaryCache.computeIfAbsent(term) { Regex("""\b${Regex.escape(it)}\b""") }
    }

    private fun matchesGenre(lowerHaystack: String, genreLower: String, track: Track): Boolean {
        if (wordBoundaryRegex(genreLower).containsMatchIn(lowerHaystack)) return true
        val scripts = SmartMixer.scriptsOf(track.title) + SmartMixer.scriptsOf(track.artist)
        if ((genreLower == "k-pop" || genreLower == "kpop") && SmartMixer.Companion.WritingScript.HANGUL in scripts) return true
        if ((genreLower == "j-pop" || genreLower == "jpop") &&
            (SmartMixer.Companion.WritingScript.KANA in scripts || SmartMixer.Companion.WritingScript.HAN in scripts)
        ) return true
        val hints = GenreCatalog.strongSkipHintsFor(genreLower)
        if (hints.any { h -> wordBoundaryRegex(h).containsMatchIn(lowerHaystack) }) return true
        return false
    }

    /**
     * Combined check used on automatic queue progression: evaluates user Auto Skip rules first,
     * then always-on queue hygiene (duplicates, hidden/disliked, repeatedly skipped, session
     * skip streaks, AI slop & regional drift in generated queues).
     */
    fun decide(
        track: Track,
        previousTrack: Track?,
        taste: Taste,
        settings: AppSettings,
        sessionSkippedArtists: Map<String, Int>,
        sessionSkippedRecordings: Set<String>,
        generatedQueue: Boolean,
        seedArtists: List<String> = emptyList(),
        likedRecordingKeys: Set<String> = emptySet(),
        sourceFrom: String? = null,
    ): AutoSkipDecision? {
        // 1. User's quick Auto Skip dropdown rules (when enabled).
        matchUserRules(track, settings.autoSkip, taste, likedRecordingKeys, sourceFrom)?.let { return it }

        // 2. Always-on default queue hygiene (no toggle needed).
        val rec = recordingKey(track.title, track.artist)
        if (previousTrack != null && rec.isNotEmpty() && rec == recordingKey(previousTrack.title, previousTrack.artist)) {
            return AutoSkipDecision("duplicate")
        }
        if (taste.hidden(track)) {
            return AutoSkipDecision("hidden song")
        }
        if (taste.explicitlyDisliked(track.artist) || (!taste.played(track) && taste.restingArtist(track.artist))) {
            return AutoSkipDecision("disliked artist")
        }
        if (taste.skips(track) >= 2 && taste.skips(track) >= taste.plays(track)) {
            return AutoSkipDecision("skipped often")
        }
        if (generatedQueue) {
            if (rec.isNotEmpty() && rec in sessionSkippedRecordings) {
                return AutoSkipDecision("skipped earlier")
            }
            val credits = Taste.creditsOf(track.artist)
            if (credits.any { (sessionSkippedArtists[it] ?: 0) >= 2 }) {
                return AutoSkipDecision("skipped this artist")
            }
            if (!taste.played(track)) {
                if (settings.podcasts.hideFromMusicFeed && PodcastDetector.isPodcast(track, settings.podcasts)) {
                    return AutoSkipDecision("podcast filtered")
                }
                val seedKeys = seedArtists.map(Taste::artistKey).filter { it.isNotEmpty() }.toSet()
                if (settings.filterAiSlop && (AiSlopFilter.isSlopTrack(track) || AiSlopFilter.isCreditStuffedSlop(track, seedKeys, taste))) {
                    return AutoSkipDecision("AI slop")
                }
                if (SmartMixer.derivative(track, taste)) {
                    return AutoSkipDecision("unofficial upload")
                }
                val hasScriptContext = seedArtists.isNotEmpty() ||
                    taste.favouriteArtists.isNotEmpty() ||
                    taste.favouriteTracks.isNotEmpty() ||
                    taste.topArtists(1).isNotEmpty()
                if (hasScriptContext) {
                    val allowedScripts = SmartMixer.allowedScriptsFor(seedArtists, emptyList(), taste)
                    val scripts = SmartMixer.scriptsOf(track.title) + SmartMixer.scriptsOf(track.artist)
                    if (scripts.any { it !in allowedScripts }) {
                        return AutoSkipDecision("outside your taste")
                    }
                }
            }
        }
        return null
    }
}
