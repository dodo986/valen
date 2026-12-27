/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.sync

import app.valen.core.AppSettings
import app.valen.core.DAILY_KEEP_DAYS
import app.valen.core.DayListening
import app.valen.core.LIKED_PLAYLIST_ID
import app.valen.core.LIKED_PLAYLIST_NAME
import app.valen.core.Listened
import app.valen.core.ListeningLog
import app.valen.core.Playlist
import app.valen.core.ProviderId
import app.valen.core.SyncPrefs
import app.valen.core.Taste
import app.valen.core.Track
import app.valen.core.largestArtworkUrl
import app.valen.core.localEpochDay
import app.valen.core.localOffsetMs
import java.io.File
import java.net.URI
import java.util.Locale

/**
 * Pure, deterministic, conflict-free CRDT + LWW merge algorithms for Valen Wi-Fi Sync.
 *
 * Every merge operation is associative, commutative, and idempotent so repeated syncs,
 * out-of-order packets, or weeks of offline listening on both devices never double-count,
 * duplicate playlists, resurrect deleted items, or wipe existing data.
 */
object SyncMerger {
    private const val DAY_MS = 86_400_000L
    private const val HOUR_MS = 3_600_000L
    /** Deleted item/playlist tombstones are retained for 45 days before GC. */
    private const val TOMBSTONE_TTL_MS = 45L * DAY_MS
    private val ALLOWED_IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "gif")
    private val HEX_SHA256 = Regex("^[0-9a-f]{64}$")

    /** True for playlists whose files only exist on one device (local folder imports or all-local lists). */
    fun isDeviceLocalPlaylist(playlist: Playlist): Boolean =
        playlist.isOffline ||
            playlist.source?.provider == ProviderId.LOCAL ||
            (playlist.tracks.isNotEmpty() && playlist.tracks.all { it.provider == ProviderId.LOCAL })

    /** Strips unreachable peer `file://` artwork URIs so the other device never tries to open foreign paths. */
    fun sanitizeArtworkForLocal(uri: String?): String? {
        if (uri.isNullOrBlank()) return null
        if (!uri.startsWith("file:", ignoreCase = true)) return uri
        return if (runCatching { File(URI(uri)).isFile }.getOrDefault(false)) uri else null
    }

    /** Strips unreachable `file://` artwork/uri fields from a synced [Listened] entry. */
    private fun sanitizeListened(s: Listened): Listened = s.copy(
        artworkUrl = sanitizeArtworkForLocal(s.artworkUrl),
        uri = s.uri?.takeUnless { it.startsWith("file:", ignoreCase = true) && !runCatching { File(URI(it)).isFile }.getOrDefault(false) },
    )

    /** Returns true if this install looks brand-new and untouched (Welcome onboarding). */
    fun isFreshInstall(settings: AppSettings, playlists: List<Playlist>, log: ListeningLog): Boolean =
        !settings.onboarded &&
            settings.profileName.isBlank() &&
            settings.avatar == null &&
            settings.banner == null &&
            settings.favouriteArtists.isEmpty() &&
            settings.favouriteSongs.isEmpty() &&
            playlists.none { !it.isOffline && it.tracks.isNotEmpty() } &&
            log.totalMs == 0L &&
            log.plays == 0

    // -------------------------------------------------------------------------
    // 1. Listening Log CRDT (Per-Device Monotonic G-Counter Ledger)
    // -------------------------------------------------------------------------

    /** Records a local listening slice exclusively into [localDeviceId]'s own ledger entry. */
    fun applyLocalIncrement(
        current: ListeningLog,
        track: Track,
        ms: Long,
        newPlay: Boolean,
        playlist: String?,
        generated: Boolean,
        nowMs: Long,
        offset: (Long) -> Long = ::localOffsetMs,
    ): ListeningLog {
        if (ms <= 0L) return current
        val known = current.songs[track.key]
        val base = known ?: Listened(
            title = track.title,
            artist = track.artist,
            album = track.album?.takeIf { it.isNotBlank() },
            artworkUrl = largestArtworkUrl(track.artworkUrl),
            provider = track.provider,
            first = nowMs,
        )
        val song = base.copy(
            artworkUrl = pickBestArtwork(base.artworkUrl, track.artworkUrl),
            durationMs = track.durationMs.takeIf { it > 0L } ?: base.durationMs,
            uri = base.uri ?: track.uri,
            link = base.link ?: track.link,
            ms = base.ms + ms,
            plays = base.plays + if (newPlay) 1 else 0,
            genMs = base.genMs + if (generated) ms else 0L,
            genPlays = base.genPlays + if (newPlay && generated) 1 else 0,
        )
        val utcDay = (nowMs / DAY_MS).toString()
        val albumKey = track.album?.takeIf { it.isNotBlank() }?.let { "$it\u0000${track.artist}" }
        val local = nowMs + offset(nowMs)
        val today = Math.floorDiv(local, DAY_MS)
        val hour = (Math.floorMod(local, DAY_MS) / HOUR_MS).toInt()
        val dayEntry = current.daily[today.toString()] ?: DayListening()
        val nextDaily = (current.daily + (today.toString() to dayEntry.copy(
            ms = dayEntry.ms + ms,
            songs = dayEntry.songs + (track.key to ((dayEntry.songs[track.key] ?: 0L) + ms)),
            plays = if (newPlay) dayEntry.plays + (track.key to ((dayEntry.plays[track.key] ?: 0) + 1)) else dayEntry.plays,
            hours = dayEntry.hours + (hour to ((dayEntry.hours[hour] ?: 0L) + ms)),
            genSongs = if (generated) dayEntry.genSongs + (track.key to ((dayEntry.genSongs[track.key] ?: 0L) + ms)) else dayEntry.genSongs,
        ))).filterKeys { (it.toLongOrNull() ?: 0L) > today - DAILY_KEEP_DAYS }

        return current.copy(
            since = minPositive(current.since, nowMs),
            totalMs = current.totalMs + ms,
            plays = current.plays + if (newPlay) 1 else 0,
            songs = current.songs + (track.key to song),
            artists = current.artists + (track.artist to ((current.artists[track.artist] ?: 0L) + ms)),
            albums = if (albumKey == null) current.albums else current.albums + (albumKey to ((current.albums[albumKey] ?: 0L) + ms)),
            playlists = if (playlist == null) current.playlists else current.playlists + (playlist to ((current.playlists[playlist] ?: 0L) + ms)),
            days = current.days + (utcDay to ((current.days[utcDay] ?: 0L) + ms)),
            services = current.services + (track.provider to ((current.services[track.provider] ?: 0L) + ms)),
            daily = nextDaily,
            dailySince = minPositive(current.dailySince, nowMs),
        )
    }

    /** Records a local early skip into [localDeviceId]'s own ledger entry. */
    fun applyLocalSkip(current: ListeningLog, track: Track): ListeningLog =
        current.copy(skips = current.skips + (track.key to ((current.skips[track.key] ?: 0) + 1)))

    /** Merges two per-device ledgers by taking the monotonic element-wise maximum for every deviceId. */
    fun mergeListeningLedgers(
        local: Map<String, ListeningLog>,
        remote: Map<String, ListeningLog>,
    ): Map<String, ListeningLog> {
        val out = LinkedHashMap<String, ListeningLog>(local.size + remote.size)
        val keys = (local.keys + remote.keys).sorted()
        for (devId in keys) {
            val a = local[devId]
            val b = remote[devId]
            out[devId] = when {
                a == null -> b!!
                b == null -> a
                else -> maxListeningLog(a, b)
            }
        }
        return out
    }

    /** Element-wise monotonic maximum of two snapshots from the SAME deviceId. */
    fun maxListeningLog(a: ListeningLog, b: ListeningLog): ListeningLog {
        val songs = LinkedHashMap<String, Listened>(a.songs.size + b.songs.size)
        for (k in (a.songs.keys + b.songs.keys)) {
            val s1 = a.songs[k]
            val s2 = b.songs[k]
            songs[k] = when {
                s1 == null -> s2!!
                s2 == null -> s1
                else -> s1.copy(
                    title = s1.title.ifBlank { s2.title },
                    artist = s1.artist.ifBlank { s2.artist },
                    album = s1.album ?: s2.album,
                    artworkUrl = pickBestArtwork(s1.artworkUrl, s2.artworkUrl),
                    durationMs = maxOf(s1.durationMs, s2.durationMs),
                    uri = s1.uri ?: s2.uri,
                    link = s1.link ?: s2.link,
                    ms = maxOf(s1.ms, s2.ms),
                    plays = maxOf(s1.plays, s2.plays),
                    genMs = maxOf(s1.genMs, s2.genMs),
                    genPlays = maxOf(s1.genPlays, s2.genPlays),
                    first = minPositive(s1.first, s2.first),
                )
            }
        }
        val daily = LinkedHashMap<String, DayListening>(a.daily.size + b.daily.size)
        for (day in (a.daily.keys + b.daily.keys)) {
            val d1 = a.daily[day]
            val d2 = b.daily[day]
            daily[day] = when {
                d1 == null -> d2!!
                d2 == null -> d1
                else -> DayListening(
                    ms = maxOf(d1.ms, d2.ms),
                    songs = maxLongMap(d1.songs, d2.songs),
                    plays = maxIntMap(d1.plays, d2.plays),
                    hours = maxLongMap(d1.hours, d2.hours),
                    genSongs = maxLongMap(d1.genSongs, d2.genSongs),
                )
            }
        }
        return ListeningLog(
            since = minPositive(a.since, b.since),
            totalMs = maxOf(a.totalMs, b.totalMs),
            plays = maxOf(a.plays, b.plays),
            songs = songs,
            artists = maxLongMap(a.artists, b.artists),
            albums = maxLongMap(a.albums, b.albums),
            playlists = maxLongMap(a.playlists, b.playlists),
            days = maxLongMap(a.days, b.days),
            services = maxLongMap(a.services, b.services),
            skips = maxIntMap(a.skips, b.skips),
            daily = pruneDailyPure(daily),
            dailySince = minPositive(a.dailySince, b.dailySince),
        )
    }

    /** Deterministically sums all devices' contributions into the single unified [ListeningLog]. */
    fun materializeListeningLog(
        ledger: Map<String, ListeningLog>,
        todayEpochDay: Long = localEpochDay(),
    ): ListeningLog {
        if (ledger.isEmpty()) return ListeningLog()
        if (ledger.size == 1) {
            val only = ledger.values.first()
            return only.copy(
                songs = only.songs.mapValues { sanitizeListened(it.value) },
                daily = pruneDaily(only.daily, todayEpochDay),
            )
        }
        var since = 0L
        var dailySince = 0L
        var totalMs = 0L
        var plays = 0
        val songs = LinkedHashMap<String, Listened>()
        val artists = LinkedHashMap<String, Long>()
        val albums = LinkedHashMap<String, Long>()
        val playlists = LinkedHashMap<String, Long>()
        val days = LinkedHashMap<String, Long>()
        val services = LinkedHashMap<ProviderId, Long>()
        val skips = LinkedHashMap<String, Int>()
        val daily = LinkedHashMap<String, DayListening>()

        for (log in ledger.values) {
            since = minPositive(since, log.since)
            dailySince = minPositive(dailySince, log.dailySince)
            totalMs += log.totalMs
            plays += log.plays
            for ((k, s) in log.songs) {
                val prev = songs[k]
                songs[k] = if (prev == null) {
                    s
                } else {
                    prev.copy(
                        title = prev.title.ifBlank { s.title },
                        artist = prev.artist.ifBlank { s.artist },
                        album = prev.album ?: s.album,
                        artworkUrl = pickBestArtwork(prev.artworkUrl, s.artworkUrl),
                        durationMs = maxOf(prev.durationMs, s.durationMs),
                        uri = prev.uri ?: s.uri,
                        link = prev.link ?: s.link,
                        ms = prev.ms + s.ms,
                        plays = prev.plays + s.plays,
                        genMs = prev.genMs + s.genMs,
                        genPlays = prev.genPlays + s.genPlays,
                        first = minPositive(prev.first, s.first),
                    )
                }
            }
            addLongMap(artists, log.artists)
            addLongMap(albums, log.albums)
            addLongMap(playlists, log.playlists)
            addLongMap(days, log.days)
            addLongMap(services, log.services)
            addIntMap(skips, log.skips)
            for ((dayKey, d) in log.daily) {
                val prev = daily[dayKey]
                daily[dayKey] = if (prev == null) {
                    d
                } else {
                    DayListening(
                        ms = prev.ms + d.ms,
                        songs = sumLongMaps(prev.songs, d.songs),
                        plays = sumIntMaps(prev.plays, d.plays),
                        hours = sumLongMaps(prev.hours, d.hours),
                        genSongs = sumLongMaps(prev.genSongs, d.genSongs),
                    )
                }
            }
        }
        return ListeningLog(
            since = since,
            totalMs = totalMs,
            plays = plays,
            songs = songs.mapValues { sanitizeListened(it.value) },
            artists = artists,
            albums = albums,
            playlists = playlists,
            days = days,
            services = services,
            skips = skips,
            daily = pruneDaily(daily, todayEpochDay),
            dailySince = dailySince,
        )
    }

    // -------------------------------------------------------------------------
    // 2. LWW Registers & LWW-Element-Sets
    // -------------------------------------------------------------------------

    fun <T> mergeLww(a: LwwValue<T>?, b: LwwValue<T>?): LwwValue<T>? {
        if (a == null) return b
        if (b == null) return a
        return when {
            b.updatedAtMs > a.updatedAtMs -> b
            a.updatedAtMs > b.updatedAtMs -> a
            b.deviceId > a.deviceId -> b
            else -> a
        }
    }

    fun <T> mergeLwwSet(
        a: Map<String, LwwSetEntry<T>>,
        b: Map<String, LwwSetEntry<T>>,
        nowMs: Long,
    ): Map<String, LwwSetEntry<T>> {
        val out = LinkedHashMap<String, LwwSetEntry<T>>(a.size + b.size)
        for (key in (a.keys + b.keys)) {
            val ea = a[key]
            val eb = b[key]
            val winner = when {
                ea == null -> eb!!
                eb == null -> ea
                eb.updatedAtMs > ea.updatedAtMs -> eb
                ea.updatedAtMs > eb.updatedAtMs -> ea
                // Tie at exact same ms: prefer present=true, then deterministic deviceId
                eb.present != ea.present -> if (eb.present) eb else ea
                eb.deviceId > ea.deviceId -> eb
                else -> ea
            }
            if (winner.present || nowMs - winner.updatedAtMs < TOMBSTONE_TTL_MS) {
                out[key] = winner
            }
        }
        return out
    }

    fun <T> mergeLwwMap(
        a: Map<String, LwwValue<T>>,
        b: Map<String, LwwValue<T>>,
    ): Map<String, LwwValue<T>> {
        val out = LinkedHashMap<String, LwwValue<T>>(a.size + b.size)
        for (k in (a.keys + b.keys)) {
            mergeLww(a[k], b[k])?.let { out[k] = it }
        }
        return out
    }

    // -------------------------------------------------------------------------
    // 3. Profile, Taste & Preferences Merge
    // -------------------------------------------------------------------------

    fun mergeProfile(a: SyncedProfileState, b: SyncedProfileState, nowMs: Long): SyncedProfileState =
        SyncedProfileState(
            profileName = mergeNonBlankPreferred(a.profileName, b.profileName),
            avatarAsset = mergeNonNullPreferred(a.avatarAsset, b.avatarAsset),
            bannerAsset = mergeNonNullPreferred(a.bannerAsset, b.bannerAsset),
            favouriteArtists = mergeLwwSet(a.favouriteArtists, b.favouriteArtists, nowMs),
            favouriteSongs = mergeLwwSet(a.favouriteSongs, b.favouriteSongs, nowMs),
            dislikedArtists = mergeLwwSet(a.dislikedArtists, b.dislikedArtists, nowMs),
            hiddenTracks = mergeLwwSet(a.hiddenTracks, b.hiddenTracks, nowMs),
            recentSearches = mergeLwwSet(a.recentSearches, b.recentSearches, nowMs),
            filterAiSlop = mergeLww(a.filterAiSlop, b.filterAiSlop),
            autoSkip = mergeLww(a.autoSkip, b.autoSkip),
            priority = mergeLww(a.priority, b.priority),
            keepPlaying = mergeLww(a.keepPlaying, b.keepPlaying),
            lyrics = mergeLww(a.lyrics, b.lyrics),
            lyricsMarks = mergeLww(a.lyricsMarks, b.lyricsMarks),
            lyricsPenFrequency = mergeLww(a.lyricsPenFrequency, b.lyricsPenFrequency),
            lyricsMotion = mergeLww(a.lyricsMotion, b.lyricsMotion),
            lyricsTranslateLang = mergeLww(a.lyricsTranslateLang, b.lyricsTranslateLang),
            lyricsOffsetsMs = mergeLwwMap(a.lyricsOffsetsMs, b.lyricsOffsetsMs),
            songTunings = mergeLwwMap(a.songTunings, b.songTunings),
            crossfadeMs = mergeLww(a.crossfadeMs, b.crossfadeMs),
            crossmix = mergeLww(a.crossmix, b.crossmix),
            crossfadeMode = mergeLww(a.crossfadeMode, b.crossfadeMode),
            crossfadeGaplessAlbums = mergeLww(a.crossfadeGaplessAlbums, b.crossfadeGaplessAlbums),
            parametricEqLibrary = mergeLww(a.parametricEqLibrary, b.parametricEqLibrary),
            coverColour = mergeLww(a.coverColour, b.coverColour),
            colorPreset = mergeLww(a.colorPreset, b.colorPreset),
            nowPlayingStyle = mergeLww(a.nowPlayingStyle, b.nowPlayingStyle),
            nowPlayingMusicVideo = mergeLww(a.nowPlayingMusicVideo, b.nowPlayingMusicVideo),
            nowPlayingVisualizer = mergeLww(a.nowPlayingVisualizer, b.nowPlayingVisualizer),
        )

    private fun mergeNonBlankPreferred(a: LwwValue<String>?, b: LwwValue<String>?): LwwValue<String>? {
        if (a == null) return b
        if (b == null) return a
        if (a.updatedAtMs == 0L && a.value.isBlank() && b.value.isNotBlank()) return b
        if (b.updatedAtMs == 0L && b.value.isBlank() && a.value.isNotBlank()) return a
        return mergeLww(a, b)
    }

    private fun <T> mergeNonNullPreferred(a: LwwValue<T?>?, b: LwwValue<T?>?): LwwValue<T?>? {
        if (a == null) return b
        if (b == null) return a
        if (a.updatedAtMs == 0L && a.value == null && b.value != null) return b
        if (b.updatedAtMs == 0L && b.value == null && a.value != null) return a
        return mergeLww(a, b)
    }

    /** Applies a merged [SyncedProfileState] onto local [AppSettings], honoring device-local [SyncPrefs]. */
    fun applyProfileToSettings(
        current: AppSettings,
        merged: SyncedProfileState,
        prefs: SyncPrefs,
        localAssetsByHash: Map<String, String>,
    ): AppSettings {
        val nextName = merged.profileName?.value ?: current.profileName
        val nextAvatar = merged.avatarAsset?.let { reg ->
            val ref = reg.value
            if (ref == null) null else localAssetsByHash[ref.sha256] ?: current.avatar
        } ?: current.avatar
        val nextBanner = merged.bannerAsset?.let { reg ->
            val ref = reg.value
            if (ref == null) null else localAssetsByHash[ref.sha256] ?: current.banner
        } ?: current.banner

        val favArtists = if (merged.favouriteArtists.isEmpty()) {
            current.favouriteArtists
        } else {
            merged.favouriteArtists.values
                .filter { it.present && !it.value.isNullOrBlank() }
                .sortedByDescending { it.updatedAtMs }
                .mapNotNull { it.value }
                .distinctBy(Taste::artistKey)
                .take(50)
        }
        val favSongs = if (merged.favouriteSongs.isEmpty()) {
            current.favouriteSongs
        } else {
            merged.favouriteSongs.values
                .filter { it.present && it.value != null && it.value.provider != ProviderId.LOCAL }
                .sortedByDescending { it.updatedAtMs }
                .mapNotNull { it.value }
                .distinctBy { it.key }
                .take(50)
        }
        val disliked = if (merged.dislikedArtists.isEmpty()) {
            current.dislikedArtists
        } else {
            merged.dislikedArtists.values
                .filter { it.present && !it.value.isNullOrBlank() }
                .sortedByDescending { it.updatedAtMs }
                .mapNotNull { it.value }
                .distinctBy(Taste::artistKey)
        }
        val hidden = if (merged.hiddenTracks.isEmpty()) {
            current.hiddenTracks
        } else {
            merged.hiddenTracks.values
                .filter { it.present && !it.value.isNullOrBlank() }
                .sortedByDescending { it.updatedAtMs }
                .mapNotNull { it.value }
                .distinct()
        }
        val searches = if (merged.recentSearches.isEmpty()) {
            current.recentSearches
        } else {
            merged.recentSearches.values
                .filter { it.present && !it.value.isNullOrBlank() }
                .sortedByDescending { it.updatedAtMs }
                .mapNotNull { it.value }
                .distinctBy { it.lowercase(Locale.ROOT) }
                .take(15)
        }

        val offsets = if (merged.lyricsOffsetsMs.isEmpty()) {
            current.lyricsOffsetsMs
        } else {
            merged.lyricsOffsetsMs.mapValues { it.value.value }.filterValues { it != 0L }
        }
        val tunings = if (merged.songTunings.isEmpty()) {
            current.songTunings
        } else {
            buildMap {
                for ((k, reg) in merged.songTunings) {
                    reg.value?.let { put(k, it) }
                }
            }
        }

        var next = current.copy(
            profileName = nextName.take(40),
            avatar = nextAvatar,
            banner = nextBanner,
            favouriteArtists = favArtists,
            favouriteSongs = favSongs,
            dislikedArtists = disliked,
            hiddenTracks = hidden,
            recentSearches = searches,
            filterAiSlop = merged.filterAiSlop?.value ?: current.filterAiSlop,
            autoSkip = merged.autoSkip?.value ?: current.autoSkip,
            lyricsOffsetsMs = offsets,
            songTunings = tunings,
            parametricEqLibrary = merged.parametricEqLibrary?.value ?: current.parametricEqLibrary,
        )
        if (prefs.syncPlaybackPrefs) {
            next = next.copy(
                priority = merged.priority?.value?.takeIf { it.isNotEmpty() } ?: next.priority,
                keepPlaying = merged.keepPlaying?.value ?: next.keepPlaying,
                lyrics = merged.lyrics?.value ?: next.lyrics,
                lyricsMarks = merged.lyricsMarks?.value ?: next.lyricsMarks,
                lyricsPenFrequency = merged.lyricsPenFrequency?.value ?: next.lyricsPenFrequency,
                lyricsMotion = merged.lyricsMotion?.value ?: next.lyricsMotion,
                lyricsTranslateLang = if (merged.lyricsTranslateLang != null) merged.lyricsTranslateLang.value else next.lyricsTranslateLang,
                crossfadeMs = merged.crossfadeMs?.value ?: next.crossfadeMs,
                crossmix = merged.crossmix?.value ?: next.crossmix,
                crossfadeMode = merged.crossfadeMode?.value ?: next.crossfadeMode,
                crossfadeGaplessAlbums = merged.crossfadeGaplessAlbums?.value ?: next.crossfadeGaplessAlbums,
            )
        }
        if (prefs.syncAppearance) {
            next = next.copy(
                coverColour = merged.coverColour?.value ?: next.coverColour,
                colorPreset = merged.colorPreset?.value ?: next.colorPreset,
                nowPlayingStyle = merged.nowPlayingStyle?.value ?: next.nowPlayingStyle,
                nowPlayingMusicVideo = merged.nowPlayingMusicVideo?.value ?: next.nowPlayingMusicVideo,
                nowPlayingVisualizer = merged.nowPlayingVisualizer?.value ?: next.nowPlayingVisualizer,
            )
        }
        return next
    }

    // -------------------------------------------------------------------------
    // 4. Playlists & Liked Songs Merge
    // -------------------------------------------------------------------------

    /**
     * Merges non-offline, non-liked playlist records across two devices:
     * - Deduplicates imported service playlists by `sourceKey` even if each device generated a
     *   different local `pl-...` id before pairing.
     * - Honors deletion tombstones (`deletedAtMs >= updatedAtMs`) so deleting a playlist on one
     *   device removes it on the other rather than resurrecting it.
     * - Merges sourced playlist `added`/`removed` overlays without dropping concurrent edits.
     */
    fun mergePlaylists(
        local: Map<String, SyncPlaylistRecord>,
        remote: Map<String, SyncPlaylistRecord>,
        nowMs: Long,
    ): Map<String, SyncPlaylistRecord> {
        val byKey = LinkedHashMap<String, SyncPlaylistRecord>()
        val sourceKeyToId = HashMap<String, String>()

        fun indexRecord(rec: SyncPlaylistRecord) {
            val canonicalId = rec.sourceKey?.let { sourceKeyToId[it] } ?: rec.id
            val existing = byKey[canonicalId]
            val merged = if (existing == null) {
                rec.copy(id = canonicalId)
            } else {
                mergeSinglePlaylist(existing, rec.copy(id = canonicalId))
            }
            if (!merged.isDeleted || nowMs - merged.deletedAtMs < TOMBSTONE_TTL_MS) {
                byKey[canonicalId] = merged
                merged.sourceKey?.let { sourceKeyToId[it] = canonicalId }
            }
        }

        // Process in deterministic order so sourceKey canonicalization is identical on both peers
        val all = (local.values + remote.values).sortedWith(
            compareBy<SyncPlaylistRecord>({ it.sourceKey ?: "" }, { it.id }),
        )
        for (rec in all) {
            if (rec.id == LIKED_PLAYLIST_ID || rec.playlist?.let(::isDeviceLocalPlaylist) == true) continue
            indexRecord(rec)
        }
        return byKey
    }

    private fun mergeSinglePlaylist(a: SyncPlaylistRecord, b: SyncPlaylistRecord): SyncPlaylistRecord {
        val aLatest = maxOf(a.updatedAtMs, a.deletedAtMs)
        val bLatest = maxOf(b.updatedAtMs, b.deletedAtMs)
        val winner = when {
            bLatest > aLatest -> b
            aLatest > bLatest -> a
            b.isDeleted != a.isDeleted -> if (b.isDeleted) b else a
            b.deviceId > a.deviceId -> b
            else -> a
        }
        if (winner.isDeleted) return winner
        val other = if (winner === a) b else a
        val wp = winner.playlist ?: return other
        val op = other.playlist ?: return winner

        // For sourced playlists, preserve concurrent track additions & removals across both devices.
        val mergedPlaylist = if (wp.isSourced && op.isSourced) {
            val combinedRemoved = (wp.removed + op.removed).distinct()
            val addedMap = LinkedHashMap<String, Track>()
            for (t in wp.added) addedMap[t.key] = t
            for (t in op.added) addedMap.putIfAbsent(t.key, t)
            val addedFiltered = addedMap.values.filterNot { it.key in combinedRemoved }
            val baseTracks = wp.tracks.filterNot { it.key in combinedRemoved }
            val have = baseTracks.mapTo(HashSet()) { it.key }
            wp.copy(
                id = a.id,
                tracks = baseTracks + addedFiltered.filter { have.add(it.key) },
                added = addedFiltered,
                removed = combinedRemoved,
            )
        } else {
            wp.copy(id = a.id)
        }
        return winner.copy(
            id = a.id,
            sourceKey = winner.sourceKey ?: other.sourceKey,
            playlist = mergedPlaylist,
            coverAsset = winner.coverAsset ?: other.coverAsset,
        )
    }

    /** Materializes the final `List<Playlist>` (Liked songs + merged playlists) for [PlaylistLibrary.replaceSynced]. */
    fun materializePlaylists(
        likedTracks: Map<String, LwwSetEntry<Track>>,
        playlists: Map<String, SyncPlaylistRecord>,
        localAssetsByHash: Map<String, String>,
    ): List<Playlist> {
        val out = ArrayList<Playlist>()
        val activeLiked = likedTracks.values
            .filter { it.present && it.value != null && it.value.provider != ProviderId.LOCAL }
            .sortedByDescending { it.updatedAtMs }
            .mapNotNull { it.value }
            .distinctBy { it.key }
        if (activeLiked.isNotEmpty()) {
            val newestAt = likedTracks.values.filter { it.present && it.value?.provider != ProviderId.LOCAL }.maxOfOrNull { it.updatedAtMs } ?: 0L
            out += Playlist(
                id = LIKED_PLAYLIST_ID,
                name = LIKED_PLAYLIST_NAME,
                tracks = activeLiked,
                addedAt = newestAt,
            )
        }
        val activeLists = playlists.values
            .filterNot { it.isDeleted }
            .mapNotNull { rec ->
                val pl = rec.playlist ?: return@mapNotNull null
                if (isDeviceLocalPlaylist(pl)) return@mapNotNull null
                val localCover = rec.coverAsset?.let { localAssetsByHash[it.sha256] }
                val resolvedArtwork = when {
                    localCover != null -> localCover
                    else -> sanitizeArtworkForLocal(pl.artworkUrl)
                }
                val cleanTracks = pl.tracks.filter { it.provider != ProviderId.LOCAL }
                val cleanAdded = pl.added.filter { it.provider != ProviderId.LOCAL }
                pl.copy(id = rec.id, artworkUrl = resolvedArtwork, tracks = cleanTracks, added = cleanAdded)
            }
            .sortedBy { it.addedAt }
        out += activeLists
        return out
    }

    // -------------------------------------------------------------------------
    // 5. Asset Helpers (safe local path & hash verification)
    // -------------------------------------------------------------------------

    fun describeLocalFileAsset(uri: String?): Pair<SyncAssetRef, ByteArray>? {
        if (uri.isNullOrBlank() || !uri.startsWith("file:", ignoreCase = true)) return null
        val file = runCatching { File(URI(uri)) }.getOrNull() ?: return null
        if (!file.isFile) return null
        val len = file.length()
        if (len <= 0L || len > SyncCrypto.MAX_ASSET_BYTES) return null
        val ext = file.extension.lowercase(Locale.ROOT).takeIf { it in ALLOWED_IMAGE_EXTS } ?: "png"
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        val hash = SyncCrypto.sha256Hex(bytes)
        return SyncAssetRef(sha256 = hash, ext = ext, sizeBytes = bytes.size) to bytes
    }

    fun saveSyncedAsset(profileDir: File, sha256: String, ext: String, bytes: ByteArray): String? {
        if (!HEX_SHA256.matches(sha256)) return null
        if (bytes.isEmpty() || bytes.size > SyncCrypto.MAX_ASSET_BYTES) return null
        if (SyncCrypto.sha256Hex(bytes) != sha256) return null
        val safeExt = ext.lowercase(Locale.ROOT).takeIf { it in ALLOWED_IMAGE_EXTS } ?: "png"
        profileDir.mkdirs()
        val dest = File(profileDir, "sync-${sha256.take(16)}.$safeExt")
        if (!dest.isFile || dest.length() != bytes.size.toLong()) {
            val tmp = File(profileDir, "${dest.name}.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(dest)) {
                dest.writeBytes(bytes)
                tmp.delete()
            }
        }
        return dest.toURI().toString()
    }

    /** Returns every asset SHA-256 referenced by [profile] or [playlists] that is missing locally. */
    fun missingAssetHashes(
        profile: SyncedProfileState,
        playlists: Map<String, SyncPlaylistRecord>,
        localAssetsByHash: Map<String, String>,
    ): List<String> {
        val needed = LinkedHashSet<String>()
        profile.avatarAsset?.value?.sha256?.let { needed += it }
        profile.bannerAsset?.value?.sha256?.let { needed += it }
        playlists.values.filterNot { it.isDeleted }.forEach { rec ->
            rec.coverAsset?.sha256?.let { needed += it }
        }
        return needed.filter { hash ->
            val existing = localAssetsByHash[hash] ?: return@filter true
            val fileOk = runCatching { File(URI(existing)).isFile }.getOrDefault(false)
            !fileOk
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun minPositive(a: Long, b: Long): Long = when {
        a <= 0L -> b
        b <= 0L -> a
        else -> minOf(a, b)
    }

    private fun pickBestArtwork(prev: String?, next: String?): String? {
        val n = largestArtworkUrl(next)
        val p = largestArtworkUrl(prev)
        return when {
            n == null -> p
            p == null -> n
            "ytimg.com" in p && "ytimg.com" !in n -> n
            "googleusercontent.com" in n || "ggpht.com" in n -> n
            else -> p
        }
    }

    private fun <K> maxLongMap(a: Map<K, Long>, b: Map<K, Long>): Map<K, Long> {
        val out = LinkedHashMap<K, Long>(a.size + b.size)
        for (k in (a.keys + b.keys)) {
            out[k] = maxOf(a[k] ?: 0L, b[k] ?: 0L)
        }
        return out
    }

    private fun <K> maxIntMap(a: Map<K, Int>, b: Map<K, Int>): Map<K, Int> {
        val out = LinkedHashMap<K, Int>(a.size + b.size)
        for (k in (a.keys + b.keys)) {
            out[k] = maxOf(a[k] ?: 0, b[k] ?: 0)
        }
        return out
    }

    private fun <K> addLongMap(dest: MutableMap<K, Long>, src: Map<K, Long>) {
        for ((k, v) in src) dest[k] = (dest[k] ?: 0L) + v
    }

    private fun <K> addIntMap(dest: MutableMap<K, Int>, src: Map<K, Int>) {
        for ((k, v) in src) dest[k] = (dest[k] ?: 0) + v
    }

    private fun <K> sumLongMaps(a: Map<K, Long>, b: Map<K, Long>): Map<K, Long> {
        val out = LinkedHashMap<K, Long>(a)
        addLongMap(out, b)
        return out
    }

    private fun <K> sumIntMaps(a: Map<K, Int>, b: Map<K, Int>): Map<K, Int> {
        val out = LinkedHashMap<K, Int>(a)
        addIntMap(out, b)
        return out
    }

    private fun pruneDailyPure(daily: Map<String, DayListening>): Map<String, DayListening> {
        val maxDay = daily.keys.mapNotNull { it.toLongOrNull() }.maxOrNull() ?: return daily
        return daily.filterKeys { (it.toLongOrNull() ?: 0L) > maxDay - DAILY_KEEP_DAYS }
    }

    private fun pruneDaily(
        daily: Map<String, DayListening>,
        todayEpochDay: Long = localEpochDay(),
    ): Map<String, DayListening> {
        val maxDay = maxOf(todayEpochDay, daily.keys.mapNotNull { it.toLongOrNull() }.maxOrNull() ?: todayEpochDay)
        return daily.filterKeys { (it.toLongOrNull() ?: 0L) > maxDay - DAILY_KEEP_DAYS }
    }
}
