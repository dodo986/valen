/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.serialization.Serializable

/**
 * Credits, background notes, and cross-service metadata for a track, aggregated from keyless
 * public sources (Genius, Wikidata/Wikipedia, Apple Music editorial).
 */
@Serializable
data class TrackInfo(
    val title: String,
    val artist: String,
    val about: String? = null,
    val albumNote: String? = null,
    val releaseDate: String? = null,
    val label: String? = null,
    val writers: List<String> = emptyList(),
    val producers: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val links: List<TrackInfoLink> = emptyList(),
)

@Serializable
data class TrackInfoLink(val label: String, val url: String)

interface TrackInfoCatalog {
    suspend fun infoFor(track: Track): TrackInfo?
}

interface LyricsTranslator {
    suspend fun translate(
        lines: List<String>,
        targetLanguage: String,
        sourceLanguage: String = "auto",
        cacheKey: String? = null,
    ): List<String>?
}

data class TranslationLanguage(val code: String, val label: String)

object TranslationLanguages {
    val all: List<TranslationLanguage> = listOf(
        TranslationLanguage("en", "English"),
        TranslationLanguage("tr", "Turkish"),
        TranslationLanguage("es", "Spanish"),
        TranslationLanguage("fr", "French"),
        TranslationLanguage("de", "German"),
        TranslationLanguage("ja", "Japanese"),
        TranslationLanguage("ko", "Korean"),
        TranslationLanguage("zh-CN", "Chinese (Simplified)"),
        TranslationLanguage("zh-TW", "Chinese (Traditional)"),
        TranslationLanguage("ru", "Russian"),
        TranslationLanguage("pt", "Portuguese"),
        TranslationLanguage("it", "Italian"),
        TranslationLanguage("ar", "Arabic"),
        TranslationLanguage("hi", "Hindi"),
        TranslationLanguage("pl", "Polish"),
        TranslationLanguage("nl", "Dutch"),
        TranslationLanguage("id", "Indonesian"),
        TranslationLanguage("uk", "Ukrainian"),
        TranslationLanguage("sv", "Swedish"),
        TranslationLanguage("el", "Greek"),
    )

    fun labelFor(code: String?): String {
        val trimmed = code?.trim()?.takeIf { it.isNotEmpty() } ?: return "Off"
        return all.firstOrNull { it.code.equals(trimmed, ignoreCase = true) }?.label ?: trimmed.uppercase()
    }
}
