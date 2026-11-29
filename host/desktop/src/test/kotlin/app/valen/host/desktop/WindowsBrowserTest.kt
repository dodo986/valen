/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.nio.file.Files

/**
 * The Windows browser path against a browser this machine really has: finding it, reading the
 * engine's version from its install folder, launching it headless with an ordinary Chrome user
 * agent, and having CDP answer. Skipped where there is no Chromium-family browser to be found.
 *
 * Linux is covered by [ChromeLauncherTest] with a stand-in process; the differences this one pins
 * are Windows': `--version` is not printed (the number comes from the versioned folder), `isHeadless`
 * answers from what Valen launched, and the browser is held by a job object rather than a shell.
 */
class WindowsBrowserTest {

    private val windows: Boolean
        get() = app.valen.core.PlatformDirs.isWindows

    @Test
    @Timeout(120)
    fun `a Windows browser is found, launched headless, and answers CDP`() = runBlocking {
        assumeTrue(windows, "the Windows browser path")
        val binary = ChromeLauncher.findBinary()
        assumeTrue(binary != null, "no Chromium-family browser on this machine")
        assertTrue(Files.isRegularFile(binary), "$binary is a file")

        val port = 39401
        val launcher = ChromeLauncher(port = port, binary = binary)
        try {
            assertTrue(launcher.start(visible = false), "started: ${launcher.lastError}")
            assertTrue(launcher.probe(), "CDP answers on $port")
            assertTrue(launcher.isHeadless() == true, "the browser Valen started is headless")

            val agent = launcher.userAgent(binary!!)
            assertNotNull(agent, "the engine's version could be read")
            assertTrue(agent!!.startsWith("Mozilla/5.0 (Windows NT 10.0; Win64; x64)"), "a Windows agent: $agent")
            assertTrue(Regex("""Chrome/\d{2,3}\.0\.0\.0""").containsMatchIn(agent), "a real major version: $agent")
        } finally {
            launcher.close()
        }
        // `close` stops the browser Valen started: nothing may be left on the port.
        val after = ChromeLauncher(port = port)
        assertTrue(!after.probe(), "the browser ended with the launcher")
    }
}