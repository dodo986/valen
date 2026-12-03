/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HomeEngineTest {

    private fun song(
        id: String,
        title: String,
        artist: String,
        ms: Long = 240_000L,
        plays: Int = 4,
        genMs: Long = 0L,
        genPlays: Int = 0,
        artwork: String? = "https://example.invalid/$id.jpg",
    ) = Listened(
        title = title,
        artist = artist,
        artworkUrl = artwork,
        provider = ProviderId.YOUTUBE_MUSIC,
        ms = ms,
        plays = plays,
        genMs = genMs,
        genPlays = genPlays,
        durationMs = 200_000L,
    )

    @Test
    fun `daily mixes build deterministic clusters for existing listeners and starters for new ones`() {
        val emptyTaste = Taste(ListeningLog(), emptyList(), emptyList())
        val starter = HomeEngine.dailyMixes(emptyTaste, ListeningLog(), emptyList(), today = 20_500L, hour = 21)
        assertEquals(4, starter.size)
        assertEquals(listOf("Daily mix 01", "Daily mix 02", "Daily mix 03", "Evening mix"), starter.map { it.title })

        val songs = mapOf(
            "YOUTUBE_MUSIC:1" to song("1", "Track A", "Daft Punk"),
            "YOUTUBE_MUSIC:2" to song("2", "Track B", "Justice"),
            "YOUTUBE_MUSIC:3" to song("3", "Track C", "Radiohead"),
            "YOUTUBE_MUSIC:4" to song("4", "Track D", "Portishead"),
            "YOUTUBE_MUSIC:5" to song("5", "Track E", "Burial"),
            "YOUTUBE_MUSIC:6" to song("6", "Track F", "Four Tet"),
        )
        val daily = mapOf(
            "20500" to DayListening(
                ms = 600_000L,
                songs = mapOf("YOUTUBE_MUSIC:5" to 400_000L, "YOUTUBE_MUSIC:6" to 200_000L),
                hours = mapOf(23 to 600_000L),
            ),
        )
        val log = ListeningLog(
            songs = songs,
            artists = songs.values.associate { it.artist to it.ms },
            daily = daily,
            totalMs = songs.values.sumOf { it.ms },
            plays = 24,
        )
        val taste = Taste(log, listOf("Daft Punk"), emptyList())
        val first = HomeEngine.dailyMixes(taste, log, emptyList(), today = 20_500L, hour = 23)
        val repeat = HomeEngine.dailyMixes(taste, log, emptyList(), today = 20_500L, hour = 23)
        assertEquals(first, repeat)
        assertEquals(5, first.size)
        assertEquals(HomeMixKind.Daily, first[0].kind)
        assertEquals("01", first[0].number)
        assertEquals(HomeMixKind.Discovery, first[3].kind)
        assertEquals(HomeMixKind.TimeOfDay, first[4].kind)
        assertEquals("Late night mix", first[4].title)
        assertTrue(first[0].artworkUrls.isNotEmpty())
        assertTrue(first[4].seeds.any { it == "Burial" || it == "Four Tet" })
    }

    @Test
    fun `artist mixes rotate daily and moods adapt to time and taste`() {
        val emptyTaste = Taste(ListeningLog(), emptyList(), emptyList())
        val starterMixes = HomeEngine.artistMixes(emptyTaste, ListeningLog(), emptyList(), today = 20_500L)
        assertEquals(4, starterMixes.size)
        assertTrue(starterMixes.all { it.kind == HomeMixKind.Artist && it.title.endsWith(" mix") })
        val nextDayMixes = HomeEngine.artistMixes(emptyTaste, ListeningLog(), emptyList(), today = 20_501L)
        assertFalse(starterMixes.map { it.id } == nextDayMixes.map { it.id })

        val lateNoTaste = HomeEngine.moods(hour = 23, hasTaste = false)
        assertEquals(listOf("Focus", "High energy", "Late night", "Fresh finds"), lateNoTaste.map { it.label })

        val afternoonWithTaste = HomeEngine.moods(hour = 14, hasTaste = true)
        assertEquals(listOf("Focus", "High energy", "Chill", "Comfort"), afternoonWithTaste.map { it.label })
    }

    @Test
    fun `rediscover excludes recent, skipped, generated, and hidden tracks`() {
        val today = 20_500L
        val songs = mapOf(
            "YOUTUBE_MUSIC:old_gem" to song("old_gem", "Old Gem", "Boards of Canada", ms = 600_000L, plays = 5),
            "YOUTUBE_MUSIC:recent" to song("recent", "Recent Song", "Daft Punk", ms = 700_000L, plays = 6),
            "YOUTUBE_MUSIC:skipped" to song("skipped", "Skipped Song", "Artist S", ms = 300_000L, plays = 2),
            "YOUTUBE_MUSIC:generated" to song("generated", "Algo Pick", "Artist G", ms = 400_000L, plays = 4, genMs = 350_000L, genPlays = 3),
            "YOUTUBE_MUSIC:hidden" to song("hidden", "Hidden Song", "Artist H", ms = 500_000L, plays = 4),
        )
        val daily = (0 until 5).associate { age ->
            (today - age).toString() to DayListening(
                ms = 300_000L,
                songs = if (age == 0) mapOf("YOUTUBE_MUSIC:recent" to 300_000L) else emptyMap(),
            )
        }
        val log = ListeningLog(
            songs = songs,
            artists = songs.values.associate { it.artist to it.ms },
            skips = mapOf("YOUTUBE_MUSIC:skipped" to 3),
            daily = daily,
            totalMs = 2_500_000L,
            plays = 21,
        )
        val taste = Taste(log, emptyList(), emptyList(), hiddenTracks = listOf("YOUTUBE_MUSIC:hidden"))
        val picked = HomeEngine.rediscover(log, taste, today)
        assertEquals(listOf("YOUTUBE_MUSIC:old_gem"), picked.map { it.key })
    }

    @Test
    fun `recentTracks merges session queue history with persistent daily log`() {
        val q0 = Track(ProviderId.YOUTUBE_MUSIC, "q0", "Session Old", "Artist 0")
        val q1 = Track(ProviderId.YOUTUBE_MUSIC, "q1", "Playing Now", "Artist 1")
        val songs = mapOf(
            "YOUTUBE_MUSIC:d1" to song("d1", "Yesterday Track", "Artist Y"),
            "YOUTUBE_MUSIC:q1" to song("q1", "Playing Now", "Artist 1"),
        )
        val log = ListeningLog(
            songs = songs,
            daily = mapOf(
                "20499" to DayListening(ms = 300_000L, songs = mapOf("YOUTUBE_MUSIC:d1" to 200_000L, "YOUTUBE_MUSIC:q1" to 100_000L)),
            ),
        )
        val recents = HomeEngine.recentTracks(queue = listOf(q0, q1), index = 1, log = log, currentKey = q1.key)
        assertEquals(listOf("YOUTUBE_MUSIC:q0", "YOUTUBE_MUSIC:d1"), recents.map { it.key })
    }

    @Test
    fun `pulse calculates week ms, streak days, peak hour, and top artist`() {
        val today = 20_500L
        val log = ListeningLog(
            songs = mapOf(
                "YOUTUBE_MUSIC:1" to song("1", "Song 1", "Overtonight", ms = 500_000L, plays = 5),
                "YOUTUBE_MUSIC:2" to song("2", "Song 2", "Daft Punk", ms = 200_000L, plays = 2),
            ),
            daily = mapOf(
                today.toString() to DayListening(ms = 250_000L, songs = mapOf("YOUTUBE_MUSIC:1" to 250_000L), hours = mapOf(22 to 250_000L)),
                (today - 1).toString() to DayListening(ms = 180_000L, songs = mapOf("YOUTUBE_MUSIC:1" to 180_000L), hours = mapOf(22 to 180_000L)),
                (today - 2).toString() to DayListening(ms = 120_000L, songs = mapOf("YOUTUBE_MUSIC:2" to 120_000L), hours = mapOf(14 to 120_000L)),
            ),
            plays = 7,
            totalMs = 700_000L,
        )
        val pulse = HomeEngine.pulse(log, today)
        assertEquals(250_000L, pulse.todayMs)
        assertEquals(550_000L, pulse.weekMs)
        assertEquals(7, pulse.last7Days.size)
        assertEquals(3, pulse.streakDays)
        assertEquals("Overtonight", pulse.topArtist)
        assertEquals(22, pulse.peakHour)
    }

    @Test
    fun `quickAccess balances new-user tiles and puts Liked songs first for existing users`() {
        val emptyTaste = Taste(ListeningLog(), emptyList(), emptyList())
        val starterMixes = HomeEngine.dailyMixes(emptyTaste, ListeningLog(), emptyList(), today = 20_500L, hour = 12)
        val newUserGrid = HomeEngine.quickAccess(
            saved = emptyList(),
            accountRefs = emptyList(),
            log = ListeningLog(),
            dailyMixes = starterMixes,
            topArtists = emptyList(),
            artistArtwork = emptyMap(),
        )
        assertEquals(4, newUserGrid.size)
        assertTrue(newUserGrid.any { it is QuickAccessItem.Mix })
        assertTrue(newUserGrid.any { it is QuickAccessItem.Action })

        val track = Track(ProviderId.YOUTUBE_MUSIC, "1", "Song", "Artist")
        val liked = Playlist(id = LIKED_PLAYLIST_ID, name = LIKED_PLAYLIST_NAME, tracks = listOf(track))
        val custom = Playlist(id = "p1", name = "Late drive", tracks = listOf(track))
        val existingGrid = HomeEngine.quickAccess(
            saved = listOf(custom, liked),
            accountRefs = emptyList(),
            log = ListeningLog(),
            dailyMixes = starterMixes,
            topArtists = listOf("Artist"),
            artistArtwork = emptyMap(),
        )
        assertEquals("saved:$LIKED_PLAYLIST_ID", existingGrid.first().id)
        assertEquals(0, existingGrid.size % 2)
    }

    @Test
    fun `quickAccess with empty playlists and empty mixes never duplicates actions`() {
        val emptyGrid = HomeEngine.quickAccess(
            saved = emptyList(),
            accountRefs = emptyList(),
            log = ListeningLog(),
            dailyMixes = emptyList(),
            topArtists = emptyList(),
            artistArtwork = emptyMap(),
        )
        assertEquals(emptyGrid.map { it.id }.distinct(), emptyGrid.map { it.id })
        assertTrue(emptyGrid.size <= 4)
        assertEquals(listOf("action:new-mix", "action:import"), emptyGrid.map { it.id })
    }
}
