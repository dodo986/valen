/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.spotify.bridge

import app.myspoti.spotify.AccountPlan
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * The ad blocker refuses bundled ad/tracker hosts and rewrites `track-playback` ad transitions
 * for local Web Player playback and for chosen Spotify Connect devices. It never acts for Premium
 * accounts or while mirroring another player.
 */
object AdBlock {
    /**
     * Whether the blocker acts: locally when not [mirroring], or on another device of the account
     * ([elsewhere]) when it is the one the user sent music to from the app ([activeId] == [chosenId]);
     * never on a Jam's device (`social-connect`), never when joined as a Jam member ([jamMember]),
     * and never on a Premium account.
     */
    fun activeFor(
        elsewhere: Boolean, activeId: String?, chosenId: String?, jamMember: Boolean,
        premium: Boolean = AccountPlan.isPremium,
        mirroring: Boolean = false,
    ): Boolean =
        !premium && !jamMember && (
            (!elsewhere && !mirroring) ||
                (elsewhere && activeId != null && activeId == chosenId && !activeId.startsWith("social-connect"))
        )

    private val _active = MutableStateFlow(false)

    /** The blocker acts now (see [activeFor]); set by the app as the device or plan changes. */
    val active: StateFlow<Boolean> = _active.asStateFlow()

    /** Sets [active]: [on] is [activeFor] of the device that plays now. */
    fun setActive(on: Boolean) { _active.value = on && !AccountPlan.isPremium }

    /** One rule of the list: [host] and its subdomains, and only the paths starting with [path] when set. */
    internal data class Rule(val host: String, val path: String?) {
        fun matches(urlHost: String, urlPath: String): Boolean =
            (urlHost == host || urlHost.endsWith(".$host")) && (path == null || urlPath.startsWith(path))
    }

    /** The bundled list, read once: its ad rules and its tracker rules, both refused only while the blocker acts. */
    internal class Rules(val ads: List<Rule>, val trackers: List<Rule>)

    internal val rules: Rules by lazy {
        parse(AdBlock::class.java.getResourceAsStream(LIST)!!.bufferedReader().use { it.readText() })
    }

    /**
     * The list's text: `[ads]` and `[trackers]` sections, one rule a line (`host` or `host/path`),
     * `#` starting a comment. A line before any section, or a section of another name, is ignored.
     */
    internal fun parse(text: String): Rules {
        val ads = ArrayList<Rule>()
        val trackers = ArrayList<Rule>()
        var into: MutableList<Rule>? = null
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            if (line.startsWith('[') && line.endsWith(']')) {
                into = when (line) { "[ads]" -> ads; "[trackers]" -> trackers; else -> null }
                continue
            }
            val slash = line.indexOf('/')
            val rule = if (slash < 0) Rule(line.lowercase(), null) else Rule(line.substring(0, slash).lowercase(), line.substring(slash))
            into?.add(rule)
        }
        return Rules(ads, trackers)
    }

    /** Every host a rule names. */
    val hosts: List<String> get() = (rules.ads + rules.trackers).map { it.host }.distinct()

    /**
     * CDP `Fetch.enable` URL patterns covering every rule's host and subdomains while keeping
     * path-scoped rules (like `scdn.co/mp3-ad/` and `spotifycdn.com/cdn/js/retargeting-pixels.`)
     * restricted to their paths so song audio and artwork are never paused.
     */
    fun cdpUrlPatterns(): List<String> {
        val all = rules.ads + rules.trackers
        val hostOnly = all.filter { it.path == null }.map { it.host }.toSet()
        return all.filter { rule ->
            // Drop subdomains already covered by a host-only parent rule.
            val coveredByParent = hostOnly.any { parent ->
                parent != rule.host && rule.host.endsWith(".$parent")
            }
            !coveredByParent
        }.flatMap { rule ->
            val suffix = if (rule.path == null) "/*" else "${rule.path}*"
            listOf("*://${rule.host}$suffix", "*://*.${rule.host}$suffix")
        }.distinct()
    }

    /** Whether the page is refused [url]: an ad or tracker host of the list, only while [active] and non-Premium. */
    fun isBlocked(url: String): Boolean = isBlocked(url, _active.value && !AccountPlan.isPremium)

    /**
     * Rewrites `track-playback` state machines so any non-ad state whose `advance` transition
     * points to an ad state advances directly to `skip_next` instead (when `skip_next` is not
     * an ad). Returns the exact original [body] reference when unchanged.
     */
    fun withoutAds(body: String): String = withoutAds(body, _active.value && !AccountPlan.isPremium)

    /**
     * Shared cross-platform `track-playback` reply processor: rewrites Shape 1 ad transitions via
     * [withoutAds], then feeds the resulting reply to [AdSchedule.record] so Shape 2 due ads
     * are detected for pre-end bypass.
     */
    fun processTrackPlayback(body: String): String {
        val rewritten = withoutAds(body)
        AdSchedule.record(rewritten)
        return rewritten
    }

    internal fun withoutAds(body: String, blocking: Boolean): String {
        if (!blocking || "\"state_machine\"" !in body || !AD_HINT.containsMatchIn(body)) return body
        return runCatching {
            val root = Json.parseToJsonElement(body).jsonObject
            val machine = root["state_machine"] as? JsonObject ?: return body
            val tracks = machine["tracks"] as? JsonArray ?: return body
            val states = machine["states"] as? JsonArray ?: return body
            fun index(o: JsonObject?, key: String) = (o?.get(key) as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
            fun stateAt(i: Int) = states.getOrNull(i) as? JsonObject
            fun trackOf(i: Int) = index(stateAt(i), "track")?.let { tracks.getOrNull(it) as? JsonObject }
            fun isAd(i: Int) = AdSchedule.isAdTrack(trackOf(i))
            var changed = false
            val newStates = states.mapIndexed { idx, el ->
                val st = el as? JsonObject ?: return@mapIndexed el
                if (isAd(idx)) return@mapIndexed el
                val transitions = st["transitions"] as? JsonObject ?: return@mapIndexed el
                val advance = transitions["advance"] as? JsonObject ?: return@mapIndexed el
                val advIdx = index(advance, "state_index") ?: return@mapIndexed el
                if (!isAd(advIdx)) return@mapIndexed el
                val skipNext = transitions["skip_next"] as? JsonObject ?: return@mapIndexed el
                val skipIdx = index(skipNext, "state_index") ?: return@mapIndexed el
                if (isAd(skipIdx)) return@mapIndexed el
                changed = true
                val newTransitions = LinkedHashMap(transitions).apply { put("advance", skipNext) }
                JsonObject(LinkedHashMap(st).apply { put("transitions", JsonObject(newTransitions)) })
            }
            if (!changed) return body
            val newMachine = JsonObject(LinkedHashMap(machine).apply { put("states", JsonArray(newStates)) })
            JsonObject(LinkedHashMap(root).apply { put("state_machine", newMachine) }).toString()
        }.getOrDefault(body)
    }

    internal fun isBlocked(url: String, blocking: Boolean): Boolean {
        if (!blocking) return false
        val rest = url.substringAfter("://")
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@').substringBefore(':').lowercase()
        val path = rest.drop(authority.length).substringBefore('?').substringBefore('#').ifEmpty { "/" }
        return rules.ads.any { it.matches(host, path) } || rules.trackers.any { it.matches(host, path) }
    }

    private val AD_HINT = Regex("\"AD\"|spotify:ad:|\"is_advertisement\"|\"ad_id\"")
    private const val LIST = "/bridge/page-filter.txt"
}
