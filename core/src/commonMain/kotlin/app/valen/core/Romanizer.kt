/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/**
 * Fast, offline script-aware romanizer for song lyrics:
 * - Korean Hangul → Revised Romanization of Korean
 * - Japanese Hiragana & Katakana → Hepburn romanization
 * - Cyrillic (Russian, Ukrainian, Bulgarian, Serbian) → Latin transliteration
 * - Greek → Latin transliteration
 *
 * Lines containing CJK Hanzi/Kanji or other scripts (Thai, Arabic, Devanagari) are flagged via
 * [needsNetworkRomanization] so [LyricsRomanizer] can use a network transliterator with offline
 * fallback for any kana/hangul mixed into the line.
 */
object Romanizer {

    /** True when [text] contains non-Latin alphabetic/syllabic/logographic characters. */
    fun needsRomanization(text: String): Boolean {
        for (ch in text) {
            // Fast-path: ASCII & Latin-1/Extended-A/B (< U+0370 Greek start) never need romanization
            if (ch.code < 0x0370) continue
            val block = Character.UnicodeBlock.of(ch)
            if (isNonLatinBlock(block)) return true
        }
        return false
    }

    /** True when [text] contains CJK ideographs or scripts that require dictionary/network reading. */
    fun needsNetworkRomanization(text: String): Boolean {
        for (ch in text) {
            // Fast-path: Hebrew starts at U+0590, Arabic U+0600, Devanagari U+0900, Thai U+0E00, CJK U+3400+
            if (ch.code < 0x0590) continue
            val block = Character.UnicodeBlock.of(ch)
            if (block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
                block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
                block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS ||
                block == Character.UnicodeBlock.THAI ||
                block == Character.UnicodeBlock.ARABIC ||
                block == Character.UnicodeBlock.DEVANAGARI ||
                block == Character.UnicodeBlock.HEBREW
            ) {
                return true
            }
        }
        return false
    }

    /** Offline romanization for Hangul, Hiragana, Katakana, Cyrillic, and Greek. */
    fun romanizeOffline(text: String): String {
        if (text.isBlank()) return text
        val out = StringBuilder(text.length * 2)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch in '\uAC00'..'\uD7A3' -> {
                    val end = scanWhile(text, i) { it in '\uAC00'..'\uD7A3' }
                    out.append(romanizeHangulRun(text.substring(i, end)))
                    i = end
                }
                isKana(ch) -> {
                    val end = scanWhile(text, i) { isKana(it) || it == 'ー' }
                    out.append(romanizeKanaRun(text.substring(i, end)))
                    i = end
                }
                ch in '\u0400'..'\u04FF' -> {
                    out.append(CYRILLIC[ch] ?: ch.toString())
                    i++
                }
                ch in '\u0370'..'\u03FF' -> {
                    val pair = if (i + 1 < text.length) text.substring(i, i + 2) else null
                    val dig = pair?.let { GREEK_DIGRAPHS[it] }
                    if (dig != null) {
                        out.append(dig)
                        i += 2
                    } else {
                        out.append(GREEK[ch] ?: ch.toString())
                        i++
                    }
                }
                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun scanWhile(s: String, start: Int, pred: (Char) -> Boolean): Int {
        var idx = start
        while (idx < s.length && pred(s[idx])) idx++
        return idx
    }

    private fun isKana(ch: Char): Boolean =
        ch in '\u3040'..'\u309F' || ch in '\u30A0'..'\u30FF'

    private fun isNonLatinBlock(block: Character.UnicodeBlock?): Boolean = when (block) {
        Character.UnicodeBlock.HANGUL_SYLLABLES,
        Character.UnicodeBlock.HANGUL_JAMO,
        Character.UnicodeBlock.HIRAGANA,
        Character.UnicodeBlock.KATAKANA,
        Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS,
        Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A,
        Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS,
        Character.UnicodeBlock.CYRILLIC,
        Character.UnicodeBlock.GREEK,
        Character.UnicodeBlock.THAI,
        Character.UnicodeBlock.ARABIC,
        Character.UnicodeBlock.DEVANAGARI,
        Character.UnicodeBlock.HEBREW,
        -> true
        else -> false
    }

    // ---- Korean Hangul (Revised Romanization) ----

    private val HANGUL_INITIALS = arrayOf(
        "g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h",
    )
    private val HANGUL_MEDIALS = arrayOf(
        "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i",
    )
    private val HANGUL_FINALS = arrayOf(
        "", "k", "k", "k", "n", "n", "n", "t", "l", "k", "m", "p", "l", "l", "p", "l", "m", "p", "p", "t", "t", "ng", "t", "t", "k", "t", "p", "t",
    )
    private val HANGUL_FINALS_BEFORE_VOWEL = arrayOf(
        "", "g", "kk", "gs", "n", "nj", "nh", "d", "r", "lg", "lm", "lb", "ls", "lt", "lp", "lh", "m", "b", "bs", "s", "ss", "ng", "j", "ch", "k", "t", "p", "h",
    )

    private fun romanizeHangulRun(run: String): String {
        val sb = StringBuilder(run.length * 3)
        for (idx in run.indices) {
            val code = run[idx].code - 0xAC00
            val initial = code / (21 * 28)
            val medial = (code % (21 * 28)) / 28
            val finalIdx = code % 28
            val nextHasNullInitial = idx + 1 < run.length && ((run[idx + 1].code - 0xAC00) / (21 * 28)) == 11
            sb.append(HANGUL_INITIALS[initial])
            sb.append(HANGUL_MEDIALS[medial])
            if (finalIdx > 0) {
                sb.append(if (nextHasNullInitial) HANGUL_FINALS_BEFORE_VOWEL[finalIdx] else HANGUL_FINALS[finalIdx])
            }
        }
        return sb.toString()
    }

    // ---- Japanese Kana (Hepburn) ----

    private fun toHiragana(ch: Char): Char =
        if (ch in '\u30A1'..'\u30F6') (ch.code - 0x60).toChar() else ch

    private fun romanizeKanaRun(run: String): String {
        val hira = buildString(run.length) { run.forEach { append(toHiragana(it)) } }
        val sb = StringBuilder(hira.length * 2)
        var i = 0
        while (i < hira.length) {
            val ch = hira[i]
            // Sokuon (small tsu): doubles the following consonant
            if (ch == 'っ' && i + 1 < hira.length) {
                val nextStr = lookupKana(hira, i + 1).first
                val firstConsonant = nextStr.firstOrNull { it.isLetter() && it !in "aeiou" }
                if (firstConsonant != null) {
                    sb.append(if (nextStr.startsWith("ch")) 't' else firstConsonant)
                }
                i++
                continue
            }
            // Prolonged sound mark (ー): repeats previous vowel
            if (ch == 'ー') {
                val lastVowel = sb.lastOrNull { it in "aeiou" }
                if (lastVowel != null) sb.append(lastVowel)
                i++
                continue
            }
            val (rom, consumed) = lookupKana(hira, i)
            sb.append(rom)
            i += consumed
        }
        return sb.toString()
    }

    private fun lookupKana(s: String, i: Int): Pair<String, Int> {
        if (i + 1 < s.length) {
            val pair = s.substring(i, i + 2)
            KANA_DIGRAPHS[pair]?.let { return it to 2 }
        }
        val single = s[i]
        return (KANA_SINGLE[single] ?: single.toString()) to 1
    }

    private val KANA_DIGRAPHS = mapOf(
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
        "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho",
        "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho",
        "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
        "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
        "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo",
        "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo",
        "ふぁ" to "fa", "ふぃ" to "fi", "ふぇ" to "fe", "ふぉ" to "fo",
        "てぃ" to "ti", "でぃ" to "di", "ゔぁ" to "va", "ゔぃ" to "vi", "ゔぇ" to "ve", "ゔぉ" to "vo",
    )

    private val KANA_SINGLE = mapOf(
        'あ' to "a", 'い' to "i", 'う' to "u", 'え' to "e", 'お' to "o",
        'か' to "ka", 'き' to "ki", 'く' to "ku", 'け' to "ke", 'こ' to "ko",
        'さ' to "sa", 'し' to "shi", 'す' to "su", 'せ' to "se", 'そ' to "so",
        'た' to "ta", 'ち' to "chi", 'つ' to "tsu", 'て' to "te", 'と' to "to",
        'な' to "na", 'に' to "ni", 'ぬ' to "nu", 'ね' to "ne", 'の' to "no",
        'は' to "ha", 'ひ' to "hi", 'ふ' to "fu", 'へ' to "he", 'ほ' to "ho",
        'ま' to "ma", 'み' to "mi", 'む' to "mu", 'め' to "me", 'も' to "mo",
        'や' to "ya", 'ゆ' to "yu", 'よ' to "yo",
        'ら' to "ra", 'り' to "ri", 'る' to "ru", 'れ' to "re", 'ろ' to "ro",
        'わ' to "wa", 'ゐ' to "wi", 'ゑ' to "we", 'を' to "wo", 'ん' to "n",
        'が' to "ga", 'ぎ' to "gi", 'ぐ' to "gu", 'げ' to "ge", 'ご' to "go",
        'ざ' to "za", 'じ' to "ji", 'ず' to "zu", 'ぜ' to "ze", 'ぞ' to "zo",
        'だ' to "da", 'ぢ' to "ji", 'づ' to "zu", 'で' to "de", 'ど' to "do",
        'ば' to "ba", 'び' to "bi", 'ぶ' to "bu", 'べ' to "be", 'ぼ' to "bo",
        'ぱ' to "pa", 'ぴ' to "pi", 'ぷ' to "pu", 'ぺ' to "pe", 'ぽ' to "po",
        'ゔ' to "vu",
        'ぁ' to "a", 'ぃ' to "i", 'ぅ' to "u", 'ぇ' to "e", 'ぉ' to "o",
        'ゃ' to "ya", 'ゅ' to "yu", 'ょ' to "yo", 'ゎ' to "wa",
    )

    // ---- Cyrillic ----

    private val CYRILLIC = mapOf(
        'А' to "A", 'Б' to "B", 'В' to "V", 'Г' to "G", 'Д' to "D", 'Е' to "E", 'Ё' to "Yo",
        'Ж' to "Zh", 'З' to "Z", 'И' to "I", 'Й' to "Y", 'К' to "K", 'Л' to "L", 'М' to "M",
        'Н' to "N", 'О' to "O", 'П' to "P", 'Р' to "R", 'С' to "S", 'Т' to "T", 'У' to "U",
        'Ф' to "F", 'Х' to "Kh", 'Ц' to "Ts", 'Ч' to "Ch", 'Ш' to "Sh", 'Щ' to "Shch",
        'Ъ' to "", 'Ы' to "Y", 'Ь' to "", 'Э' to "E", 'Ю' to "Yu", 'Я' to "Ya",
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "yo",
        'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m",
        'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u",
        'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "shch",
        'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
        'Є' to "Ye", 'І' to "I", 'Ї' to "Yi", 'Ґ' to "G",
        'є' to "ye", 'і' to "i", 'ї' to "yi", 'ґ' to "g",
    )

    // ---- Greek ----

    private val GREEK_DIGRAPHS = mapOf(
        "Ου" to "Ou", "ΟΥ" to "OU", "ου" to "ou", "ού" to "ou",
        "Αι" to "Ai", "αι" to "ai", "αί" to "ai",
        "Ει" to "Ei", "ει" to "ei", "εί" to "ei",
        "Οι" to "Oi", "οι" to "oi", "οί" to "oi",
    )

    private val GREEK = mapOf(
        'Α' to "A", 'Β' to "V", 'Γ' to "G", 'Δ' to "D", 'Ε' to "E", 'Ζ' to "Z", 'Η' to "I",
        'Θ' to "Th", 'Ι' to "I", 'Κ' to "K", 'Λ' to "L", 'Μ' to "M", 'Ν' to "N", 'Ξ' to "X",
        'Ο' to "O", 'Π' to "P", 'Ρ' to "R", 'Σ' to "S", 'Τ' to "T", 'Υ' to "Y", 'Φ' to "F",
        'Χ' to "Ch", 'Ψ' to "Ps", 'Ω' to "O",
        'α' to "a", 'β' to "v", 'γ' to "g", 'δ' to "d", 'ε' to "e", 'ζ' to "z", 'η' to "i",
        'θ' to "th", 'ι' to "i", 'κ' to "k", 'λ' to "l", 'μ' to "m", 'ν' to "n", 'ξ' to "x",
        'ο' to "o", 'π' to "p", 'ρ' to "r", 'σ' to "s", 'ς' to "s", 'τ' to "t", 'υ' to "y",
        'φ' to "f", 'χ' to "ch", 'ψ' to "ps", 'ω' to "o",
        'ά' to "a", 'έ' to "e", 'ή' to "i", 'ί' to "i", 'ό' to "o", 'ύ' to "y", 'ώ' to "o",
    )
}

/** Provides romanized readings for a song's lyric lines (offline algorithmic + optional network transliteration). */
interface LyricsRomanizer {
    suspend fun romanize(lines: List<String>, cacheKey: String? = null): List<String?>
}
