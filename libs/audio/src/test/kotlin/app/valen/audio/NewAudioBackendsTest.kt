/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.audio.scrobble.Audioscrobbler
import app.valen.audio.scrobble.QueuedScrobble
import app.valen.audio.scrobble.ScrobbleQueue
import app.valen.audio.scrobble.ScrobbleTimer
import app.valen.core.AudioSignalInfo
import app.valen.core.EditableTags
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.RadioStation
import app.valen.core.ScrobbleService
import app.valen.core.SignalSourceType
import app.valen.core.SponsorCategory
import app.valen.core.Track
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class NewAudioBackendsTest {

    private val http = OkHttpClient()
    private val json = Json { ignoreUnknownKeys = true }

    // ---- 1. FfplayPlayer signal telemetry & NativePlayback enrichment ----

    @Test
    fun `FfplayPlayer parses container, bitrate, codec, sample rate, channels, bit depth, and sink`() {
        val webmContainer = FfplayPlayer.parseInputContainer("Input #0, matroska,webm, from '/tmp/song.webm':")
        assertEquals("WebM", webmContainer)
        val durationKbps = FfplayPlayer.parseDurationBitrateKbps("  Duration: 00:03:12.40, start: 0.000000, bitrate: 159 kb/s")
        assertEquals(159, durationKbps)
        val opus = FfplayPlayer.parseAudioStreamSignal(
            "  Stream #0:0(eng): Audio: opus, 48000 Hz, stereo, fltp (default)",
            container = webmContainer,
            fallbackBitrateKbps = durationKbps,
        )
        assertNotNull(opus)
        assertEquals("Opus", opus!!.codec)
        assertEquals("WebM", opus.container)
        assertEquals(48_000, opus.sampleRateHz)
        assertEquals(2, opus.channels)
        assertEquals("fltp", opus.sampleFormat)
        assertEquals(32, opus.bitDepth)
        assertEquals(159, opus.bitrateKbps)
        assertFalse(opus.lossless)
        assertEquals("ffplay · SDL audio", opus.outputSink)

        val flacContainer = FfplayPlayer.parseInputContainer("Input #0, flac, from '/music/hi-res.flac':")
        val flac = FfplayPlayer.parseAudioStreamSignal(
            "  Stream #0:0: Audio: flac, 96000 Hz, stereo, s32 (24 bit)",
            container = flacContainer,
        )
        assertNotNull(flac)
        assertEquals("FLAC", flac!!.codec)
        assertEquals("FLAC", flac.container)
        assertEquals(96_000, flac.sampleRateHz)
        assertEquals(24, flac.bitDepth)
        assertEquals("s32", flac.sampleFormat)
        assertTrue(flac.lossless)

        val mp3 = FfplayPlayer.parseAudioStreamSignal(
            "  Stream #0:0: Audio: mp3, 44100 Hz, mono, fltp, 320 kb/s",
            container = "MP3",
        )
        assertEquals("MP3", mp3!!.codec)
        assertEquals(1, mp3.channels)
        assertEquals(320, mp3.bitrateKbps)

        val aac = FfplayPlayer.parseAudioStreamSignal(
            "  Stream #0:0: Audio: aac (LC) (mp4a / 0x6134706D), 48000 Hz, 5.1, fltp, 256 kb/s (default)",
            container = "MP4",
        )
        assertEquals("AAC", aac!!.codec)
        assertEquals(6, aac.channels)
        assertEquals(256, aac.bitrateKbps)

        val pcm = FfplayPlayer.parseAudioStreamSignal(
            "  Stream #0:0: Audio: pcm_s16le, 44100 Hz, stereo, s16, 1411 kb/s",
            container = "WAV",
        )
        assertEquals("PCM", pcm!!.codec)
        assertEquals(16, pcm.bitDepth)
        assertTrue(pcm.lossless)
    }

    @Test
    fun `NativePlayback enriches signal telemetry and prevents early-end or caching for live radio`() = runBlocking {
        val fakeSink = object : AudioPlayer {
            private val _state = MutableStateFlow(AudioState())
            override val state: StateFlow<AudioState> = _state.asStateFlow()
            override val canSeek: Boolean = true
            fun emit(s: AudioState) { _state.value = s }
            override suspend fun play(stream: ResolvedStream, startMs: Long) {
                _state.value = AudioState(
                    hasStream = true,
                    playing = true,
                    started = true,
                    durationMs = stream.durationMs,
                    signal = AudioSignalInfo(codec = "Opus", sampleRateHz = 48_000, channels = 2, outputSink = "ffplay · SDL audio"),
                )
            }
            override suspend fun pause() {}
            override suspend fun resume() {}
            override suspend fun seek(positionMs: Long) {}
            override suspend fun setVolume(volume: Float) {}
            override suspend fun stop() { _state.value = AudioState() }
            override suspend fun release() = stop()
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var cachedWrites = 0
            val cache = object : StreamCache {
                override fun offline(key: String): ResolvedStream? = null
                override fun keep(key: String, stream: ResolvedStream, playing: Boolean) { cachedWrites++ }
                override fun forget(key: String) {}
            }
            val playback = NativePlayback(fakeSink, scope, cache = cache) { id, _ ->
                ResolvedStream(url = "https://example.test/$id", durationMs = 0L, loudnessDb = -11.5f)
            }
            val events = CopyOnWriteArrayList<ProviderEvent>()
            val collector = scope.launch { playback.events.collect { events += it } }

            // 1. Live radio track
            val radioTrack = RadioStation(
                id = "st1",
                name = "SomaFM Groove Salad",
                streamUrl = "https://ice1.somafm.com/groovesalad-128-mp3",
                codec = "MP3",
                bitrateKbps = 128,
            ).toTrack()

            playback.play(radioTrack, 0L)
            val liveSnap = playback.snapshot.value
            assertNotNull(liveSnap)
            assertTrue(liveSnap!!.isLive)
            assertFalse(liveSnap.canSeek)
            assertEquals(SignalSourceType.LIVE_RADIO, liveSnap.signal?.sourceType)
            assertEquals(-11.5f, liveSnap.signal?.loudnessDb)
            assertEquals(0, cachedWrites, "live radio must never be cached to disk")

            // Ended event on live radio does not trigger early-end recovery loop
            fakeSink.emit(fakeSink.state.value.copy(playing = false, ended = true, positionMs = 15_000L))
            assertTrue(events.any { it is ProviderEvent.TrackEnded })

            // 2. Local track
            val localTrack = Track(ProviderId.LOCAL, "/music/a.flac", "Song", "Artist", durationMs = 180_000L)
            playback.play(localTrack, 0L)
            assertEquals(SignalSourceType.LOCAL_FILE, playback.snapshot.value?.signal?.sourceType)
            assertFalse(playback.snapshot.value!!.isLive)

            collector.cancel()
        } finally {
            scope.cancel()
        }
    }

    // ---- 2. SponsorBlockClient ----

    @Test
    fun `SponsorBlockClient queries segments, converts ms, caches hits and 404s, and handles errors`() = runBlocking {
        val hits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/skipSegments") { ex ->
            hits.incrementAndGet()
            val query = ex.requestURI.rawQuery.orEmpty()
            if ("videoID=abc123" in query) {
                val resp = """
                    [
                      {"segment":[120.5,145.25],"category":"outro","UUID":"u2"},
                      {"segment":[0.0,12.5],"category":"music_offtopic","UUID":"u1"},
                      {"segment":[50.0,45.0],"category":"sponsor","UUID":"invalid-range"}
                    ]
                """.trimIndent().toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, resp.size.toLong())
                ex.responseBody.use { it.write(resp) }
            } else if ("videoID=missing" in query) {
                ex.sendResponseHeaders(404, -1)
                ex.close()
            } else {
                ex.sendResponseHeaders(500, -1)
                ex.close()
            }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val client = SponsorBlockClient(http, baseUrl)
            val cats = setOf(SponsorCategory.MUSIC_OFFTOPIC, SponsorCategory.OUTRO, SponsorCategory.SPONSOR)

            val segs = client.segmentsFor("abc123", cats)
            assertEquals(2, segs.size)
            assertEquals("u1", segs[0].uuid)
            assertEquals(SponsorCategory.MUSIC_OFFTOPIC, segs[0].category)
            assertEquals(0L, segs[0].startMs)
            assertEquals(12_500L, segs[0].endMs)
            assertEquals("u2", segs[1].uuid)
            assertEquals(120_500L, segs[1].startMs)
            assertEquals(145_250L, segs[1].endMs)
            assertEquals(1, hits.get())

            // Second call with subset of categories hits LRU cache (no extra HTTP call)
            val cachedOnlyOutro = client.segmentsFor("abc123", setOf(SponsorCategory.OUTRO))
            assertEquals(1, cachedOnlyOutro.size)
            assertEquals("u2", cachedOnlyOutro[0].uuid)
            assertEquals(1, hits.get())

            // 404 returns emptyList and caches miss
            assertTrue(client.segmentsFor("missing", cats).isEmpty())
            assertTrue(client.segmentsFor("missing", cats).isEmpty())
            assertEquals(2, hits.get())

            // 500 degrades gracefully without crashing
            assertTrue(client.segmentsFor("broken", cats).isEmpty())
        } finally {
            server.stop(0)
        }

        // Unreachable server degrades gracefully
        val deadClient = SponsorBlockClient(http, "http://127.0.0.1:1")
        assertTrue(deadClient.segmentsFor("abc", setOf(SponsorCategory.SPONSOR)).isEmpty())
    }

    // ---- 3. ListenBrainz & Maloja scrobbling ----

    @Test
    fun `ListenBrainz and Maloja token auth, now playing, batch scrobbling, and ScrobbleQueue work`(@TempDir dir: File) = runBlocking {
        val lbPayloads = CopyOnWriteArrayList<String>()
        val lbAuthHeaders = CopyOnWriteArrayList<String>()
        val malojaPayloads = CopyOnWriteArrayList<String>()
        var malojaTestKey: String? = null

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/1/validate-token") { ex ->
            lbAuthHeaders += ex.requestHeaders.getFirst("Authorization").orEmpty()
            val resp = """{"code":200,"message":"Token valid.","user_name":"alice_lb","valid":true}""".toByteArray()
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/1/submit-listens") { ex ->
            lbAuthHeaders += ex.requestHeaders.getFirst("Authorization").orEmpty()
            lbPayloads += ex.requestBody.bufferedReader().readText()
            val resp = """{"status":"ok"}""".toByteArray()
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/apis/mlj_1/test") { ex ->
            malojaTestKey = ex.requestURI.rawQuery
            val resp = """{"status":"ok"}""".toByteArray()
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/apis/mlj_1/newscrobble") { ex ->
            malojaPayloads += ex.requestBody.bufferedReader().readText()
            val resp = """{"status":"success"}""".toByteArray()
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.start()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val client = Audioscrobbler(http)
            val queue = ScrobbleQueue(File(dir, "queue.json"))
            val timer = ScrobbleTimer(client, File(dir, "scrobble.json"), queue, scope)

            // ListenBrainz sign-in via ScrobbleTimer
            val lbAcc = timer.signInWithToken(ScrobbleService.LISTENBRAINZ, "lb-secret-tok", "$base/").getOrThrow()
            assertEquals("alice_lb", lbAcc.username)
            assertEquals(base, lbAcc.serverUrl)
            assertEquals("Token lb-secret-tok", lbAuthHeaders.first())

            // ListenBrainz now playing
            assertTrue(client.updateNowPlaying(lbAcc, "Starlight", "Muse", "Black Holes", 240).isSuccess)
            val npJson = json.parseToJsonElement(lbPayloads[0]).jsonObject
            assertEquals("playing_now", npJson["listen_type"]?.jsonPrimitive?.content)
            val npMeta = npJson["payload"]!!.jsonArray[0].jsonObject["track_metadata"]!!.jsonObject
            assertEquals("Muse", npMeta["artist_name"]?.jsonPrimitive?.content)
            assertEquals("Starlight", npMeta["track_name"]?.jsonPrimitive?.content)
            assertEquals("Black Holes", npMeta["release_name"]?.jsonPrimitive?.content)

            // ListenBrainz single scrobble -> listen_type = "single"
            val e1 = QueuedScrobble(ScrobbleService.LISTENBRAINZ, "Song A", "Artist A", "Album A", 200, 1_700_000_010L)
            assertTrue(client.scrobbleBatch(lbAcc, listOf(e1)).isSuccess)
            val singleJson = json.parseToJsonElement(lbPayloads[1]).jsonObject
            assertEquals("single", singleJson["listen_type"]?.jsonPrimitive?.content)

            // ListenBrainz multi scrobble -> listen_type = "import"
            val e2 = QueuedScrobble(ScrobbleService.LISTENBRAINZ, "Song B", "Artist B", null, 180, 1_700_000_250L)
            assertTrue(client.scrobbleBatch(lbAcc, listOf(e1, e2)).isSuccess)
            val importJson = json.parseToJsonElement(lbPayloads[2]).jsonObject
            assertEquals("import", importJson["listen_type"]?.jsonPrimitive?.content)
            assertEquals(2, importJson["payload"]!!.jsonArray.size)

            // Maloja sign-in and scrobble
            val mAcc = timer.signInWithToken(ScrobbleService.MALOJA, "mlj-key-99", "$base/").getOrThrow()
            assertEquals("key=mlj-key-99", malojaTestKey)
            assertEquals(ScrobbleService.MALOJA, mAcc.service)
            assertTrue(client.updateNowPlaying(mAcc, "Song", "Artist", null, 180).isSuccess)
            val mEntry = QueuedScrobble(ScrobbleService.MALOJA, "Digital Love", "Daft Punk", "Discovery", 298, 1_700_000_500L)
            assertTrue(client.scrobbleBatch(mAcc, listOf(mEntry)).isSuccess)
            val mJson = json.parseToJsonElement(malojaPayloads.single()).jsonObject
            assertEquals("Daft Punk", mJson["artist"]?.jsonPrimitive?.content)
            assertEquals("Digital Love", mJson["title"]?.jsonPrimitive?.content)
            assertEquals("Discovery", mJson["album"]?.jsonPrimitive?.content)
            assertEquals("mlj-key-99", mJson["key"]?.jsonPrimitive?.content)

            // ScrobbleQueue persists all 4 ScrobbleService entries
            ScrobbleService.entries.forEachIndexed { idx, svc ->
                queue.enqueue(QueuedScrobble(svc, "T$idx", "A$idx", timestampSec = 1_700_001_000L + idx))
            }
            val reloaded = ScrobbleQueue(File(dir, "queue.json"))
            assertEquals(ScrobbleService.entries.toSet(), reloaded.snapshot().map { it.service }.toSet())
        } finally {
            scope.cancel()
            server.stop(0)
        }
    }

    // ---- 4. RadioBrowserClient ----

    @Test
    fun `RadioBrowserClient falls back across mirrors, filters invalid URLs, and maps stations`() = runBlocking {
        val badMirror = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        badMirror.createContext("/") { ex ->
            ex.sendResponseHeaders(503, -1)
            ex.close()
        }
        badMirror.start()

        val goodMirror = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = CopyOnWriteArrayList<String>()
        goodMirror.createContext("/json/stations/") { ex ->
            requests += ex.requestURI.toString()
            val payload = """
                [
                  {
                    "stationuuid": "uuid-1",
                    "name": "  Radio Paradise  ",
                    "url_resolved": "https://stream.radioparadise.com/flac",
                    "url": "http://fallback.example/stream",
                    "homepage": "https://radioparadise.com",
                    "favicon": "https://radioparadise.com/icon.png",
                    "country": "United States",
                    "tags": "eclectic, rock, indie, rock",
                    "codec": "FLAC",
                    "bitrate": 900,
                    "votes": 4200
                  },
                  {
                    "stationuuid": "uuid-empty",
                    "name": "Broken Station",
                    "url_resolved": "",
                    "url": ""
                  },
                  {
                    "stationuuid": "uuid-dup",
                    "name": "Duplicate Stream",
                    "url_resolved": "https://stream.radioparadise.com/flac"
                  }
                ]
            """.trimIndent().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }
        goodMirror.start()

        try {
            val client = RadioBrowserClient(
                http = http,
                baseUrls = listOf(
                    "http://127.0.0.1:${badMirror.address.port}",
                    "http://127.0.0.1:${goodMirror.address.port}",
                ),
            )
            val top = client.topStations(limit = 15)
            assertEquals(1, top.size)
            val st = top[0]
            assertEquals("uuid-1", st.id)
            assertEquals("Radio Paradise", st.name)
            assertEquals("https://stream.radioparadise.com/flac", st.streamUrl)
            assertEquals(listOf("eclectic", "rock", "indie"), st.tags)
            assertEquals("FLAC", st.codec)
            assertEquals(900, st.bitrateKbps)
            assertEquals(4200, st.votes)
            assertTrue(requests.last().contains("/json/stations/topvote/15?hidebroken=true"))

            val found = client.search(query = "paradise", tag = "rock", country = "US", limit = 10)
            assertEquals(1, found.size)
            assertTrue(requests.last().contains("/json/stations/search"))
            assertTrue(requests.last().contains("name=paradise"))
            assertTrue(requests.last().contains("tag=rock"))
            assertTrue(requests.last().contains("country=US"))

            val byTag = client.byTag("synthwave", limit = 5)
            assertEquals(1, byTag.size)
            assertTrue(requests.last().contains("/json/stations/bytag/synthwave"))
        } finally {
            badMirror.stop(0)
            goodMirror.stop(0)
        }
    }

    // ---- 5. TagEditorService (MusicBrainz + pure-JVM ID3 / MP4 / FLAC read+write) ----

    @Test
    fun `TagEditorService parses MusicBrainz recordings and fetches cover bytes with size cap`() = runBlocking {
        var receivedUserAgent: String? = null
        val pngStub = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3, 4)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ws/2/recording/") { ex ->
            receivedUserAgent = ex.requestHeaders.getFirst("User-Agent")
            val body = """
                {
                  "recordings": [
                    {
                      "id": "rec-1",
                      "score": 98,
                      "title": "Midnight City",
                      "length": 243000,
                      "artist-credit": [{"name": "M83"}],
                      "releases": [
                        {
                          "id": "rel-official",
                          "status": "Official",
                          "title": "Hurry Up, We're Dreaming",
                          "date": "2011-10-18",
                          "media": [{"position": 1, "track-count": 22, "track": [{"number": "2"}]}]
                        }
                      ],
                      "tags": [{"count": 4, "name": "electronic"}, {"count": 12, "name": "synth-pop"}]
                    }
                  ]
                }
            """.trimIndent().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/release/rel-official/front-500") { ex ->
            ex.sendResponseHeaders(200, pngStub.size.toLong())
            ex.responseBody.use { it.write(pngStub) }
        }
        server.start()

        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val service = TagEditorService(
                http = http,
                ffprobe = null,
                ffmpeg = null,
                musicBrainzBaseUrl = base,
                coverArtBaseUrl = base,
            )
            val candidates = service.lookupAutoTags("Midnight City", "M83", 243_000L).getOrThrow()
            assertEquals(1, candidates.size)
            assertTrue(receivedUserAgent.orEmpty().startsWith("Valen/"))
            val c = candidates[0]
            assertEquals("Midnight City", c.title)
            assertEquals("M83", c.artist)
            assertEquals("Hurry Up, We're Dreaming", c.album)
            assertEquals("2011", c.year)
            assertEquals("2/22", c.trackNumber)
            assertEquals("1", c.discNumber)
            assertEquals("Synth-pop", c.genre)
            assertEquals("$base/release/rel-official/front-500", c.coverUrl)

            val coverBytes = service.fetchCoverBytes(c.coverUrl!!).getOrThrow()
            assertArrayEquals(pngStub, coverBytes)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `TagEditorService pure-JVM round-trips ID3v2 MP3, MP4 M4A, and FLAC tags and cover art`(@TempDir dir: File) = runBlocking {
        val coversDir = File(dir, "covers")
        val service = TagEditorService(http = http, ffprobe = null, ffmpeg = null, coversDir = coversDir)
        val fakeCover = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 9, 8, 7, 6)

        // 1. MP3 (ID3v2.3)
        val mp3 = File(dir, "sample.mp3").apply {
            // Minimal MP3 frame header bytes
            writeBytes(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00) + ByteArray(256))
        }
        val mp3Tags = EditableTags(
            path = mp3.absolutePath,
            title = "Nightcall",
            artist = "Kavinsky",
            album = "OutRun",
            albumArtist = "Kavinsky",
            trackNumber = "2/13",
            discNumber = "1/1",
            year = "2013",
            genre = "Synthwave",
            comment = "Drive OST",
            newCoverBytes = fakeCover,
        )
        val updatedMp3 = service.writeTags(mp3Tags).getOrThrow()
        assertEquals("Nightcall", updatedMp3.title)
        assertEquals("Kavinsky", updatedMp3.artist)
        assertNotNull(updatedMp3.artworkUrl)

        val readMp3 = service.readTags(mp3.absolutePath).getOrThrow()
        assertEquals("Nightcall", readMp3.title)
        assertEquals("Kavinsky", readMp3.artist)
        assertEquals("OutRun", readMp3.album)
        assertEquals("Kavinsky", readMp3.albumArtist)
        assertEquals("2/13", readMp3.trackNumber)
        assertEquals("1/1", readMp3.discNumber)
        assertEquals("2013", readMp3.year)
        assertEquals("Synthwave", readMp3.genre)
        assertEquals("Drive OST", readMp3.comment)
        assertArrayEquals(fakeCover, Id3Tags.read(mp3)?.cover)

        // Editing title without newCoverBytes preserves existing cover; removeCover strips it
        service.writeTags(readMp3.copy(title = "Nightcall (Edit)")).getOrThrow()
        assertArrayEquals(fakeCover, Id3Tags.read(mp3)?.cover)
        service.writeTags(readMp3.copy(removeCover = true)).getOrThrow()
        assertNull(Id3Tags.read(mp3)?.cover)

        // 2. MP4 / M4A
        val m4a = File(dir, "sample.m4a").apply { writeBytes(syntheticMp4()) }
        val m4aTags = EditableTags(
            path = m4a.absolutePath,
            title = "Veridis Quo",
            artist = "Daft Punk",
            album = "Discovery",
            albumArtist = "Daft Punk",
            trackNumber = "11/14",
            discNumber = "1/1",
            year = "2001",
            genre = "House",
            comment = "Classic",
            newCoverBytes = fakeCover,
        )
        service.writeTags(m4aTags).getOrThrow()
        val readM4a = service.readTags(m4a.absolutePath).getOrThrow()
        assertEquals("Veridis Quo", readM4a.title)
        assertEquals("Daft Punk", readM4a.artist)
        assertEquals("Discovery", readM4a.album)
        assertEquals("Daft Punk", readM4a.albumArtist)
        assertEquals("11/14", readM4a.trackNumber)
        assertEquals("1/1", readM4a.discNumber)
        assertEquals("2001", readM4a.year)
        assertEquals("House", readM4a.genre)
        assertEquals("Classic", readM4a.comment)
        assertArrayEquals(fakeCover, Mp4Tags.read(m4a)?.cover)

        // 3. FLAC
        val flac = File(dir, "sample.flac").apply { writeBytes(syntheticFlac()) }
        val flacTags = EditableTags(
            path = flac.absolutePath,
            title = "Teardrop",
            artist = "Massive Attack",
            album = "Mezzanine",
            albumArtist = "Massive Attack",
            trackNumber = "3",
            discNumber = "1",
            year = "1998",
            genre = "Trip-Hop",
            comment = "Lossless",
            newCoverBytes = fakeCover,
        )
        service.writeTags(flacTags).getOrThrow()
        val readFlac = service.readTags(flac.absolutePath).getOrThrow()
        assertEquals("Teardrop", readFlac.title)
        assertEquals("Massive Attack", readFlac.artist)
        assertEquals("Mezzanine", readFlac.album)
        assertEquals("Massive Attack", readFlac.albumArtist)
        assertEquals("3", readFlac.trackNumber)
        assertEquals("1", readFlac.discNumber)
        assertEquals("1998", readFlac.year)
        assertEquals("Trip-Hop", readFlac.genre)
        assertEquals("Lossless", readFlac.comment)
        assertArrayEquals(fakeCover, FlacTags.read(flac)?.cover)
    }

    private fun syntheticMp4(): ByteArray {
        fun box(type: String, payload: ByteArray): ByteArray = ByteBuffer.allocate(8 + payload.size).apply {
            putInt(8 + payload.size)
            put(type.toByteArray(Charsets.ISO_8859_1))
            put(payload)
        }.array()
        val ftyp = box("ftyp", "M4A ".toByteArray() + ByteArray(4) + "M4A mp42isom".toByteArray())
        val mvhd = box("mvhd", ByteBuffer.allocate(100).apply {
            putInt(0) // version + flags
            putInt(0); putInt(0)
            putInt(1000) // timescale
            putInt(180_000) // duration = 180s
        }.array())
        val moov = box("moov", mvhd)
        val mdat = box("mdat", ByteArray(64))
        return ftyp + moov + mdat
    }

    private fun syntheticFlac(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.ISO_8859_1))
        // STREAMINFO (34 bytes, isLast = true -> 0x80)
        out.write(0x80)
        out.write(0); out.write(0); out.write(34)
        val streamInfo = ByteArray(34)
        // sampleRate = 44100 (0x0AC44) in bits 0..19 starting at byte 10
        streamInfo[10] = 0x0A
        streamInfo[11] = 0xC4.toByte()
        streamInfo[12] = 0x40
        // totalSamples = 44100 * 10 = 441000 (0x06BAA8)
        streamInfo[15] = 0x06
        streamInfo[16] = 0xBA.toByte()
        streamInfo[17] = 0xA8.toByte()
        out.write(streamInfo)
        // Minimal dummy audio frame bytes
        out.write(byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69, 0x02))
        return out.toByteArray()
    }
}
