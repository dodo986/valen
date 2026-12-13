/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.audio.scrobble.Audioscrobbler
import app.valen.audio.scrobble.QueuedScrobble
import app.valen.audio.scrobble.ScrobbleQueue
import app.valen.core.ScrobbleService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class Milestone4AudioTest {
    @Test
    fun audioscrobblerSignParamsIsDeterministicAndSorted() {
        val sig = Audioscrobbler.signParams(
            mapOf("track" to "Yellow", "artist" to "Coldplay", "method" to "track.scrobble", "format" to "json"),
            secret = "mysecret",
        )
        assertEquals(32, sig.length)
        assertTrue(sig.all { it in '0'..'9' || it in 'a'..'f' })
        val sig2 = Audioscrobbler.signParams(
            mapOf("method" to "track.scrobble", "artist" to "Coldplay", "track" to "Yellow"),
            secret = "mysecret",
        )
        assertEquals(sig, sig2)
    }

    @Test
    fun scrobbleQueueCapsAt50EntriesAndPersists(@TempDir dir: File) {
        val file = File(dir, "queue.json")
        val queue = ScrobbleQueue(file, maxEntries = 50)
        repeat(60) { idx ->
            queue.enqueue(
                QueuedScrobble(
                    service = ScrobbleService.LASTFM,
                    title = "Song $idx",
                    artist = "Artist",
                    timestampSec = 1_700_000_000L + idx,
                ),
            )
        }
        assertEquals(50, queue.size())
        val reloaded = ScrobbleQueue(file, maxEntries = 50)
        assertEquals(50, reloaded.size())
        assertEquals("Song 10", reloaded.snapshot().first().title)
    }
}
