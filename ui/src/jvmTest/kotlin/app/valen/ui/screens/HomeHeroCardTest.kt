/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import app.valen.core.Listened
import app.valen.core.ListeningLog
import app.valen.core.ProviderId
import app.valen.core.Track
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class HomeHeroCardTest {
    private fun track(
        id: String = "t1",
        title: String = "Midnight",
        artist: String = "Daft Punk",
        album: String? = "Discovery",
        durationMs: Long = 200_000L,
        provider: ProviderId = ProviderId.SPOTIFY,
    ) = Track(
        provider = provider,
        id = id,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
    )

    @Test
    fun `multi-track queue reports position, summed duration, and song plays`() {
        val current = track(id = "t2", durationMs = 240_000L)
        val queue = listOf(
            track(id = "t1", durationMs = 180_000L),
            current,
            track(id = "t3", durationMs = 3_600_000L),
        )
        val log = ListeningLog(
            songs = mapOf(
                current.key to Listened(
                    title = current.title,
                    artist = current.artist,
                    album = current.album,
                    provider = current.provider,
                    plays = 7,
                ),
            ),
        )

        val stats = computeHomeHeroStats(current, queue, index = 1, log = log, effectiveDurationMs = 240_000L)

        assertEquals(
            listOf(
                HeroStat("2/3", "Queue"),
                HeroStat("1:07:00", "Duration"),
                HeroStat("7", "Plays"),
            ),
            stats,
        )
    }

    @Test
    fun `single track falls back cleanly across artist plays and source`() {
        val current = track(id = "t1", durationMs = 185_000L, provider = ProviderId.SOUNDCLOUD)
        val withArtistPlays = ListeningLog(
            songs = mapOf(
                "SOUNDCLOUD:other" to Listened(
                    title = "Other",
                    artist = "Daft Punk",
                    provider = ProviderId.SOUNDCLOUD,
                    plays = 1,
                ),
            ),
        )

        assertEquals(
            listOf(
                HeroStat("1", "Track"),
                HeroStat("3:05", "Duration"),
                HeroStat("1", "Artist play"),
            ),
            computeHomeHeroStats(current, listOf(current), index = 0, log = withArtistPlays, effectiveDurationMs = 185_000L),
        )

        assertEquals(
            listOf(
                HeroStat("1", "Track"),
                HeroStat("3:05", "Duration"),
                HeroStat("SoundCloud", "Source"),
            ),
            computeHomeHeroStats(current, listOf(current), index = 0, log = ListeningLog(), effectiveDurationMs = 185_000L),
        )
    }

    @Test
    fun `multi-track queue with no logged plays uses track length and handles unknown duration`() {
        val first = track(id = "t1", durationMs = 0L)
        val second = track(id = "t2", durationMs = 180_000L)

        assertEquals(
            listOf(
                HeroStat("1/2", "Queue"),
                HeroStat("6:30", "Duration"),
                HeroStat("3:30", "Length"),
            ),
            computeHomeHeroStats(first, listOf(first, second), index = 0, log = ListeningLog(), effectiveDurationMs = 210_000L),
        )

        assertEquals(
            listOf(
                HeroStat("1", "Track"),
                HeroStat("—", "Duration"),
                HeroStat("Spotify", "Source"),
            ),
            computeHomeHeroStats(first, listOf(first), index = 0, log = ListeningLog(), effectiveDurationMs = 0L),
        )
    }

    @Test
    fun `albumForHero ignores missing, blank, or artist-matching album names`() {
        assertEquals("Discovery", albumForHero(track(album = "  Discovery  ")))
        assertNull(albumForHero(track(album = null)))
        assertNull(albumForHero(track(album = "   ")))
        assertNull(albumForHero(track(artist = "Daft Punk", album = "daft punk")))
    }

    @Test
    fun `secondaryCreditForHero prefers album, then source, then next track`() {
        val withAlbum = track(id = "t1", title = "One More Time", artist = "Daft Punk", album = "Discovery")
        val next = track(id = "t2", title = "Aerodynamic", artist = "Daft Punk", album = "Discovery")
        assertEquals(
            HeroSecondaryCredit(prefix = "from ", value = "Discovery", albumName = "Discovery"),
            secondaryCreditForHero(withAlbum, sourceFrom = "Night Drive", nextTrack = next),
        )

        val noAlbum = withAlbum.copy(album = null)
        assertEquals(
            HeroSecondaryCredit(prefix = "in ", value = "Night Drive"),
            secondaryCreditForHero(noAlbum, sourceFrom = "Night Drive", nextTrack = next),
        )

        assertEquals(
            HeroSecondaryCredit(prefix = "up next ", value = "Aerodynamic"),
            secondaryCreditForHero(noAlbum, sourceFrom = null, nextTrack = next),
        )

        assertEquals(
            HeroSecondaryCredit(prefix = "up next ", value = "Aerodynamic"),
            secondaryCreditForHero(noAlbum, sourceFrom = "One More Time", nextTrack = next),
        )

        assertNull(secondaryCreditForHero(noAlbum, sourceFrom = "   ", nextTrack = null))
        assertNull(secondaryCreditForHero(noAlbum, sourceFrom = null, nextTrack = noAlbum))
    }
}
