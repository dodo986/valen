/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/** Section grouping for curated browse cards on the Search screen. */
enum class SearchBrowseGroup { Mood, Genre }

/**
 * One curated Mood/Moment or Genre browse card on the Search screen. Each card carries its own
 * OKLCH hue seed (rendered dark and muted via Valen's tonal system), a Material icon key for
 * fallback sleeves, a search query for hydrating covers/tracks, and a [SmartSpec] for 1-tap mixes.
 */
data class SearchCategory(
    val id: String,
    val title: String,
    val subtitle: String,
    val group: SearchBrowseGroup,
    val hueDegrees: Float,
    val chromaScale: Float = 1f,
    val iconKey: String,
    val searchQuery: String,
    val mixSpec: SmartSpec,
)

/**
 * Curated moods, moments, and genres for Search's browse wall. Pure common data with zero network
 * calls so Frame 1 on Search is always populated.
 */
object SearchCatalog {
    val moods: List<SearchCategory> = listOf(
        mood("mood-chill", "Chill", "Soft & unhurried", 235f, 0.65f, "spa", "chill vibes", listOf("Lo-fi", "Ambient", "R&B")),
        mood("mood-commute", "Commute", "Easy drive & rhythm", 88f, 0.95f, "directions_car", "indie road trip", listOf("Indie", "Pop", "Electronic")),
        mood("mood-energize", "Energize", "Pulse & bright hooks", 72f, 0.85f, "bolt", "upbeat electronic", listOf("Electronic", "House", "Dance")),
        mood("mood-feel-good", "Feel good", "Warm & sunny cuts", 142f, 0.85f, "wb_sunny", "feel good indie pop", listOf("Pop", "Indie", "Funk")),
        mood("mood-focus", "Focus", "Steady & instrumental", 210f, 0.25f, "headphones", "lofi study focus", listOf("Lo-fi", "Ambient", "Classical")),
        mood("mood-gaming", "Gaming", "Fast synths & bass", 255f, 0.45f, "sports_esports", "synthwave gaming", listOf("Electronic", "Hyperpop", "Hip hop")),
        mood("mood-party", "Party", "Loud rooms & late hours", 292f, 0.85f, "nightlife", "party dance hits", listOf("Dance", "Hip hop", "Pop")),
        mood("mood-romance", "Romance", "Slow & close", 22f, 0.95f, "favorite", "slow r&b romance", listOf("R&B", "Soul", "Indie")),
        mood("mood-sad", "Sad", "Quiet & rainy", 240f, 0.20f, "water_drop", "sad indie acoustic", listOf("Indie", "Alternative", "Acoustic")),
        mood("mood-sleep", "Sleep", "Drift off slowly", 285f, 0.75f, "bedtime", "sleep ambient calm", listOf("Ambient", "Classical", "Lo-fi")),
        mood("mood-workout", "Workout", "Heavy pace & drive", 58f, 0.90f, "fitness_center", "workout hip hop energy", listOf("Hip hop", "Electronic", "Rock")),
        mood("mood-late-night", "Late night", "After midnight cuts", 200f, 0.65f, "nights_stay", "late night r&b chill", listOf("R&B", "Ambient", "Electronic")),
    )

    val genres: List<SearchCategory> = listOf(
        genre("genre-indie", "Indie", "Guitars & hazy rooms", 145f, 0.85f, "graphic_eq", "indie rock"),
        genre("genre-electronic", "Electronic", "Synths & late clubs", 230f, 0.90f, "bolt", "electronic house"),
        genre("genre-hiphop", "Hip hop", "Drums & verses", 52f, 0.90f, "headphones", "hip hop essentials"),
        genre("genre-alternative", "Alternative", "Left-of-centre cuts", 275f, 0.70f, "blur_on", "alternative rock"),
        genre("genre-lofi", "Lo-fi", "Tape hiss & study", 68f, 0.55f, "nightlight", "lofi beats"),
        genre("genre-rock", "Rock", "Loud amps & riffs", 24f, 0.90f, "album", "classic rock"),
        genre("genre-rnb", "R&B", "Warm bass & vocals", 325f, 0.80f, "favorite", "r&b vibes"),
        genre("genre-pop", "Pop", "Bright choruses", 350f, 0.80f, "auto_awesome", "pop hits"),
        genre("genre-jazz", "Jazz", "Brass & midnight rooms", 78f, 0.75f, "music_note", "midnight jazz"),
        genre("genre-classical", "Classical", "Strings & grand halls", 220f, 0.22f, "piano", "classical piano"),
        genre("genre-metal", "Metal", "Heavy & fast", 260f, 0.28f, "whatshot", "metal riffs"),
        genre("genre-ambient", "Ambient", "Slow drift & space", 188f, 0.70f, "spa", "ambient space"),
        genre("genre-soul", "Soul", "Velvet & horns", 40f, 0.85f, "favorite", "neo soul"),
        genre("genre-blues", "Blues", "Slow bends & grit", 242f, 0.85f, "queue_music", "modern blues"),
        genre("genre-funk", "Funk", "Pocket bass & groove", 85f, 0.85f, "graphic_eq", "funk groove"),
        genre("genre-hyperpop", "Hyperpop", "Glitch & bright hooks", 308f, 0.85f, "auto_awesome", "hyperpop"),
        genre("genre-acoustic", "Acoustic", "Wood, strings & voice", 56f, 0.65f, "music_note", "acoustic chill"),
        genre("genre-soundtracks", "Soundtracks", "Scores & themes", 215f, 0.60f, "movie", "film soundtrack score"),
    )

    val all: List<SearchCategory> = moods + genres

    fun byId(id: String): SearchCategory? = all.firstOrNull { it.id == id }

    /**
     * Merges personalized candidate lists in priority order for Search's "Recommended for you"
     * rail, deduplicated by [recordingKey] and optionally excluding tracks already shown in active
     * search results so no song appears twice on screen.
     */
    fun recommendedTracks(
        forYou: List<Track>,
        repeat: List<Track>,
        favourites: List<Track>,
        recent: List<Track>,
        excludeRecordingKeys: Set<String> = emptySet(),
        limit: Int = 8,
    ): List<Track> {
        if (limit <= 0) return emptyList()
        val seen = HashSet<String>(excludeRecordingKeys)
        val out = ArrayList<Track>(limit)
        fun append(list: List<Track>) {
            for (track in list) {
                if (out.size >= limit) return
                val rec = recordingKey(track.title, track.artist)
                if (seen.add(rec)) {
                    out += track
                }
            }
        }
        append(forYou)
        append(repeat)
        append(favourites)
        append(recent)
        return out
    }

    private fun mood(
        id: String,
        title: String,
        subtitle: String,
        hueDegrees: Float,
        chromaScale: Float,
        iconKey: String,
        searchQuery: String,
        genres: List<String>,
    ) = SearchCategory(
        id = id,
        title = title,
        subtitle = subtitle,
        group = SearchBrowseGroup.Mood,
        hueDegrees = hueDegrees,
        chromaScale = chromaScale,
        iconKey = iconKey,
        searchQuery = searchQuery,
        mixSpec = SmartSpec(
            sources = setOf(SmartSource.Genres),
            genres = genres,
            size = 25,
            discovery = 0.7f,
        ),
    )

    private fun genre(
        id: String,
        title: String,
        subtitle: String,
        hueDegrees: Float,
        chromaScale: Float,
        iconKey: String,
        searchQuery: String,
    ) = SearchCategory(
        id = id,
        title = title,
        subtitle = subtitle,
        group = SearchBrowseGroup.Genre,
        hueDegrees = hueDegrees,
        chromaScale = chromaScale,
        iconKey = iconKey,
        searchQuery = searchQuery,
        mixSpec = SmartSpec(
            sources = setOf(SmartSource.Genres),
            genres = listOf(title),
            size = 25,
            discovery = 0.7f,
        ),
    )
}
