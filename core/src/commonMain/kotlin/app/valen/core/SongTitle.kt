/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/**
 * A title taken apart, so two of them can be compared as songs rather than as text.
 *
 * "Love Story" and "Love Song" are nearly the same text and two songs; "봄날 (Spring Day)" and
 * "Spring Day" share little text and are one. So a title is split into the words that name the song
 * ([main]), what stands beside them in brackets or after a dash ([extras]), and whose take it is
 * ([take]: "Taylor's Version", "Skrillex Remix"), with the advertising and the artist's own name
 * left out.
 */
internal class SongTitle private constructor(
    /** The name of the song alone. */
    val main: String,
    /** The name with its extras, in the order they were written. */
    val full: String,
    val extras: List<String>,
    /** The words that say which edit, mix or live take this is, generic ones ("Radio Edit") aside. */
    val take: Set<String>,
    /** The takes as they were written, for a search field. */
    val takeText: List<String>,
) {
    /** "Pt. 1" and "Pt. 2" differ by a number and by nothing else. */
    private val numbers: Set<String> = full.split(' ').filterTo(mutableSetOf()) { w -> w.isNotEmpty() && w.all(Char::isDigit) }

    /** Which part and whose take this is ("part 2", "taylors"); empty for the song as it is. */
    val variant: String = (PART_NUMBER.findAll(full).map { it.value } + take.sorted()).joinToString(" ")

    /**
     * How surely [other] names the same song, or 0 when it names another. [gap] is how far apart
     * the two lengths are in seconds (null when one is unknown): a title that only nearly agrees
     * needs the length to agree for it.
     */
    fun sameness(other: SongTitle, gap: Double?): Double {
        if (full.compact() == other.full.compact()) return 1.0
        val compatible = gap == null || gap <= NEAR_SECONDS
        val confirmed = gap != null && gap <= TrackMatcher.CLOSE_SECONDS
        // The same name in two scripts: one title carries the other whole, in brackets.
        if (compatible && (other.main in extras || main in other.extras)) return 0.9
        if (numbers != other.numbers) return 0.0
        if (main.compact() == other.main.compact()) {
            // One has a subtitle the other leaves out; two different subtitles prove nothing.
            val oneSided = extras.isEmpty() || other.extras.isEmpty()
            return if (if (oneSided) compatible else confirmed) 0.85 else 0.0
        }
        // A misspelling, a censored letter. "Our Song" and "Your Song" are as close, hence the length.
        val spelling = TrackMatcher.spelling(full, other.full)
        return if (confirmed && spelling >= MIN_SPELLING) spelling else 0.0
    }

    /** Whether [other] is the same take; [gap] as in [sameness]. Which *kind* of take is the matcher's to compare. */
    fun sameTake(other: SongTitle, gap: Double?, sharedKind: Boolean): Boolean = when {
        take == other.take -> true
        // "Live" beside "Live at Wembley", "Remix" beside "Skrillex Remix": the length says.
        sharedKind && (take.isEmpty() || other.take.isEmpty()) -> gap != null && gap <= NEAR_SECONDS
        else -> false
    }

    companion object {
        private const val NEAR_SECONDS = 8.0
        private const val MIN_SPELLING = 0.8

        /** [title] taken apart; [artists] are the names to leave out of it ("Artist - Song"). */
        fun of(title: String, artists: List<String> = emptyList()): SongTitle {
            val artistWords = artists.flatMapTo(mutableSetOf()) { words(it) }
            fun isArtist(text: String): Boolean {
                val w = words(text)
                return w.any { it in artistWords } && w.all { it in artistWords || it in JOINERS }
            }

            val take = mutableSetOf<String>()
            val takeText = mutableListOf<String>()
            val extras = mutableListOf<String>()
            val main = StringBuilder()
            val full = StringBuilder()

            /** Notes [text] as a take or drops it as advertising; false when it is part of the name. */
            fun setAside(text: String, bracketed: Boolean): Boolean {
                val w = words(text)
                if (w.isEmpty() || w.first() in CREDITS || isArtist(text)) return true
                if (w.any { it in TAKES }) {
                    val whose = w.filterNot { it in TAKES || it in GENERIC || YEAR.matches(it) }
                    take += whose
                    if (whose.isNotEmpty() || w.any { it in KINDS }) takeText += text.trim()
                    return true
                }
                return if (bracketed) w.any { it in ADVERTISING } else w.all { it in GENERIC || YEAR.matches(it) }
            }

            val parts = title.split(SEPARATOR).filter { it.isNotBlank() }
            val named = parts.filterNot(::isArtist).ifEmpty { parts.take(1) }
            named.forEachIndexed { index, part ->
                val bare = part.replace(BRACKETED, " ")
                val aside = index > 0 && setAside(bare, bracketed = false)
                var end = 0
                fun name(text: String) {
                    if (aside) return
                    val said = words(text.replace(FEATURING, " ").replace(BARE_ADVERTISING, " ")).joinToString(" ")
                    if (said.isEmpty()) return
                    full.append(said).append(' ')
                    if (index == 0) main.append(said).append(' ') else extras += said
                }
                for (match in BRACKETED.findAll(part)) {
                    name(part.substring(end, match.range.first))
                    val inner = match.groupValues[1]
                    if (!setAside(inner, bracketed = true)) {
                        val said = words(inner).joinToString(" ")
                        extras += said
                        full.append(said).append(' ')
                    }
                    end = match.range.last + 1
                }
                name(part.substring(end))
            }
            val whole = words(title).joinToString(" ")
            val name = main.trim().toString().ifEmpty { full.trim().toString() }.ifEmpty { whole }
            return SongTitle(name, full.trim().toString().ifEmpty { whole }, extras, take, takeText)
        }

        /** The words of [text] with the spellings that vary between catalogues made one. */
        private fun words(text: String): List<String> {
            val plain = text.lowercase()
                .replace('’', '\'').replace('‘', '\'').replace('`', '\'')
                .replace(DROPPED_G, "ing")
                .replace("'", "")
                .replace("&", " and ")
            val raw = TrackMatcher.normalizeText(plain).split(' ').filter { it.isNotEmpty() }
            return raw.mapIndexed { i, word ->
                val afterPart = i > 0 && raw[i - 1] in PARTS
                when {
                    word in PARTS -> "part"
                    word == "n" -> "and"
                    word == "rmx" -> "remix"
                    afterPart && word in COUNTED -> COUNTED.getValue(word)
                    word.length > 1 && word in ROMAN -> ROMAN.getValue(word)
                    afterPart && word in ROMAN -> ROMAN.getValue(word)
                    else -> word
                }
            }
        }

        private fun String.compact(): String = replace(" ", "")

        private val BRACKETED = Regex("""[\(\[\{]([^\)\]\}]*)[\)\]\}]""")
        private val SEPARATOR = Regex("""\s[-–—]\s|\s*\|\s*|\s//\s""")
        private val FEATURING = Regex("""(?:^|\s)(?:feat|ft|featuring)\b.*$""", RegexOption.IGNORE_CASE)
        private val BARE_ADVERTISING =
            Regex("""\s(?:official\s(?:music\s|lyrics?\s)?(?:video|audio|visuali[sz]er|mv)|music\svideo|lyrics?\svideo)\b.*$""", RegexOption.IGNORE_CASE)
        private val DROPPED_G = Regex("""(?<=\p{L}\p{L})in'(?!\p{L})""")
        private val PART_NUMBER = Regex("""\bpart \d+""")
        private val YEAR = Regex("""(?:19|20)\d\d""")

        private val PARTS = setOf("pt", "part", "pts", "parts")
        private val ROMAN = listOf("i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x")
            .withIndex().associate { (i, r) -> r to "${i + 1}" }
        private val COUNTED = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
            .withIndex().associate { (i, r) -> r to "${i + 1}" }

        /** Words that open a credit, not a name: "(feat. …)", "(with …)", "- From the film …". */
        private val CREDITS = setOf("feat", "ft", "featuring", "with", "from", "prod", "produced")
        private val JOINERS = setOf("and", "x", "vs", "feat", "ft", "featuring", "with", "the", "by")

        /** Takes that are another recording of the song; "edit", "mix" and "version" alone are not. */
        private val KINDS = setOf("remix", "live", "acoustic", "instrumental", "demo", "reprise", "extended", "unplugged")
        private val TAKES = KINDS + setOf("version", "edit", "mix")

        private val ADVERTISING = setOf(
            "remaster", "remastered", "mono", "stereo", "deluxe", "explicit", "clean", "bonus", "official",
            "audio", "video", "lyric", "lyrics", "visualizer", "visualiser", "hd", "hq", "4k", "mv",
        )
        private val GENERIC = ADVERTISING + setOf(
            "original", "radio", "single", "album", "standard", "main", "full", "music", "track", "digital", "new",
            "the", "a", "an", "at", "in", "on", "of", "from",
        )
    }
}
