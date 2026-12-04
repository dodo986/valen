/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.net.HttpURLConnection
import java.net.URI

/** One contributor shown on the About page, sorted by lines of code contributed. */
@Serializable
data class Contributor(
    val login: String,
    val avatarUrl: String,
    val profileUrl: String,
    val additions: Long = 0L,
    val deletions: Long = 0L,
    val commits: Int = 0,
) {
    val linesOfCode: Long get() = additions + deletions
}

/** Bundled and remote manifest written by the periodic GitHub Actions workflow. */
@Serializable
data class ContributorsManifest(
    val updatedAt: String = "",
    val contributors: List<Contributor> = emptyList(),
)

/**
 * Loads, filters, and sorts Valen's contributors by lines of code. The main developer (`dodo986`)
 * and automated bots (`github-actions[bot]`, etc.) are hidden; the bundled snapshot ensures instant
 * first-paint rendering while [loadFresh] refreshes periodically from GitHub.
 */
object Contributors {
    const val DEFAULT_REPO = "dodo986/valen"
    const val REFRESH_INTERVAL_MS = 6L * 60 * 60 * 1000
    val HIDDEN_LOGINS = setOf("dodo986", "github-actions[bot]")

    private const val RESOURCE = "/valen/contributors.json"
    private const val TIMEOUT_MS = 5_000

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    @Volatile private var cached: List<Contributor>? = null
    @Volatile private var lastFetchedAt: Long = 0L

    fun isHidden(login: String, type: String? = null): Boolean {
        val trimmed = login.trim()
        if (trimmed.isEmpty()) return true
        if (type.equals("Bot", ignoreCase = true)) return true
        val lower = trimmed.lowercase()
        return lower in HIDDEN_LOGINS || lower.endsWith("[bot]")
    }

    fun sortAndFilter(list: List<Contributor>): List<Contributor> =
        list.filter { !isHidden(it.login) && (it.additions > 0L || it.deletions > 0L || it.commits > 0) }
            .sortedWith(
                compareByDescending<Contributor> { it.additions }
                    .thenByDescending { it.linesOfCode }
                    .thenByDescending { it.commits }
                    .thenBy { it.login.lowercase() },
            )

    fun parseManifest(text: String): List<Contributor> = runCatching {
        sortAndFilter(json.decodeFromString<ContributorsManifest>(text).contributors)
    }.getOrDefault(emptyList())

    /**
     * Parses GitHub's `/repos/{owner}/{repo}/stats/contributors` JSON array. Returns `null` when
     * the payload is not an array (such as HTTP 202's `{}` while GitHub computes stats).
     */
    fun parseGithubStats(text: String): List<Contributor>? {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonArray ?: return null
        val parsed = ArrayList<Contributor>(root.size)
        for (el in root) {
            val obj = el as? JsonObject ?: continue
            val author = obj["author"] as? JsonObject ?: continue
            val login = (author["login"] as? JsonPrimitive)?.contentOrNull?.trim() ?: continue
            val type = (author["type"] as? JsonPrimitive)?.contentOrNull
            if (isHidden(login, type)) continue

            var additions = 0L
            var deletions = 0L
            var weekCommits = 0
            val weeks = obj["weeks"] as? JsonArray
            if (weeks != null) {
                for (weekEl in weeks) {
                    val w = weekEl as? JsonObject ?: continue
                    additions += (w["a"] as? JsonPrimitive)?.longOrNull ?: 0L
                    deletions += (w["d"] as? JsonPrimitive)?.longOrNull ?: 0L
                    weekCommits += (w["c"] as? JsonPrimitive)?.intOrNull ?: 0
                }
            }
            val totalCommits = (obj["total"] as? JsonPrimitive)?.intOrNull ?: weekCommits
            val avatarUrl = (author["avatar_url"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: "https://github.com/$login.png?size=160"
            val profileUrl = (author["html_url"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: "https://github.com/$login"

            parsed += Contributor(
                login = login,
                avatarUrl = avatarUrl,
                profileUrl = profileUrl,
                additions = additions,
                deletions = deletions,
                commits = totalCommits,
            )
        }
        return sortAndFilter(parsed)
    }

    fun bundled(): List<Contributor> = runCatching {
        val stream = Contributors::class.java.getResourceAsStream(RESOURCE) ?: return emptyList()
        stream.bufferedReader().use { parseManifest(it.readText()) }
    }.getOrDefault(emptyList())

    fun cachedOrBundled(): List<Contributor> = cached ?: bundled().also { cached = it }

    internal fun resetCache() {
        cached = null
        lastFetchedAt = 0L
    }

    suspend fun loadFresh(
        repo: String = DEFAULT_REPO,
        force: Boolean = false,
        now: () -> Long = System::currentTimeMillis,
        fetch: (String) -> String? = ::httpGet,
    ): List<Contributor> {
        val t0 = now()
        if (!force && lastFetchedAt > 0L && t0 - lastFetchedAt < REFRESH_INTERVAL_MS) {
            return cachedOrBundled()
        }
        return withContext(Dispatchers.IO) {
            val live = runCatching {
                fetch("https://api.github.com/repos/$repo/stats/contributors")?.let(::parseGithubStats)
            }.getOrNull()
            val resolved = live ?: runCatching {
                fetch("https://raw.githubusercontent.com/$repo/main/core/src/commonMain/resources/valen/contributors.json")
                    ?.let(::parseManifest)
                    ?.takeIf { it.isNotEmpty() }
            }.getOrNull()
            if (resolved != null) {
                cached = resolved
                lastFetchedAt = now()
                resolved
            } else {
                cachedOrBundled()
            }
        }
    }

    private fun httpGet(url: String): String? = runCatching {
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "Valen")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return@runCatching null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}
