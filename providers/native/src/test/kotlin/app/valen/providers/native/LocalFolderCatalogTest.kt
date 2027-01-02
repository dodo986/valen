/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.native

import app.valen.audio.AudioPlayer
import app.valen.audio.AudioState
import app.valen.audio.ResolvedStream
import app.valen.core.FolderFilterMode
import app.valen.core.FolderFilterPrefs
import app.valen.core.RadioStation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class LocalFolderCatalogTest {

    @TempDir
    lateinit var root: File

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @AfterEach
    fun tearDown() = scope.cancel()

    private class RecordingSink : AudioPlayer {
        val streams = mutableListOf<ResolvedStream>()
        override val state = MutableStateFlow(AudioState())
        override val canSeek = true
        override suspend fun play(stream: ResolvedStream, startMs: Long) {
            streams += stream
            state.value = AudioState(hasStream = true, playing = true, started = true, durationMs = stream.durationMs)
        }
        override suspend fun pause() {}
        override suspend fun resume() {}
        override suspend fun seek(positionMs: Long) {}
        override suspend fun setVolume(volume: Float) {}
        override suspend fun stop() { state.value = AudioState() }
        override suspend fun release() = stop()
    }

    private fun touch(relativePath: String): File =
        File(root, relativePath).apply {
            parentFile.mkdirs()
            writeBytes(ByteArray(32))
        }

    private fun makeProvider(musicDir: File = root, sink: RecordingSink = RecordingSink()): LocalProvider =
        LocalProvider(
            playback = LocalProvider.playback(sink, scope) { null },
            tags = LocalTags { f -> FfprobeTags.fromName(f).copy(artworkUrl = FfprobeTags.folderCover(f.parentFile)) },
            known = { emptyList() },
            musicFolder = musicDir,
        )

    @Test
    fun `LocalProvider plays live radio streams directly without checking local disk`() = runBlocking {
        val sink = RecordingSink()
        val provider = makeProvider(sink = sink)
        val station = RadioStation(
            id = "fip",
            name = "FIP",
            streamUrl = "https://icecast.radiofrance.fr/fip-hifi.aac",
            codec = "AAC",
            bitrateKbps = 192,
        )
        val track = station.toTrack()

        provider.play(track, 0L)

        assertEquals(1, sink.streams.size)
        assertEquals("https://icecast.radiofrance.fr/fip-hifi.aac", sink.streams[0].url)
        assertEquals(0L, sink.streams[0].durationMs)
        assertFalse(sink.streams[0].checkEarlyEnd)
        assertTrue(provider.player.value?.isLive == true)
    }

    @Test
    fun `rootFolders, listFolder, and collectTracks honor blacklist filter, counts, and covers`() = runBlocking {
        val music = File(root, "Music").apply { mkdirs() }
        touch("Music/Rock/AlbumA/01 First.flac")
        touch("Music/Rock/AlbumA/02 Second.flac")
        touch("Music/Rock/AlbumA/cover.jpg")
        touch("Music/Rock/Single.mp3")
        touch("Music/Jazz/Blue.mp3")
        touch("Music/WhatsApp Audio/VoiceNote.opus")
        touch("Music/Alarms/Beep.mp3")
        touch("Music/EmptyFolder/notes.txt")

        val provider = makeProvider(musicDir = music)
        val filter = FolderFilterPrefs(mode = FolderFilterMode.BLACKLIST)

        val roots = provider.rootFolders(filter)
        assertEquals(listOf("Jazz", "Rock"), roots.map { it.name })

        val rock = roots.first { it.name == "Rock" }
        assertEquals(1, rock.directTrackCount)
        assertEquals(1, rock.subfolderCount)
        assertEquals(3, rock.totalTrackCount)
        assertNotNull(rock.coverUrl)

        val rockListing = provider.listFolder(rock.path, filter)
        assertEquals(1, rockListing.tracks.size)
        assertEquals("Single", rockListing.tracks[0].title)
        assertEquals(listOf("AlbumA"), rockListing.subfolders.map { it.name })
        assertEquals(2, rockListing.subfolders[0].directTrackCount)

        val directOnly = provider.collectTracks(rock.path, recursive = false, filter = filter)
        assertEquals(listOf("Single"), directOnly.map { it.title })

        val recursive = provider.collectTracks(rock.path, recursive = true, filter = filter)
        assertEquals(3, recursive.size)
        assertEquals(setOf("First", "Second", "Single"), recursive.map { it.title }.toSet())
    }

    @Test
    fun `whitelist mode navigates ancestor folders without leaking sibling tracks and includes external roots`() = runBlocking {
        val music = File(root, "Music").apply { mkdirs() }
        val allowedAlbum = File(music, "Electronic/Daft Punk")
        touch("Music/Electronic/Daft Punk/01 One More Time.flac")
        touch("Music/Electronic/Other.mp3")
        touch("Music/Pop/SkipMe.mp3")
        val externalDir = File(root, "ExternalSD/Synth").apply { mkdirs() }
        touch("ExternalSD/Synth/Retro.mp3")

        val provider = makeProvider(musicDir = music)
        val filter = FolderFilterPrefs(
            mode = FolderFilterMode.WHITELIST,
            includedFolders = listOf(allowedAlbum.absolutePath, externalDir.absolutePath),
        )

        val roots = provider.rootFolders(filter)
        assertEquals(listOf("Electronic", "Synth"), roots.map { it.name })
        val electronic = roots.first { it.name == "Electronic" }
        // Electronic is only an ancestor, so its own direct track ("Other.mp3") must NOT be counted
        assertEquals(0, electronic.directTrackCount)
        assertEquals(1, electronic.subfolderCount)
        assertEquals(1, electronic.totalTrackCount)

        val elecListing = provider.listFolder(electronic.path, filter)
        assertTrue(elecListing.tracks.isEmpty(), "non-whitelisted ancestor must not expose direct tracks")
        assertEquals(listOf("Daft Punk"), elecListing.subfolders.map { it.name })

        val allAllowed = provider.collectTracks(electronic.path, recursive = true, filter = filter)
        assertEquals(listOf("One More Time"), allAllowed.map { it.title })
    }
}
