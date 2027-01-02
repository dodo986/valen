/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.serialization.Serializable

/** Crowd-sourced YouTube / YouTube Music segment types from SponsorBlock. */
@Serializable
enum class SponsorCategory(val apiName: String, val label: String) {
    MUSIC_OFFTOPIC("music_offtopic", "Non-music section"),
    SPONSOR("sponsor", "Sponsor"),
    INTRO("intro", "Intro / silence"),
    OUTRO("outro", "Outro / credits"),
    SELF_PROMO("selfpromo", "Self-promotion"),
    INTERACTION("interaction", "Subscribe reminder"),
    PREVIEW("preview", "Preview / recap"),
    FILLER("filler", "Filler / tangent"),
    ;

    companion object {
        fun fromApi(name: String): SponsorCategory? =
            entries.firstOrNull { it.apiName.equals(name, ignoreCase = true) }

        val defaultEnabled: Set<SponsorCategory> = setOf(
            MUSIC_OFFTOPIC,
            SPONSOR,
            INTRO,
            OUTRO,
            SELF_PROMO,
        )
    }
}

/** One skip segment on a YouTube video/song timeline. */
@Serializable
data class SponsorSegment(
    val uuid: String,
    val category: SponsorCategory,
    val startMs: Long,
    val endMs: Long,
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    fun contains(positionMs: Long): Boolean = positionMs in startMs until endMs
}

@Serializable
data class SponsorBlockPrefs(
    val enabled: Boolean = true,
    val categories: Set<SponsorCategory> = SponsorCategory.defaultEnabled,
    /** Show a brief confirmation notice whenever a segment is skipped. */
    val showNotice: Boolean = true,
)

/** Looks up SponsorBlock segments for a YouTube video id. */
interface SponsorBlockCatalog {
    suspend fun segmentsFor(videoId: String, categories: Set<SponsorCategory>): List<SponsorSegment>
}
