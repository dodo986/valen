/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SearchCatalogTest {
    @Test
    fun `moods and genres have unique ids, valid hues, and non-blank metadata`() {
        assertEquals(12, SearchCatalog.moods.size)
        assertEquals(18, SearchCatalog.genres.size)
        val all = SearchCatalog.all
        assertEquals(all.size, all.map { it.id }.toSet().size)
        for (cat in all) {
            assertTrue(cat.title.isNotBlank(), "${cat.id} title blank")
            assertTrue(cat.subtitle.isNotBlank(), "${cat.id} subtitle blank")
            assertTrue(cat.searchQuery.isNotBlank(), "${cat.id} searchQuery blank")
            assertTrue(cat.iconKey.isNotBlank(), "${cat.id} iconKey blank")
            assertTrue(cat.hueDegrees in 0f..360f, "${cat.id} hue out of range: ${cat.hueDegrees}")
            assertTrue(cat.mixSpec.genres.isNotEmpty(), "${cat.id} mixSpec genres empty")
            assertEquals(cat, SearchCatalog.byId(cat.id))
        }
    }

    @Test
    fun `recommendedTracks preserves priority order, deduplicates recordings, and respects exclusions and limit`() {
        fun track(provider: ProviderId, id: String, title: String, artist: String) =
            Track(provider = provider, id = id, title = title, artist = artist)

        val a1 = track(ProviderId.SPOTIFY, "1", "Midnight City", "M83")
        val a2 = track(ProviderId.YOUTUBE_MUSIC, "2", "midnight city", "M83")
        val b = track(ProviderId.SPOTIFY, "3", "Veridis Quo", "Daft Punk")
        val c = track(ProviderId.SOUNDCLOUD, "4", "Nights", "Frank Ocean")
        val d = track(ProviderId.YOUTUBE_MUSIC, "5", "Genesis", "Grimes")

        val merged = SearchCatalog.recommendedTracks(
            forYou = listOf(a1, b),
            repeat = listOf(a2, c),
            favourites = listOf(d),
            recent = listOf(b, c),
            excludeRecordingKeys = setOf(recordingKey(c.title, c.artist)),
            limit = 3,
        )

        assertEquals(listOf(a1, b, d), merged)
    }
}
