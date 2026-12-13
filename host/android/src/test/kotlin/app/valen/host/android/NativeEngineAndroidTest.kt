/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.android

import app.myspoti.engine.Http
import app.myspoti.engine.HttpRequest
import app.myspoti.engine.HttpResponse
import app.myspoti.engine.PlayableMedia
import app.valen.host.android.engine.CdnItem
import app.valen.host.android.engine.NativeSpotifyAudio
import app.valen.host.android.engine.widevinePssh
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeEngineAndroidTest {

    private fun box(type: String, payload: ByteArray): ByteArray {
        val size = 8 + payload.size
        return byteArrayOf(
            ((size ushr 24) and 0xff).toByte(),
            ((size ushr 16) and 0xff).toByte(),
            ((size ushr 8) and 0xff).toByte(),
            (size and 0xff).toByte(),
        ) + type.toByteArray(Charsets.ISO_8859_1) + payload
    }

    @Test
    fun `widevinePssh extracts Widevine box from moov and ignores others`() {
        val widevineUuid = byteArrayOf(
            0xed.toByte(), 0xef.toByte(), 0x8b.toByte(), 0xa9.toByte(), 0x79, 0xd6.toByte(), 0x4a, 0xce.toByte(),
            0xa3.toByte(), 0xc8.toByte(), 0x27, 0xdc.toByte(), 0xd5.toByte(), 0x1d, 0x21, 0xed.toByte(),
        )
        val otherUuid = ByteArray(16) { 0x11 }
        val otherPssh = box("pssh", ByteArray(4) + otherUuid + ByteArray(4))
        val wvPssh = box("pssh", ByteArray(4) + widevineUuid + byteArrayOf(1, 2, 3, 4))
        val moov = box("moov", otherPssh + wvPssh)
        val init = box("ftyp", ByteArray(8)) + moov

        val found = widevinePssh(init)
        assertNotNull(found)
        assertArrayEquals(wvPssh, found)

        assertNull(widevinePssh(box("moov", otherPssh)))
        assertNull(widevinePssh(byteArrayOf(0, 0, 0, 4)))
    }

    @Test
    fun `CdnItem computes chunk boundaries, fails over across CDNs, and slices 200 responses`() {
        runBlocking {
        val media = PlayableMedia(
            trackUri = "spotify:track:1",
            fileId = "file1",
            format = 10,
            codec = "mp4a.40.2",
            bitrate = 128000,
            cdnUrls = listOf("https://bad-cdn.test/f", "https://good-cdn.test/f"),
            cdnHeaders = emptyMap(),
            initRange = 0L..9L,
            firstSegmentOffset = 10L,
            timescale = 44100,
            segments = listOf(
                PlayableMedia.Segment(10L..19L, 0, 44100),
                PlayableMedia.Segment(20L..29L, 44100, 44100),
            ),
            widevinePssh = null,
            durationMs = 2000L,
            gainDb = null,
            expiresAtMs = Long.MAX_VALUE,
        )
        val full = ByteArray(30) { it.toByte() }
        val seenUrls = mutableListOf<String>()
        val fakeHttp = object : Http {
            override suspend fun request(request: HttpRequest): HttpResponse {
                seenUrls += request.url
                if ("bad-cdn.test" in request.url) {
                    return HttpResponse(503, emptyMap(), ByteArray(0))
                }
                return HttpResponse(200, emptyMap(), full)
            }
        }

        val item = CdnItem(media, fakeHttp) {}
        assertEquals(30L, item.length)
        assertEquals(0L..9L, item.chunkAt(0))
        assertEquals(10L..19L, item.chunkAt(15))
        assertEquals(20L..29L, item.chunkAt(25))

        item.prefetch()
        assertArrayEquals(full.copyOfRange(0, 10), item.takeReady(0L))
        assertArrayEquals(full.copyOfRange(10, 20), item.takeReady(10L))
        assertTrue(seenUrls.any { "bad-cdn.test" in it })
        assertTrue(seenUrls.any { "good-cdn.test" in it })
        }
    }

    @Test
    fun `shouldEscalateToL3 matches DRM and player failures only`() {
        assertTrue(NativeSpotifyAudio.shouldEscalateToL3("player: ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED"))
        assertTrue(NativeSpotifyAudio.shouldEscalateToL3("Widevine licence refused 403"))
        assertFalse(NativeSpotifyAudio.shouldEscalateToL3("dealer closed: EOF"))
        assertFalse(NativeSpotifyAudio.shouldEscalateToL3(null))
    }

    @Test
    fun `validCdnUrls filters malformed and blank entries while keeping valid HTTP URLs`() {
        val filtered = app.valen.host.android.engine.validCdnUrls(
            listOf(
                "",
                "   ",
                "valen-cdn://audio/123",
                "https://bad url with spaces.com/a",
                " https://cdn.spotify.com/audio/123?exp=999 ",
                "http://cdn2.spotify.com/audio/123",
            ),
        )
        assertEquals(
            listOf(
                "https://cdn.spotify.com/audio/123?exp=999",
                "http://cdn2.spotify.com/audio/123",
            ),
            filtered,
        )
    }

    @Test
    fun `ExoAudioPlayer isLocalUri identifies local paths, file URIs, and content URIs`() {
        assertTrue(ExoAudioPlayer.isLocalUri("/storage/emulated/0/Music/Valen/song.m4a"))
        assertTrue(ExoAudioPlayer.isLocalUri("file:///storage/emulated/0/Music/song.mp3"))
        assertTrue(ExoAudioPlayer.isLocalUri("content://media/external/audio/media/42"))
        assertFalse(ExoAudioPlayer.isLocalUri("https://rr1---sn.googlevideo.com/videoplayback"))
        assertFalse(ExoAudioPlayer.isLocalUri("valen-cache://YOUTUBE_MUSIC_123"))
    }

    @Test
    fun `AndroidPlayback nativeSpotifyActive reflects synchronous ownership check`() {
        val prev = AndroidPlayback.nativeSpotifyOwnsPlayback
        try {
            AndroidPlayback.setNativeSpotifyActive(false)
            AndroidPlayback.nativeSpotifyOwnsPlayback = null
            assertFalse(AndroidPlayback.nativeSpotifyActive)

            var owns = true
            AndroidPlayback.nativeSpotifyOwnsPlayback = { owns }
            assertTrue(AndroidPlayback.nativeSpotifyActive)

            owns = false
            assertFalse(AndroidPlayback.nativeSpotifyActive)
        } finally {
            AndroidPlayback.nativeSpotifyOwnsPlayback = prev
            AndroidPlayback.setNativeSpotifyActive(false)
        }
    }
}
