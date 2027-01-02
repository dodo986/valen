/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.android

import android.net.Uri
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import app.valen.core.LIKED_PLAYLIST_ID
import app.valen.core.OFFLINE_PLAYLIST_ID
import app.valen.core.Playlist
import app.valen.core.ProviderId
import app.valen.core.RadioStation
import app.valen.core.Track

/** Layout hint for Android Auto browsable/playable children. */
enum class AutoStyle(val hintValue: Int) {
    LIST(AutoBrowseTree.CONTENT_STYLE_LIST_ITEM_HINT_VALUE),
    GRID(AutoBrowseTree.CONTENT_STYLE_GRID_ITEM_HINT_VALUE),
}

/** Pure, platform-agnostic representation of a node in Valen's Android Auto browse tree. */
data class AutoNode(
    val mediaId: String,
    val title: String,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val browsable: Boolean = false,
    val playable: Boolean = false,
    val browsableStyle: AutoStyle? = null,
    val playableStyle: AutoStyle? = null,
) {
    /** Converts this pure node into an Android [MediaBrowserCompat.MediaItem]. */
    @Suppress("DEPRECATION")
    fun toMediaItem(): MediaBrowserCompat.MediaItem {
        val extras = Bundle().apply {
            browsableStyle?.let { putInt(AutoBrowseTree.CONTENT_STYLE_BROWSABLE_HINT, it.hintValue) }
            playableStyle?.let { putInt(AutoBrowseTree.CONTENT_STYLE_PLAYABLE_HINT, it.hintValue) }
        }
        val descBuilder = MediaDescriptionCompat.Builder()
            .setMediaId(mediaId)
            .setTitle(title)
            .setSubtitle(subtitle)
        resolveArtworkUri(artworkUrl)?.let { descBuilder.setIconUri(it) }
        if (!extras.isEmpty) {
            descBuilder.setExtras(extras)
        }
        var flags = 0
        if (browsable) flags = flags or MediaBrowserCompat.MediaItem.FLAG_BROWSABLE
        if (playable) flags = flags or MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        return MediaBrowserCompat.MediaItem(descBuilder.build(), flags)
    }

    companion object {
        private fun resolveArtworkUri(raw: String?): Uri? {
            val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val resolved = if (clean.startsWith("spotify:image:")) {
                "https://i.scdn.co/image/" + clean.removePrefix("spotify:image:")
            } else {
                clean
            }
            return runCatching { Uri.parse(resolved) }.getOrNull()
        }
    }
}

/** Snapshot of library and playback data needed to build the Android Auto browse hierarchy. */
data class AutoDataSource(
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val liked: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val offline: List<Track> = emptyList(),
    val radioStations: List<RadioStation> = emptyList(),
    val recent: List<Track> = emptyList(),
)

/** Parsed playable target encoded inside an Android Auto media ID. */
sealed interface AutoMediaTarget {
    data class QueueItem(val index: Int) : AutoMediaTarget
    data class PlaylistItem(val playlistId: String, val index: Int) : AutoMediaTarget
    data class LikedItem(val index: Int) : AutoMediaTarget
    data class OfflineItem(val index: Int) : AutoMediaTarget
    data class RecentItem(val index: Int) : AutoMediaTarget
    data class RadioItem(val stationId: String) : AutoMediaTarget
    data class SearchItem(val provider: ProviderId, val trackId: String) : AutoMediaTarget
}

/**
 * Pure, unit-testable Android Auto media browse tree and media ID codec.
 *
 * Hierarchy:
 * - [ROOT_ID] (`"valen:root"`)
 *   - [QUEUE_ID] (`"valen:queue"`) -> current queue tracks
 *   - [LIKED_ID] (`"valen:liked"`) -> liked songs
 *   - [PLAYLISTS_ID] (`"valen:playlists"`) -> user & synced playlists -> tracks
 *   - [OFFLINE_ID] (`"valen:offline"`) -> downloaded & cached tracks
 *   - [RADIO_ID] (`"valen:radio"`) -> saved live radio stations
 *   - [RECENT_ID] (`"valen:recent"`) -> recently played tracks
 */
object AutoBrowseTree {
    const val ROOT_ID = "valen:root"
    const val QUEUE_ID = "valen:queue"
    const val LIKED_ID = "valen:liked"
    const val PLAYLISTS_ID = "valen:playlists"
    const val OFFLINE_ID = "valen:offline"
    const val RADIO_ID = "valen:radio"
    const val RECENT_ID = "valen:recent"

    private const val PLAYLIST_BROWSE_PREFIX = "valen:playlist:"
    private const val PLAY_QUEUE_PREFIX = "valen:play:queue:"
    private const val PLAY_PLAYLIST_PREFIX = "valen:play:playlist:"
    private const val PLAY_LIKED_PREFIX = "valen:play:liked:"
    private const val PLAY_OFFLINE_PREFIX = "valen:play:offline:"
    private const val PLAY_RECENT_PREFIX = "valen:play:recent:"
    private const val PLAY_RADIO_PREFIX = "valen:play:radio:"
    private const val PLAY_SEARCH_PREFIX = "valen:play:search:"

    // Standard Android Auto media browser extras keys.
    const val CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED"
    const val CONTENT_STYLE_BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
    const val CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
    const val SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"
    const val CONTENT_STYLE_LIST_ITEM_HINT_VALUE = 1
    const val CONTENT_STYLE_GRID_ITEM_HINT_VALUE = 2

    private const val MAX_CHILDREN = 150

    /** Extras advertised on [androidx.media.MediaBrowserServiceCompat.BrowserRoot]. */
    fun rootExtras(): Bundle = Bundle().apply {
        putBoolean(CONTENT_STYLE_SUPPORTED, true)
        putBoolean(SEARCH_SUPPORTED, true)
        putInt(CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_GRID_ITEM_HINT_VALUE)
        putInt(CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
    }

    /** Returns the browsable parent ID for a specific playlist. */
    fun playlistBrowseId(playlistId: String): String = "$PLAYLIST_BROWSE_PREFIX$playlistId"

    /** Extracts the playlist ID from a playlist browse node ID, or null if unrelated. */
    fun parsePlaylistBrowseId(parentId: String): String? =
        if (parentId.startsWith(PLAYLIST_BROWSE_PREFIX)) {
            parentId.removePrefix(PLAYLIST_BROWSE_PREFIX).takeIf { it.isNotEmpty() }
        } else {
            null
        }

    /** Encodes a playable target into a deterministic media ID. */
    fun encode(target: AutoMediaTarget): String = when (target) {
        is AutoMediaTarget.QueueItem -> "$PLAY_QUEUE_PREFIX${target.index}"
        is AutoMediaTarget.PlaylistItem -> "$PLAY_PLAYLIST_PREFIX${target.playlistId}:${target.index}"
        is AutoMediaTarget.LikedItem -> "$PLAY_LIKED_PREFIX${target.index}"
        is AutoMediaTarget.OfflineItem -> "$PLAY_OFFLINE_PREFIX${target.index}"
        is AutoMediaTarget.RecentItem -> "$PLAY_RECENT_PREFIX${target.index}"
        is AutoMediaTarget.RadioItem -> "$PLAY_RADIO_PREFIX${target.stationId}"
        is AutoMediaTarget.SearchItem -> "$PLAY_SEARCH_PREFIX${target.provider.name}:${target.trackId}"
    }

    /** Decodes a playable media ID back into an [AutoMediaTarget], or null if invalid. */
    fun decode(mediaId: String): AutoMediaTarget? = when {
        mediaId.startsWith(PLAY_QUEUE_PREFIX) -> {
            val idx = mediaId.removePrefix(PLAY_QUEUE_PREFIX).toIntOrNull()
            if (idx != null && idx >= 0) AutoMediaTarget.QueueItem(idx) else null
        }
        mediaId.startsWith(PLAY_PLAYLIST_PREFIX) -> {
            val rest = mediaId.removePrefix(PLAY_PLAYLIST_PREFIX)
            val sep = rest.lastIndexOf(':')
            if (sep <= 0 || sep >= rest.lastIndex) {
                null
            } else {
                val playlistId = rest.substring(0, sep)
                val idx = rest.substring(sep + 1).toIntOrNull()
                if (idx != null && idx >= 0) AutoMediaTarget.PlaylistItem(playlistId, idx) else null
            }
        }
        mediaId.startsWith(PLAY_LIKED_PREFIX) -> {
            val idx = mediaId.removePrefix(PLAY_LIKED_PREFIX).toIntOrNull()
            if (idx != null && idx >= 0) AutoMediaTarget.LikedItem(idx) else null
        }
        mediaId.startsWith(PLAY_OFFLINE_PREFIX) -> {
            val idx = mediaId.removePrefix(PLAY_OFFLINE_PREFIX).toIntOrNull()
            if (idx != null && idx >= 0) AutoMediaTarget.OfflineItem(idx) else null
        }
        mediaId.startsWith(PLAY_RECENT_PREFIX) -> {
            val idx = mediaId.removePrefix(PLAY_RECENT_PREFIX).toIntOrNull()
            if (idx != null && idx >= 0) AutoMediaTarget.RecentItem(idx) else null
        }
        mediaId.startsWith(PLAY_RADIO_PREFIX) -> {
            val stationId = mediaId.removePrefix(PLAY_RADIO_PREFIX)
            if (stationId.isNotEmpty()) AutoMediaTarget.RadioItem(stationId) else null
        }
        mediaId.startsWith(PLAY_SEARCH_PREFIX) -> {
            val rest = mediaId.removePrefix(PLAY_SEARCH_PREFIX)
            val sep = rest.indexOf(':')
            if (sep <= 0 || sep >= rest.lastIndex) {
                null
            } else {
                val providerName = rest.substring(0, sep)
                val trackId = rest.substring(sep + 1)
                val provider = ProviderId.entries.firstOrNull { it.name.equals(providerName, ignoreCase = true) }
                if (provider != null && trackId.isNotEmpty()) {
                    AutoMediaTarget.SearchItem(provider, trackId)
                } else {
                    null
                }
            }
        }
        else -> null
    }

    /** Returns the child nodes under [parentId] for the current [data] snapshot. */
    fun childrenOf(parentId: String, data: AutoDataSource): List<AutoNode> {
        if (parentId == ROOT_ID) {
            val userPlaylists = userPlaylistsOf(data)
            return listOf(
                AutoNode(
                    mediaId = QUEUE_ID,
                    title = "Queue",
                    subtitle = countLabel(data.queue.size, "song", "songs"),
                    artworkUrl = data.queue.getOrNull(data.currentIndex)?.artworkUrl
                        ?: data.queue.firstOrNull()?.artworkUrl,
                    browsable = true,
                    playableStyle = AutoStyle.LIST,
                ),
                AutoNode(
                    mediaId = LIKED_ID,
                    title = "Liked songs",
                    subtitle = countLabel(data.liked.size, "song", "songs"),
                    artworkUrl = data.liked.firstOrNull()?.artworkUrl,
                    browsable = true,
                    playableStyle = AutoStyle.LIST,
                ),
                AutoNode(
                    mediaId = PLAYLISTS_ID,
                    title = "Playlists",
                    subtitle = countLabel(userPlaylists.size, "playlist", "playlists"),
                    artworkUrl = userPlaylists.firstOrNull()?.let { it.artworkUrl ?: it.tracks.firstOrNull()?.artworkUrl },
                    browsable = true,
                    browsableStyle = AutoStyle.GRID,
                    playableStyle = AutoStyle.LIST,
                ),
                AutoNode(
                    mediaId = OFFLINE_ID,
                    title = "Offline",
                    subtitle = countLabel(data.offline.size, "song", "songs"),
                    artworkUrl = data.offline.firstOrNull()?.artworkUrl,
                    browsable = true,
                    playableStyle = AutoStyle.LIST,
                ),
                AutoNode(
                    mediaId = RADIO_ID,
                    title = "Live Radio",
                    subtitle = countLabel(data.radioStations.size, "station", "stations"),
                    artworkUrl = data.radioStations.firstOrNull()?.favicon,
                    browsable = true,
                    playableStyle = AutoStyle.LIST,
                ),
                AutoNode(
                    mediaId = RECENT_ID,
                    title = "Recently played",
                    subtitle = countLabel(data.recent.size, "song", "songs"),
                    artworkUrl = data.recent.firstOrNull()?.artworkUrl,
                    browsable = true,
                    playableStyle = AutoStyle.LIST,
                ),
            )
        }

        return when (parentId) {
            QUEUE_ID -> data.queue.take(MAX_CHILDREN).mapIndexed { index, track ->
                trackNode(
                    mediaId = encode(AutoMediaTarget.QueueItem(index)),
                    track = track,
                    subtitleOverride = if (index == data.currentIndex) "Playing · ${track.artist}" else null,
                )
            }
            LIKED_ID -> data.liked.take(MAX_CHILDREN).mapIndexed { index, track ->
                trackNode(encode(AutoMediaTarget.LikedItem(index)), track)
            }
            PLAYLISTS_ID -> userPlaylistsOf(data).take(MAX_CHILDREN).map { playlist ->
                AutoNode(
                    mediaId = playlistBrowseId(playlist.id),
                    title = playlist.name.ifBlank { "Playlist" },
                    subtitle = countLabel(playlist.tracks.size, "song", "songs"),
                    artworkUrl = playlist.artworkUrl ?: playlist.tracks.firstOrNull()?.artworkUrl,
                    browsable = true,
                    playableStyle = AutoStyle.LIST,
                )
            }
            OFFLINE_ID -> data.offline.take(MAX_CHILDREN).mapIndexed { index, track ->
                trackNode(encode(AutoMediaTarget.OfflineItem(index)), track)
            }
            RADIO_ID -> data.radioStations.take(MAX_CHILDREN).map { station ->
                stationNode(station)
            }
            RECENT_ID -> data.recent.take(MAX_CHILDREN).mapIndexed { index, track ->
                trackNode(encode(AutoMediaTarget.RecentItem(index)), track)
            }
            else -> {
                val playlistId = parsePlaylistBrowseId(parentId) ?: return emptyList()
                val playlist = data.playlists.firstOrNull { it.id == playlistId } ?: return emptyList()
                playlist.tracks.take(MAX_CHILDREN).mapIndexed { index, track ->
                    trackNode(encode(AutoMediaTarget.PlaylistItem(playlist.id, index)), track)
                }
            }
        }
    }

    /** Converts remote search results into playable Android Auto nodes. */
    fun searchNodes(tracks: List<Track>): List<AutoNode> =
        tracks.take(MAX_CHILDREN).map { track ->
            trackNode(encode(AutoMediaTarget.SearchItem(track.provider, track.id)), track)
        }

    /**
     * Filters locally known tracks and saved radio stations for instant/offline voice search.
     * Results are deduplicated by track key and preserve priority: radio -> liked -> offline ->
     * playlists -> queue -> recent.
     */
    fun filterLocal(query: String, data: AutoDataSource, limit: Int = 30): List<AutoNode> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        val out = ArrayList<AutoNode>(minOf(limit, 32))
        val seenKeys = HashSet<String>()

        for (station in data.radioStations) {
            if (out.size >= limit) return out
            if (matchesStation(station, needle)) {
                out += stationNode(station)
            }
        }

        fun scanTracks(tracks: List<Track>, encodeAt: (Int, Track) -> String) {
            for (i in tracks.indices) {
                if (out.size >= limit) return
                val track = tracks[i]
                if (track.key !in seenKeys && matchesTrack(track, needle)) {
                    seenKeys += track.key
                    out += trackNode(encodeAt(i, track), track)
                }
            }
        }

        scanTracks(data.liked) { i, _ -> encode(AutoMediaTarget.LikedItem(i)) }
        scanTracks(data.offline) { i, _ -> encode(AutoMediaTarget.OfflineItem(i)) }
        for (playlist in userPlaylistsOf(data)) {
            if (out.size >= limit) return out
            scanTracks(playlist.tracks) { i, _ -> encode(AutoMediaTarget.PlaylistItem(playlist.id, i)) }
        }
        scanTracks(data.queue) { i, _ -> encode(AutoMediaTarget.QueueItem(i)) }
        scanTracks(data.recent) { i, _ -> encode(AutoMediaTarget.RecentItem(i)) }
        return out
    }

    private fun userPlaylistsOf(data: AutoDataSource): List<Playlist> =
        data.playlists.filter { it.id != LIKED_PLAYLIST_ID && it.id != OFFLINE_PLAYLIST_ID }

    private fun trackNode(mediaId: String, track: Track, subtitleOverride: String? = null): AutoNode = AutoNode(
        mediaId = mediaId,
        title = track.title.ifBlank { "Unknown title" },
        subtitle = subtitleOverride ?: track.artist.ifBlank { track.album.orEmpty() },
        artworkUrl = track.artworkUrl,
        playable = true,
    )

    private fun stationNode(station: RadioStation): AutoNode {
        val subtitle = buildList {
            station.country?.takeIf { it.isNotBlank() }?.let { add(it) }
            station.tags.take(2).filter { it.isNotBlank() }.forEach { add(it) }
            if (station.bitrateKbps > 0) add("${station.bitrateKbps} kbps")
        }.joinToString(" · ").ifEmpty { "Live radio" }
        return AutoNode(
            mediaId = encode(AutoMediaTarget.RadioItem(station.id)),
            title = station.name.ifBlank { "Live radio" },
            subtitle = subtitle,
            artworkUrl = station.favicon,
            playable = true,
        )
    }

    private fun matchesTrack(track: Track, needle: String): Boolean =
        track.title.lowercase().contains(needle) ||
            track.artist.lowercase().contains(needle) ||
            track.album?.lowercase()?.contains(needle) == true

    private fun matchesStation(station: RadioStation, needle: String): Boolean =
        station.name.lowercase().contains(needle) ||
            station.country?.lowercase()?.contains(needle) == true ||
            station.tags.any { it.lowercase().contains(needle) }

    private fun countLabel(count: Int, singular: String, plural: String): String = when (count) {
        0 -> "Empty"
        1 -> "1 $singular"
        else -> "$count $plural"
    }
}
