/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ContributorsTest {
    @AfterEach
    fun reset() {
        Contributors.resetCache()
    }

    @Test
    fun `bundled snapshot loads sorted contributors without dodo986 or bots`() {
        val list = Contributors.bundled()
        assertTrue(list.size >= 2, "expected bundled contributors, got $list")
        assertEquals("feelyourwarmth", list[0].login)
        assertEquals("aethctl", list[1].login)
        assertTrue(list[0].additions > list[1].additions)
        assertFalse(list.any { it.login.equals("dodo986", ignoreCase = true) })
        assertFalse(list.any { it.login.contains("[bot]", ignoreCase = true) })
    }

    @Test
    fun `parseGithubStats filters hidden logins and bots and sorts by additions`() {
        val payload = """
            [
              {
                "total": 111,
                "weeks": [{"w": 1, "a": 202846, "d": 10033, "c": 111}],
                "author": {"login": "Dodo986", "type": "User"}
              },
              {
                "total": 22,
                "weeks": [{"w": 1, "a": 44, "d": 44, "c": 22}],
                "author": {"login": "github-actions[bot]", "type": "Bot"}
              },
              {
                "total": 5,
                "weeks": [{"w": 1, "a": 9000, "d": 100, "c": 5}],
                "author": {"login": "dependabot", "type": "Bot"}
              },
              {
                "total": 9,
                "weeks": [{"w": 1, "a": 500, "d": 20, "c": 5}, {"w": 2, "a": 255, "d": 22, "c": 4}],
                "author": {"login": "aethctl", "type": "User", "avatar_url": "https://avatars.githubusercontent.com/u/2", "html_url": "https://github.com/aethctl"}
              },
              {
                "total": 11,
                "weeks": [{"w": 1, "a": 3000, "d": 300, "c": 8}, {"w": 2, "a": 846, "d": 63, "c": 3}],
                "author": {"login": "feelyourwarmth", "type": "User"}
              }
            ]
        """.trimIndent()

        val parsed = Contributors.parseGithubStats(payload)!!
        assertEquals(listOf("feelyourwarmth", "aethctl"), parsed.map { it.login })
        assertEquals(3846L, parsed[0].additions)
        assertEquals(363L, parsed[0].deletions)
        assertEquals(11, parsed[0].commits)
        assertEquals("https://github.com/feelyourwarmth.png?size=160", parsed[0].avatarUrl)
        assertEquals("https://github.com/feelyourwarmth", parsed[0].profileUrl)

        assertEquals(755L, parsed[1].additions)
        assertEquals(42L, parsed[1].deletions)
        assertEquals("https://avatars.githubusercontent.com/u/2", parsed[1].avatarUrl)
    }

    @Test
    fun `parseGithubStats returns null on non-array responses such as 202 empty object`() {
        assertNull(Contributors.parseGithubStats("{}"))
        assertNull(Contributors.parseGithubStats("not json"))
    }

    @Test
    fun `loadFresh caches within refresh window and refetches after interval`() = runBlocking {
        var nowMs = 1_000_000L
        var calls = 0
        var statsAdditions = 5000L

        val fetch: (String) -> String? = { url ->
            calls++
            if ("api.github.com" in url) {
                """[{"total":3,"weeks":[{"a":$statsAdditions,"d":10,"c":3}],"author":{"login":"newcontrib","type":"User"}}]"""
            } else {
                null
            }
        }

        val first = Contributors.loadFresh(now = { nowMs }, fetch = fetch)
        assertEquals(1, calls)
        assertEquals("newcontrib", first.single().login)
        assertEquals(5000L, first.single().additions)

        // Within REFRESH_INTERVAL_MS: returns cached without hitting network.
        nowMs += Contributors.REFRESH_INTERVAL_MS - 1_000L
        statsAdditions = 9999L
        val second = Contributors.loadFresh(now = { nowMs }, fetch = fetch)
        assertEquals(1, calls)
        assertEquals(5000L, second.single().additions)

        // Past REFRESH_INTERVAL_MS: refreshes from GitHub.
        nowMs += 2_000L
        val third = Contributors.loadFresh(now = { nowMs }, fetch = fetch)
        assertEquals(2, calls)
        assertEquals(9999L, third.single().additions)
    }
}
