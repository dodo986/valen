/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * Where Valen keeps things, and how it finds the programs it runs. These are the two places that
 * know a desktop is not a Linux desktop, so they are tested without either.
 */
class PlatformDirsTest {

    @Test
    fun `the folders are inside the platform's own and are absolute`() {
        listOf(PlatformDirs.config, PlatformDirs.data, PlatformDirs.cache, PlatformDirs.music).forEach { path ->
            assertTrue(path.isAbsolute, "$path is absolute")
            assertTrue(path.toString().isNotBlank())
        }
        // The song cache is not the settings folder: losing one must never lose the other. On
        // Windows settings and the library share `%APPDATA%\Valen` (and the cache is elsewhere);
        // on Linux the XDG roots keep all three apart.
        assertTrue(PlatformDirs.cache != PlatformDirs.config, "the cache is not the settings folder")
        if (!PlatformDirs.isWindows) {
            assertTrue(PlatformDirs.data != PlatformDirs.config, "the XDG data root is its own")
        }
    }

    @Test
    fun `the XDG variables still win on a Linux-style run`() {
        // On Linux the variables are the layout; on Windows the platform's own folders are, and
        // neither reading is a guess about the other.
        if (!PlatformDirs.isWindows) {
            val config = System.getenv("XDG_CONFIG_HOME")
            if (!config.isNullOrBlank()) {
                assertEquals(Path.of(config).resolve("valen"), PlatformDirs.config)
            }
        }
    }

    @Test
    fun `prepared makes the parents and leaves the file alone`(@TempDir dir: Path) {
        val target = dir.resolve("a/b/c.json")
        assertEquals(target, PlatformDirs.prepared(target))
        assertTrue(Files.isDirectory(target.parent))
        assertTrue(!Files.exists(target), "preparing a path does not create the file")
    }

    @Test
    fun `a program is found on PATH by its plain name, extension and all`(@TempDir dir: Path) {
        // This is what makes `ffplay` work on Windows, where the file on disk is `ffplay.exe`.
        val name = if (PlatformDirs.isWindows) "valen-probe.exe" else "valen-probe"
        val program = dir.resolve(name)
        Files.writeString(program, "#!/bin/sh\nexit 0\n")
        if (!PlatformDirs.isWindows) assertTrue(program.toFile().setExecutable(true))

        val found = Programs.findOn("valen-probe", dir.toString())
        assertEquals(program.toAbsolutePath(), found?.toAbsolutePath())
        assertEquals(program.toAbsolutePath(), Programs.findOn("valen-probe${
            if (PlatformDirs.isWindows) ".exe" else ""
        }", dir.toString())?.toAbsolutePath(), "a name that already has its extension")
    }

    @Test
    fun `the first PATH entry that has it wins`(@TempDir dir: Path) {
        val windows = PlatformDirs.isWindows
        val first = dir.resolve("first").also { Files.createDirectories(it) }
        val second = dir.resolve("second").also { Files.createDirectories(it) }
        for (d in listOf(first, second)) {
            val program = d.resolve(if (windows) "probe.exe" else "probe")
            Files.writeString(program, "x")
            if (!windows) assertTrue(program.toFile().setExecutable(true))
        }
        val path = listOf(first, second).joinToString(File.pathSeparator)
        assertEquals(first.resolve(if (windows) "probe.exe" else "probe").toAbsolutePath(), Programs.findOn("probe", path))
        assertNull(Programs.findOn("probe", ""), "an empty PATH finds nothing")
    }

    @Test
    fun `an executable is judged the way the platform judges it`(@TempDir dir: Path) {
        val plain = dir.resolve("valen-plain")
        Files.writeString(plain, "x")
        if (PlatformDirs.isWindows) {
            // No extension, so Windows would not run it by this name alone.
            assertTrue(!Programs.isExecutable(plain), "an extensionless file is not runnable on Windows")
            val exe = dir.resolve("valen-plain.EXE")
            Files.writeString(exe, "x")
            assertTrue(Programs.isExecutable(exe), "PATHEXT decides")
        } else {
            assertTrue(!Programs.isExecutable(plain), "a file without the execute bit")
            assertTrue(plain.toFile().setExecutable(true))
            assertTrue(Programs.isExecutable(plain))
        }
    }

    @Test
    fun `a program that is not there is null, not an exception`() {
        assertNull(Programs.find("valen-no-such-program-anywhere"))
        assertNull(Programs.findString("valen-no-such-program-anywhere", "VALEN_NO_SUCH_VARIABLE"))
    }

    @Test
    fun `an override variable is used when it names a real program`(@TempDir dir: Path) {
        // `find(name, env)` reads a variable a test cannot set, so what is asserted here is the
        // same rule it uses for one: the file must be runnable by this platform's own test.
        val name = if (PlatformDirs.isWindows) "ffplay-probe.exe" else "ffplay-probe"
        val program = dir.resolve(name)
        Files.writeString(program, "x")
        if (!PlatformDirs.isWindows) assertTrue(program.toFile().setExecutable(true))
        assertTrue(Programs.isExecutable(program))
    }

    @Test
    fun `legacy migration copies missing user files without deleting originals`(@TempDir dir: Path) {
        val legacyConfig = Files.createDirectories(dir.resolve("legacy-config"))
        val legacyData = Files.createDirectories(dir.resolve("legacy-data"))
        val targetConfig = Files.createDirectories(dir.resolve("target-config"))
        val targetData = Files.createDirectories(dir.resolve("target-data"))

        val legacySettings = """{"onboarded":true,"profileName":"Alice"}"""
        val legacyPlaylists = """{"version":1,"playlists":[{"id":"p1","name":"Favs","tracks":[]}]}"""
        val legacyListening = """{"since":10,"totalMs":12000,"plays":2}"""
        val legacySessions = """{"spotifySpDc":"sp-secret"}"""
        val legacyDownloads = """{"songs":{},"singles":[]}"""
        Files.writeString(legacyConfig.resolve("settings.json"), legacySettings)
        Files.writeString(legacyData.resolve("playlists.json"), legacyPlaylists)
        Files.writeString(legacyData.resolve("listening.json"), legacyListening)
        Files.writeString(legacyData.resolve("sessions.json"), legacySessions)
        Files.writeString(legacyData.resolve("downloads.json"), legacyDownloads)
        Files.createDirectories(legacyData.resolve("profile"))
        Files.write(legacyData.resolve("profile/avatar.png"), byteArrayOf(1, 2, 3))

        PlatformDirs.migrateLegacy(legacyConfig, legacyData, targetConfig, targetData)

        assertEquals("Alice", SettingsStore(targetConfig.resolve("settings.json").toFile()).load().profileName)
        assertEquals("Favs", PlaylistStore(targetData.resolve("playlists.json").toFile()).load().single().name)
        assertEquals(12000L, ListeningStore(targetData.resolve("listening.json").toFile()).load().totalMs)
        assertEquals(legacySessions, Files.readString(targetData.resolve("sessions.json")))
        assertEquals(legacyDownloads, Files.readString(targetData.resolve("downloads.json")))
        assertTrue(Files.isRegularFile(targetData.resolve("profile/avatar.png")))
        // Originals remain untouched
        assertTrue(Files.isRegularFile(legacyConfig.resolve("settings.json")))
        assertTrue(Files.isRegularFile(legacyData.resolve("playlists.json")))
    }

    @Test
    fun `legacy migration does not overwrite populated target files`(@TempDir dir: Path) {
        val legacyConfig = Files.createDirectories(dir.resolve("legacy-config"))
        val legacyData = Files.createDirectories(dir.resolve("legacy-data"))
        val targetConfig = Files.createDirectories(dir.resolve("target-config"))
        val targetData = Files.createDirectories(dir.resolve("target-data"))

        Files.writeString(legacyConfig.resolve("settings.json"), """{"onboarded":true,"profileName":"Old"}""")
        Files.writeString(targetConfig.resolve("settings.json"), """{"onboarded":true,"profileName":"Current"}""")
        Files.writeString(legacyData.resolve("playlists.json"), """{"version":1,"playlists":[{"id":"old","name":"OldList","tracks":[]}]}""")
        Files.writeString(targetData.resolve("playlists.json"), """{"version":1,"playlists":[{"id":"new","name":"NewList","tracks":[]}]}""")
        Files.writeString(legacyData.resolve("listening.json"), """{"since":1,"totalMs":500,"plays":1}""")
        Files.writeString(targetData.resolve("listening.json"), """{"since":2,"totalMs":9000,"plays":5}""")

        PlatformDirs.migrateLegacy(legacyConfig, legacyData, targetConfig, targetData)

        assertEquals("Current", SettingsStore(targetConfig.resolve("settings.json").toFile()).load().profileName)
        assertEquals("NewList", PlaylistStore(targetData.resolve("playlists.json").toFile()).load().single().name)
        assertEquals(9000L, ListeningStore(targetData.resolve("listening.json").toFile()).load().totalMs)
    }

    @Test
    fun `legacy migration recovers when target has untouched defaults and legacy has real user data`(@TempDir dir: Path) {
        val legacyConfig = Files.createDirectories(dir.resolve("legacy-config"))
        val legacyData = Files.createDirectories(dir.resolve("legacy-data"))
        val targetConfig = Files.createDirectories(dir.resolve("target-config"))
        val targetData = Files.createDirectories(dir.resolve("target-data"))

        Files.writeString(legacyConfig.resolve("settings.json"), """{"onboarded":true,"profileName":"Recovered"}""")
        Files.writeString(targetConfig.resolve("settings.json"), """{"onboarded":false,"profileName":""}""")
        Files.writeString(legacyData.resolve("playlists.json"), """{"version":1,"playlists":[{"id":"p1","name":"Saved","tracks":[]}]}""")
        Files.writeString(targetData.resolve("playlists.json"), """{"version":1,"playlists":[]}""")
        Files.writeString(legacyData.resolve("listening.json"), """{"since":5,"totalMs":7777,"plays":4}""")
        Files.writeString(targetData.resolve("listening.json"), """{"since":0,"totalMs":0,"plays":0}""")

        PlatformDirs.migrateLegacy(legacyConfig, legacyData, targetConfig, targetData)

        val settings = SettingsStore(targetConfig.resolve("settings.json").toFile()).load()
        assertTrue(settings.onboarded)
        assertEquals("Recovered", settings.profileName)
        assertEquals("Saved", PlaylistStore(targetData.resolve("playlists.json").toFile()).load().single().name)
        assertEquals(7777L, ListeningStore(targetData.resolve("listening.json").toFile()).load().totalMs)
    }
}