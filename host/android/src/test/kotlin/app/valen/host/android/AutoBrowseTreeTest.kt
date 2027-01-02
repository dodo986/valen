/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.android

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import app.valen.core.LIKED_PLAYLIST_ID
import app.valen.core.OFFLINE_PLAYLIST_ID
import app.valen.core.Playlist
import app.valen.core.ProviderId
import app.valen.core.RadioStation
import app.valen.core.SignalSourceType
import app.valen.core.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBrowseTreeTest {

    private fun track(
        id: String,
        title: String,
        artist: String = "Artist",
        album: String? = "Album",
        provider: ProviderId = ProviderId.YOUTUBE_MUSIC,
        art: String? = "https://example.com/$id.jpg",
    ) = Track(
        provider = provider,
        id = id,
        title = title,
        artist = artist,
        album = album,
        artworkUrl = art,
        durationMs = 180_000L,
    )

    private fun sampleData(): AutoDataSource {
        val q0 = track("q0", "Midnight City", "M83")
        val q1 = track("q1", "Digital Love", "Daft Punk")
        val liked0 = track("l0", "Instant Crush", "Daft Punk", provider = ProviderId.SPOTIFY)
        val offline0 = track("o0", "Resonance", "HOME", provider = ProviderId.SOUNDCLOUD)
        val recent0 = track("r0", "Sunset", "The Midnight")
        val pTrack0 = track("p0", "Nightcall", "Kavinsky")
        val pTrack1 = track("p1", "Tech Noir", "Gunship")
        val playlists = listOf(
            Playlist(id = LIKED_PLAYLIST_ID, name = "Liked songs", tracks = listOf(liked0)),
            Playlist(id = OFFLINE_PLAYLIST_ID, name = "Offline", tracks = listOf(offline0)),
            Playlist(id = "synthwave", name = "Night Drive", tracks = listOf(pTrack0, pTrack1)),
            Playlist(id = "focus:deep", name = "Deep Focus", tracks = listOf(q0)),
        )
        val radios = listOf(
            RadioStation(
                id = "soma-groovesalad",
                name = "SomaFM Groove Salad",
                streamUrl = "https://ice1.somafm.com/groovesalad-128-mp3",
                country = "USA",
                tags = listOf("ambient", "chillout"),
                codec = "MP3",
                bitrateKbps = 128,
                favicon = "https://somafm.com/img/groovesalad.png",
            ),
        )
        return AutoDataSource(
            queue = listOf(q0, q1),
            currentIndex = 0,
            liked = listOf(liked0),
            playlists = playlists,
            offline = listOf(offline0),
            radioStations = radios,
            recent = listOf(recent0),
        )
    }

    @Test
    fun `root returns all six top-level browsable categories with content style hints`() {
        val root = AutoBrowseTree.childrenOf(AutoBrowseTree.ROOT_ID, sampleData())
        assertEquals(
            listOf(
                AutoBrowseTree.QUEUE_ID,
                AutoBrowseTree.LIKED_ID,
                AutoBrowseTree.PLAYLISTS_ID,
                AutoBrowseTree.OFFLINE_ID,
                AutoBrowseTree.RADIO_ID,
                AutoBrowseTree.RECENT_ID,
            ),
            root.map { it.mediaId },
        )
        assertTrue(root.all { it.browsable && !it.playable })
        val playlistsNode = root.first { it.mediaId == AutoBrowseTree.PLAYLISTS_ID }
        assertEquals(AutoStyle.GRID, playlistsNode.browsableStyle)
        assertEquals("2 playlists", playlistsNode.subtitle)
        val radioNode = root.first { it.mediaId == AutoBrowseTree.RADIO_ID }
        assertEquals("1 station", radioNode.subtitle)
    }

    @Test
    fun `playlists category excludes liked and offline and expands into playlist tracks`() {
        val data = sampleData()
        val playlists = AutoBrowseTree.childrenOf(AutoBrowseTree.PLAYLISTS_ID, data)
        assertEquals(listOf("Night Drive", "Deep Focus"), playlists.map { it.title })
        assertTrue(playlists.all { it.browsable && !it.playable })

        val nightDriveId = playlists.first().mediaId
        assertEquals("synthwave", AutoBrowseTree.parsePlaylistBrowseId(nightDriveId))

        val tracks = AutoBrowseTree.childrenOf(nightDriveId, data)
        assertEquals(listOf("Nightcall", "Tech Noir"), tracks.map { it.title })
        assertTrue(tracks.all { it.playable && !it.browsable })
        assertEquals(
            AutoMediaTarget.PlaylistItem("synthwave", 1),
            AutoBrowseTree.decode(tracks[1].mediaId),
        )
    }

    @Test
    fun `liked offline radio queue and recent categories expand cleanly`() {
        val data = sampleData()

        val queue = AutoBrowseTree.childrenOf(AutoBrowseTree.QUEUE_ID, data)
        assertEquals(2, queue.size)
        assertEquals("Playing · M83", queue[0].subtitle)
        assertEquals(AutoMediaTarget.QueueItem(0), AutoBrowseTree.decode(queue[0].mediaId))

        val liked = AutoBrowseTree.childrenOf(AutoBrowseTree.LIKED_ID, data)
        assertEquals(listOf("Instant Crush"), liked.map { it.title })
        assertEquals(AutoMediaTarget.LikedItem(0), AutoBrowseTree.decode(liked[0].mediaId))

        val offline = AutoBrowseTree.childrenOf(AutoBrowseTree.OFFLINE_ID, data)
        assertEquals(listOf("Resonance"), offline.map { it.title })
        assertEquals(AutoMediaTarget.OfflineItem(0), AutoBrowseTree.decode(offline[0].mediaId))

        val radio = AutoBrowseTree.childrenOf(AutoBrowseTree.RADIO_ID, data)
        assertEquals(listOf("SomaFM Groove Salad"), radio.map { it.title })
        assertEquals("USA · ambient · chillout · 128 kbps", radio[0].subtitle)
        assertEquals(AutoMediaTarget.RadioItem("soma-groovesalad"), AutoBrowseTree.decode(radio[0].mediaId))

        val recent = AutoBrowseTree.childrenOf(AutoBrowseTree.RECENT_ID, data)
        assertEquals(listOf("Sunset"), recent.map { it.title })
        assertEquals(AutoMediaTarget.RecentItem(0), AutoBrowseTree.decode(recent[0].mediaId))

        assertTrue(AutoBrowseTree.childrenOf("valen:unknown", data).isEmpty())
    }

    @Test
    fun `media id codec round-trips every target including ids with colons`() {
        val targets = listOf(
            AutoMediaTarget.QueueItem(0),
            AutoMediaTarget.QueueItem(42),
            AutoMediaTarget.PlaylistItem("pl-1", 3),
            AutoMediaTarget.PlaylistItem("focus:deep:work", 7),
            AutoMediaTarget.LikedItem(1),
            AutoMediaTarget.OfflineItem(5),
            AutoMediaTarget.RecentItem(2),
            AutoMediaTarget.RadioItem("station:eu:42"),
            AutoMediaTarget.SearchItem(ProviderId.SPOTIFY, "track:abc:123"),
            AutoMediaTarget.SearchItem(ProviderId.YOUTUBE_MUSIC, "dQw4w9WgXcQ"),
        )
        for (target in targets) {
            val encoded = AutoBrowseTree.encode(target)
            assertEquals("Round-trip failed for $encoded", target, AutoBrowseTree.decode(encoded))
        }
        assertNull(AutoBrowseTree.decode(""))
        assertNull(AutoBrowseTree.decode("valen:play:queue:-1"))
        assertNull(AutoBrowseTree.decode("valen:play:playlist:noIndex"))
        assertNull(AutoBrowseTree.decode("valen:play:search:UNKNOWN:123"))
        assertNull(AutoBrowseTree.decode("valen:play:radio:"))
    }

    @Test
    fun `local search filters tracks and radio stations case-insensitively without duplicates`() {
        val data = sampleData()
        val daft = AutoBrowseTree.filterLocal("daft punk", data)
        assertEquals(listOf("Instant Crush", "Digital Love"), daft.map { it.title })
        assertTrue(daft.all { it.playable })

        val ambient = AutoBrowseTree.filterLocal("AMBIENT", data)
        assertEquals(listOf("SomaFM Groove Salad"), ambient.map { it.title })
        assertEquals(AutoMediaTarget.RadioItem("soma-groovesalad"), AutoBrowseTree.decode(ambient.first().mediaId))

        // Midnight City appears in both queue and playlist "focus:deep" -> deduplicated once.
        val midnightCity = AutoBrowseTree.filterLocal("midnight city", data)
        assertEquals(1, midnightCity.size)

        assertTrue(AutoBrowseTree.filterLocal("   ", data).isEmpty())
    }

    @Test
    fun `searchNodes encodes remote tracks with SearchItem media ids`() {
        val tracks = listOf(
            track("abc", "Get Lucky", "Daft Punk", provider = ProviderId.SPOTIFY),
            track("xyz", "Starboy", "The Weeknd", provider = ProviderId.YOUTUBE_MUSIC),
        )
        val nodes = AutoBrowseTree.searchNodes(tracks)
        assertEquals(2, nodes.size)
        assertEquals(
            AutoMediaTarget.SearchItem(ProviderId.SPOTIFY, "abc"),
            AutoBrowseTree.decode(nodes[0].mediaId),
        )
        assertEquals(
            AutoMediaTarget.SearchItem(ProviderId.YOUTUBE_MUSIC, "xyz"),
            AutoBrowseTree.decode(nodes[1].mediaId),
        )
    }

    @Test
    fun `ExoAudioPlayer signalFromFormat maps lossy and lossless tracks accurately`() {
        val opus = ExoAudioPlayer.signalFromFormat(
            sampleMimeType = MimeTypes.AUDIO_OPUS,
            containerMimeType = MimeTypes.AUDIO_WEBM,
            codecs = "opus",
            bitrate = 128_400,
            sampleRate = 48_000,
            channelCount = 2,
            pcmEncoding = C.ENCODING_INVALID,
            streamUrl = "https://rr1.googlevideo.com/videoplayback",
            loudnessDb = -6.5f,
        )
        assertEquals("Opus", opus.codec)
        assertEquals("WebM", opus.container)
        assertEquals(128, opus.bitrateKbps)
        assertEquals(48_000, opus.sampleRateHz)
        assertEquals(2, opus.channels)
        assertFalse(opus.lossless)
        assertEquals(SignalSourceType.STREAM, opus.sourceType)
        assertEquals(ExoAudioPlayer.OUTPUT_SINK_LABEL, opus.outputSink)
        assertEquals(-6.5f, opus.loudnessDb)

        val flac = ExoAudioPlayer.signalFromFormat(
            sampleMimeType = MimeTypes.AUDIO_FLAC,
            containerMimeType = MimeTypes.AUDIO_FLAC,
            codecs = null,
            bitrate = 1_411_000,
            sampleRate = 96_000,
            channelCount = 2,
            pcmEncoding = C.ENCODING_PCM_24BIT,
            streamUrl = "/storage/emulated/0/Music/track.flac",
            loudnessDb = null,
        )
        assertEquals("FLAC", flac.codec)
        assertEquals("FLAC", flac.container)
        assertEquals(24, flac.bitDepth)
        assertEquals(96_000, flac.sampleRateHz)
        assertTrue(flac.lossless)
        assertEquals(SignalSourceType.LOCAL_FILE, flac.sourceType)
    }
}
