/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class LinuxDesktopTest {

    private fun tempDir(): Path = Files.createTempDirectory("valen-linux-desktop").also {
        it.toFile().deleteOnExit()
    }

    @Test
    fun `exec argument quotes and escapes as the desktop entry spec requires`() {
        assertEquals("\"/opt/valen/bin/Valen\"", LinuxDesktop.execArgument("/opt/valen/bin/Valen"))
        assertEquals(
            "\"/home/me/My Apps/Valen AppImage\"",
            LinuxDesktop.execArgument("/home/me/My Apps/Valen AppImage"),
        )
        assertEquals(
            "\"/home/me/a\\\"b\\\$c\\`d\\\\e\"",
            LinuxDesktop.execArgument("/home/me/a\"b\$c`d\\e"),
        )
        assertEquals("\"/home/me/100%%\"", LinuxDesktop.execArgument("/home/me/100%"))
    }

    @Test
    fun `entry names Valen and matches the window class`() {
        val entry = LinuxDesktop.entryText("/opt/valen/Valen.AppImage")
        assertTrue(entry.contains("Name=Valen\n"))
        assertTrue(entry.contains("Exec=\"/opt/valen/Valen.AppImage\" %U\n"))
        assertTrue(entry.contains("Icon=valen\n"))
        assertTrue(entry.contains("StartupWMClass=valen\n"))
        assertTrue(entry.contains("Categories=AudioVideo;Audio;Player;\n"))
        assertTrue(entry.endsWith("\n"))
    }

    @Test
    fun `running executable is the AppImage, else a Valen launcher, never java`() {
        assertEquals(
            "/home/me/Valen.AppImage",
            LinuxDesktop.runningExecutable(
                env = mapOf("APPIMAGE" to "/home/me/Valen.AppImage"),
                command = "/tmp/.mount/bin/Valen",
            ),
        )
        assertEquals(
            "/home/me/app/bin/Valen",
            LinuxDesktop.runningExecutable(env = emptyMap(), command = "/home/me/app/bin/Valen"),
        )
        assertNull(LinuxDesktop.runningExecutable(env = emptyMap(), command = "/usr/bin/java"))
        assertNull(LinuxDesktop.runningExecutable(env = mapOf("APPIMAGE" to " "), command = null))
    }

    @Test
    fun `ensureInstalled writes the entry and hicolor icon into the user data home`() {
        assumeTrue(app.valen.core.PlatformDirs.isLinux)
        val home = tempDir()
        val icon = byteArrayOf(1, 2, 3, 4)
        val exec = "/home/me/My Apps/Valen.AppImage"

        assertTrue(
            LinuxDesktop.ensureInstalled(
                executable = exec,
                dataHome = home,
                dataDirs = listOf(home.resolve("system-share")),
                icon = icon,
            ),
        )
        val entryFile = home.resolve("applications/valen.desktop")
        val iconFile = home.resolve("icons/hicolor/512x512/apps/valen.png")
        assertEquals(LinuxDesktop.entryText(exec), Files.readString(entryFile))
        assertTrue(Files.readAllBytes(iconFile).contentEquals(icon))

        // A second start changes nothing.
        assertFalse(
            LinuxDesktop.ensureInstalled(
                executable = exec,
                dataHome = home,
                dataDirs = listOf(home.resolve("system-share")),
                icon = icon,
            ),
        )

        // A new AppImage path updates the entry in place.
        val moved = "/home/me/Valen-1.0.1-x86_64.AppImage"
        assertTrue(
            LinuxDesktop.ensureInstalled(
                executable = moved,
                dataHome = home,
                dataDirs = listOf(home.resolve("system-share")),
                icon = icon,
            ),
        )
        assertTrue(Files.readString(entryFile).contains("Exec=\"$moved\" %U"))
    }

    @Test
    fun `a development run without a launcher still writes the entry and icon`() {
        assumeTrue(app.valen.core.PlatformDirs.isLinux)
        val home = tempDir()
        val icon = byteArrayOf(1, 2, 3)
        assertTrue(
            LinuxDesktop.ensureInstalled(
                executable = null,
                dataHome = home,
                dataDirs = listOf(home.resolve("system-share")),
                icon = icon,
            ),
        )
        val entry = Files.readString(home.resolve("applications/valen.desktop"))
        assertTrue(entry.contains("Name=Valen\n"))
        assertTrue(entry.contains("Icon=valen\n"))
        assertTrue(entry.contains("StartupWMClass=valen\n"))
        assertTrue(Files.readAllBytes(home.resolve("icons/hicolor/512x512/apps/valen.png")).contentEquals(icon))
    }

    @Test
    fun `installed package entry is left alone`() {
        assumeTrue(app.valen.core.PlatformDirs.isLinux)
        val home = tempDir()
        val system = tempDir()
        Files.createDirectories(system.resolve("applications"))
        Files.writeString(system.resolve("applications/valen.desktop"), "[Desktop Entry]\nName=Valen\n")

        assertFalse(
            LinuxDesktop.ensureInstalled(
                executable = "/home/me/Valen.AppImage",
                dataHome = home,
                dataDirs = listOf(system),
                icon = byteArrayOf(1),
            ),
        )
        assertFalse(Files.exists(home.resolve("applications/valen.desktop")))
        assertFalse(Files.exists(home.resolve("icons/hicolor/512x512/apps/valen.png")))
    }
}
