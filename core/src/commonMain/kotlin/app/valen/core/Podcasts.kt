/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.serialization.Serializable

/** One user-saved timestamp bookmark inside a podcast episode or long-form track. */
@Serializable
data class PodcastBookmark(
    val id: String,
    val positionMs: Long,
    val label: String = "",
    val createdAtMs: Long = 0L,
)

/** Dedicated podcast playback preferences, per-show speeds, episode resume points, and bookmarks. */
@Serializable
data class PodcastPrefs(
    /** Filter long-form podcast uploads out of music mixes, Home shelves, and autoplay. */
    val hideFromMusicFeed: Boolean = false,
    /** Default playback speed for podcasts (1.0f..2.5f). */
    val defaultSpeed: Float = 1.0f,
    /** Quick skip-back interval in seconds (default 15 s). */
    val skipBackSec: Int = 15,
    /** Quick skip-forward interval in seconds (default 30 s). */
    val skipForwardSec: Int = 30,
    /** Trim dead air / silence while playing podcasts. */
    val trimSilence: Boolean = false,
    /** Emphasize speech clarity (vocal presence shelf + high-pass rumble cut) for podcasts. */
    val voiceBoost: Boolean = false,
    /** Per-show playback speed overrides, keyed by [PodcastDetector.showKey]. */
    val showSpeeds: Map<String, Float> = emptyMap(),
    /** Saved episode resume positions in ms, keyed by [Track.key] (capped at 200). */
    val resumePositionsMs: Map<String, Long> = emptyMap(),
    /** Saved episode bookmarks, keyed by [Track.key]. */
    val bookmarks: Map<String, List<PodcastBookmark>> = emptyMap(),
    /** Track keys explicitly marked as podcast mode by the user. */
    val manualPodcastKeys: Set<String> = emptySet(),
) {
    fun speedFor(track: Track): Float =
        (showSpeeds[PodcastDetector.showKey(track)] ?: defaultSpeed).coerceIn(0.5f, 3.0f)
}

object PodcastDetector {
    /** Tracks at or above 15 minutes are treated as long-form / podcast audio automatically. */
    const val MIN_PODCAST_DURATION_MS = 15L * 60_000L

    private val PODCAST_HINTS = Regex(
        """(?i)\b(podcast|episode|ep\.?\s*#?\d+|audiobook|chapter\s+\d+|interview\s+with|talk\s+show|full\s+show|radio\s+show|fireside\s+chat)\b""",
    )

    fun isPodcast(track: Track?, prefs: PodcastPrefs = PodcastPrefs()): Boolean {
        if (track == null || RadioStation.isLiveRadio(track)) return false
        if (track.key in prefs.manualPodcastKeys) return true
        if (track.uri?.startsWith("spotify:episode:") == true) return true
        if (track.durationMs >= MIN_PODCAST_DURATION_MS) return true
        val hay = "${track.title} ${track.album.orEmpty()}"
        return track.durationMs >= 6L * 60_000L && PODCAST_HINTS.containsMatchIn(hay)
    }

    fun showKey(track: Track): String {
        val show = track.album?.takeIf { it.isNotBlank() } ?: track.artist
        return Taste.artistKey(show).ifEmpty { track.key }
    }

    val SPEED_PRESETS: List<Float> = listOf(0.8f, 1.0f, 1.2f, 1.5f, 1.75f, 2.0f, 2.5f)
}
