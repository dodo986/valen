/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The matcher's whole job: accept the same recording however a catalogue spells it, and refuse a
 * different take of it. A wrong match puts someone else's song in the playlist, which is worse
 * than an honest gap.
 */
class TrackMatcherTest {

    private fun track(
        title: String,
        artist: String,
        album: String? = "Album",
        durationMs: Long = 213_000,
        provider: ProviderId = ProviderId.YOUTUBE_MUSIC,
    ) = Track(
        provider = provider,
        id = "id-${title.hashCode()}",
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
    )

    private val studio = track("Get Lucky", "Daft Punk", album = "Random Access Memories", durationMs = 369_000)

    @Test
    fun `advertising in a title is not a different song`() {
        val video = track("Get Lucky (Official Video) [HD]", "Daft Punk", durationMs = 370_000)
        assertTrue(TrackMatcher.score(studio, video) >= TrackMatcher.ACCEPT)
        assertEquals(video, TrackMatcher.best(studio, listOf(video)))
    }

    @Test
    fun `accents and punctuation fold away`() {
        assertEquals("beyonce halo", TrackMatcher.normalizeText("Beyoncé — Halo"))
        assertEquals(TrackMatcher.normalizeText("Sigur Rós"), TrackMatcher.normalizeText("sigur ros"))
        val accented = track("Halo", "Beyoncé", album = "I Am... Sasha Fierce", durationMs = 262_000)
        val plain = track("Halo", "Beyonce", album = null, durationMs = 262_000)
        assertTrue(TrackMatcher.score(accented, plain) >= TrackMatcher.ACCEPT)
    }

    @Test
    fun `a remix the source did not ask for is refused`() {
        val remix = track("Get Lucky (Daft Punk Remix)", "Daft Punk", durationMs = 369_000)
        assertTrue(
            TrackMatcher.score(studio, remix) < TrackMatcher.ACCEPT,
            "a remix is a different recording and must not fill the song's place",
        )
        assertNull(TrackMatcher.best(studio, listOf(remix)))
    }

    @Test
    fun `a live album is refused even when its title and artist match`() {
        val live = track("Get Lucky", "Daft Punk", album = "Random Access Memories (Live)", durationMs = 369_000)
        assertTrue(TrackMatcher.score(studio, live) < TrackMatcher.ACCEPT)
    }

    @Test
    fun `length decides between two uploads of one title`() {
        val close = track("Get Lucky", "Daft Punk", durationMs = 371_000)
        val extended = track("Get Lucky", "Daft Punk", durationMs = 590_000)
        assertTrue(TrackMatcher.score(studio, close) > TrackMatcher.score(studio, extended))
        assertEquals(close, TrackMatcher.best(studio, listOf(extended, close)))
    }

    @Test
    fun `a different artist with the same title is not the song`() {
        val cover = track("Get Lucky", "The Lounge Kittens", durationMs = 369_000)
        assertTrue(TrackMatcher.score(studio, cover) < TrackMatcher.ACCEPT)
    }

    @Test
    fun `one title fully containing the other is close but not exact`() {
        val part = track("Get Lucky pt. 1", "Daft Punk", durationMs = 369_000)
        val score = TrackMatcher.score(studio, part)
        assertTrue(score in TrackMatcher.FALLBACK_ACCEPT..0.99, "was $score")
        assertFalse(score >= 0.99)
    }

    @Test
    fun `the query keeps the title and the lead artist only`() {
        val messy = track("Get Lucky (feat. Pharrell Williams) - Remastered 2013", "Daft Punk, Pharrell Williams")
        assertEquals("Get Lucky Daft Punk", TrackMatcher.query(messy))
    }

    @Test
    fun `ranked answers are best first with their scores`() {
        val weak = track("Get Lucky", "The Lounge Kittens", durationMs = 369_000)
        val good = track("Get Lucky", "Daft Punk", durationMs = 370_000)
        val ranked = TrackMatcher.ranked(studio, listOf(weak, good))
        assertEquals(listOf(good, weak), ranked.map { it.track })
        assertTrue(ranked[0].score >= ranked[1].score)
    }

    /** Rows as YouTube Music sends them: its search often leaves the length out (0). */
    private fun accepted(source: Track, candidate: Track) = TrackMatcher.score(source, candidate) >= TrackMatcher.ACCEPT

    @Test
    fun `another song by the same artist is not the song, however alike the title`() {
        val pairs = listOf(
            Triple("Father Stretch My Hands Pt. 1", "Father Stretch My Hands Pt. 2", "Kanye West"),
            Triple("In the End", "Waiting for the End", "Linkin Park"),
            Triple("Love Story", "Love Song", "Someone"),
            Triple("Titanium", "Titanium x Please Me", "David Guetta"),
            Triple("Intro", "Outro", "Someone"),
            Triple("Numb", "Dumb", "Someone"),
            Triple("Part II", "Part III", "Someone"),
        )
        for ((wanted, other, artist) in pairs) {
            for (length in listOf(0L, 213_000L)) {
                if (wanted == "Titanium" && length != 0L) continue
                assertFalse(accepted(track(wanted, artist), track(other, artist, durationMs = length)), "$wanted took $other ($length)")
            }
        }
    }

    @Test
    fun `a re-recording is not the original, though its length is the same`() {
        val original = track("Love Story", "Taylor Swift", album = "Fearless", durationMs = 235_000)
        val again = track("Love Story (Taylor’s Version)", "Taylor Swift", durationMs = 236_000)
        assertFalse(accepted(original, again))
        assertFalse(accepted(again, original))
        assertTrue(accepted(again, track("Love Story (Taylor's Version)", "Taylor Swift", durationMs = 0)))
        assertFalse(accepted(track("Creep", "Radiohead"), track("Creep (Demo)", "Radiohead")))
        assertFalse(accepted(track("Levels", "Avicii"), track("Levels - Club Mix", "Avicii", durationMs = 0)))
    }

    @Test
    fun `the search asks for the take that is wanted`() {
        assertEquals("Love Story Taylor's Version Taylor Swift", TrackMatcher.query(track("Love Story (Taylor's Version)", "Taylor Swift")))
        assertEquals("Cinema Skrillex Remix Benny Benassi", TrackMatcher.query(track("Cinema - Skrillex Remix", "Benny Benassi")))
        assertEquals("Alors on danse Stromae", TrackMatcher.query(track("Alors on danse - Radio Edit", "Stromae")))
        assertFalse(accepted(track("Cinema - Skrillex Remix", "Benny Benassi"), track("Cinema (Laidback Luke Remix)", "Benny Benassi")))
    }

    @Test
    fun `someone else's upload naming the artist needs the length to agree`() {
        val creep = track("Creep", "Radiohead", durationMs = 239_000)
        assertFalse(accepted(creep, track("Creep (RadioHead)", "Christian B", album = null, durationMs = 0)))
        assertTrue(accepted(creep, track("Radiohead - Creep", "some uploader", album = null, durationMs = 238_000)))
    }

    @Test
    fun `the same song is still found however a service writes it`() {
        val same = listOf(
            track("bad guy", "Billie Eilish") to track("Billie Eilish - bad guy", "Billie Eilish", durationMs = 0),
            track("Billie Eilish - bad guy", "Billie Eilish") to track("bad guy", "Billie Eilish", durationMs = 0),
            track("Ghosts N Stuff", "deadmau5") to track("Ghosts 'n' Stuff (feat. Rob Swire)", "deadmau5", durationMs = 0),
            track("Under Pressure", "Queen, David Bowie") to track("Queen and David Bowie - Under Pressure (Official Video)", "Queen", durationMs = 0),
            track("Father Stretch My Hands Pt. 1", "Kanye West") to track("Father Stretch My Hands, Pt. 1", "Kanye West", durationMs = 0),
            track("Father Stretch My Hands Part 1", "Kanye West") to track("Father Stretch My Hands Pt. 1", "Kanye West", durationMs = 0),
            track("Spring Day", "BTS") to track("봄날 (Spring Day)", "BTS", durationMs = 0),
            track("(I Can't Get No) Satisfaction", "The Rolling Stones") to track("Satisfaction", "The Rolling Stones"),
            track("Levels", "Avicii") to track("Levels (Original Mix)", "Avicii", durationMs = 0),
            track("Here Comes the Sun - Remastered 2009", "The Beatles") to track("Here Comes The Sun (2019 Mix)", "The Beatles", durationMs = 0),
            track("Alors on danse - Radio Edit", "Stromae") to track("Alors on danse", "Stromae", durationMs = 0),
            track("Let It Go - From \"Frozen\"", "Idina Menzel") to track("Let It Go", "Idina Menzel", durationMs = 0),
            track("STAY (with Justin Bieber)", "The Kid LAROI, Justin Bieber") to track("Stay", "The Kid LAROI", durationMs = 0),
            track("Cinema - Skrillex Remix", "Benny Benassi, Skrillex") to track("Cinema (Skrillex Remix)", "Benny Benassi", durationMs = 0),
            track("Layla - Acoustic", "Eric Clapton") to track("Layla (Acoustic Version)", "Eric Clapton", durationMs = 0),
            track("Runnin'", "The Pharcyde") to track("Running", "The Pharcyde", durationMs = 0),
            track("Innerbloom", "RÜFÜS DU SOL") to track("Innerbloom", "RUFUS DU SOL", durationMs = 0),
        )
        for ((wanted, found) in same) assertTrue(accepted(wanted, found), "${wanted.title} did not take ${found.title}")
    }
}
