/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.sync

import app.valen.core.AppSettings
import app.valen.core.LIKED_PLAYLIST_ID
import app.valen.core.ListeningLog
import app.valen.core.PairedPeer
import app.valen.core.PlaybackCoordinator
import app.valen.core.Playlist
import app.valen.core.PlaylistLibrary
import app.valen.core.PlaylistMutation
import app.valen.core.ProviderId
import app.valen.core.QueueSyncMeta
import app.valen.core.RemoteCommand
import app.valen.core.RemotePlaybackState
import app.valen.core.SyncConnectionState
import app.valen.core.SyncController
import app.valen.core.SyncOnboardingResult
import app.valen.core.SyncPairingCode
import app.valen.core.SyncPairingOffer
import app.valen.core.SyncPlatform
import app.valen.core.Taste
import app.valen.core.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Full LAN Wi-Fi Sync engine powering encrypted pairing, automatic discovery & reconnection,
 * CRDT profile/playlist/taste/listening synchronization, profile image transfer, live remote
 * playback control, and instant playback handoff between Desktop and Android Valen.
 */
class WifiSyncEngine(
    override val localPlatform: SyncPlatform,
    storeFile: File,
    private val profileDir: File,
    private val scope: CoroutineScope,
    private val defaultDeviceName: String = LanAddresses.defaultDeviceName(localPlatform),
    private val serverEnabled: Boolean = (localPlatform == SyncPlatform.DESKTOP),
    private val preferredPort: Int = DEFAULT_TCP_PORT,
    discoveryPort: Int = LanDiscovery.DEFAULT_DISCOVERY_PORT,
    private val isWifiConnected: () -> Boolean = { true },
    acquireMulticastLock: (() -> AutoCloseable?)? = null,
    private val hostCandidatesProvider: () -> List<String> = { LanAddresses.localIpv4Candidates(4) },
    private val clock: () -> Long = { System.currentTimeMillis() },
) : SyncController, AutoCloseable {

    private val engineExceptionHandler = CoroutineExceptionHandler { _, err ->
        System.err.println("valen-sync: uncaught ${err::class.simpleName}: ${err.message}")
    }
    private val engineJob = SupervisorJob(scope.coroutineContext[Job])
    private val engineScope = CoroutineScope(scope.coroutineContext + engineJob + engineExceptionHandler)

    private val store = SyncStore(storeFile)
    private val discovery = LanDiscovery(engineScope, discoveryPort, acquireMulticastLock)
    private val wireJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    private val stateMutex = Mutex()
    private val sessionsMutex = Mutex()
    private val serverMutex = Mutex()

    private val initialDeviceId: String = store.peekDeviceId() ?: SyncCrypto.newDeviceId()

    @Volatile
    private var diskLoaded = false

    @Volatile
    private var diskDirty = false

    @Volatile
    private var diskState: SyncDiskState = SyncDiskState(localDeviceId = initialDeviceId)

    override val localDeviceId: String get() = diskState.localDeviceId.ifBlank { initialDeviceId }

    private val _localDeviceName = MutableStateFlow(defaultDeviceName)
    override val localDeviceName: StateFlow<String> = _localDeviceName.asStateFlow()

    private val _state = MutableStateFlow<SyncConnectionState>(SyncConnectionState.Idle)
    override val state: StateFlow<SyncConnectionState> = _state.asStateFlow()

    private val _peers = MutableStateFlow<List<PairedPeer>>(emptyList())
    override val peers: StateFlow<List<PairedPeer>> = _peers.asStateFlow()

    private val _remotePlayback = MutableStateFlow<Map<String, RemotePlaybackState>>(emptyMap())
    override val remotePlayback: StateFlow<Map<String, RemotePlaybackState>> = _remotePlayback.asStateFlow()

    private val _activeRemote = MutableStateFlow<RemotePlaybackState?>(null)
    override val activeRemote: StateFlow<RemotePlaybackState?> = _activeRemote.asStateFlow()

    private val _pairingOffer = MutableStateFlow<SyncPairingOffer?>(null)
    override val pairingOffer: StateFlow<SyncPairingOffer?> = _pairingOffer.asStateFlow()

    private val _lastSyncAtMs = MutableStateFlow(0L)
    override val lastSyncAtMs: StateFlow<Long> = _lastSyncAtMs.asStateFlow()

    private val _onboardingSync = MutableStateFlow<SyncOnboardingResult?>(null)
    override val onboardingSync: StateFlow<SyncOnboardingResult?> = _onboardingSync.asStateFlow()

    @Volatile
    private var coordinator: PlaybackCoordinator? = null

    @Volatile
    private var library: PlaylistLibrary? = null

    @Volatile
    private var activeOfferSecret: ByteArray? = null

    @Volatile
    private var activeOfferExpiresAt: Long = 0L

    @Volatile
    private var foreground = true

    @Volatile
    private var closed = false

    @Volatile
    private var boundServerPort: Int = 0

    @Volatile
    private var suppressAutoPauseUntilMs: Long = 0L

    private var serverSocket: ServerSocket? = null
    private var serverAcceptJob: Job? = null
    private var offerExpiryJob: Job? = null
    private var reconnectLoopJob: Job? = null
    private var statePushDebounceJob: Job? = null
    private var listeningPushDebounceJob: Job? = null
    private var diskSaveDebounceJob: Job? = null
    private var playbackMirrorJob: Job? = null
    private var autoPauseJob: Job? = null
    private var prefsWatchJob: Job? = null

    private val reconnectWake = Channel<Unit>(Channel.CONFLATED)
    private val sessionGenCounter = AtomicLong(0L)
    private val requestIdCounter = AtomicLong(0L)
    private val attached = AtomicBoolean(false)

    private val sessions = ConcurrentHashMap<String, PeerSession>()
    private val pendingReplies = ConcurrentHashMap<String, CompletableDeferred<SyncWireMessage.CommandReply>>()
    private val lastSentDigestByPeer = ConcurrentHashMap<String, String>()
    private val lastReceivedDigestByPeer = ConcurrentHashMap<String, String>()
    private val discoveredAddresses = ConcurrentHashMap<String, Pair<String, Int>>()

    private class PeerSession(
        val gen: Long,
        val peerId: String,
        val peerName: String,
        val platform: SyncPlatform,
        val channel: EncryptedChannel,
        val job: Job,
        @Volatile var rttMs: Long = 0L,
        @Volatile var lastActivityAtMs: Long = System.currentTimeMillis(),
        @Volatile var missedPings: Int = 0,
    )

    init {
        publishPeers()
    }

    private fun ensureDiskLoadedLocked() {
        if (diskLoaded) return
        val loaded = store.load(fallbackDeviceId = initialDeviceId)
        diskState = loaded
        diskLoaded = true
        _lastSyncAtMs.value = loaded.lastSyncAtMs
        publishPeers()
    }

    /** Queues an asynchronous atomic save of [snapshot] outside [stateMutex]. */
    private fun persistAsync(snapshot: SyncDiskState) {
        diskDirty = false
        diskSaveDebounceJob?.cancel()
        diskSaveDebounceJob = null
        store.saveAsync(snapshot)
    }

    /** Coalesces frequent listening-tick saves so Android never double-fsyncs every 5 seconds. */
    private fun scheduleDeferredDiskSave() {
        diskDirty = true
        if (closed || diskSaveDebounceJob?.isActive == true) return
        diskSaveDebounceJob = engineScope.launch(Dispatchers.IO) {
            delay(LISTENING_DISK_SAVE_DEBOUNCE_MS)
            if (diskDirty && diskLoaded) {
                val snapshot = stateMutex.withLock {
                    if (!diskDirty) null else {
                        diskDirty = false
                        diskState
                    }
                }
                if (snapshot != null) store.saveAsync(snapshot)
            }
        }
    }

    /** Flushes any deferred listening metadata and waits for pending async disk writes to complete. */
    fun flush() {
        diskSaveDebounceJob?.cancel()
        diskSaveDebounceJob = null
        if (diskDirty && diskLoaded) {
            diskDirty = false
            store.saveAsync(diskState)
        }
        store.flush()
    }

    /** Returns the bound TCP listening port (0 if server is not active). Useful for tests & diagnostics. */
    val listeningPort: Int get() = boundServerPort

    /**
     * Connects the sync engine to [PlaybackCoordinator] and [PlaylistLibrary], begins tracking
     * local edits/listens, starts the LAN listener/reconnect loop, and mirrors playback state.
     */
    fun attach(coordinator: PlaybackCoordinator, library: PlaylistLibrary) {
        if (!attached.compareAndSet(false, true)) return
        this.coordinator = coordinator
        this.library = library

        val initialSettings = coordinator.settings.value
        updateEffectiveDeviceName(initialSettings)

        // Load sync.json off the caller's critical path; defer full CRDT seeding until a peer is paired
        // so unpaired devices never duplicate playlists/listening history into sync.json on startup.
        engineScope.launch(Dispatchers.IO) {
            runCatching {
                val toSave = stateMutex.withLock {
                    ensureDiskLoadedLocked()
                    if (diskState.peers.isNotEmpty()) {
                        seedInitialMetadataLocked(coordinator, library)
                    } else {
                        null
                    }
                }
                if (toSave != null) persistAsync(toSave)
                installLocalHooks(coordinator, library)
                startObservers(coordinator)
                if (initialSettings.sync.enabled) {
                    startNetworkingIfNeeded()
                }
                refreshConnectionState()
            }.onFailure { err ->
                if (err is CancellationException) throw err
                System.err.println("valen-sync: attach failed: ${err.message}")
            }
        }
    }

    private fun updateEffectiveDeviceName(settings: AppSettings) {
        val custom = settings.sync.deviceName.trim().take(24)
        _localDeviceName.value = custom.ifEmpty { defaultDeviceName }
    }

    private fun seedInitialMetadataLocked(coordinator: PlaybackCoordinator, library: PlaylistLibrary): SyncDiskState? {
        val now = clock()
        val settings = coordinator.settings.value
        val currentPlaylists = library.playlists.value
        val currentLog = coordinator.stats.log.value
        val fresh = SyncMerger.isFreshInstall(settings, currentPlaylists, currentLog)
        var changed = false

        var profile = diskState.profile
        val assets = LinkedHashMap(diskState.localAssetsByHash)
        var liked = LinkedHashMap(diskState.likedTracks)
        var playlists = LinkedHashMap(diskState.playlists)
        var ledger = LinkedHashMap(diskState.listeningByDevice)

        // Seed listening ledger once on first run so existing pre-sync listening is attributed to this device.
        if (!diskState.ledgerSeeded) {
            if (currentLog.totalMs > 0L || currentLog.plays > 0 || currentLog.songs.isNotEmpty() || currentLog.skips.isNotEmpty()) {
                ledger[localDeviceId] = currentLog
            }
            changed = true
        }

        // Seed profile fields only when missing from metadata (fresh installs use ts=0 so real peer profiles win).
        val baseTs = if (fresh) 0L else now
        if (profile.profileName == null && settings.profileName.isNotBlank()) {
            profile = profile.copy(profileName = LwwValue(settings.profileName, baseTs, localDeviceId))
            changed = true
        }
        if (profile.avatarAsset == null && settings.avatar != null) {
            SyncMerger.describeLocalFileAsset(settings.avatar)?.let { (ref, _) ->
                assets[ref.sha256] = settings.avatar!!
                profile = profile.copy(avatarAsset = LwwValue(ref, baseTs, localDeviceId))
                changed = true
            }
        }
        if (profile.bannerAsset == null && settings.banner != null) {
            SyncMerger.describeLocalFileAsset(settings.banner)?.let { (ref, _) ->
                assets[ref.sha256] = settings.banner!!
                profile = profile.copy(bannerAsset = LwwValue(ref, baseTs, localDeviceId))
                changed = true
            }
        }
        if (!fresh) {
            val favArtists = LinkedHashMap(profile.favouriteArtists)
            for (artist in settings.favouriteArtists) {
                val key = Taste.artistKey(artist)
                if (key.isNotEmpty() && key !in favArtists) {
                    favArtists[key] = LwwSetEntry(true, baseTs, localDeviceId, artist)
                    changed = true
                }
            }
            val favSongs = LinkedHashMap(profile.favouriteSongs)
            for (song in settings.favouriteSongs) {
                if (song.provider != ProviderId.LOCAL && song.key !in favSongs) {
                    favSongs[song.key] = LwwSetEntry(true, baseTs, localDeviceId, song)
                    changed = true
                }
            }
            val disliked = LinkedHashMap(profile.dislikedArtists)
            for (artist in settings.dislikedArtists) {
                val key = Taste.artistKey(artist)
                if (key.isNotEmpty() && key !in disliked) {
                    disliked[key] = LwwSetEntry(true, baseTs, localDeviceId, artist)
                    changed = true
                }
            }
            val hidden = LinkedHashMap(profile.hiddenTracks)
            for (tk in settings.hiddenTracks) {
                if (tk !in hidden) {
                    hidden[tk] = LwwSetEntry(true, baseTs, localDeviceId, tk)
                    changed = true
                }
            }
            val searches = LinkedHashMap(profile.recentSearches)
            settings.recentSearches.forEachIndexed { idx, q ->
                val key = q.trim().lowercase(Locale.ROOT)
                if (key.isNotEmpty() && key !in searches) {
                    searches[key] = LwwSetEntry(true, (baseTs - idx).coerceAtLeast(1L), localDeviceId, q.trim())
                    changed = true
                }
            }
            profile = profile.copy(
                favouriteArtists = favArtists,
                favouriteSongs = favSongs,
                dislikedArtists = disliked,
                hiddenTracks = hidden,
                recentSearches = searches,
                filterAiSlop = profile.filterAiSlop ?: LwwValue(settings.filterAiSlop, baseTs, localDeviceId),
                autoSkip = profile.autoSkip ?: LwwValue(settings.autoSkip, baseTs, localDeviceId),
                priority = profile.priority ?: LwwValue(settings.priority, baseTs, localDeviceId),
                keepPlaying = profile.keepPlaying ?: LwwValue(settings.keepPlaying, baseTs, localDeviceId),
                lyrics = profile.lyrics ?: LwwValue(settings.lyrics, baseTs, localDeviceId),
                lyricsMarks = profile.lyricsMarks ?: LwwValue(settings.lyricsMarks, baseTs, localDeviceId),
                lyricsPenFrequency = profile.lyricsPenFrequency ?: LwwValue(settings.lyricsPenFrequency, baseTs, localDeviceId),
                lyricsMotion = profile.lyricsMotion ?: LwwValue(settings.lyricsMotion, baseTs, localDeviceId),
                lyricsTranslateLang = profile.lyricsTranslateLang ?: LwwValue(settings.lyricsTranslateLang, baseTs, localDeviceId),
                crossfadeMs = profile.crossfadeMs ?: LwwValue(settings.crossfadeMs, baseTs, localDeviceId),
                crossmix = profile.crossmix ?: LwwValue(settings.crossmix, baseTs, localDeviceId),
                crossfadeMode = profile.crossfadeMode ?: LwwValue(settings.crossfadeMode, baseTs, localDeviceId),
                crossfadeGaplessAlbums = profile.crossfadeGaplessAlbums ?: LwwValue(settings.crossfadeGaplessAlbums, baseTs, localDeviceId),
                parametricEqLibrary = profile.parametricEqLibrary ?: LwwValue(settings.parametricEqLibrary, baseTs, localDeviceId),
                coverColour = profile.coverColour ?: LwwValue(settings.coverColour, baseTs, localDeviceId),
                colorPreset = profile.colorPreset ?: LwwValue(settings.colorPreset, baseTs, localDeviceId),
                nowPlayingStyle = profile.nowPlayingStyle ?: LwwValue(settings.nowPlayingStyle, baseTs, localDeviceId),
                nowPlayingMusicVideo = profile.nowPlayingMusicVideo ?: LwwValue(settings.nowPlayingMusicVideo, baseTs, localDeviceId),
                nowPlayingVisualizer = profile.nowPlayingVisualizer ?: LwwValue(settings.nowPlayingVisualizer, baseTs, localDeviceId),
            )
        }

        // Seed Liked Songs & playlists that aren't yet indexed in metadata (device-local files stay local).
        for (pl in currentPlaylists) {
            if (SyncMerger.isDeviceLocalPlaylist(pl)) continue
            if (pl.isLiked) {
                pl.tracks.forEachIndexed { idx, track ->
                    if (track.provider != ProviderId.LOCAL && track.key !in liked) {
                        val ts = (baseTs - idx).coerceAtLeast(if (fresh) 0L else 1L)
                        liked[track.key] = LwwSetEntry(true, ts, localDeviceId, track)
                        changed = true
                    }
                }
            } else if (pl.id !in playlists) {
                val sanitized = pl.copy(
                    tracks = pl.tracks.filter { it.provider != ProviderId.LOCAL },
                    added = pl.added.filter { it.provider != ProviderId.LOCAL },
                )
                val coverAsset = SyncMerger.describeLocalFileAsset(pl.artworkUrl)?.let { (ref, _) ->
                    assets[ref.sha256] = pl.artworkUrl!!
                    ref
                }
                playlists[pl.id] = SyncPlaylistRecord(
                    id = pl.id,
                    sourceKey = pl.source?.key,
                    playlist = sanitized,
                    updatedAtMs = maxOf(pl.addedAt, baseTs),
                    deletedAtMs = 0L,
                    deviceId = localDeviceId,
                    coverAsset = coverAsset,
                )
                changed = true
            }
        }

        if (changed) {
            diskState = diskState.copy(
                profile = profile,
                likedTracks = liked,
                playlists = playlists,
                listeningByDevice = ledger,
                localAssetsByHash = assets,
                ledgerSeeded = true,
            )
            return diskState
        }
        return null
    }

    private fun installLocalHooks(coordinator: PlaybackCoordinator, library: PlaylistLibrary) {
        coordinator.onLocalSettingsChanged = { prev, next ->
            updateEffectiveDeviceName(next)
            if (diskState.peers.isNotEmpty()) {
                engineScope.launch(Dispatchers.IO) {
                    runCatching { recordLocalSettingsDelta(prev, next) }
                }
            }
        }
        coordinator.stats.onLocalIncrement = { track, ms, newPlay, playlist, generated, nowMs ->
            if (diskState.peers.isNotEmpty()) {
                engineScope.launch(Dispatchers.IO) {
                    runCatching {
                        stateMutex.withLock {
                            ensureDiskLoadedLocked()
                            if (diskState.peers.isEmpty()) return@withLock
                            val mine = diskState.listeningByDevice[localDeviceId] ?: ListeningLog()
                            val updated = SyncMerger.applyLocalIncrement(mine, track, ms, newPlay, playlist, generated, nowMs)
                            diskState = diskState.copy(
                                listeningByDevice = diskState.listeningByDevice + (localDeviceId to updated),
                                ledgerSeeded = true,
                            )
                        }
                        // Coalesce listening saves to once per 30s (flushed on pause/background/exit)
                        // instead of double-fsyncing full sync.json every 5 seconds while playing!
                        scheduleDeferredDiskSave()
                        if (sessions.isNotEmpty()) scheduleListeningPush()
                    }
                }
            }
        }
        coordinator.stats.onLocalSkip = { track, _ ->
            if (diskState.peers.isNotEmpty()) {
                engineScope.launch(Dispatchers.IO) {
                    runCatching {
                        stateMutex.withLock {
                            ensureDiskLoadedLocked()
                            if (diskState.peers.isEmpty()) return@withLock
                            val mine = diskState.listeningByDevice[localDeviceId] ?: ListeningLog()
                            val updated = SyncMerger.applyLocalSkip(mine, track)
                            diskState = diskState.copy(
                                listeningByDevice = diskState.listeningByDevice + (localDeviceId to updated),
                                ledgerSeeded = true,
                            )
                        }
                        scheduleDeferredDiskSave()
                        if (sessions.isNotEmpty()) scheduleListeningPush()
                    }
                }
            }
        }
        library.onLocalMutation = { mutation ->
            if (diskState.peers.isNotEmpty() || mutation is PlaylistMutation.Cleared) {
                engineScope.launch(Dispatchers.IO) {
                    runCatching { recordLocalPlaylistMutation(mutation) }
                }
            }
        }
    }

    private suspend fun recordLocalSettingsDelta(prev: AppSettings, next: AppSettings) {
        val now = clock()
        var syncNeeded = false
        stateMutex.withLock {
            ensureDiskLoadedLocked()
            var p = diskState.profile
            val assets = LinkedHashMap(diskState.localAssetsByHash)
            fun <T> maybe(oldVal: T, newVal: T, set: (LwwValue<T>) -> Unit) {
                if (oldVal != newVal) {
                    set(LwwValue(newVal, now, localDeviceId))
                    syncNeeded = true
                }
            }
            maybe(prev.profileName, next.profileName) { p = p.copy(profileName = it) }
            if (prev.avatar != next.avatar) {
                val ref = SyncMerger.describeLocalFileAsset(next.avatar)?.let { (r, _) ->
                    assets[r.sha256] = next.avatar!!
                    r
                }
                p = p.copy(avatarAsset = LwwValue(ref, now, localDeviceId))
                syncNeeded = true
            }
            if (prev.banner != next.banner) {
                val ref = SyncMerger.describeLocalFileAsset(next.banner)?.let { (r, _) ->
                    assets[r.sha256] = next.banner!!
                    r
                }
                p = p.copy(bannerAsset = LwwValue(ref, now, localDeviceId))
                syncNeeded = true
            }
            if (prev.favouriteArtists != next.favouriteArtists) {
                p = p.copy(favouriteArtists = diffStringSet(p.favouriteArtists, prev.favouriteArtists, next.favouriteArtists, Taste::artistKey, now))
                syncNeeded = true
            }
            if (prev.favouriteSongs != next.favouriteSongs) {
                p = p.copy(favouriteSongs = diffTrackSet(p.favouriteSongs, prev.favouriteSongs, next.favouriteSongs, now))
                syncNeeded = true
            }
            if (prev.dislikedArtists != next.dislikedArtists) {
                p = p.copy(dislikedArtists = diffStringSet(p.dislikedArtists, prev.dislikedArtists, next.dislikedArtists, Taste::artistKey, now))
                syncNeeded = true
            }
            if (prev.hiddenTracks != next.hiddenTracks) {
                p = p.copy(hiddenTracks = diffStringSet(p.hiddenTracks, prev.hiddenTracks, next.hiddenTracks, { it }, now))
                syncNeeded = true
            }
            if (prev.recentSearches != next.recentSearches) {
                p = p.copy(recentSearches = diffStringSet(p.recentSearches, prev.recentSearches, next.recentSearches, { it.trim().lowercase(Locale.ROOT) }, now))
                syncNeeded = true
            }
            maybe(prev.filterAiSlop, next.filterAiSlop) { p = p.copy(filterAiSlop = it) }
            maybe(prev.autoSkip, next.autoSkip) { p = p.copy(autoSkip = it) }
            maybe(prev.priority, next.priority) { p = p.copy(priority = it) }
            maybe(prev.keepPlaying, next.keepPlaying) { p = p.copy(keepPlaying = it) }
            maybe(prev.lyrics, next.lyrics) { p = p.copy(lyrics = it) }
            maybe(prev.lyricsMarks, next.lyricsMarks) { p = p.copy(lyricsMarks = it) }
            maybe(prev.lyricsPenFrequency, next.lyricsPenFrequency) { p = p.copy(lyricsPenFrequency = it) }
            maybe(prev.lyricsMotion, next.lyricsMotion) { p = p.copy(lyricsMotion = it) }
            maybe(prev.lyricsTranslateLang, next.lyricsTranslateLang) { p = p.copy(lyricsTranslateLang = it) }
            if (prev.lyricsOffsetsMs != next.lyricsOffsetsMs) {
                val map = LinkedHashMap(p.lyricsOffsetsMs)
                for (k in (prev.lyricsOffsetsMs.keys + next.lyricsOffsetsMs.keys)) {
                    val nv = next.lyricsOffsetsMs[k] ?: 0L
                    if (prev.lyricsOffsetsMs[k] != next.lyricsOffsetsMs[k]) {
                        map[k] = LwwValue(nv, now, localDeviceId)
                    }
                }
                p = p.copy(lyricsOffsetsMs = map)
                syncNeeded = true
            }
            if (prev.songTunings != next.songTunings) {
                val map = LinkedHashMap(p.songTunings)
                for (k in (prev.songTunings.keys + next.songTunings.keys)) {
                    if (prev.songTunings[k] != next.songTunings[k]) {
                        map[k] = LwwValue(next.songTunings[k], now, localDeviceId)
                    }
                }
                p = p.copy(songTunings = map)
                syncNeeded = true
            }
            maybe(prev.crossfadeMs, next.crossfadeMs) { p = p.copy(crossfadeMs = it) }
            maybe(prev.crossmix, next.crossmix) { p = p.copy(crossmix = it) }
            maybe(prev.crossfadeMode, next.crossfadeMode) { p = p.copy(crossfadeMode = it) }
            maybe(prev.crossfadeGaplessAlbums, next.crossfadeGaplessAlbums) { p = p.copy(crossfadeGaplessAlbums = it) }
            maybe(prev.parametricEqLibrary, next.parametricEqLibrary) { p = p.copy(parametricEqLibrary = it) }
            maybe(prev.coverColour, next.coverColour) { p = p.copy(coverColour = it) }
            maybe(prev.colorPreset, next.colorPreset) { p = p.copy(colorPreset = it) }
            maybe(prev.nowPlayingStyle, next.nowPlayingStyle) { p = p.copy(nowPlayingStyle = it) }
            maybe(prev.nowPlayingMusicVideo, next.nowPlayingMusicVideo) { p = p.copy(nowPlayingMusicVideo = it) }
            maybe(prev.nowPlayingVisualizer, next.nowPlayingVisualizer) { p = p.copy(nowPlayingVisualizer = it) }

            val toSave = if (syncNeeded) {
                diskState = diskState.copy(profile = p, localAssetsByHash = assets)
                diskState
            } else {
                null
            }
            toSave
        }?.let { persistAsync(it) }
        if (syncNeeded && sessions.isNotEmpty()) scheduleStatePush()
    }

    private fun diffStringSet(
        existing: Map<String, LwwSetEntry<String>>,
        prevList: List<String>,
        nextList: List<String>,
        keyOf: (String) -> String,
        nowMs: Long,
    ): Map<String, LwwSetEntry<String>> {
        val out = LinkedHashMap(existing)
        val prevKeys = prevList.associateBy(keyOf)
        val nextKeys = nextList.associateBy(keyOf)
        for ((k, v) in nextKeys) {
            if (k.isNotEmpty() && (k !in prevKeys || out[k]?.present != true)) {
                out[k] = LwwSetEntry(true, nowMs, localDeviceId, v)
            }
        }
        for (k in prevKeys.keys) {
            if (k.isNotEmpty() && k !in nextKeys) {
                out[k] = LwwSetEntry(false, nowMs, localDeviceId, null)
            }
        }
        return out
    }

    private fun diffTrackSet(
        existing: Map<String, LwwSetEntry<Track>>,
        prevList: List<Track>,
        nextList: List<Track>,
        nowMs: Long,
    ): Map<String, LwwSetEntry<Track>> {
        val out = LinkedHashMap(existing)
        val prevKeys = prevList.filter { it.provider != ProviderId.LOCAL }.associateBy { it.key }
        val nextKeys = nextList.filter { it.provider != ProviderId.LOCAL }.associateBy { it.key }
        for ((k, v) in nextKeys) {
            if (k !in prevKeys || out[k]?.present != true) {
                out[k] = LwwSetEntry(true, nowMs, localDeviceId, v)
            }
        }
        for (k in prevKeys.keys) {
            if (k !in nextKeys) {
                out[k] = LwwSetEntry(false, nowMs, localDeviceId, null)
            }
        }
        return out
    }

    private suspend fun recordLocalPlaylistMutation(mutation: PlaylistMutation) {
        val now = clock()
        val toSave = stateMutex.withLock {
            ensureDiskLoadedLocked()
            when (mutation) {
                is PlaylistMutation.LikedChanged -> {
                    if (mutation.track.provider == ProviderId.LOCAL) return@withLock null
                    val nextLiked = diskState.likedTracks + (
                        mutation.track.key to LwwSetEntry(
                            present = mutation.liked,
                            updatedAtMs = now,
                            deviceId = localDeviceId,
                            value = if (mutation.liked) mutation.track else null,
                        )
                    )
                    diskState = diskState.copy(likedTracks = nextLiked)
                    diskState
                }
                is PlaylistMutation.Upserted -> {
                    val pl = mutation.playlist
                    if (pl.isLiked || SyncMerger.isDeviceLocalPlaylist(pl)) return@withLock null
                    val sanitized = pl.copy(
                        tracks = pl.tracks.filter { it.provider != ProviderId.LOCAL },
                        added = pl.added.filter { it.provider != ProviderId.LOCAL },
                    )
                    val assets = LinkedHashMap(diskState.localAssetsByHash)
                    val coverAsset = SyncMerger.describeLocalFileAsset(pl.artworkUrl)?.let { (ref, _) ->
                        assets[ref.sha256] = pl.artworkUrl!!
                        ref
                    }
                    val rec = SyncPlaylistRecord(
                        id = pl.id,
                        sourceKey = pl.source?.key,
                        playlist = sanitized,
                        updatedAtMs = now,
                        deletedAtMs = 0L,
                        deviceId = localDeviceId,
                        coverAsset = coverAsset,
                    )
                    diskState = diskState.copy(
                        playlists = diskState.playlists + (pl.id to rec),
                        localAssetsByHash = assets,
                    )
                    diskState
                }
                is PlaylistMutation.Removed -> {
                    if (mutation.id == LIKED_PLAYLIST_ID) {
                        val tombstones = diskState.likedTracks.mapValues { (_, entry) ->
                            if (entry.present) LwwSetEntry<Track>(false, now, localDeviceId, null) else entry
                        }
                        diskState = diskState.copy(likedTracks = tombstones)
                        diskState
                    } else {
                        val prev = diskState.playlists[mutation.id]
                        val tombstone = SyncPlaylistRecord(
                            id = mutation.id,
                            sourceKey = mutation.sourceKey ?: prev?.sourceKey,
                            playlist = null,
                            updatedAtMs = prev?.updatedAtMs ?: 0L,
                            deletedAtMs = now,
                            deviceId = localDeviceId,
                        )
                        diskState = diskState.copy(playlists = diskState.playlists + (mutation.id to tombstone))
                        diskState
                    }
                }
                PlaylistMutation.Cleared -> {
                    // Clear Data also unpairs locally so this never propagates a destructive wipe.
                    diskState = diskState.copy(
                        likedTracks = emptyMap(),
                        playlists = emptyMap(),
                        profile = SyncedProfileState(),
                        listeningByDevice = emptyMap(),
                        ledgerSeeded = false,
                    )
                    diskState
                }
            }
        }
        if (toSave != null) persistAsync(toSave)
        if (mutation !is PlaylistMutation.Cleared && sessions.isNotEmpty()) scheduleStatePush()
    }

    private fun startObservers(coordinator: PlaybackCoordinator) {
        // React to Sync enabled/disabled & device name changes in Settings
        prefsWatchJob?.cancel()
        prefsWatchJob = engineScope.launch(Dispatchers.IO) {
            coordinator.settings
                .map { it.sync }
                .distinctUntilChanged()
                .collect { prefs ->
                    runCatching {
                        updateEffectiveDeviceName(coordinator.settings.value)
                        if (prefs.enabled) {
                            startNetworkingIfNeeded()
                        } else {
                            stopNetworking()
                        }
                        refreshConnectionState()
                    }
                }
        }

        // Mirror local playback changes to connected peers (discrete changes + 10s anchor while playing)
        playbackMirrorJob?.cancel()
        playbackMirrorJob = engineScope.launch(Dispatchers.Default) {
            var lastDiscreteKey: String? = null
            var lastQueueRef: List<Track>? = null
            var lastPositionSent = -1L
            var lastSentAt = 0L

            combine(
                coordinator.snapshot,
                coordinator.queue,
                coordinator.index,
                coordinator.settings.map { Triple(it.volume, it.shuffle, it.repeat) }.distinctUntilChanged(),
            ) { snap, queue, index, modes ->
                PlaybackMirrorTuple(snap, queue, index, modes.first, modes.second, modes.third)
            }.collect { tuple ->
                if (closed || sessions.isEmpty()) return@collect
                val activeSessions = snapshotSessions()
                if (activeSessions.isEmpty()) return@collect
                val meta = coordinator.queueSyncMeta()
                if (meta.lent) return@collect

                val snap = tuple.snap
                val pos = snap?.positionMs ?: 0L
                val queueChanged = tuple.queue !== lastQueueRef
                val discreteKey = buildString {
                    append(snap?.track?.key ?: "none")
                    append('|').append(snap?.isPlaying == true)
                    append('|').append(snap?.isBuffering == true)
                    append('|').append(snap?.durationMs ?: 0L)
                    append('|').append(tuple.index)
                    append('|').append(tuple.queue.size)
                    append('|').append((tuple.volume * 100f).toInt())
                    append('|').append(tuple.shuffle)
                    append('|').append(tuple.repeat.name)
                    append('|').append(meta.from.orEmpty())
                }
                val now = clock()
                val jumped = lastPositionSent >= 0L && kotlin.math.abs(pos - (lastPositionSent + if (snap?.isPlaying == true) (now - lastSentAt).coerceAtLeast(0L) else 0L)) > 2_000L
                val periodicAnchor = snap?.isPlaying == true && now - lastSentAt >= PLAYBACK_ANCHOR_MS
                if (!queueChanged && discreteKey == lastDiscreteKey && !jumped && !periodicAnchor) return@collect

                lastQueueRef = tuple.queue
                lastDiscreteKey = discreteKey
                lastPositionSent = pos
                lastSentAt = now
                val mirror = buildLocalPlaybackMirror(coordinator, tuple, meta)
                runCatching { broadcastMessage(SyncWireMessage.PlaybackMirror(mirror)) }
            }
        }

        // Auto-pause peer when playback explicitly transitions false -> true locally
        autoPauseJob?.cancel()
        autoPauseJob = engineScope.launch(Dispatchers.Default) {
            var wasPlaying = coordinator.nowPlaying.value?.isPlaying == true
            coordinator.nowPlaying
                .map { it?.isPlaying == true }
                .distinctUntilChanged()
                .collect { nowPlaying ->
                    val startedPlaying = !wasPlaying && nowPlaying
                    wasPlaying = nowPlaying
                    if (!startedPlaying) return@collect
                    if (clock() < suppressAutoPauseUntilMs) return@collect
                    if (!coordinator.settings.value.sync.autoPausePeer) return@collect
                    if (coordinator.isLent) return@collect
                    val localProvider = coordinator.nowPlaying.value?.track?.provider
                    val playingPeers = _remotePlayback.value.values.filter { peer ->
                        if (!peer.isPlaying) return@filter false
                        // When both devices play Spotify, Spotify Connect enforces single-stream
                        // exclusivity on its own. Sending a delayed Wi-Fi Pause to the peer would
                        // race with Spotify Connect and pause our brand-new local stream!
                        !(localProvider == ProviderId.SPOTIFY && peer.track?.provider == ProviderId.SPOTIFY)
                    }
                    for (peer in playingPeers) {
                        engineScope.launch { runCatching { sendCommand(peer.deviceId, RemoteCommand.Pause) } }
                    }
                }
        }
    }

    private data class PlaybackMirrorTuple(
        val snap: app.valen.core.PlayerSnapshot?,
        val queue: List<Track>,
        val index: Int,
        val volume: Float,
        val shuffle: Boolean,
        val repeat: app.valen.core.RepeatMode,
    )

    private fun sanitizeTrackForMirror(track: Track): Track =
        if (track.artworkUrl?.startsWith("file:", ignoreCase = true) == true) {
            track.copy(artworkUrl = null)
        } else {
            track
        }

    private fun buildLocalPlaybackMirror(
        coordinator: PlaybackCoordinator,
        tuple: PlaybackMirrorTuple,
        meta: QueueSyncMeta,
    ): RemotePlaybackState = RemotePlaybackState(
        deviceId = localDeviceId,
        deviceName = _localDeviceName.value,
        platform = localPlatform,
        track = tuple.snap?.track?.let(::sanitizeTrackForMirror),
        isPlaying = tuple.snap?.isPlaying == true,
        isBuffering = tuple.snap?.isBuffering == true,
        positionMs = tuple.snap?.positionMs ?: 0L,
        durationMs = tuple.snap?.durationMs ?: tuple.snap?.track?.durationMs ?: 0L,
        playbackRate = coordinator.currentRate(),
        volume = tuple.volume,
        shuffle = tuple.shuffle,
        repeat = tuple.repeat,
        canSkipPrevious = meta.canSkipPrevious,
        canSkipNext = meta.canSkipNext,
        queue = tuple.queue.take(MAX_MIRROR_QUEUE).map(::sanitizeTrackForMirror),
        queueIndex = tuple.index,
        playingFrom = meta.from,
        generated = meta.generated,
        receivedAtLocalMs = 0L,
    )

    private fun currentLocalPlaybackMirror(): RemotePlaybackState? {
        val c = coordinator ?: return null
        val meta = c.queueSyncMeta()
        if (meta.lent) return null
        val s = c.settings.value
        return buildLocalPlaybackMirror(
            c,
            PlaybackMirrorTuple(c.snapshot.value, c.queue.value, c.index.value, s.volume, s.shuffle, s.repeat),
            meta,
        )
    }

    // -------------------------------------------------------------------------
    // Public SyncController API
    // -------------------------------------------------------------------------

    override fun startPairingOffer(): SyncPairingOffer? {
        if (closed) return null
        val port = ensureServerStartedBlocking() ?: run {
            _state.value = SyncConnectionState.Failed("Could not open local Wi-Fi port for pairing.")
            return null
        }
        val secretBytes = SyncCrypto.randomBytes(32)
        val secretB64 = SyncCrypto.encodeB64Url(secretBytes)
        val expiresAt = clock() + PAIR_OFFER_TTL_MS
        activeOfferSecret = secretBytes
        activeOfferExpiresAt = expiresAt

        val hosts = hostCandidatesProvider()
        val name = _localDeviceName.value
        val code = SyncPairingCode.encode(
            deviceId = localDeviceId,
            secretBase64 = secretB64,
            port = port,
            hosts = hosts,
            deviceName = name,
        )
        val offer = SyncPairingOffer(
            code = code,
            deviceId = localDeviceId,
            deviceName = name,
            hosts = hosts,
            port = port,
            expiresAtMs = expiresAt,
        )
        _pairingOffer.value = offer
        updateDiscoveryState()
        refreshConnectionState()

        // Announce presence on LAN so Android can find us even if multiple adapters are present
        engineScope.launch(Dispatchers.IO) {
            runCatching { discovery.sendBeacon(localDeviceId, name, localPlatform, port, probe = false) }
        }
        offerExpiryJob?.cancel()
        offerExpiryJob = engineScope.launch {
            delay(PAIR_OFFER_TTL_MS)
            if (activeOfferExpiresAt <= clock()) {
                stopPairingOffer()
            }
        }
        return offer
    }

    override fun stopPairingOffer() {
        offerExpiryJob?.cancel()
        offerExpiryJob = null
        activeOfferSecret = null
        activeOfferExpiresAt = 0L
        _pairingOffer.value = null
        updateDiscoveryState()
        refreshConnectionState()
    }

    override suspend fun pairWithCode(rawCode: String): Result<PairedPeer> = withContext(Dispatchers.IO) {
        val parsed = SyncPairingCode.decode(rawCode)
            ?: return@withContext Result.failure(IllegalArgumentException("That doesn't look like a Valen sync code."))
        if (parsed.deviceId == localDeviceId) {
            return@withContext Result.failure(IllegalArgumentException("You can't pair a device with itself."))
        }
        val secretBytes = runCatching { SyncCrypto.decodeB64Url(parsed.secretBase64) }.getOrNull()
            ?.takeIf { it.size == 32 }
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid pairing code."))

        val hasOnlyLoopback = parsed.hosts.isNotEmpty() && parsed.hosts.all { it == "127.0.0.1" }
        if (!hasOnlyLoopback && !isWifiConnected()) {
            val msg = "Connect to the same Wi-Fi as your desktop to pair."
            _state.value = SyncConnectionState.Failed(msg)
            return@withContext Result.failure(IOException(msg))
        }

        _state.value = SyncConnectionState.Pairing(parsed.deviceName)
        val candidates = LinkedHashSet<Pair<String, Int>>()
        parsed.hosts.forEach { candidates += it to parsed.port }
        discoveredAddresses[parsed.deviceId]?.let { candidates += it }

        if (candidates.isEmpty()) {
            // Probe LAN briefly to discover desktop IP if QR had no interface listed
            startDiscoveryListener()
            discovery.sendBeacon(localDeviceId, _localDeviceName.value, localPlatform, boundServerPort, probe = true)
            delay(900)
            discoveredAddresses[parsed.deviceId]?.let { candidates += it }
            updateDiscoveryState()
        }
        if (candidates.isEmpty()) {
            val msg = "Could not find ${parsed.deviceName} on this Wi-Fi. Make sure both devices share the same network."
            _state.value = SyncConnectionState.Failed(msg)
            return@withContext Result.failure(IOException(msg))
        }

        val outcome = connectAndHandshake(
            candidates = candidates.toList(),
            expectedServerId = parsed.deviceId,
            secretBytes = secretBytes,
            isNewPairing = true,
            fallbackName = parsed.deviceName,
        )
        outcome.fold(
            onSuccess = { (identity, connectedHost, connectedPort) ->
                val paired = registerAuthenticatedPeer(identity, connectedHost, connectedPort)
                startNetworkingIfNeeded()
                Result.success(paired)
            },
            onFailure = { err ->
                val message = friendlyError(err, parsed.deviceName)
                _state.value = SyncConnectionState.Failed(message)
                Result.failure(IOException(message, err))
            },
        )
    }

    override suspend fun syncNow(): Result<Unit> = withContext(Dispatchers.IO) {
        val active = snapshotSessions()
        if (active.isEmpty()) {
            reconnectWake.trySend(Unit)
            return@withContext Result.failure(IOException("No paired device is currently connected over Wi-Fi."))
        }
        runCatching {
            for (session in active) {
                pushStateTo(session, force = true)
            }
        }
    }

    override suspend fun sendCommand(peerId: String, command: RemoteCommand): Result<Unit> = withContext(Dispatchers.IO) {
        val session = sessionsMutex.withLock { sessions[peerId] }
            ?: return@withContext Result.failure(IOException("Device is not connected over Wi-Fi."))
        val reqId = "cmd-${requestIdCounter.incrementAndGet()}"
        val deferred = CompletableDeferred<SyncWireMessage.CommandReply>()
        pendingReplies[reqId] = deferred
        val timeoutMs = when (command) {
            is RemoteCommand.HandoffPush, is RemoteCommand.PlayTrack -> HANDOFF_COMMAND_TIMEOUT_MS
            else -> COMMAND_TIMEOUT_MS
        }
        try {
            sendWire(session, SyncWireMessage.CommandRequest(reqId, command))
            val reply = withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: return@withContext Result.failure(IOException("${session.peerName} didn't respond in time."))
            if (reply.ok) {
                Result.success(Unit)
            } else {
                Result.failure(IOException(reply.message ?: "Command failed on ${session.peerName}."))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IOException("Could not reach ${session.peerName}.", e))
        } finally {
            pendingReplies.remove(reqId)
        }
    }

    override suspend fun handoffToHere(peerId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val c = coordinator ?: return@withContext Result.failure(IllegalStateException("Player not ready"))
        val remote = _remotePlayback.value[peerId]
            ?: return@withContext Result.failure(IOException("Nothing is playing on that device."))
        val track = remote.track
            ?: return@withContext Result.failure(IOException("Nothing is playing on ${remote.deviceName}."))
        val queue = remote.queue.ifEmpty { listOf(track) }
        val index = remote.queueIndex.takeIf { it in queue.indices }
            ?: queue.indexOfFirst { it.key == track.key }.coerceAtLeast(0)
        val livePos = remote.interpolatedPositionMs(clock())
        suppressAutoPauseUntilMs = clock() + HANDOFF_AUTOPAUSE_GRACE_MS
        // Pause the remote peer first so both devices never blast audio at once.
        if (remote.isPlaying) {
            runCatching { sendCommand(peerId, RemoteCommand.Pause) }
            // Give Spotify Connect a brief beat to settle the peer's pause before claiming the device here.
            if (track.provider == ProviderId.SPOTIFY) {
                delay(SPOTIFY_HANDOFF_SETTLE_MS)
            }
        }
        val started = c.acceptHandoff(
            queue = queue,
            index = index,
            positionMs = livePos,
            playing = true,
            from = remote.playingFrom,
            generated = remote.generated,
            shuffle = remote.shuffle,
            repeat = remote.repeat,
        )
        if (started) {
            c.confirm("Continuing from ${remote.deviceName}")
            Result.success(Unit)
        } else {
            Result.failure(IOException("Could not continue playback here."))
        }
    }

    override suspend fun handoffToPeer(peerId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val c = coordinator ?: return@withContext Result.failure(IllegalStateException("Player not ready"))
        val queue = c.queue.value
        val index = c.index.value
        val snap = c.snapshot.value
        if (queue.isEmpty() || index !in queue.indices) {
            return@withContext Result.failure(IOException("Nothing is playing here to send."))
        }
        val meta = c.queueSyncMeta()
        val settings = c.settings.value
        val pos = snap?.positionMs ?: 0L
        val wasPlaying = snap?.isPlaying == true
        val track = queue[index]
        val push = RemoteCommand.HandoffPush(
            queue = queue.take(MAX_MIRROR_QUEUE),
            index = index.coerceIn(0, (queue.size - 1).coerceAtMost(MAX_MIRROR_QUEUE - 1)),
            positionMs = pos,
            playing = true,
            from = meta.from,
            generated = meta.generated,
            shuffle = settings.shuffle,
            repeat = settings.repeat,
        )
        suppressAutoPauseUntilMs = clock() + HANDOFF_AUTOPAUSE_GRACE_MS
        // Pause & yield local audio BEFORE asking the peer to start: for Spotify on Android,
        // `releaseForHandoff()` stops NativeEngine immediately so it yields Spotify Connect and
        // Desktop's `pullHere()` + `play()` plays out of PC speakers instead of resuming on phone!
        if (wasPlaying || track.provider == ProviderId.SPOTIFY) {
            runCatching { c.releaseForHandoff() }
            if (track.provider == ProviderId.SPOTIFY) {
                delay(SPOTIFY_HANDOFF_SETTLE_MS)
            }
        }
        val result = sendCommand(peerId, push)
        if (result.isSuccess) {
            val peerName = _peers.value.firstOrNull { it.deviceId == peerId }?.name ?: "other device"
            c.confirm("Sent playback to $peerName")
        }
        result
    }

    override suspend fun unpair(peerId: String) = withContext(Dispatchers.IO) {
        val active = sessionsMutex.withLock { sessions.remove(peerId) }
        if (active != null) {
            try {
                runCatching { sendWire(active, SyncWireMessage.Unpair("Unpaired by ${_localDeviceName.value}"), UNPAIR_WRITE_TIMEOUT_MS) }
            } finally {
                active.channel.close()
                active.job.cancel()
            }
        }
        lastSentDigestByPeer.remove(peerId)
        lastReceivedDigestByPeer.remove(peerId)
        removeRemotePlayback(peerId)
        val toSave = stateMutex.withLock {
            ensureDiskLoadedLocked()
            diskState = diskState.copy(peers = diskState.peers.filterNot { it.deviceId == peerId })
            diskState
        }
        persistAsync(toSave)
        publishPeers()
        updateDiscoveryState()
        refreshConnectionState()
    }

    override suspend fun unpairAll() = withContext(Dispatchers.IO) {
        val allPeers = stateMutex.withLock {
            ensureDiskLoadedLocked()
            diskState.peers.map { it.deviceId }
        }
        for (peerId in allPeers) {
            val active = sessionsMutex.withLock { sessions.remove(peerId) }
            if (active != null) {
                try {
                    runCatching { sendWire(active, SyncWireMessage.Unpair("Unpaired"), UNPAIR_WRITE_TIMEOUT_MS) }
                } finally {
                    active.channel.close()
                    active.job.cancel()
                }
            }
            lastSentDigestByPeer.remove(peerId)
            lastReceivedDigestByPeer.remove(peerId)
            removeRemotePlayback(peerId)
        }
        val toSave = stateMutex.withLock {
            diskState = diskState.copy(
                peers = emptyList(),
                lastSyncAtMs = 0L,
                profile = SyncedProfileState(),
                likedTracks = emptyMap(),
                playlists = emptyMap(),
                listeningByDevice = emptyMap(),
                ledgerSeeded = false,
            )
            diskState
        }
        persistAsync(toSave)
        _lastSyncAtMs.value = 0L
        _onboardingSync.value = null
        publishPeers()
        updateDiscoveryState()
        refreshConnectionState()
    }

    override fun clearOnboardingSync() {
        _onboardingSync.value = null
    }

    override fun onNetworkAvailable() {
        if (closed) return
        reconnectWake.trySend(Unit)
        engineScope.launch(Dispatchers.IO) {
            runCatching {
                if (serverEnabled && boundServerPort > 0) {
                    discovery.sendBeacon(localDeviceId, _localDeviceName.value, localPlatform, boundServerPort, probe = false)
                } else if (diskState.peers.isNotEmpty()) {
                    discovery.sendBeacon(localDeviceId, _localDeviceName.value, localPlatform, boundServerPort, probe = true)
                }
            }
        }
    }

    override fun onForegroundChanged(foreground: Boolean) {
        val woke = !this.foreground && foreground
        this.foreground = foreground
        updateDiscoveryState()
        if (!foreground) {
            // Persist any deferred listening updates promptly before Android can freeze/kill us.
            if (diskDirty && diskLoaded) {
                engineScope.launch(Dispatchers.IO) {
                    val snapshot = stateMutex.withLock {
                        if (!diskDirty) null else {
                            diskDirty = false
                            diskState
                        }
                    }
                    if (snapshot != null) store.saveAsync(snapshot)
                }
            }
            return
        }
        if (foreground) {
            reconnectWake.trySend(Unit)
            if (woke) {
                // Immediately verify existing sockets after screen unlock: if the OS/router dropped
                // a TCP socket half-open while locked, tear it down in <=2.5s and reconnect right away!
                engineScope.launch(Dispatchers.IO) {
                    val active = snapshotSessions()
                    if (active.isEmpty()) {
                        if (diskState.peers.isNotEmpty()) {
                            runCatching {
                                discovery.sendBeacon(localDeviceId, _localDeviceName.value, localPlatform, boundServerPort, probe = true)
                            }
                            reconnectWake.trySend(Unit)
                        }
                    } else {
                        for (session in active) {
                            val probeSentAt = clock()
                            val sent = runCatching { sendWire(session, SyncWireMessage.Ping(probeSentAt), WAKE_PROBE_TIMEOUT_MS) }.isSuccess
                            if (!sent) {
                                session.channel.close()
                                continue
                            }
                            engineScope.launch(Dispatchers.IO) {
                                delay(WAKE_PROBE_TIMEOUT_MS)
                                if (!session.channel.isClosed && session.lastActivityAtMs < probeSentAt) {
                                    session.channel.close()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        stopNetworking()
        statePushDebounceJob?.cancel()
        listeningPushDebounceJob?.cancel()
        diskSaveDebounceJob?.cancel()
        playbackMirrorJob?.cancel()
        autoPauseJob?.cancel()
        prefsWatchJob?.cancel()
        offerExpiryJob?.cancel()
        runCatching { flush() }
        for ((_, deferred) in pendingReplies) {
            deferred.cancel()
        }
        pendingReplies.clear()
        engineScope.cancel()
    }

    // -------------------------------------------------------------------------
    // Networking: TCP Server, Discovery, & Auto-Reconnecting Client
    // -------------------------------------------------------------------------

    private fun startDiscoveryListener() {
        discovery.startListening(localDeviceId) { peer ->
            if (peer.port > 0) {
                discoveredAddresses[peer.deviceId] = peer.host to peer.port
            }
            val isPaired = diskState.peers.any { it.deviceId == peer.deviceId }
            if (peer.isProbe && serverEnabled && boundServerPort > 0 && (isPaired || activeOfferSecret != null)) {
                engineScope.launch(Dispatchers.IO) {
                    runCatching { discovery.sendBeacon(localDeviceId, _localDeviceName.value, localPlatform, boundServerPort, probe = false) }
                }
            }
            if (isPaired && peer.port > 0) {
                engineScope.launch(Dispatchers.IO) {
                    runCatching {
                        val toSave = stateMutex.withLock {
                            val updated = diskState.peers.map { p ->
                                if (p.deviceId == peer.deviceId && (p.lastHost != peer.host || p.lastPort != peer.port)) {
                                    p.copy(lastHost = peer.host, lastPort = peer.port)
                                } else {
                                    p
                                }
                            }
                            if (updated != diskState.peers) {
                                diskState = diskState.copy(peers = updated)
                                publishPeers()
                                diskState
                            } else {
                                null
                            }
                        }
                        if (toSave != null) persistAsync(toSave)
                        reconnectWake.trySend(Unit)
                    }
                }
            }
        }
    }

    /**
     * Keeps Android's `WifiManager.MulticastLock` & UDP listener active ONLY when needed:
     * never when unpaired (`peers.isEmpty()`), never in the background on Android, and never once
     * every paired peer is already connected over TCP!
     */
    private fun updateDiscoveryState() {
        val enabled = coordinator?.settings?.value?.sync?.enabled ?: true
        if (closed || !enabled) {
            discovery.stop()
            return
        }
        val shouldListen = if (serverEnabled) {
            diskState.peers.isNotEmpty() || activeOfferSecret != null
        } else {
            val peers = diskState.peers
            foreground && peers.isNotEmpty() && peers.any { !sessions.containsKey(it.deviceId) }
        }
        if (shouldListen) {
            startDiscoveryListener()
        } else {
            discovery.stop()
        }
    }

    private fun startNetworkingIfNeeded() {
        if (closed) return
        val enabled = coordinator?.settings?.value?.sync?.enabled ?: true
        if (!enabled) return

        updateDiscoveryState()

        if (serverEnabled && (diskState.peers.isNotEmpty() || activeOfferSecret != null)) {
            engineScope.launch(Dispatchers.IO) {
                runCatching {
                    ensureServerStartedBlocking()
                    if (boundServerPort > 0) {
                        // Announce on startup so paired phones on Wi-Fi reconnect within <500ms
                        repeat(2) {
                            discovery.sendBeacon(localDeviceId, _localDeviceName.value, localPlatform, boundServerPort, probe = false)
                            delay(800)
                        }
                    }
                }
            }
        }

        if (reconnectLoopJob?.isActive != true && diskState.peers.isNotEmpty()) {
            startClientReconnectLoop()
        }
    }

    private fun stopNetworking() {
        stopPairingOffer()
        discovery.stop()
        reconnectLoopJob?.cancel()
        reconnectLoopJob = null
        serverAcceptJob?.cancel()
        serverAcceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        boundServerPort = 0
        engineScope.launch(Dispatchers.IO) {
            runCatching {
                val all = sessionsMutex.withLock {
                    val list = sessions.values.toList()
                    sessions.clear()
                    list
                }
                for (s in all) {
                    s.channel.close()
                    s.job.cancel()
                }
                _remotePlayback.value = emptyMap()
                _activeRemote.value = null
                publishPeers()
                refreshConnectionState()
            }
        }
    }

    private fun ensureServerStartedBlocking(): Int? {
        if (boundServerPort > 0 && serverSocket?.isClosed == false) return boundServerPort
        synchronized(this) {
            if (boundServerPort > 0 && serverSocket?.isClosed == false) return boundServerPort
            val sock = openServerSocket() ?: return null
            serverSocket = sock
            boundServerPort = sock.localPort
            serverAcceptJob?.cancel()
            serverAcceptJob = engineScope.launch(Dispatchers.IO) {
                acceptLoop(sock)
            }
            return boundServerPort
        }
    }

    private fun openServerSocket(): ServerSocket? {
        if (preferredPort > 0) {
            runCatching {
                return ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(preferredPort))
                }
            }
        }
        return runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(0))
            }
        }.getOrNull()
    }

    private suspend fun acceptLoop(sock: ServerSocket) {
        while (engineScope.isActive && !closed && !sock.isClosed) {
            val client = try {
                sock.accept()
            } catch (_: IOException) {
                if (closed || sock.isClosed) break
                delay(200)
                continue
            }
            engineScope.launch(Dispatchers.IO) {
                handleIncomingSocket(client)
            }
        }
    }

    private suspend fun handleIncomingSocket(client: Socket) {
        try {
            client.tcpNoDelay = true
            client.keepAlive = true
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            val peersSnapshot = stateMutex.withLock {
                ensureDiskLoadedLocked()
                diskState.peers
            }
            val identity = EncryptedChannel.serverHandshake(
                socket = client,
                localDeviceId = localDeviceId,
                localDeviceName = _localDeviceName.value,
                localPlatform = localPlatform,
                activePairSecret = {
                    val secret = activeOfferSecret
                    if (secret != null && clock() < activeOfferExpiresAt) secret else null
                },
                pairedKeyLookup = { peerId ->
                    peersSnapshot.firstOrNull { it.deviceId == peerId }
                        ?.sharedKeyBase64
                        ?.let { runCatching { SyncCrypto.decodeB64Url(it) }.getOrNull() }
                },
            )
            client.soTimeout = READ_TIMEOUT_MS
            if (identity.isNewPairing) {
                // One-time QR offer consumed: immediately invalidate so nobody else can reuse it
                stopPairingOffer()
            }
            val remoteHost = client.inetAddress?.hostAddress
            registerAuthenticatedPeer(identity, remoteHost, 0)
        } catch (_: Exception) {
            runCatching { client.close() }
        }
    }

    private suspend fun connectAndHandshake(
        candidates: List<Pair<String, Int>>,
        expectedServerId: String,
        secretBytes: ByteArray,
        isNewPairing: Boolean,
        fallbackName: String,
    ): Result<Triple<HandshakeIdentity, String, Int>> = coroutineScope {
        val winner = CompletableDeferred<Triple<HandshakeIdentity, String, Int>>()
        val errors = ConcurrentHashMap<String, Throwable>()
        val jobs = candidates.map { (host, port) ->
            async(Dispatchers.IO) {
                val sock = Socket()
                try {
                    sock.tcpNoDelay = true
                    sock.keepAlive = true
                    sock.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                    sock.soTimeout = HANDSHAKE_TIMEOUT_MS
                    val identity = EncryptedChannel.clientHandshake(
                        socket = sock,
                        localDeviceId = localDeviceId,
                        localDeviceName = _localDeviceName.value,
                        localPlatform = localPlatform,
                        expectedServerId = expectedServerId,
                        secretBytes = secretBytes,
                        isNewPairing = isNewPairing,
                    )
                    sock.soTimeout = READ_TIMEOUT_MS
                    if (!winner.complete(Triple(identity, host, port))) {
                        identity.channel.close()
                    }
                } catch (e: CancellationException) {
                    runCatching { sock.close() }
                    throw e
                } catch (e: Exception) {
                    runCatching { sock.close() }
                    errors["$host:$port"] = e
                    // Surface explicit handshake errors immediately (expired code, revoked key, wrong version)
                    if (e is SyncHandshakeException) {
                        winner.completeExceptionally(e)
                    }
                }
            }
        }

        // Wait until either one candidate succeeds or all fail
        val watcher = launch {
            jobs.awaitAll()
            if (!winner.isCompleted) {
                val primary = errors.values.firstOrNull { it is SyncHandshakeException }
                    ?: errors.values.firstOrNull()
                    ?: IOException("Could not reach $fallbackName")
                winner.completeExceptionally(primary)
            }
        }
        try {
            val result = winner.await()
            jobs.forEach { it.cancel() }
            watcher.cancel()
            Result.success(result)
        } catch (e: CancellationException) {
            jobs.forEach { it.cancel() }
            watcher.cancel()
            throw e
        } catch (e: Throwable) {
            jobs.forEach { it.cancel() }
            watcher.cancel()
            Result.failure(e)
        }
    }

    private suspend fun registerAuthenticatedPeer(
        identity: HandshakeIdentity,
        host: String?,
        port: Int,
    ): PairedPeer {
        val now = clock()
        val keyB64 = SyncCrypto.encodeB64Url(identity.persistentSharedKey)
        val (storedPeer, toSave) = stateMutex.withLock {
            ensureDiskLoadedLocked()
            if (!diskState.ledgerSeeded) {
                val c = coordinator
                val lib = library
                if (c != null && lib != null) {
                    seedInitialMetadataLocked(c, lib)
                }
            }
            val existing = diskState.peers.firstOrNull { it.deviceId == identity.peerDeviceId }
            val updatedRecord = StoredPeerRecord(
                deviceId = identity.peerDeviceId,
                name = identity.peerName,
                platform = identity.peerPlatform,
                sharedKeyBase64 = keyB64,
                lastHost = host ?: existing?.lastHost,
                lastPort = if (port > 0) port else (existing?.lastPort ?: 0),
                pairedAtMs = existing?.pairedAtMs?.takeIf { it > 0L } ?: now,
                lastSeenAtMs = now,
            )
            val nextPeers = diskState.peers.filterNot { it.deviceId == identity.peerDeviceId } + updatedRecord
            diskState = diskState.copy(peers = nextPeers)
            updatedRecord to diskState
        }
        persistAsync(toSave)

        val gen = sessionGenCounter.incrementAndGet()
        // Start LAZY so session is guaranteed to be inserted into `sessions` before runSessionLoop reads it!
        val sessionJob = engineScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            runSessionLoop(gen, identity)
        }
        val session = PeerSession(
            gen = gen,
            peerId = identity.peerDeviceId,
            peerName = identity.peerName,
            platform = identity.peerPlatform,
            channel = identity.channel,
            job = sessionJob,
            lastActivityAtMs = now,
        )
        val replaced = sessionsMutex.withLock {
            sessions.put(identity.peerDeviceId, session)
        }
        if (replaced != null) {
            replaced.channel.close()
            replaced.job.cancel()
        }
        sessionJob.start()

        publishPeers()
        updateDiscoveryState()
        refreshConnectionState()

        if (identity.isNewPairing) {
            coordinator?.confirm("Paired with ${identity.peerName}")
        }

        // Kick off initial state push + playback mirror immediately (guarded: a rapid reconnect or
        // Wi-Fi blip may close this socket before the push completes and must never crash the app).
        engineScope.launch(Dispatchers.IO) {
            runCatching {
                pushStateTo(session, force = true)
            }
            currentLocalPlaybackMirror()?.let { mirror ->
                runCatching { sendWire(session, SyncWireMessage.PlaybackMirror(mirror)) }
            }
        }
        return storedPeer.toPairedPeer(connected = true)
    }

    private fun startClientReconnectLoop() {
        reconnectLoopJob?.cancel()
        reconnectLoopJob = engineScope.launch(Dispatchers.IO) {
            var backoffMs = 2_000L
            while (isActive && !closed) {
                try {
                    val enabled = coordinator?.settings?.value?.sync?.enabled ?: true
                    if (!enabled) break

                    val peersToConnect = stateMutex.withLock {
                        diskState.peers.filter { peer ->
                            // Only initiate outbound connections to server-capable peers with a known port
                            // or discovered LAN address (e.g. Android -> Desktop, or Desktop -> Desktop).
                            val discovered = discoveredAddresses[peer.deviceId]
                            val port = discovered?.second ?: peer.lastPort
                            port > 0 && sessionsMutex.withLock { !sessions.containsKey(peer.deviceId) }
                        }
                    }

                    if (peersToConnect.isEmpty()) {
                        backoffMs = 1_500L
                        withTimeoutOrNull(15_000L) { reconnectWake.receive() }
                        continue
                    }

                    // Reset backoff immediately when user wakes / brings app to foreground
                    if (foreground && backoffMs > 5_000L) backoffMs = 1_500L

                    if (!isWifiConnected()) {
                        _state.value = SyncConnectionState.Offline("Waiting for Wi-Fi")
                        withTimeoutOrNull(if (foreground) 8_000L else 20_000L) { reconnectWake.receive() }
                        continue
                    }

                    var anyConnected = false
                    for (peer in peersToConnect) {
                        if (!isActive || closed) break
                        val alreadyUp = sessionsMutex.withLock { sessions.containsKey(peer.deviceId) }
                        if (alreadyUp) continue
                        val key = runCatching { SyncCrypto.decodeB64Url(peer.sharedKeyBase64) }.getOrNull() ?: continue
                        val candidates = LinkedHashSet<Pair<String, Int>>()
                        discoveredAddresses[peer.deviceId]?.let { if (it.second > 0) candidates += it }
                        if (!peer.lastHost.isNullOrBlank() && peer.lastPort > 0) {
                            candidates += peer.lastHost to peer.lastPort
                        }
                        if (candidates.isEmpty()) continue

                        if (sessionsMutex.withLock { sessions.isEmpty() }) {
                            _state.value = SyncConnectionState.Connecting(peer.name)
                        }
                        val res = connectAndHandshake(
                            candidates = candidates.toList(),
                            expectedServerId = peer.deviceId,
                            secretBytes = key,
                            isNewPairing = false,
                            fallbackName = peer.name,
                        )
                        res.fold(
                            onSuccess = { (identity, host, port) ->
                                registerAuthenticatedPeer(identity, host, port)
                                anyConnected = true
                            },
                            onFailure = { err ->
                                if (err is SyncHandshakeException && err.code == SyncHandshakeException.ErrorCode.PEER_REVOKED) {
                                    // Peer unpaired us while we were offline: clean up locally instead of retrying forever!
                                    unpairLocallyOnRevoke(peer.deviceId, peer.name)
                                }
                            },
                        )
                    }

                    if (anyConnected) {
                        backoffMs = 1_500L
                    } else {
                        // Send a UDP probe in case the desktop's DHCP IP changed
                        runCatching { discovery.sendBeacon(localDeviceId, _localDeviceName.value, localPlatform, boundServerPort, probe = true) }
                        refreshConnectionState()
                        val waitMs = if (foreground) backoffMs else maxOf(backoffMs, 20_000L)
                        withTimeoutOrNull(waitMs) { reconnectWake.receive() }
                        backoffMs = (backoffMs * 2).coerceAtMost(20_000L)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    withTimeoutOrNull(backoffMs) { reconnectWake.receive() }
                    backoffMs = (backoffMs * 2).coerceAtMost(25_000L)
                }
            }
        }
    }

    private suspend fun unpairLocallyOnRevoke(peerId: String, peerName: String) {
        val toSave = stateMutex.withLock {
            ensureDiskLoadedLocked()
            diskState = diskState.copy(peers = diskState.peers.filterNot { it.deviceId == peerId })
            diskState
        }
        persistAsync(toSave)
        removeRemotePlayback(peerId)
        publishPeers()
        updateDiscoveryState()
        refreshConnectionState()
        coordinator?.confirm("$peerName unpaired this device")
    }

    // -------------------------------------------------------------------------
    // Per-Peer Session Reader & Heartbeat Loop
    // -------------------------------------------------------------------------

    private suspend fun runSessionLoop(gen: Long, identity: HandshakeIdentity) {
        val peerId = identity.peerDeviceId
        val channel = identity.channel

        val pingJob = engineScope.launch(Dispatchers.IO) {
            while (isActive && !channel.isClosed) {
                val interval = if (foreground || coordinator?.nowPlaying?.value?.isPlaying == true) PING_INTERVAL_MS else IDLE_PING_INTERVAL_MS
                delay(interval)
                val session = sessionsMutex.withLock { sessions[peerId]?.takeIf { it.gen == gen } } ?: break
                // Always attempt a Ping BEFORE closing — Doze timer drift while phone is locked
                // must never self-kill a healthy TCP socket without actually probing it first!
                val ok = runCatching { sendWire(session, SyncWireMessage.Ping(clock())) }.isSuccess
                if (!ok) {
                    channel.close()
                    break
                }
                val timeout = if (foreground) FG_PONG_TIMEOUT_MS else BG_PONG_TIMEOUT_MS
                session.missedPings++
                if (session.missedPings >= 3 && clock() - session.lastActivityAtMs > timeout) {
                    channel.close()
                    break
                }
            }
        }

        try {
            while (engineScope.isActive && !closed && !channel.isClosed) {
                val text = try {
                    channel.receiveText()
                } catch (_: SocketTimeoutException) {
                    val session = sessionsMutex.withLock { sessions[peerId]?.takeIf { it.gen == gen } } ?: break
                    val timeout = if (foreground) FG_PONG_TIMEOUT_MS else BG_PONG_TIMEOUT_MS
                    if (session.missedPings >= 3 && clock() - session.lastActivityAtMs > timeout) break
                    continue
                }
                val msg = runCatching { wireJson.decodeFromString<SyncWireMessage>(text) }.getOrNull() ?: continue
                handleWireMessage(gen, identity, msg)
            }
        } catch (_: CancellationException) {
            // Normal teardown
        } catch (_: Exception) {
            // Dropped socket / Wi-Fi roam / peer closed
        } finally {
            pingJob.cancel()
            channel.close()
            // Strict generation check: a dying stale socket NEVER clears a fresh replacement session!
            val removed = sessionsMutex.withLock {
                val cur = sessions[peerId]
                if (cur != null && cur.gen == gen) {
                    sessions.remove(peerId)
                    true
                } else {
                    false
                }
            }
            if (removed) {
                removeRemotePlayback(peerId)
                publishPeers()
                updateDiscoveryState()
                refreshConnectionState()
                reconnectWake.trySend(Unit)
            }
        }
    }

    private suspend fun handleWireMessage(
        gen: Long,
        identity: HandshakeIdentity,
        msg: SyncWireMessage,
    ) {
        val peerId = identity.peerDeviceId
        val session = sessionsMutex.withLock { sessions[peerId]?.takeIf { it.gen == gen } } ?: return
        session.lastActivityAtMs = clock()
        session.missedPings = 0

        when (msg) {
            is SyncWireMessage.Ping -> {
                runCatching { sendWire(session, SyncWireMessage.Pong(msg.sentAtMs)) }
            }
            is SyncWireMessage.Pong -> {
                val rtt = (clock() - msg.echoSentAtMs).coerceIn(0L, 2_000L)
                session.rttMs = rtt
            }
            is SyncWireMessage.StatePush -> {
                handleIncomingState(session, msg.digest, msg.snapshot)
            }
            is SyncWireMessage.StateAck -> {
                val now = clock()
                _lastSyncAtMs.value = now
                val toSave = stateMutex.withLock {
                    diskState = diskState.copy(
                        lastSyncAtMs = now,
                        peers = diskState.peers.map { if (it.deviceId == peerId) it.copy(lastSeenAtMs = now) else it },
                    )
                    diskState
                }
                persistAsync(toSave)
                refreshConnectionState()
            }
            is SyncWireMessage.AssetRequest -> {
                handleAssetRequest(session, msg.sha256)
            }
            is SyncWireMessage.AssetResponse -> {
                handleAssetResponse(msg.sha256, msg.ext, msg.dataBase64)
            }
            is SyncWireMessage.AssetMissing -> Unit
            is SyncWireMessage.PlaybackMirror -> {
                val localNow = clock()
                val halfRtt = (session.rttMs / 2L).coerceIn(0L, 250L)
                val anchored = msg.state.copy(
                    deviceId = peerId,
                    deviceName = msg.state.deviceName.ifBlank { identity.peerName },
                    receivedAtLocalMs = localNow - halfRtt,
                )
                updateRemotePlayback(peerId, anchored)
            }
            is SyncWireMessage.CommandRequest -> {
                engineScope.launch(Dispatchers.Default) {
                    val reply = executeRemoteCommand(msg.requestId, msg.command)
                    runCatching { sendWire(session, reply) }
                    // Immediately mirror updated playback back to controller
                    currentLocalPlaybackMirror()?.let { mirror ->
                        runCatching { sendWire(session, SyncWireMessage.PlaybackMirror(mirror)) }
                    }
                }
            }
            is SyncWireMessage.CommandReply -> {
                pendingReplies.remove(msg.requestId)?.complete(msg)
            }
            is SyncWireMessage.Unpair -> {
                unpairLocallyOnRevoke(peerId, identity.peerName)
                session.channel.close()
            }
        }
    }

    // -------------------------------------------------------------------------
    // State Sync, Asset Sync & Loop Prevention
    // -------------------------------------------------------------------------

    private fun scheduleStatePush() {
        if (closed) return
        statePushDebounceJob?.cancel()
        statePushDebounceJob = engineScope.launch(Dispatchers.IO) {
            delay(STATE_PUSH_DEBOUNCE_MS)
            for (session in snapshotSessions()) {
                runCatching { pushStateTo(session, force = false) }
            }
        }
    }

    private fun scheduleListeningPush() {
        if (closed) return
        if (listeningPushDebounceJob?.isActive == true) return
        listeningPushDebounceJob = engineScope.launch(Dispatchers.IO) {
            delay(LISTENING_PUSH_DEBOUNCE_MS)
            for (session in snapshotSessions()) {
                runCatching { pushStateTo(session, force = false) }
            }
        }
    }

    @Serializable
    private data class CanonicalContentDigest(
        val profile: SyncedProfileState,
        val likedTracks: Map<String, LwwSetEntry<Track>>,
        val playlists: Map<String, SyncPlaylistRecord>,
        val listeningByDevice: Map<String, ListeningLog>,
    )

    private suspend fun buildSnapshotAndDigest(): Pair<SyncSnapshot, String> = stateMutex.withLock {
        ensureDiskLoadedLocked()
        val c = coordinator
        val lib = library
        val fresh = if (c != null && lib != null) {
            SyncMerger.isFreshInstall(c.settings.value, lib.playlists.value, c.stats.log.value)
        } else {
            false
        }
        val snapshot = SyncSnapshot(
            version = SyncCrypto.PROTOCOL_VERSION,
            senderDeviceId = localDeviceId,
            senderName = _localDeviceName.value,
            senderPlatform = localPlatform,
            freshOnboarding = fresh,
            sentAtMs = clock(),
            profile = diskState.profile,
            likedTracks = diskState.likedTracks,
            playlists = diskState.playlists,
            listeningByDevice = diskState.listeningByDevice,
        )
        // Hash ONLY the synced CRDT data (never senderDeviceId/senderName/senderPlatform) so
        // two converged peers produce the exact same digest and never bounce redundant snapshots!
        val canonical = wireJson.encodeToString(
            CanonicalContentDigest.serializer(),
            CanonicalContentDigest(
                profile = snapshot.profile,
                likedTracks = snapshot.likedTracks,
                playlists = snapshot.playlists,
                listeningByDevice = snapshot.listeningByDevice,
            ),
        )
        val digest = SyncCrypto.sha256Hex(canonical.toByteArray(Charsets.UTF_8))
        snapshot to digest
    }

    private suspend fun pushStateTo(session: PeerSession, force: Boolean) {
        val (snapshot, digest) = buildSnapshotAndDigest()
        if (!force && lastSentDigestByPeer[session.peerId] == digest) return
        _state.value = SyncConnectionState.Syncing(session.peerName)
        sendWire(session, SyncWireMessage.StatePush(digest, snapshot))
        lastSentDigestByPeer[session.peerId] = digest
        refreshConnectionState()
    }

    private suspend fun handleIncomingState(
        session: PeerSession,
        remoteDigest: String,
        remote: SyncSnapshot,
    ) {
        val c = coordinator ?: return
        val lib = library ?: return
        if (lastReceivedDigestByPeer[session.peerId] == remoteDigest) {
            runCatching { sendWire(session, SyncWireMessage.StateAck(remoteDigest)) }
            return
        }
        _state.value = SyncConnectionState.Syncing(session.peerName)

        val wasFresh = SyncMerger.isFreshInstall(c.settings.value, lib.playlists.value, c.stats.log.value)
        val now = clock()
        var missingAssets: List<String> = emptyList()
        lateinit var mergedProfile: SyncedProfileState
        lateinit var mergedLiked: Map<String, LwwSetEntry<Track>>
        lateinit var mergedPlaylists: Map<String, SyncPlaylistRecord>
        lateinit var mergedLedger: Map<String, ListeningLog>
        lateinit var assetsSnapshot: Map<String, String>

        val toSave = stateMutex.withLock {
            ensureDiskLoadedLocked()
            // If this device is fresh and peer is populated, let peer's profile/sets lead cleanly
            mergedProfile = if (wasFresh && !remote.freshOnboarding) {
                SyncMerger.mergeProfile(SyncedProfileState(), remote.profile, now)
            } else {
                SyncMerger.mergeProfile(diskState.profile, remote.profile, now)
            }
            mergedLiked = SyncMerger.mergeLwwSet(diskState.likedTracks, remote.likedTracks, now)
            mergedPlaylists = SyncMerger.mergePlaylists(diskState.playlists, remote.playlists, now)
            mergedLedger = SyncMerger.mergeListeningLedgers(diskState.listeningByDevice, remote.listeningByDevice)
            assetsSnapshot = diskState.localAssetsByHash
            missingAssets = SyncMerger.missingAssetHashes(mergedProfile, mergedPlaylists, assetsSnapshot)

            diskState = diskState.copy(
                lastSyncAtMs = now,
                profile = mergedProfile,
                likedTracks = mergedLiked,
                playlists = mergedPlaylists,
                listeningByDevice = mergedLedger,
                ledgerSeeded = true,
                peers = diskState.peers.map { p ->
                    if (p.deviceId == session.peerId) {
                        p.copy(name = remote.senderName.ifBlank { p.name }, lastSeenAtMs = now)
                    } else {
                        p
                    }
                },
            )
            diskState
        }
        persistAsync(toSave)

        // Apply merged state onto local coordinator, library, and listening stats without echo hooks!
        val prefs = c.settings.value.sync
        c.applySyncedSettings { cur ->
            SyncMerger.applyProfileToSettings(cur, mergedProfile, prefs, assetsSnapshot)
        }
        val materializedPlaylists = SyncMerger.materializePlaylists(mergedLiked, mergedPlaylists, assetsSnapshot)
        lib.replaceSynced(materializedPlaylists)
        val materializedLog = SyncMerger.materializeListeningLog(mergedLedger)
        c.stats.replaceLog(materializedLog)

        lastReceivedDigestByPeer[session.peerId] = remoteDigest
        _lastSyncAtMs.value = now
        runCatching { sendWire(session, SyncWireMessage.StateAck(remoteDigest)) }

        // Request any missing binary profile/playlist artwork images
        for (hash in missingAssets) {
            runCatching { sendWire(session, SyncWireMessage.AssetRequest(hash)) }
        }

        // If we were in Welcome onboarding, emit a clean summary card so the user can jump straight in!
        if (!c.settings.value.onboarded) {
            val s = c.settings.value
            val hadPeerData = !remote.freshOnboarding && (
                s.profileName.isNotBlank() ||
                    materializedPlaylists.isNotEmpty() ||
                    s.favouriteArtists.isNotEmpty() ||
                    materializedLog.songs.isNotEmpty()
                )
            _onboardingSync.value = SyncOnboardingResult(
                peerName = remote.senderName.ifBlank { session.peerName },
                peerPlatform = remote.senderPlatform,
                profileName = s.profileName,
                playlistsCount = materializedPlaylists.count { !it.isOffline },
                artistsCount = (s.favouriteArtists.size + materializedLog.artists.size).coerceAtLeast(s.favouriteArtists.size),
                songsHeardCount = materializedLog.songs.size,
                hadPeerProfile = hadPeerData,
            )
        }

        // If our merged state differs from what the peer sent, push back ONCE so both converge identically
        val (_, mergedDigest) = buildSnapshotAndDigest()
        if (mergedDigest != remoteDigest && lastSentDigestByPeer[session.peerId] != mergedDigest) {
            pushStateTo(session, force = true)
        } else {
            lastSentDigestByPeer[session.peerId] = mergedDigest
        }
        publishPeers()
        refreshConnectionState()
    }

    private suspend fun handleAssetRequest(session: PeerSession, sha256: String) {
        val uri = stateMutex.withLock { diskState.localAssetsByHash[sha256] }
        val found = uri?.let { SyncMerger.describeLocalFileAsset(it) }?.takeIf { it.first.sha256 == sha256 }
        if (found == null) {
            runCatching { sendWire(session, SyncWireMessage.AssetMissing(sha256)) }
            return
        }
        val (ref, bytes) = found
        runCatching {
            sendWire(
                session,
                SyncWireMessage.AssetResponse(
                    sha256 = ref.sha256,
                    ext = ref.ext,
                    dataBase64 = SyncCrypto.encodeB64Url(bytes),
                ),
            )
        }
    }

    private suspend fun handleAssetResponse(sha256: String, ext: String, dataBase64: String) {
        val bytes = runCatching { SyncCrypto.decodeB64Url(dataBase64) }.getOrNull() ?: return
        val localUri = SyncMerger.saveSyncedAsset(profileDir, sha256, ext, bytes) ?: return
        val c = coordinator ?: return
        val lib = library ?: return
        val (quad, toSave) = stateMutex.withLock {
            ensureDiskLoadedLocked()
            val nextAssets = diskState.localAssetsByHash + (sha256 to localUri)
            diskState = diskState.copy(localAssetsByHash = nextAssets)
            Quad(diskState.profile, diskState.likedTracks, diskState.playlists, nextAssets) to diskState
        }
        persistAsync(toSave)
        val (profile, liked, playlists, assets) = quad
        // Re-apply avatar/banner/custom playlist cover URIs now that the image file is on disk
        c.applySyncedSettings { cur ->
            SyncMerger.applyProfileToSettings(cur, profile, cur.sync, assets)
        }
        lib.replaceSynced(SyncMerger.materializePlaylists(liked, playlists, assets))
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    // -------------------------------------------------------------------------
    // Remote Playback Command Execution
    // -------------------------------------------------------------------------

    private suspend fun executeRemoteCommand(requestId: String, command: RemoteCommand): SyncWireMessage.CommandReply {
        val c = coordinator ?: return SyncWireMessage.CommandReply(requestId, false, "Player not ready")
        if (c.isLent) {
            return SyncWireMessage.CommandReply(requestId, false, "Busy showing Your week")
        }
        return try {
            when (command) {
                RemoteCommand.Toggle -> c.toggle()
                RemoteCommand.Play -> c.resume()
                RemoteCommand.Pause -> c.pause()
                RemoteCommand.Next -> c.next()
                RemoteCommand.Previous -> c.previous()
                is RemoteCommand.Seek -> c.seek(command.positionMs.coerceAtLeast(0L))
                is RemoteCommand.SetVolume -> c.setVolume(command.volume.coerceIn(0f, 1f))
                is RemoteCommand.SetShuffle -> c.setShuffle(command.on)
                RemoteCommand.CycleRepeat -> c.cycleRepeat()
                is RemoteCommand.SkipTo -> c.skipTo(command.index)
                is RemoteCommand.PlayTrack -> {
                    val context = command.context.ifEmpty { listOf(command.track) }
                    if (command.startMs > 0L) {
                        val idx = context.indexOfFirst { it.key == command.track.key }.coerceAtLeast(0)
                        c.acceptHandoff(context, idx, command.startMs, playing = true, from = command.from, generated = false)
                    } else {
                        c.play(command.track, context, from = command.from)
                    }
                }
                is RemoteCommand.Enqueue -> c.enqueue(command.track)
                is RemoteCommand.PlayNext -> c.playNext(command.track)
                is RemoteCommand.HandoffPush -> {
                    suppressAutoPauseUntilMs = clock() + HANDOFF_AUTOPAUSE_GRACE_MS
                    val ok = c.acceptHandoff(
                        queue = command.queue,
                        index = command.index,
                        positionMs = command.positionMs,
                        playing = command.playing,
                        from = command.from,
                        generated = command.generated,
                        shuffle = command.shuffle,
                        repeat = command.repeat,
                        waitForStart = false,
                    )
                    if (!ok) {
                        return SyncWireMessage.CommandReply(requestId, false, "Could not play that song on ${_localDeviceName.value}")
                    }
                }
            }
            SyncWireMessage.CommandReply(requestId, true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SyncWireMessage.CommandReply(requestId, false, e.message ?: "Command failed")
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private suspend fun sendWire(
        session: PeerSession,
        msg: SyncWireMessage,
        writeTimeoutMs: Long = DEFAULT_SEND_TIMEOUT_MS,
    ) {
        session.channel.sendText(wireJson.encodeToString(SyncWireMessage.serializer(), msg), writeTimeoutMs)
    }

    private suspend fun broadcastMessage(msg: SyncWireMessage) {
        val active = snapshotSessions()
        for (session in active) {
            runCatching { sendWire(session, msg) }
        }
    }

    private suspend fun snapshotSessions(): List<PeerSession> = sessionsMutex.withLock {
        sessions.values.toList()
    }

    private fun updateRemotePlayback(peerId: String, state: RemotePlaybackState) {
        val next = _remotePlayback.value + (peerId to state)
        _remotePlayback.value = next
        _activeRemote.value = selectActiveRemote(next)
    }

    private fun removeRemotePlayback(peerId: String) {
        val next = _remotePlayback.value - peerId
        _remotePlayback.value = next
        _activeRemote.value = selectActiveRemote(next)
    }

    private fun selectActiveRemote(map: Map<String, RemotePlaybackState>): RemotePlaybackState? =
        map.values.firstOrNull { it.isPlaying }
            ?: map.values.firstOrNull { it.track != null }
            ?: map.values.firstOrNull()

    private fun publishPeers() {
        val activeIds = sessions.keys.toSet()
        _peers.value = diskState.peers.map { it.toPairedPeer(connected = it.deviceId in activeIds) }
    }

    private fun refreshConnectionState() {
        val enabled = coordinator?.settings?.value?.sync?.enabled ?: true
        if (!enabled) {
            _state.value = SyncConnectionState.Idle
            return
        }
        val activeNames = sessions.values.map { it.peerName }
        _state.value = when {
            activeNames.isNotEmpty() -> SyncConnectionState.Connected(activeNames, _lastSyncAtMs.value)
            _pairingOffer.value != null -> SyncConnectionState.Waiting
            diskState.peers.isEmpty() -> SyncConnectionState.Idle
            !isWifiConnected() -> SyncConnectionState.Offline("Connect to Wi-Fi to sync")
            else -> SyncConnectionState.Offline("Waiting for ${diskState.peers.first().name} on Wi-Fi")
        }
    }

    private fun friendlyError(err: Throwable, peerName: String): String = when (err) {
        is SyncHandshakeException -> err.message
        is SocketTimeoutException -> "Could not reach $peerName. Make sure both devices are on the same Wi-Fi and your firewall allows Valen."
        is java.net.ConnectException -> "$peerName refused the connection. Open Valen on $peerName and show a fresh QR code."
        is java.net.NoRouteToHostException -> "No route to $peerName. Check that both devices are on the same Wi-Fi network."
        else -> err.message?.takeIf { it.isNotBlank() && it.length < 140 }
            ?: "Could not connect to $peerName over Wi-Fi."
    }

    companion object {
        const val DEFAULT_TCP_PORT = 47821
        private const val PAIR_OFFER_TTL_MS = 5 * 60_000L
        private const val CONNECT_TIMEOUT_MS = 4_500
        private const val HANDSHAKE_TIMEOUT_MS = 6_000
        private const val READ_TIMEOUT_MS = 15_000
        private const val PING_INTERVAL_MS = 12_000L
        private const val IDLE_PING_INTERVAL_MS = 25_000L
        private const val FG_PONG_TIMEOUT_MS = 55_000L
        private const val BG_PONG_TIMEOUT_MS = 120_000L
        private const val WAKE_PROBE_TIMEOUT_MS = 2_500L
        private const val COMMAND_TIMEOUT_MS = 12_000L
        private const val HANDOFF_COMMAND_TIMEOUT_MS = 20_000L
        private const val STATE_PUSH_DEBOUNCE_MS = 350L
        private const val LISTENING_PUSH_DEBOUNCE_MS = 20_000L
        private const val LISTENING_DISK_SAVE_DEBOUNCE_MS = 30_000L
        private const val DEFAULT_SEND_TIMEOUT_MS = 10_000L
        private const val UNPAIR_WRITE_TIMEOUT_MS = 1_500L
        private const val PLAYBACK_ANCHOR_MS = 10_000L
        private const val SPOTIFY_HANDOFF_SETTLE_MS = 220L
        private const val HANDOFF_AUTOPAUSE_GRACE_MS = 3_500L
        private const val MAX_MIRROR_QUEUE = 120
    }
}
