/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/**
 * Heuristic filter that catches AI-generated slop tracks, Suno/Udio content farms, SEO mood-spam
 * channels, and release-flood bot profiles while sparing legitimate human/underground artists.
 *
 * Never blocks a track the user already played or an artist they explicitly favourited/named;
 * callers enforce those overrides.
 */
object AiSlopFilter {
    /** Explicit AI generator / generative-music disclosures in titles, albums, or artist names. */
    private val EXPLICIT_AI = Regex(
        """(?i)(?:^|[\s(\[|/_\-·•])(?:""" +
            """suno(?:\s*ai|\s*v\d+(?:\.\d+)?)?|udio(?:\s*ai)?|""" +
            """ai[\s\-]?(?:generated|music|song|songs|cover|covers|version|remix|vocals?|voice|beats?|lofi|lo-fi|rap|rock|metal|phonk|pop|jazz|blues|country|ballad|chanson|artist|band|singer|project|slop)|""" +
            """(?:made|created|generated|produced)\s+(?:with|by|using)\s+(?:ai|suno|udio)|""" +
            """rvc\s*(?:ai|cover|model)?|boomy|mubert|riffusion|stable\s*audio|musicgen|soundraw|beatoven|loudly\s*ai|""" +
            """нейросеть|нейромузыка|сгенерировано\s*ии|ии[\s\-]?музыка|суно|""" +
            """yapay\s*zeka(?:\s*müzik|\s*şarkı)?""" +
            """)(?:$|[\s)\]|/_\-·•.,!?])""",
    )

    /** Generic functional/SEO content-farm artist or album names (e.g. "Deep Sleep Music 432Hz"). */
    private val SEO_FARM_NAME = Regex(
        """(?i)\b(?:432\s*hz|528\s*hz|396\s*hz|741\s*hz|852\s*hz|963\s*hz|binaural\s+beats?|solfeggio|isochronic|""" +
            """(?:relaxing|sleeping?|deep\s+sleep|study|focus|meditation|healing|calming|zen|spa|massage|yoga|workout|gym|gaming|coding|background)\s+""" +
            """(?:piano\s+|guitar\s+|ambient\s+|lofi\s+|lo-fi\s+|rain\s+|nature\s+|chill\s+)?""" +
            """(?:music|beats?|sounds?|vibes?|melodies|tracks?|frequencies|therapy|zone|radio|playlist|channel|collective|project|factory|lab|studio)s?)\b""",
    )

    /** Suspicious year-stamped SEO spam titles (e.g. "Dark Phonk 2025", "Chill Beats 2026"). */
    private val YEAR_SLOP_TITLE = Regex(
        """(?i)\b(?:phonk|lofi|lo-fi|chill|study|sleep|focus|relaxing|ambient|synthwave|cyberpunk|workout|gym|sigma|drift)\s+(?:music|beats?|vibes?|mix|radio|type)?\s*202[4-9]\b""",
    )

    /** Bio/about self-disclosures on AI-artist profiles. */
    private val AI_BIO = Regex(
        """(?i)\b(?:ai[\s\-]generated|generated\s+(?:with|by|using)\s+ai|made\s+(?:with|by|using)\s+(?:ai|suno|udio)|""" +
            """suno\s*ai|udio\s*ai|artificial\s+intelligence\s+music|virtual\s+ai\s+artist|ai\s+music\s+(?:project|creator|artist|experiment)|""" +
            """нейросеть|создано\s+с\s+помощью\s+ии|сгенерировано\s+ии|yapay\s+zeka)\b""",
    )

    /** Returns true when track metadata alone identifies AI-generated or content-farm slop. */
    fun isSlopTrack(track: Track): Boolean {
        if (EXPLICIT_AI.containsMatchIn(track.title)) return true
        if (EXPLICIT_AI.containsMatchIn(track.artist)) return true
        val album = track.album
        if (!album.isNullOrBlank() && EXPLICIT_AI.containsMatchIn(album)) return true
        if (SEO_FARM_NAME.containsMatchIn(track.artist)) return true
        if (YEAR_SLOP_TITLE.containsMatchIn(track.title)) return true
        if (!album.isNullOrBlank() && YEAR_SLOP_TITLE.containsMatchIn(album)) return true
        return false
    }

    /**
     * Detects AI/spam credit-stuffing tracks where 4+ artists are listed, the primary artist is
     * completely unknown to the user, and a familiar/seed artist name is buried as a later credit
     * (e.g. "igor bird, Loko G, Maniac, Coyote Winter Summer" riding in under "Maniac").
     */
    fun isCreditStuffedSlop(track: Track, seedKeys: Set<String>, taste: Taste): Boolean {
        if (taste.played(track)) return false
        val credits = Taste.creditsOf(track.artist)
        if (credits.size < 4) return false
        val primary = credits.first()
        val primaryKnown = primary in seedKeys ||
            taste.trust(primary) >= 0.25f ||
            taste.artistScore(primary) >= 1f
        if (primaryKnown) return false
        val anyLaterKnown = credits.drop(1).any { it in seedKeys || taste.trust(it) >= 0.25f || taste.artistScore(it) >= 1f }
        // Only flag when an unknown primary act stuffs 4+ credits to piggyback on a buried name.
        return anyLaterKnown || credits.size >= 5
    }

    /**
     * Returns true when an [ArtistProfile] looks like an AI music content farm or ghost squatter:
     * - explicitly reported 0 monthly listeners (unverified ghost/AI-hijack profile),
     * - tiny unverified ghost profile (< 25 monthly listeners with <= 2 tracks & <= 2 releases),
     * - self-disclosed AI in artist name or bio,
     * - SEO functional-music farm name,
     * - extreme post-2023 release-flooding (e.g. 10+ releases in a single year >= 2024 on a small
     *   unverified profile, or 16+ releases in a single year >= 2024 on any profile).
     */
    fun isSlopProfile(profile: ArtistProfile): Boolean {
        val name = profile.artist.name
        if (EXPLICIT_AI.containsMatchIn(name) || SEO_FARM_NAME.containsMatchIn(name)) return true
        val about = profile.about
        if (!about.isNullOrBlank() && AI_BIO.containsMatchIn(about)) return true

        // An account with zero songs AND zero releases (e.g. a personal YouTube playlist channel
        // like "KYS · 0 followers · 4 playlists") is not a musician/artist catalog.
        if (profile.topTracks.isEmpty() && profile.releases.isEmpty()) return true

        val listeners = profile.monthlyListeners
        val followers = profile.followers
        if (!profile.verified) {
            // Explicitly 0 monthly listeners (classic Spotify AI-slop / name-squatter ghost profile).
            if (listeners == 0L) return true
            if (listeners != null && listeners < 25L && profile.topTracks.size <= 2 && profile.releases.size <= 2) return true
            // Explicitly 0 followers on a YouTube Music channel with almost no catalog.
            if (listeners == null && followers == 0L && profile.topTracks.size <= 2) return true
        }

        val dated = profile.releases.mapNotNull { it.year }
        if (dated.size >= 8) {
            val recentYears = dated.filter { it >= AI_ERA_START_YEAR }
            val byYear = recentYears.groupingBy { it }.eachCount()
            val maxInOneRecentYear = byYear.values.maxOrNull() ?: 0
            val earliestYear = dated.minOrNull() ?: 0
            val followers = profile.followers ?: profile.monthlyListeners ?: 0L
            // Extreme release-flood in the Suno/Udio era (2024+):
            // 16+ releases in a single year is an unmistakable automated upload mill.
            if (maxInOneRecentYear >= 16) return true
            // Brand-new (2024+) unverified profile flooding 10+ releases in one year.
            if (!profile.verified && earliestYear >= AI_ERA_START_YEAR && maxInOneRecentYear >= 10 && followers < 50_000L) {
                return true
            }
            // High-volume unverified profile where >= 85% of releases are 2024+ and >= 12 total.
            if (!profile.verified && recentYears.size >= 12 && recentYears.size * 100 / dated.size >= 85 && followers < 25_000L) {
                return true
            }
        }

        // If a majority of the artist's own top tracks trip the track-level AI filter, drop the profile.
        val top = profile.topTracks
        if (top.size >= 3 && top.count(::isSlopTrack) * 2 >= top.size) return true
        return false
    }

    private const val AI_ERA_START_YEAR = 2024
}
