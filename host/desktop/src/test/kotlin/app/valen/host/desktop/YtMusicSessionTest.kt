/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import app.valen.core.SessionState
import app.valen.host.cdp.CdpHost
import app.valen.host.cdp.CdpPageHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The saved YouTube Music sign-in is a copy of the person's browser's cookies, and Google retires a
 * copy when that browser rotates its own. What the desktop does then: look in the browser for the
 * current copy (silently), and when there is none, say the session is gone — and never take the
 * retired copy for a sign-in again, from the store or from a browser that still holds it.
 */
@Timeout(20)
class YtMusicSessionTest {

    private val sqlite = BrowserCookieReader.findOnPath("sqlite3", System.getenv("PATH").orEmpty())

    private class Rig(val root: Path, val db: Path, val store: DesktopSessionStore, val reader: BrowserCookieReader)

    private fun rig(): Rig {
        val root = Files.createTempDirectory("valen-ytm-session")
        val profile = root.resolve("home/.mozilla/firefox/abc.default")
        Files.createDirectories(profile)
        Files.writeString(
            root.resolve("home/.mozilla/firefox/profiles.ini"),
            "[Profile0]\nName=default\nIsRelative=1\nPath=abc.default\nDefault=1\n",
        )
        val db = profile.resolve("cookies.sqlite")
        sql(
            db,
            """
            CREATE TABLE moz_cookies (id INTEGER PRIMARY KEY, name TEXT, value TEXT, host TEXT, path TEXT,
                expiry INTEGER, isSecure INTEGER, isHttpOnly INTEGER);
            """.trimIndent(),
        )
        val reader = BrowserCookieReader(home = root.resolve("home"), configHome = root.resolve("config"), nowSeconds = { 1_700_000_000L })
        return Rig(root, db, DesktopSessionStore(root.resolve("sessions.json")), reader)
    }

    private fun sql(db: Path, statement: String) {
        val process = ProcessBuilder(sqlite.toString(), db.toString(), statement).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0, "sqlite3 failed: $out")
    }

    private fun browserHolds(rig: Rig, sapisid: String) {
        sql(rig.db, "DELETE FROM moz_cookies;")
        sql(
            rig.db,
            "INSERT INTO moz_cookies (name, value, host, path, expiry, isSecure, isHttpOnly) " +
                "VALUES ('SAPISID', '$sapisid', '.youtube.com', '/', 1900000000, 1, 0);",
        )
    }

    private class NoTabs : SignInTabs {
        override suspend fun ensureVisible() = false
        override suspend fun ensureBackground() = false
        override suspend fun cookieNames(url: String): Set<String> = emptySet()
        override val windowError: String? = null
        override val browserStarting = false
        override suspend fun spotify(): CdpHost = error("no page")
        override suspend fun youtubeMusic(): CdpPageHost = error("no page")
        override suspend fun soundCloud(): CdpPageHost = error("no page")
    }

    private fun withSignIn(body: suspend (Rig, YtMusicSignIn, ExternalSignIn, MutableList<String>) -> Unit) {
        if (sqlite == null) return // The cookie file is made with sqlite3; nothing to check without it.
        val rig = rig()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val opened = ArrayList<String>()
        val external = ExternalSignIn(rig.store, rig.reader, scope, openBrowser = { opened += it; true }, pollMs = 50)
        val signIn = YtMusicSignIn(NoTabs(), scope, external = external)
        try {
            runBlocking { body(rig, signIn, external, opened) }
        } finally {
            external.close()
            scope.cancel()
            rig.root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `a retired copy is replaced from the browser without a prompt or a window`() = withSignIn { rig, signIn, external, opened ->
        rig.store.saveYoutubeCookies("SAPISID=retired")
        browserHolds(rig, "current")

        assertTrue(signIn.renew())

        assertEquals("SAPISID=current", rig.store.youtubeCookies())
        assertEquals(SessionState.Connected(), signIn.state.value)
        assertNull(external.prompt.value, "renewing never asks the person anything")
        assertTrue(opened.isEmpty(), "and never opens a browser")
    }

    @Test
    fun `a browser that holds the same copy has nothing newer to give`() = withSignIn { rig, signIn, _, _ ->
        rig.store.saveYoutubeCookies("SAPISID=retired")
        browserHolds(rig, "retired")

        assertFalse(signIn.renew())
        assertEquals("SAPISID=retired", rig.store.youtubeCookies())
    }

    @Test
    fun `an expired session is not claimed again and only a different sign-in ends it`() = withSignIn { rig, signIn, external, opened ->
        rig.store.saveYoutubeCookies("SAPISID=retired")
        assertEquals(SessionState.Connected(), signIn.refresh())

        signIn.expire()

        assertEquals(SessionState.Unavailable(YtMusicSignIn.SESSION_EXPIRED), signIn.state.value)
        // The polling that follows must not turn it back into a connected account.
        assertEquals(SessionState.Unavailable(YtMusicSignIn.SESSION_EXPIRED), signIn.refresh())

        // Retry while the browser still holds the very same copy: the login page opens and waits.
        browserHolds(rig, "retired")
        signIn.connect()
        assertEquals(SessionState.Connecting, signIn.state.value)
        assertNotNull(external.prompt.value)
        assertEquals(1, opened.size)
        assertEquals("SAPISID=retired", rig.store.youtubeCookies())

        // The person signs in again: a different session is what ends the wait.
        browserHolds(rig, "signed-in-again")
        val deadline = System.currentTimeMillis() + 5_000
        while (signIn.state.value !is SessionState.Connected && System.currentTimeMillis() < deadline) delay(25)
        assertEquals(SessionState.Connected(), signIn.state.value)
        assertEquals("SAPISID=signed-in-again", rig.store.youtubeCookies())
        assertNull(external.prompt.value)
    }

    @Test
    fun `signing out forgets what was refused`() = withSignIn { rig, signIn, _, _ ->
        rig.store.saveYoutubeCookies("SAPISID=retired")
        signIn.expire()
        signIn.disconnect()
        assertEquals(SessionState.SignedOut, signIn.state.value)

        rig.store.saveYoutubeCookies("SAPISID=retired")
        assertEquals(SessionState.Connected(), signIn.refresh(), "a later sign-in is not held against an old refusal")
    }
}
