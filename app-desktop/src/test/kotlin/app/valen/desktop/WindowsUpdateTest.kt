/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import app.valen.core.PlatformDirs
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * The Windows update helper. One process waits for Valen to end, installs, and only then starts
 * Valen again: two helpers waiting on the same pid (one installing, one restarting) used to race,
 * and the restart started the old .exe while the installer was still replacing it.
 *
 * The release's own installer is stood in for by a batch file, so no UAC prompt and no install:
 * what is tested is the order of the work and the note a failure leaves. Elevation itself cannot
 * be tested unattended.
 */
class WindowsUpdateTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun `the helper installs before it starts Valen again`() {
        assumeTrue(PlatformDirs.isWindows, "the helper is PowerShell's")
        val log = File(dir, "log.txt")
        val note = File(dir, "note.txt")
        val ran = runHelper(installerExit = 0, log = log, note = note)
        assertTrue(ran, "the helper did not finish")
        assertEquals(listOf("install", "start"), log.readLines(), "Valen was started before the install, or twice")
        assertFalse(note.exists(), "a finished install left a failure note")
    }

    @Test
    fun `a refused install still starts Valen, and leaves the reason for the next start`() {
        assumeTrue(PlatformDirs.isWindows, "the helper is PowerShell's")
        val log = File(dir, "log.txt")
        val note = File(dir, "note.txt")
        val ran = runHelper(installerExit = 1602, log = log, note = note)
        assertTrue(ran, "the helper did not finish")
        assertEquals(listOf("install", "start"), log.readLines(), "a refused install stranded the person")
        assertEquals("42:1602", note.readText().trim())
        assertEquals("The install was not allowed", DesktopInstaller.noteReason(note.readText().trim(), 42))
    }

    @Test
    fun `a note is read for its own release only`() {
        assertEquals("The install was not allowed", DesktopInstaller.noteReason("42:1602", 42))
        assertNull(DesktopInstaller.noteReason("42:1602", 43))
        assertNull(DesktopInstaller.noteReason("nonsense", 42))
        assertEquals("Another install is running; try again when it has finished", DesktopInstaller.noteReason("7:1618", 7))
        assertEquals("Windows could not install the update (1603)", DesktopInstaller.noteReason("7:1603", 7))
    }

    /** Runs the real script against a batch file standing in for the installer and for Valen. */
    private fun runHelper(installerExit: Int, log: File, note: File): Boolean {
        val installer = File(dir, "installer.cmd")
        installer.writeText("@echo off\r\necho install>>\"${log.absolutePath}\"\r\nexit /b $installerExit\r\n")
        val target = File(dir, "valen.cmd")
        target.writeText("@echo off\r\necho start>>\"${log.absolutePath}\"\r\n")
        // A process that ends by itself, standing in for the Valen the helper waits for.
        val valen = ProcessBuilder("cmd.exe", "/c", "ping -n 3 127.0.0.1 > nul").start()
        val script = DesktopInstaller.windowsUpdateScript(
            pid = valen.pid(),
            installer = installer.absolutePath,
            elevate = false,
            target = target.absolutePath,
            note = note,
            releaseCode = 42,
        )
        val out = File(dir, "helper-out.txt")
        val helper = ProcessBuilder(
            "powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", script,
        ).redirectErrorStream(true).redirectOutput(out).start()
        val finished = helper.waitFor(90, TimeUnit.SECONDS)
        if (!finished) helper.destroyForcibly()
        valen.waitFor(10, TimeUnit.SECONDS)
        // The target is started without waiting for it, so give it its moment to write.
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && (if (log.isFile) log.readLines().size else 0) < 2) Thread.sleep(50)
        if (!finished) System.err.println(out.readText())
        return finished
    }
}