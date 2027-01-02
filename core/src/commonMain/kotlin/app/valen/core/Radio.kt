/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.serialization.Serializable

/** One live internet radio station (from Radio Browser or added manually by URL). */
@Serializable
data class RadioStation(
    val id: String,
    val name: String,
    val streamUrl: String,
    val homepage: String? = null,
    val favicon: String? = null,
    val country: String? = null,
    val tags: List<String> = emptyList(),
    val codec: String? = null,
    val bitrateKbps: Int = 0,
    val votes: Int = 0,
    val isCustom: Boolean = false,
) {
    /** Converts this live radio station into a playable [Track] for Valen's unified queue. */
    fun toTrack(): Track = Track(
        provider = ProviderId.LOCAL,
        id = "$RADIO_TRACK_PREFIX$streamUrl",
        title = name.ifBlank { "Internet radio" },
        artist = buildList {
            country?.takeIf { it.isNotBlank() }?.let { add(it) }
            tags.take(2).forEach { add(it) }
        }.joinToString(" · ").ifEmpty { "Live radio" },
        album = buildList {
            codec?.takeIf { it.isNotBlank() }?.let { add(it.uppercase()) }
            if (bitrateKbps > 0) add("$bitrateKbps kbps")
        }.joinToString(" · ").ifEmpty { "Live broadcast" },
        artworkUrl = favicon?.takeIf { it.startsWith("http://") || it.startsWith("https://") },
        durationMs = 0L,
        uri = streamUrl,
        link = homepage?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
    )

    companion object {
        const val RADIO_TRACK_PREFIX = "valen-radio://"

        fun isLiveRadio(track: Track?): Boolean =
            track != null && track.id.startsWith(RADIO_TRACK_PREFIX)

        fun streamUrlOf(track: Track): String? =
            if (track.id.startsWith(RADIO_TRACK_PREFIX)) track.id.removePrefix(RADIO_TRACK_PREFIX)
            else null
    }
}

/** Searches and browses live internet radio stations (Radio Browser API). */
interface RadioCatalog {
    suspend fun topStations(limit: Int = 30): List<RadioStation>
    suspend fun search(query: String, tag: String? = null, country: String? = null, limit: Int = 30): List<RadioStation>
    suspend fun byTag(tag: String, limit: Int = 30): List<RadioStation>
}
