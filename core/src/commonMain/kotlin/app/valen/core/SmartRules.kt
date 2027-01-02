/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.serialization.Serializable

/** Whether every rule must match (AND) or any rule may match (OR). */
@Serializable
enum class RuleMatchMode(val label: String) {
    ALL("All rules"),
    ANY("Any rule"),
}

@Serializable
enum class RuleField(val label: String, val kind: RuleValueKind) {
    TITLE("Title", RuleValueKind.TEXT),
    ARTIST("Artist", RuleValueKind.TEXT),
    ALBUM("Album", RuleValueKind.TEXT),
    SOURCE("Service", RuleValueKind.PROVIDER),
    DURATION_SEC("Length (sec)", RuleValueKind.NUMBER),
    PLAY_COUNT("Play count", RuleValueKind.NUMBER),
    SKIP_COUNT("Skip count", RuleValueKind.NUMBER),
    LIKED("Liked", RuleValueKind.BOOL),
    OFFLINE("Downloaded / offline", RuleValueKind.BOOL),
    EXPLICIT("Explicit", RuleValueKind.BOOL),
    RECENTLY_PLAYED_DAYS("Played within (days)", RuleValueKind.NUMBER),
}

enum class RuleValueKind { TEXT, NUMBER, BOOL, PROVIDER }

@Serializable
enum class RuleOp(val label: String) {
    CONTAINS("contains"),
    NOT_CONTAINS("does not contain"),
    EQUALS("is"),
    NOT_EQUALS("is not"),
    GREATER_THAN("more than"),
    LESS_THAN("less than"),
    IS_TRUE("is yes"),
    IS_FALSE("is no"),
    ;

    companion object {
        fun forKind(kind: RuleValueKind): List<RuleOp> = when (kind) {
            RuleValueKind.TEXT -> listOf(CONTAINS, NOT_CONTAINS, EQUALS, NOT_EQUALS)
            RuleValueKind.NUMBER -> listOf(GREATER_THAN, LESS_THAN, EQUALS)
            RuleValueKind.BOOL -> listOf(IS_TRUE, IS_FALSE)
            RuleValueKind.PROVIDER -> listOf(EQUALS, NOT_EQUALS)
        }
    }
}

@Serializable
data class SmartRule(
    val field: RuleField,
    val op: RuleOp,
    val value: String = "",
)

/**
 * Dynamic rule-based smart playlist definition, evaluated live against the user's playlists,
 * listening history, offline downloads, and local tracks.
 */
@Serializable
data class SmartRuleSet(
    val matchMode: RuleMatchMode = RuleMatchMode.ALL,
    val rules: List<SmartRule> = emptyList(),
    val sortBy: ListOrder = ListOrder.PlayCount,
    val reversed: Boolean = true,
    val limit: Int = 100,
)

object SmartRuleEvaluator {

    private class PreparedRule(
        val field: RuleField,
        val op: RuleOp,
        val trimmed: String,
        val lower: String,
        val number: Double?,
    )

    fun evaluate(
        ruleSet: SmartRuleSet,
        candidates: List<Track>,
        stats: ListeningStats?,
        likedRecordingKeys: Set<String>,
        offlineKeys: Set<String>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<Track> {
        val log = stats?.log?.value
        val playsByRec = rememberStatsPlays(log)
        val recentByKey = rememberStatsRecentDay(log)
        // Compute recordingKey once per candidate during deduplication and reuse it during rule evaluation
        val seen = HashSet<String>(candidates.size)
        val distinct = ArrayList<Pair<Track, String>>(candidates.size)
        for (t in candidates) {
            val rec = recordingKey(t.title, t.artist)
            val dedupeKey = rec.ifEmpty { t.key }
            if (seen.add(dedupeKey)) {
                distinct += t to rec
            }
        }
        val matched = if (ruleSet.rules.isEmpty()) {
            distinct.map { it.first }
        } else {
            val prepared = ruleSet.rules.map { r ->
                val tr = r.value.trim()
                PreparedRule(
                    field = r.field,
                    op = r.op,
                    trimmed = tr,
                    lower = tr.lowercase(),
                    number = tr.toDoubleOrNull(),
                )
            }
            val matchAll = ruleSet.matchMode == RuleMatchMode.ALL
            val out = ArrayList<Track>(distinct.size)
            for ((track, rec) in distinct) {
                val ok = if (matchAll) {
                    prepared.all { matches(it, track, rec, log, playsByRec, recentByKey, likedRecordingKeys, offlineKeys, nowMs) }
                } else {
                    prepared.any { matches(it, track, rec, log, playsByRec, recentByKey, likedRecordingKeys, offlineKeys, nowMs) }
                }
                if (ok) out += track
            }
            out
        }
        val arranged = arrangeSongs(
            tracks = matched,
            order = ruleSet.sortBy,
            reversed = ruleSet.reversed,
            stats = stats,
        ).map { it.value }
        return if (ruleSet.limit > 0) arranged.take(ruleSet.limit) else arranged
    }

    private fun matches(
        rule: PreparedRule,
        track: Track,
        rec: String,
        log: ListeningLog?,
        playsByRec: Map<String, Int>,
        recentByKey: Map<String, Long>,
        likedRecordingKeys: Set<String>,
        offlineKeys: Set<String>,
        nowMs: Long,
    ): Boolean {
        return when (rule.field) {
            RuleField.TITLE -> matchText(track.title, rule.op, rule.lower)
            RuleField.ARTIST -> matchText(track.artist, rule.op, rule.lower)
            RuleField.ALBUM -> matchText(track.album.orEmpty(), rule.op, rule.lower)
            RuleField.SOURCE -> {
                val same = track.provider.name.equals(rule.trimmed, ignoreCase = true) ||
                    track.provider.label.equals(rule.trimmed, ignoreCase = true)
                when (rule.op) {
                    RuleOp.NOT_EQUALS -> !same
                    else -> same
                }
            }
            RuleField.DURATION_SEC -> matchNumber((track.durationMs / 1000L).toDouble(), rule.op, rule.number)
            RuleField.PLAY_COUNT -> {
                val listened = log?.songs?.get(track.key)
                matchNumber((listened?.plays ?: playsByRec[rec] ?: 0).toDouble(), rule.op, rule.number)
            }
            RuleField.SKIP_COUNT -> matchNumber((log?.skips?.get(track.key) ?: log?.skips?.get(rec) ?: 0).toDouble(), rule.op, rule.number)
            RuleField.LIKED -> {
                val isLiked = rec.isNotEmpty() && rec in likedRecordingKeys
                if (rule.op == RuleOp.IS_FALSE) !isLiked else isLiked
            }
            RuleField.OFFLINE -> {
                val isOff = track.provider == ProviderId.LOCAL || track.key in offlineKeys
                if (rule.op == RuleOp.IS_FALSE) !isOff else isOff
            }
            RuleField.EXPLICIT -> {
                if (rule.op == RuleOp.IS_FALSE) !track.explicit else track.explicit
            }
            RuleField.RECENTLY_PLAYED_DAYS -> {
                val lastAt = recentByKey[track.key] ?: log?.songs?.get(track.key)?.first ?: 0L
                val daysAgo = if (lastAt > 0L) ((nowMs - lastAt).coerceAtLeast(0L) / 86_400_000.0) else 999_999.0
                matchNumber(daysAgo, rule.op, rule.number)
            }
        }
    }

    private fun matchText(actual: String, op: RuleOp, needle: String): Boolean {
        if (needle.isEmpty()) return true
        val hay = actual.trim().lowercase()
        return when (op) {
            RuleOp.CONTAINS -> needle in hay
            RuleOp.NOT_CONTAINS -> needle !in hay
            RuleOp.EQUALS -> hay == needle
            RuleOp.NOT_EQUALS -> hay != needle
            else -> needle in hay
        }
    }

    private fun matchNumber(actual: Double, op: RuleOp, target: Double?): Boolean {
        if (target == null) return true
        return when (op) {
            RuleOp.GREATER_THAN -> actual > target
            RuleOp.LESS_THAN -> actual < target
            RuleOp.EQUALS -> actual == target
            RuleOp.NOT_EQUALS -> actual != target
            else -> actual >= target
        }
    }
}
