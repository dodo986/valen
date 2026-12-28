/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import app.valen.core.PlayerSnapshot
import app.valen.core.Track
import app.valen.core.AppSettings
import app.valen.core.Listened
import app.valen.core.ListeningLog
import app.valen.core.ProviderId
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class HomeFeedTest {
    @Test
    fun `player clock ticks do not redraw home but pause and a new song do`() = runBlocking {
        val track = Track(ProviderId.YOUTUBE_MUSIC, "one", "Paper", "Artist")
        val playing = PlayerSnapshot(track = track, isPlaying = true)
        val ticks = (0L..10_000L step 250).map { playing.copy(positionMs = it) }
        val paused = playing.copy(isPlaying = false)
        val next = playing.copy(track = track.copy(id = "two"))
        val result = (ticks + listOf(paused, next, null)).asFlow().homePlayerUpdates().toList()
        assertEquals(listOf(track to true, track to false, next.track to true, null), result)
    }

    @Test
    fun `time ticks do not refresh shelves but plays skips and a cleared history do`() = runBlocking {
        val base = ListeningLog(since = 1, plays = 10)
        val ticks = (0L..28_000L step 2_000).map { base.copy(totalMs = it) }
        val boundary = base.copy(totalMs = 30_000)
        val played = boundary.copy(plays = 11)
        val skipped = played.copy(skips = mapOf("YOUTUBE_MUSIC:one" to 1))
        val cleared = ListeningLog()
        val result = (ticks + listOf(boundary, played, skipped, cleared)).asFlow().homeUpdates().toList()
        assertEquals(listOf(base, boundary, played, skipped, cleared), result)
    }

    @Test
    fun `a large history is ranked once per key and cached across home visits`() = runBlocking {
        val songs = (1..2_000).associate { n ->
            "YOUTUBE_MUSIC:$n" to Listened("Paper $n", "Artist ${n % 30}",
                artworkUrl = "https://example.invalid/$n.jpg", provider = ProviderId.YOUTUBE_MUSIC,
                ms = 180_000, plays = 3)
        }
        val log = ListeningLog(songs = songs, artists = songs.values.groupBy { it.artist }
            .mapValues { (_, tracks) -> tracks.sumOf { it.ms } }, totalMs = 360_000_000, plays = 6_000)
        val feed = HomeFeed()
        val settings = AppSettings()
        val first = feed.tasteFor("first", log, settings, today = 20_500L, hour = 20)
        assertFalse(feed.cachedArtists.isEmpty())
        assertFalse(feed.cachedRepeat.isEmpty())
        assertTrue(feed.cachedArtists.all { feed.artistArtwork[it] != null })
        assertTrue(feed.cachedDailyMixes.isNotEmpty())
        assertTrue(feed.cachedArtistMixes.isNotEmpty())
        assertEquals(4, feed.cachedMoods.size)
        assertEquals(7, feed.cachedPulse?.last7Days?.size)
        assertSame(first, feed.tasteFor("first", log, settings, today = 20_500L, hour = 20))
        assertNotSame(first, feed.tasteFor("next", log, settings.copy(dislikedArtists = feed.cachedArtists), today = 20_500L, hour = 20))
        feed.tasteFor("clear", ListeningLog(), settings, today = 20_500L, hour = 20)
        assertTrue(feed.cachedArtists.isEmpty())
        assertTrue(feed.cachedRepeat.isEmpty())
        assertTrue(feed.artistArtwork.isEmpty())
        assertTrue(feed.cachedDailyMixes.isNotEmpty())
    }

    @Test
    fun `a new order of services makes the shelves again, the same order does not`() {
        val feed = HomeFeed()
        val order = listOf(ProviderId.SPOTIFY, ProviderId.YOUTUBE_MUSIC)
        feed.follow(order)
        feed.deepCutsMadeFrom = listOf("Artist")
        feed.moreLikeSeededKey = "Artist"
        feed.follow(order.toList())
        assertEquals("Artist", feed.moreLikeSeededKey)
        feed.follow(order.reversed())
        assertNull(feed.deepCutsMadeFrom)
        assertNull(feed.moreLikeSeededKey)
    }
}
