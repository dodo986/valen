/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/** A named family of related genres for clean browsing and sorting in Mix builder & Home. */
data class GenreGroup(
    val name: String,
    val genres: List<ExploreGenre>,
)

/**
 * Organized genre taxonomy and taste-based genre ranking.
 *
 * Genres are grouped cleanly instead of dumped into one flat list, and ranked against the
 * listener's actual library & listening history so genres matching their taste surface first.
 */
object GenreCatalog {
    val Groups: List<GenreGroup> = listOf(
        GenreGroup(
            name = "Rock & Indie",
            genres = listOf(
                ExploreGenre("Indie rock", "Guitars & hazy rooms", "graphic_eq"),
                ExploreGenre("Alternative", "Left-of-centre cuts", "blur_on"),
                ExploreGenre("Shoegaze", "Walls of reverb & fuzz", "blur_on"),
                ExploreGenre("Post-punk", "Cold bass & sharp drums", "album"),
                ExploreGenre("Midwest emo", "Twinkly riffs & confession", "graphic_eq"),
                ExploreGenre("Punk", "Fast, loud & raw", "whatshot"),
                ExploreGenre("Grunge", "Heavy guitars & grit", "album"),
                ExploreGenre("Bedroom pop", "Lo-fi hooks & tape warmth", "nightlight"),
                ExploreGenre("Dream pop", "Soft synths & drift", "spa"),
                ExploreGenre("Rock", "Loud amps & riffs", "album"),
                ExploreGenre("Metal", "Heavy & fast", "whatshot"),
            ),
        ),
        GenreGroup(
            name = "Electronic & Underground",
            genres = listOf(
                ExploreGenre("Hyperpop", "Glitch & bright hooks", "auto_awesome"),
                ExploreGenre("Digicore", "Bitcrushed & underground", "auto_awesome"),
                ExploreGenre("Electronic", "Synths & late clubs", "bolt"),
                ExploreGenre("Lo-fi", "Tape hiss & study", "nightlight"),
                ExploreGenre("Ambient", "Slow drift & space", "spa"),
                ExploreGenre("Phonk", "Cowbells & 808 drive", "bolt"),
                ExploreGenre("House", "Four-on-the-floor pulse", "bolt"),
                ExploreGenre("Techno", "Hypnotic & industrial", "bolt"),
                ExploreGenre("Drum and bass", "Fast breaks & sub bass", "bolt"),
                ExploreGenre("Synthwave", "Neon & analog night", "nightlight"),
                ExploreGenre("Breakcore", "Chopped breaks & chaos", "whatshot"),
            ),
        ),
        GenreGroup(
            name = "Hip-hop & R&B",
            genres = listOf(
                ExploreGenre("Hip hop", "Drums & verses", "headphones"),
                ExploreGenre("Underground rap", "Raw beats & left-field", "headphones"),
                ExploreGenre("Cloud rap", "Hazy pads & slow 808s", "nightlight"),
                ExploreGenre("R&B", "Warm bass & vocals", "favorite"),
                ExploreGenre("Soul", "Rich grooves & horns", "favorite"),
                ExploreGenre("Funk", "Tight bass & bounce", "graphic_eq"),
                ExploreGenre("Pop", "Hooks & bright chorus", "auto_awesome"),
            ),
        ),
        GenreGroup(
            name = "Jazz, Global & More",
            genres = listOf(
                ExploreGenre("Jazz", "Brass, swing & late night", "headphones"),
                ExploreGenre("Classical", "Strings & piano", "spa"),
                ExploreGenre("J-pop", "Japanese pop & rock", "auto_awesome"),
                ExploreGenre("K-pop", "Korean pop & hooks", "auto_awesome"),
                ExploreGenre("Latin", "Rhythm & warmth", "graphic_eq"),
                ExploreGenre("Afrobeats", "Percussion & groove", "bolt"),
                ExploreGenre("Reggae", "Dub & steady offbeat", "spa"),
                ExploreGenre("Country", "Acoustic & storytelling", "album"),
            ),
        ),
    )

    val AllGenres: List<ExploreGenre> = Groups.flatMap { it.genres }

    /** Keywords in track titles, albums, or artist names that hint toward a genre family. */
    private val GenreHints: Map<String, List<String>> = mapOf(
        "Indie rock" to listOf("indie", "slacker", "garage", "loser", "school", "february", "bedroom", "rock"),
        "Alternative" to listOf("alt", "alternative", "weird", "ghost", "skull", "sorrow", "apathy"),
        "Shoegaze" to listOf("gaze", "shoegaze", "fuzz", "haze", "blur", "dream", "static", "silence"),
        "Post-punk" to listOf("post-punk", "goth", "coldwave", "darkwave", "concrete", "shadow", "night"),
        "Midwest emo" to listOf("emo", "midwest", "heartbreak", "hate", "forever", "alone", "cry", "sad"),
        "Punk" to listOf("punk", "incelcore", "epunk", "riot", "dead", "trash", "anarchy", "noise", "crust"),
        "Grunge" to listOf("grunge", "sludge", "dirt", "bleed", "sewer", "rust"),
        "Bedroom pop" to listOf("bedroom", "tape", "lo-fi", "lofi", "diary", "room", "sleep", "pillow"),
        "Dream pop" to listOf("dream", "cloud", "velvet", "moon", "star", "soft", "fade"),
        "Hyperpop" to listOf("hyperpop", "glitch", "100", "cyber", "pixel", "2000", "club", "angel"),
        "Digicore" to listOf("digicore", "scenecore", "plugg", "nightcore", "drain", "xoxo"),
        "Lo-fi" to listOf("lofi", "lo-fi", "chill", "tape", "rain", "study", "dust"),
        "Electronic" to listOf("synth", "electro", "club", "rave", "bass", "mix", "neon"),
        "Ambient" to listOf("ambient", "drift", "drone", "space", "echo", "void"),
        "Phonk" to listOf("phonk", "drift", "memphis", "mane", "killa"),
        "Breakcore" to listOf("breakcore", "dnb", "jungle", "amen", "sewer", "cyber"),
        "Hip hop" to listOf("rap", "lil ", "young ", "trap", "hood", "prod", "freestyle"),
        "Underground rap" to listOf("plugg", "rage", "opium", "underground", "cloud", "drain"),
        "Metal" to listOf("metal", "death", "doom", "black", "thrash", "core", "blood", "skull"),
        "R&B" to listOf("r&b", "soul", "velvet", "lover", "slow", "midnight"),
        "J-pop" to listOf("anime", "tokyo", "shibuya"),
        "K-pop" to listOf("seoul", "kpop"),
    )

    /** Strong unambiguous keywords used when a user explicitly adds a genre to Auto Skip. */
    private val StrongSkipHints: Map<String, List<String>> = mapOf(
        "christmas" to listOf("christmas", "xmas", "jingle bells", "santa", "feliz navidad", "noel"),
        "country" to listOf("country", "honky tonk", "nashville", "bluegrass"),
        "classical" to listOf("symphony", "concerto", "sonata", "philharmonic", "orchestra", "beethoven", "mozart", "chopin", "vivaldi", "bach"),
        "phonk" to listOf("phonk", "brazilian phonk", "drift phonk", "funk proibidão"),
        "lo-fi" to listOf("lofi", "lo-fi", "study beats"),
        "jazz" to listOf("jazz", "bebop", "bossa nova", "quartet", "quintet"),
        "metal" to listOf("death metal", "black metal", "thrash metal", "metalcore", "deathcore", "heavy metal"),
        "hyperpop" to listOf("hyperpop", "glitchcore"),
        "breakcore" to listOf("breakcore"),
        "latin" to listOf("reggaeton", "bachata", "salsa", "cumbia", "corridos"),
        "afrobeats" to listOf("afrobeats", "afrobeat", "amapiano"),
        "reggae" to listOf("reggae", "dancehall", "dub mix"),
        "hip hop" to listOf("hip hop", "hip-hop", "freestyle"),
        "r&b" to listOf("r&b", "rnb"),
        "electronic" to listOf("edm", "dubstep", "trance", "techno", "house mix"),
        "pop" to listOf("pop mix", "synthpop", "electropop"),
        "punk" to listOf("punk", "hardcore punk", "pop punk"),
        "shoegaze" to listOf("shoegaze"),
        "midwest emo" to listOf("midwest emo"),
        "indie rock" to listOf("indie rock", "indie pop"),
    )

    fun strongSkipHintsFor(genreLower: String): List<String> = StrongSkipHints[genreLower].orEmpty()

    /** Quick-pick genres offered in the Auto Skip dropdown. */
    val QuickSkipGenres: List<String> = listOf(
        "Pop", "Country", "Christmas", "Phonk", "Classical", "Jazz", "Metal", "K-pop", "Latin", "Lo-fi", "Electronic", "Hip hop",
    )

    /**
     * Sorts [candidates] so genres most aligned with the listener's actual history & favourites
     * appear first, while keeping the default editorial order as tiebreaker.
     */
    fun sortedForTaste(
        taste: Taste,
        log: ListeningLog,
        candidates: List<ExploreGenre> = HomeEngine.ExploreGenres,
    ): List<ExploreGenre> {
        val corpus = buildString {
            taste.favouriteArtists.forEach { append(' ').append(it.lowercase()) }
            taste.topArtists(20).forEach { append(' ').append(it.lowercase()) }
            taste.favouriteTracks.take(25).forEach {
                append(' ').append(it.title.lowercase())
                append(' ').append(it.artist.lowercase())
                it.album?.let { alb -> append(' ').append(alb.lowercase()) }
            }
            taste.onRepeat(30).forEach {
                append(' ').append(it.title.lowercase())
                append(' ').append(it.artist.lowercase())
                it.album?.let { alb -> append(' ').append(alb.lowercase()) }
            }
            log.playlists.keys.take(12).forEach { append(' ').append(it.lowercase()) }
        }
        if (corpus.isBlank()) return candidates

        val allowedScripts = SmartMixer.allowedScriptsFor(emptyList(), emptyList(), taste)
        return candidates.withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<ExploreGenre>> { (_, genre) ->
                    scoreGenre(genre.name, corpus, allowedScripts)
                }.thenBy { it.index },
            )
            .map { it.value }
    }

    private fun scoreGenre(name: String, corpus: String, allowedScripts: Set<SmartMixer.Companion.WritingScript>): Int {
        var score = 0
        val lower = name.lowercase()
        if (lower in corpus) score += 6
        val hints = GenreHints[name].orEmpty()
        for (hint in hints) {
            if (hint in corpus) score += 2
        }
        if (name == "J-pop" && (SmartMixer.Companion.WritingScript.KANA in allowedScripts || SmartMixer.Companion.WritingScript.HAN in allowedScripts)) {
            score += 8
        }
        if (name == "K-pop" && SmartMixer.Companion.WritingScript.HANGUL in allowedScripts) {
            score += 8
        }
        return score
    }
}
