/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import app.valen.core.ColorPreset
import app.valen.core.LyricLine
import app.valen.core.LyricWord
import app.valen.core.Lyrics
import app.valen.core.LyricsTiming
import app.valen.core.PenFrequency
import app.valen.core.PipClientMessage
import app.valen.core.PipHostMessage
import app.valen.core.PipLyricsStatus
import app.valen.core.PipProtocol
import app.valen.core.PipState
import app.valen.core.PlaybackCoordinator
import app.valen.core.PlaylistLibrary
import app.valen.core.PlaylistManager
import app.valen.core.PlaylistStore
import app.valen.core.ProviderId
import app.valen.core.SettingsStore
import app.valen.core.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MiniPlayerProcessTest {
    @Test
    fun `PipProtocol round-trips full state with word-timed lyrics and client commands`() {
        val state = PipState(
            track = Track(
                id = "t1",
                provider = ProviderId.YOUTUBE_MUSIC,
                title = "Midnight City",
                artist = "M83",
                album = "Hurry Up, We're Dreaming",
                durationMs = 243_000L,
                artworkUrl = "https://example.com/art.jpg",
            ),
            isPlaying = true,
            isBuffering = false,
            canSkip = true,
            positionMs = 42_500L,
            durationMs = 243_000L,
            playbackRate = 1.0f,
            volume = 0.75f,
            liked = true,
            followCover = true,
            colorPreset = ColorPreset.VALEN_PINK,
            musicVideoEnabled = true,
            videoUrl = "https://example.com/video.mp4",
            lyricsStatus = PipLyricsStatus.FOUND,
            lyrics = Lyrics(
                lines = listOf(
                    LyricLine(
                        startMs = 40_000L,
                        endMs = 45_000L,
                        text = "Waiting in a car",
                        words = listOf(
                            LyricWord("Waiting", 40_000L, 41_500L, space = true),
                            LyricWord("in", 41_500L, 42_000L, space = true),
                            LyricWord("a", 42_000L, 42_400L, space = true),
                            LyricWord("car", 42_400L, 45_000L, space = false),
                        ),
                    ),
                ),
                timing = LyricsTiming.Words,
                source = "Lyprio",
            ),
            lyricsOffsetMs = -150L,
            lyricsMarks = true,
            lyricsPenFrequency = PenFrequency.FREQUENT,
            lyricsMotion = true,
        )

        val encodedHost = PipProtocol.encodeHost(PipHostMessage(PipProtocol.TYPE_STATE, state))
        val decodedHost = PipProtocol.decodeHost(encodedHost)
        assertEquals(PipProtocol.TYPE_STATE, decodedHost.type)
        assertEquals(state, decodedHost.state)

        val encodedPos = PipProtocol.encodeHost(
            PipHostMessage(PipProtocol.TYPE_POSITION, positionMs = 43_000L, isPlaying = true, isBuffering = false),
        )
        val decodedPos = PipProtocol.decodeHost(encodedPos)
        assertEquals(PipProtocol.TYPE_POSITION, decodedPos.type)
        assertEquals(43_000L, decodedPos.positionMs)

        val encodedCmd = PipProtocol.encodeClient(PipClientMessage(PipProtocol.TYPE_SEEK, positionMs = 90_000L))
        val decodedCmd = PipProtocol.decodeClient(encodedCmd)
        assertEquals(PipProtocol.TYPE_SEEK, decodedCmd.type)
        assertEquals(90_000L, decodedCmd.positionMs)
    }

    @Test
    fun `buildMiniPlayerCommand invokes native launcher directly for packaged Linux and Windows builds`() {
        val linuxAppImage = MiniPlayerProcessHost.buildMiniPlayerCommand(
            currentExecutable = "/tmp/.mount_Valen123/bin/Valen",
            appDir = null,
            appImage = null,
            jpackageAppPath = null,
            isWindows = false,
        )
        assertEquals(listOf("/tmp/.mount_Valen123/bin/Valen"), linuxAppImage)

        val windowsExe = MiniPlayerProcessHost.buildMiniPlayerCommand(
            currentExecutable = "C:\\Program Files\\Valen\\Valen.exe",
            appDir = null,
            appImage = null,
            jpackageAppPath = null,
            isWindows = true,
        )
        assertEquals(listOf("C:\\Program Files\\Valen\\Valen.exe"), windowsExe)
    }

    @Test
    fun `buildMiniPlayerCommand builds isolated java command in dev mode`() {
        val linuxDev = MiniPlayerProcessHost.buildMiniPlayerCommand(
            currentExecutable = "/opt/jdk/bin/java",
            appDir = null,
            appImage = null,
            jpackageAppPath = null,
            javaHome = "/opt/jdk",
            classPath = "/a.jar:/b.jar",
            skikoLibraryPath = "/skiko",
            isWindows = false,
        )
        assertEquals("/opt/jdk/bin/java", linuxDev.first())
        assertTrue(linuxDev.contains("--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED"))
        assertTrue(linuxDev.contains("-Dskiko.library.path=/skiko"))
        assertEquals("app.valen.desktop.MainKt", linuxDev.last())

        val winDev = MiniPlayerProcessHost.buildMiniPlayerCommand(
            currentExecutable = "C:\\jdk\\bin\\java.exe",
            appDir = null,
            appImage = null,
            jpackageAppPath = null,
            javaHome = "C:\\jdk",
            classPath = "C:\\a.jar;C:\\b.jar",
            skikoLibraryPath = null,
            isWindows = true,
        )
        assertFalse(winDev.any { it.contains("sun.awt.X11") })
        assertEquals("app.valen.desktop.MainKt", winDev.last())
    }

    @Test
    fun `MiniPlayerProcessHost completes auth handshake, streams state, and handles commands`(@TempDir tempDir: Path) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val coordinator = PlaybackCoordinator(
                providers = emptyList(),
                scope = scope,
                settingsStore = SettingsStore(tempDir.resolve("settings.json").toFile()),
            )
            val library = PlaylistLibrary(PlaylistStore(tempDir.resolve("playlists.json").toFile()))
            val playlists = PlaylistManager(
                library = library,
                catalogs = emptyList(),
                connected = { false },
                search = { _, _, _ -> emptyList() },
                playable = { false },
                priority = { emptyList() },
            )
            var capturedPort = -1
            var capturedToken = ""
            val restoreLatch = CountDownLatch(1)
            val closedLatch = CountDownLatch(1)
            val host = MiniPlayerProcessHost(
                coordinator = coordinator,
                playlists = playlists,
                scope = scope,
                onRestoreMain = { restoreLatch.countDown() },
                onClosed = { closedLatch.countDown() },
                launcher = { port, token ->
                    capturedPort = port
                    capturedToken = token
                    ProcessBuilder("sleep", "10").start()
                },
            )
            assertTrue(host.open())
            assertTrue(capturedPort in 1..65535)
            assertTrue(capturedToken.length == 32)

            Socket(InetAddress.getLoopbackAddress(), capturedPort).use { sock ->
                sock.soTimeout = 5_000
                val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8))
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                writer.write(PipProtocol.encodeClient(PipClientMessage(PipProtocol.TYPE_AUTH, token = capturedToken)))
                writer.newLine()
                writer.flush()

                val firstLine = reader.readLine()
                assertNotNull(firstLine, "Expected initial PipState from host")
                val msg = PipProtocol.decodeHost(firstLine!!)
                assertEquals(PipProtocol.TYPE_STATE, msg.type)
                assertNotNull(msg.state)

                writer.write(PipProtocol.encodeClient(PipClientMessage(PipProtocol.TYPE_RESTORE)))
                writer.newLine()
                writer.flush()
            }

            assertTrue(restoreLatch.await(3, TimeUnit.SECONDS), "Restore callback should fire")
            assertTrue(closedLatch.await(3, TimeUnit.SECONDS), "Closed callback should fire")
            assertFalse(host.isOpen)
            host.close()
        } finally {
            scope.cancel()
        }
    }
}
