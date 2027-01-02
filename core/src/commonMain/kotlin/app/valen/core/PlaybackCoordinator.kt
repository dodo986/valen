/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class ProviderSearchResult(
    val provider: ProviderId,
    val tracks: List<Track> = emptyList(),
    val error: String? = null,
)

/** One song in the unified list, with the other services that list the same recording. */
data class SearchHit(
    val track: Track,
    val alsoOn: List<ProviderId> = emptyList(),
)

/** The merged answer to one query: each recording once, plus whichever services failed. */
data class UnifiedSearch(
    val hits: List<SearchHit> = emptyList(),
    val errors: Map<ProviderId, String> = emptyMap(),
) {
    val tracks: List<Track> get() = hits.map { it.track }
}

/**
 * The one notice that is a confirmation rather than a provider's message: the UI shows it as a
 * brief nod and lets it leave, where a failure stays until it is dismissed.
 */
const val NOTICE_QUEUED = "Added to queue"

/**
 * Owns the one queue and the one visible player. Providers are interchangeable behind it: the
 * queue asks the active adapter to play a single song and never cares which service that is.
 */
class PlaybackCoordinator(
    private val providers: List<MusicProvider>,
    private val scope: CoroutineScope,
    private val settingsStore: SettingsStore,
    initial: AppSettings = settingsStore.load(),
    /** Counts listening for the profile's stats; none in tests that do not ask for it. */
    val stats: ListeningStats = ListeningStats(ListeningStore.None),
    /**
     * The clock the coordinator reads: the sleep timer, the listening tick, a start's stale window
     * and the session save; a test's own in tests.
     */
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** The words of the songs that play (Lyprio, then LRCLIB); none in tests that do not ask. */
    val lyrics: LyricsBook = LyricsBook.None,
    /**
     * Playlists kept on this device (the desktop's downloads); null where songs are not kept. A
     * kept song plays from its file through the [ProviderId.LOCAL] adapter, whatever service the
     * queue names it on, so it plays offline and signed out.
     */
    val offline: OfflineShelf? = null,
    /** The link to Discord that shows what plays; null where there is none (Android, tests). */
    val presence: PresenceLink? = null,
    /** This build's version, as Settings and About name it. */
    val version: String = "dev",
    /** New releases from GitHub, and installing them; null where there are none (tests). */
    val updates: Updates? = null,
    /** External-browser sign-in prompt shown on the desktop while connecting; none on Android/tests. */
    val signInPrompt: StateFlow<SignInPrompt?> = MutableStateFlow(null),
    /** Optional keyless song/album/artist enrichment catalog (Genius, Wikidata/Wikipedia, Apple editorial). */
    val trackInfo: TrackInfoCatalog? = null,
    /** Optional keyless lyrics translator. */
    val lyricsTranslator: LyricsTranslator? = null,
    /** Optional AutoEQ headphone database + fitter. */
    val autoEq: AutoEqCatalog? = null,
    /** Optional Last.fm / Libre.fm scrobbler. */
    val scrobble: ScrobbleController? = null,
    /** Optional safe `.zip` backup/restore controller. */
    val backup: BackupController? = null,
    /** Optional FOSS Chromecast / DLNA cast controller. */
    val cast: CastController? = null,
    /** Optional lightweight music video resolver for the Immersive Now Playing stage. */
    val videoResolver: MusicVideoResolver? = null,
    /** Optional encrypted LAN Wi-Fi Sync controller (profile, playlists, taste, and remote control). */
    val sync: SyncController? = null,
    /** Optional hybrid lyrics romanizer (offline algorithmic + network CJK fallback). */
    val lyricsRomanizer: LyricsRomanizer? = null,
    /** Optional SponsorBlock segment lookup for YouTube Music tracks. */
    val sponsorBlock: SponsorBlockCatalog? = null,
    /** Optional live internet radio directory (Radio Browser API). */
    val radio: RadioCatalog? = null,
    /** Optional local folder-tree browser (honoring blacklist/whitelist prefs). */
    val folders: LocalFolderCatalog? = null,
    /** Optional local audio tag editor and MusicBrainz auto-tagger. */
    val tagEditor: TagEditorController? = null,
) {
    /** The playlist the current queue was started from, for the stats; null for anything else. */
    private var playingFrom: String? = null
    /**
     * The queue is a list Valen made (a mix, a radio, "For you"): the listening it gets is counted
     * apart, so the taste never mistakes what the algorithm offered for what the person chose.
     */
    @Volatile private var queueGenerated = false

    /**
     * Songs in the queue that Valen put there to keep it going ([AppSettings.keepPlaying]), by
     * key: like a generated list's, their listening counts as offered, not chosen.
     */
    private val offered: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private var lastTickAt = 0L

    /** The list's own order while shuffle has it in another; null when not shuffled. */
    private var unshuffled: List<Track>? = null

    /**
     * Where a restored song picks up: set at start from the last session, used by the first play
     * (the restored song is shown paused, nothing plays until asked).
     */
    private var resumeAtMs: Long? = null
    private var sessionSavedAt = 0L
    private var lastSavedSessionKey: String? = null
    @Volatile private var foreground = true

    fun setForeground(foreground: Boolean) {
        this.foreground = foreground
    }

    /** The effects on their way to the player: one apply at a time, the latest wins. */
    private var effectsJob: Job? = null

    /** One command decides at a time: MPRIS calls come in on other threads than the window's. */
    private val commands = Mutex()

    /** Guards the queue and the index, which commands and queue edits both change. */
    private val queueLock = Any()

    /** One song starts at a time; a start overtaken before its turn does nothing. */
    private val starting = Mutex()
    @Volatile private var startGen = 0L
    private var startJob: Job? = null
    private var prepareJob: Job? = null

    private val tickerWake = Channel<Unit>(Channel.CONFLATED)
    private val failedProvidersBySlot = object : LinkedHashMap<String, MutableSet<ProviderId>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableSet<ProviderId>>?) = size > 32
    }
    private var failureHandledGen = -1L

    /** Pending cross-provider routes for queued tracks, keyed by original [Track.key]. Guarded by [queueLock]. */
    private val pendingRoute = LinkedHashMap<String, ProviderId>()

    /** Bounded in-memory cache of cross-provider track matches, keyed by [Track.key] + target provider. */
    private val crossMatches = object : LinkedHashMap<String, Track?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Track?>?) = size > 256
    }

    private val byId = providers.associateBy { it.id }

    private val _queue = MutableStateFlow<List<Track>>(emptyList())
    val queue: StateFlow<List<Track>> = _queue.asStateFlow()

    private val _index = MutableStateFlow(-1)
    val index: StateFlow<Int> = _index.asStateFlow()

    private val _active = MutableStateFlow<ProviderId?>(null)
    val active: StateFlow<ProviderId?> = _active.asStateFlow()

    private val _snapshot = MutableStateFlow<PlayerSnapshot?>(null)
    val snapshot: StateFlow<PlayerSnapshot?> = _snapshot.asStateFlow()

    /**
     * [snapshot] without its moving position (always 0 here): it changes only when the song, its
     * state or its length does. Everything but the widgets that show the time should read this —
     * the position moves four times a second, and a screen that collected the whole snapshot was
     * composed again at every move.
     */
    val nowPlaying: StateFlow<PlayerSnapshot?> = _snapshot
        .map { it?.copy(positionMs = 0L) }
        .stateIn(scope, SharingStarted.Eagerly, _snapshot.value?.copy(positionMs = 0L))

    private val settingsLock = Any()
    private val _settings = MutableStateFlow(initial)
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    /** Whether [notice] is a confirmation that leaves by itself, rather than a message to read. */
    private val _confirmation = MutableStateFlow(false)
    val noticeIsConfirmation: StateFlow<Boolean> = _confirmation.asStateFlow()

    /** Optional one-tap undo action paired with the active confirmation notice (e.g. SponsorBlock skip). */
    data class NoticeAction(val label: String, val run: () -> Unit)
    private val _noticeAction = MutableStateFlow<NoticeAction?>(null)
    val noticeAction: StateFlow<NoticeAction?> = _noticeAction.asStateFlow()

    private val _sleep = MutableStateFlow<SleepTimer?>(null)

    /** The sleep timer, while one is set. */
    val sleep: StateFlow<SleepTimer?> = _sleep.asStateFlow()

    /** Active A–B loop for the current song, or null when unset. */
    private val _abLoop = MutableStateFlow<AbLoop?>(null)
    val abLoop: StateFlow<AbLoop?> = _abLoop.asStateFlow()
    @Volatile private var lastAbWrapAt = 0L

    /** SponsorBlock segments fetched for the active YouTube Music track. */
    private val _sponsorSegments = MutableStateFlow<List<SponsorSegment>>(emptyList())
    val sponsorSegments: StateFlow<List<SponsorSegment>> = _sponsorSegments.asStateFlow()
    private val skippedSponsorUuids: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private var sponsorJob: Job? = null
    @Volatile private var lastPodcastResumeSavedAt = 0L

    val sessions: StateFlow<Map<ProviderId, SessionState>> =
        combine(providers.map { it.session }) { states ->
            providers.mapIndexed { i, p -> p.id to states[i] }.toMap()
        }.stateIn(scope, SharingStarted.Eagerly, providers.associate { it.id to SessionState.SignedOut })

    private var lastRaw: PlayerSnapshot? = null
    private var lastRawAt = 0L
    @Volatile private var crossfadedKey: String? = null
    private var crossfadeJob: Job? = null

    /** The fade-out plan last handed to the active adapter, by song key. */
    @Volatile private var sentFadeKey: String? = null
    @Volatile private var sentFadeAtMs: Long? = null
    @Volatile private var sentFadeOverlapMs: Int = 0

    /**
     * The end fade-out planned for the song at [index]: null overlap means no crossfade (off,
     * repeat one, sleep at the end, lent, gapless album, no next song or a short song).
     */
    private fun planFadeFor(index: Int, track: Track, durationMs: Long = track.durationMs): CrossmixPlan {
        val s = _settings.value
        val cfMs = s.effectiveCrossfadeMs()
        if (cfMs <= 0 || s.repeat == RepeatMode.ONE || _sleep.value == SleepTimer.EndOfSong || lent != null) {
            return CrossmixPlan(0, Long.MAX_VALUE)
        }
        val next = synchronized(queueLock) {
            val list = _queue.value
            val ni = when {
                index + 1 in list.indices -> index + 1
                s.repeat == RepeatMode.ALL && list.size > 1 -> 0
                else -> -1
            }
            if (ni >= 0) list[ni] else null
        } ?: return CrossmixPlan(0, Long.MAX_VALUE)
        val mode = s.effectiveCrossfadeMode()
        return CrossmixPlanner.plan(
            current = track.copy(durationMs = durationMs),
            next = next,
            crossfadeMs = cfMs,
            crossmix = mode == CrossfadeMode.CROSSMIX,
            preserveGaplessAlbums = s.crossfadeGaplessAlbums,
        )
    }

    private fun noteFadePlan(trackKey: String, plan: CrossmixPlan) {
        sentFadeKey = trackKey
        sentFadeAtMs = if (plan.overlapMs > 0) plan.startFadeOutAtMs else null
        sentFadeOverlapMs = if (plan.overlapMs > 0) plan.overlapMs else 0
    }

    /**
     * Plays [track] with its end fade when the adapter can pre-arm one ([PlannedPlayback]); every
     * other adapter simply plays it. The plan is recorded as sent either way, so the tick only
     * re-sends it when it really changed.
     */
    private suspend fun playWithPlan(provider: MusicProvider, track: Track, startMs: Long, plan: CrossmixPlan) {
        noteFadePlan(track.key, plan)
        val planned = provider as? PlannedPlayback
        if (planned != null && plan.overlapMs > 0) {
            planned.playPlanned(track, startMs, plan.startFadeOutAtMs, plan.overlapMs)
        } else {
            provider.play(track, startMs)
        }
    }

    /**
     * The song the service that is starting a new one still showed when it was asked to: its own
     * last state, which can be the song before or one it played long ago. Until the service shows
     * something else (at most [STALE_SHOW_MS]) the tick does not put that song back on show over
     * the new one. Copying it used to flip the screen old → new → old on a skip, and through songs
     * nobody had asked for when the service changed.
     */
    @Volatile private var staleKey: String? = null
    @Volatile private var staleSince = 0L

    /**
     * The song the active service was asked to play, as Valen knows it. While the service plays
     * it — the same id, or the same recording under an id of the service's own (Spotify swaps in a
     * regional copy) — this is what is shown, not the service's own description of it: the Web
     * Player describes a song with a cover of another size, which made the same song arrive twice
     * on screen (once starting, once loaded). Gaps (no cover, no album) are filled from the service.
     */
    @Volatile private var asked: Track? = null

    private val _killedProviders = MutableStateFlow<Set<ProviderId>>(emptySet())
    val killedProviders: StateFlow<Set<ProviderId>> = _killedProviders.asStateFlow()

    private val _busyProviders = MutableStateFlow<Set<ProviderId>>(emptySet())
    val busyProviders: StateFlow<Set<ProviderId>> = _busyProviders.asStateFlow()

    private val _reviveTick = MutableStateFlow(0)
    val reviveTick: StateFlow<Int> = _reviveTick.asStateFlow()

    init {
        syncProviderCrossfade()
        initial.session?.let { saved ->
            val at = saved.index.coerceIn(0, (saved.queue.size - 1).coerceAtLeast(0))
            val song = saved.queue.getOrNull(at)
            if (song != null) {
                _queue.value = saved.queue
                _index.value = at
                playingFrom = saved.from
                queueGenerated = saved.generated
                offered.addAll(saved.offered)
                pendingRoute.putAll(saved.routed)
                unshuffled = saved.unshuffled?.takeIf { initial.shuffle }
                resumeAtMs = saved.positionMs.coerceAtLeast(0)
                _snapshot.value = PlayerSnapshot(
                    track = song,
                    isPlaying = false,
                    positionMs = saved.positionMs.coerceAtLeast(0),
                    durationMs = song.durationMs,
                    volume = initial.volume,
                )
                // The restored song's stream is found now, out of the way, so Play starts it at once.
                scope.launch {
                    delay(RESTORE_PREPARE_MS)
                    if (_active.value != null || _queue.value.getOrNull(_index.value)?.key != song.key) return@launch
                    val provider = targetFor(song)?.takeIf { canPlayNow(song) } ?: return@launch
                    try {
                        provider.prepare(song)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Only a head start: Play resolves it again.
                    }
                }
            }
        }
        providers.forEach { provider ->
            if (provider is KillableProvider) {
                if (provider.killed.value) {
                    _killedProviders.value = _killedProviders.value + provider.id
                }
                if (provider.killing.value) {
                    _busyProviders.value = _busyProviders.value + provider.id
                }
                scope.launch {
                    provider.killed.collect { isKilled ->
                        _killedProviders.value = if (isKilled) {
                            _killedProviders.value + provider.id
                        } else {
                            _killedProviders.value - provider.id
                        }
                    }
                }
                scope.launch {
                    provider.killing.collect { busy ->
                        _busyProviders.value = if (busy) {
                            _busyProviders.value + provider.id
                        } else {
                            _busyProviders.value - provider.id
                        }
                    }
                }
            }
            scope.launch {
                var first = true
                provider.player.collect {
                    if (first) { first = false; return@collect }
                    tickerWake.trySend(Unit)
                }
            }
            scope.launch {
                provider.events.collect { event ->
                    if (_active.value != provider.id) return@collect
                    when (event) {
                        is ProviderEvent.TrackEnded -> {
                            // A late end (the song the app already left) is not the end of this one.
                            // The event names its song; the service's own state is only the fallback
                            // (Spotify reports an end once its page is already on another song).
                            val ended = event.key ?: provider.player.value?.track?.key
                            val current = _queue.value.getOrNull(_index.value)
                            if (ended != null && crossfadedKey == ended && crossfadeJob?.isActive == true) {
                                return@collect
                            }
                            val endedTrack = provider.player.value?.track
                            val sameRecording = current != null && endedTrack != null &&
                                endedTrack.provider == current.provider &&
                                recordingKey(endedTrack.title, endedTrack.artist) == recordingKey(current.title, current.artist)
                            if (ended == null || current == null || ended == current.key || sameRecording) next(auto = true)
                        }
                        is ProviderEvent.Failed -> {
                            val (current, pos, gen) = synchronized(queueLock) {
                                Triple(_queue.value.getOrNull(_index.value), _index.value, startGen)
                            }
                            if (current != null && (event.key == null || event.key == current.key)) {
                                val resumePos = _snapshot.value?.takeIf { it.track?.key == current.key }?.positionMs ?: 0L
                                scope.launch {
                                    handlePlaybackFailure(
                                        track = current,
                                        position = pos,
                                        startMs = resumePos,
                                        gen = gen,
                                        failedTarget = provider.id,
                                        message = event.message,
                                    )
                                }
                            } else {
                                say(event.message)
                            }
                        }
                        ProviderEvent.SessionLost -> say("${provider.id.label} session expired")
                    }
                }
            }
        }
        scope.launch {
            var first = true
            _active.collect {
                if (first) { first = false; return@collect }
                tickerWake.trySend(Unit)
            }
        }
        scope.launch {
            var first = true
            _sleep.collect {
                if (first) { first = false; return@collect }
                tickerWake.trySend(Unit)
            }
        }
        scope.launch {
            while (isActive) {
                val activeSnap = _active.value?.let { byId[it]?.player?.value }
                if ((_active.value == null || (activeSnap != null && !activeSnap.isPlaying && !activeSnap.isBuffering)) &&
                    _sleep.value == null
                ) {
                    while (tickerWake.tryReceive().isSuccess) { /* drain coalesced wakes */ }
                    withTimeoutOrNull(5_000L) { tickerWake.receive() }
                } else {
                    delay(if (foreground) 250L else 1_500L)
                }
                (_sleep.value as? SleepTimer.At)?.let { timer ->
                    if (clock() >= timer.endsAt) {
                        _sleep.value = null
                        _active.value?.let { runCatching { byId[it]?.pause() } }
                        saveSession()
                        confirm("Paused by the sleep timer")
                    }
                }
                val id = _active.value ?: continue
                val provider = byId[id] ?: continue
                val raw = provider.player.value ?: continue
                staleKey?.let { stale ->
                    // The service has not moved to the new song yet: keep the new one on show.
                    if (raw.track?.key == stale && clock() - staleSince < STALE_SHOW_MS) continue
                    staleKey = null
                }
                // Sound from the song on show: the run of failures (see [moveOnAfterFailure]) is over.
                if (raw.isPlaying && !raw.isBuffering && raw.error == null && raw.positionMs > 0) failuresInARow = 0
                val now = clock()
                if (raw != lastRaw) {
                    lastRaw = raw
                    lastRawAt = now
                }
                val rate = playbackRate(provider)
                val elapsed = if (raw.isPlaying && !raw.isBuffering) ((now - lastRawAt).coerceAtLeast(0) * rate).toLong() else 0L
                val position = (raw.positionMs + elapsed).coerceAtMost(raw.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
                val shownTrack = asShown(raw.track)
                val isLive = RadioStation.isLiveRadio(shownTrack)
                _snapshot.value = raw.copy(
                    track = shownTrack,
                    positionMs = position,
                    volume = _settings.value.volume,
                    canSeek = if (isLive) false else raw.canSeek,
                    isLive = isLive,
                )
                // A–B Loop enforcement on the current track.
                val activeLoop = _abLoop.value
                if (activeLoop != null && shownTrack != null && activeLoop.trackKey == shownTrack.key &&
                    raw.isPlaying && !raw.isBuffering && activeLoop.shouldWrap(position) &&
                    now - lastAbWrapAt >= AbLoop.WRAP_COOLDOWN_MS
                ) {
                    lastAbWrapAt = now
                    val targetStart = activeLoop.startMs ?: 0L
                    _abLoop.value = activeLoop.copy(loopCount = activeLoop.loopCount + 1)
                    scope.launch { runCatching { seek(targetStart) } }
                }
                // SponsorBlock segment skip for YouTube Music tracks.
                val sbPrefs = _settings.value.sponsorBlock
                if (sbPrefs.enabled && shownTrack != null && shownTrack.provider == ProviderId.YOUTUBE_MUSIC &&
                    raw.isPlaying && !raw.isBuffering && _abLoop.value?.isActive != true
                ) {
                    val seg = _sponsorSegments.value.firstOrNull {
                        it.category in sbPrefs.categories && it.uuid !in skippedSponsorUuids && it.contains(position)
                    }
                    if (seg != null) {
                        skippedSponsorUuids += seg.uuid
                        val totalDur = shownTrack.durationMs.takeIf { it > 0 } ?: raw.durationMs
                        if (totalDur > 0 && seg.endMs >= totalDur - 1_200L) {
                            scope.launch { runCatching { next() } }
                        } else {
                            scope.launch { runCatching { seek(seg.endMs) } }
                        }
                        if (sbPrefs.showNotice) {
                            val noun = when (seg.category) {
                                SponsorCategory.SPONSOR -> "a sponsor"
                                SponsorCategory.INTRO -> "an intro"
                                SponsorCategory.OUTRO -> "an outro"
                                SponsorCategory.SELF_PROMO -> "a promo"
                                SponsorCategory.INTERACTION -> "a reminder"
                                SponsorCategory.PREVIEW -> "a preview"
                                SponsorCategory.FILLER -> "filler"
                                SponsorCategory.MUSIC_OFFTOPIC -> "non-music"
                            }
                            confirm("Skipped $noun", undoLabel = "Undo") {
                                scope.launch { runCatching { seek(seg.startMs) } }
                            }
                        }
                    }
                }
                // Save podcast episode resume position periodically (every 15s to minimize settings writes).
                if (shownTrack != null && raw.isPlaying && !raw.isBuffering &&
                    PodcastDetector.isPodcast(shownTrack, _settings.value.podcasts) &&
                    now - lastPodcastResumeSavedAt >= 15_000L
                ) {
                    lastPodcastResumeSavedAt = now
                    val totalDur = shownTrack.durationMs.takeIf { it > 0 } ?: raw.durationMs
                    val nearEnd = totalDur > 30_000L && position >= totalDur - 15_000L
                    if (nearEnd) {
                        savePodcastResume(shownTrack.key, null)
                    } else if (position >= 5_000L) {
                        savePodcastResume(shownTrack.key, position)
                    }
                }
                // Only time the song really played counts: not paused, not buffering, and never
                // more than a couple of seconds for one tick (a suspended machine is not listening).
                // Private mode stops the counting, not the music.
                val heard = raw.track
                if (heard != null && raw.isPlaying && !raw.isBuffering && lastTickAt > 0 && lent == null &&
                    !_settings.value.privateMode
                ) {
                    stats.count(heard, (now - lastTickAt).coerceIn(0, 2_000), playingFrom, queueGenerated || heard.key in offered)
                }
                scrobble?.onPlaybackState(
                    track = asShown(heard),
                    isPlaying = raw.isPlaying && !raw.isBuffering,
                    positionMs = position,
                    privateMode = _settings.value.privateMode,
                )
                lastTickAt = now
                // Opt-in crossfade / DJ Crossmix: keep the playing stream's end fade armed to the
                // plan, then start the next track before the current one ends.
                val curShown = asShown(heard)
                if (curShown != null) {
                    val curIdx = _index.value
                    // The same length begin() planned with (the track's own; the stream's only
                    // when the track did not name one): a different length here would make the
                    // player think the fade it was armed with changed and reopen the stream.
                    val dur = curShown.durationMs.takeIf { it > 0 } ?: raw.durationMs
                    val plan = planFadeFor(curIdx, curShown, dur)
                    if (raw.isPlaying && !raw.isBuffering && heard?.key == curShown.key) {
                        val planAt = if (plan.overlapMs > 0) plan.startFadeOutAtMs else null
                        val planOverlap = if (plan.overlapMs > 0) plan.overlapMs else 0
                        if (sentFadeKey != curShown.key || sentFadeAtMs != planAt || sentFadeOverlapMs != planOverlap) {
                            sentFadeKey = curShown.key
                            sentFadeAtMs = planAt
                            sentFadeOverlapMs = planOverlap
                            try {
                                (provider as? PlannedPlayback)?.setFadeOutPlan(planAt, planOverlap)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // A plan hint must never stop playback.
                            }
                        }
                    }
                    val leadMs = 1_500L
                    if (_settings.value.effectiveCrossfadeMs() > 0 &&
                        _settings.value.repeat != RepeatMode.ONE && _sleep.value != SleepTimer.EndOfSong &&
                        lent == null && raw.isPlaying && !raw.isBuffering
                    ) {
                        val nextIdx = synchronized(queueLock) {
                            val list = _queue.value
                            when {
                                curIdx + 1 in list.indices -> curIdx + 1
                                _settings.value.repeat == RepeatMode.ALL && list.size > 1 -> 0
                                else -> -1
                            }
                        }
                        val nextTrack = synchronized(queueLock) { _queue.value.getOrNull(nextIdx) }
                        if (nextTrack != null) {
                            val localLead = nextTrack.provider == ProviderId.LOCAL || isKept(nextTrack)
                            val lead = if (localLead) 250L else leadMs
                            if (crossfadedKey == curShown.key && position < plan.startFadeOutAtMs - 2_000L) {
                                crossfadedKey = null
                            }
                            if (crossfadedKey != curShown.key && plan.overlapMs > 0 &&
                                position >= (plan.startFadeOutAtMs - lead).coerceAtLeast(0L)
                            ) {
                                crossfadedKey = curShown.key
                                crossfadeJob?.cancel()
                                crossfadeJob = scope.launch { crossfadeToIndex(nextIdx, plan.overlapMs, fromPlan = true) }
                            }
                        }
                    }
                }
                // The place in the song reaches disk now and then, so a crash loses seconds, not the song.
                if (raw.isPlaying && now - sessionSavedAt >= SESSION_SAVE_MS) saveSession(positionOnly = true)
            }
        }
    }

    /** [playing] as the screen shows it: the song Valen asked for while it is that song (see [asked]). */
    private fun asShown(playing: Track?): Track? {
        val mine = asked ?: return playing
        if (playing == null) return null
        val same = playing.key == mine.key ||
            (playing.provider == mine.provider && recordingKey(playing.title, playing.artist) == recordingKey(mine.title, mine.artist))
        if (!same) return playing
        return mine.copy(
            artworkUrl = mine.artworkUrl ?: playing.artworkUrl,
            album = mine.album ?: playing.album,
            durationMs = mine.durationMs.takeIf { it > 0 } ?: playing.durationMs,
        )
    }

    fun provider(id: ProviderId): MusicProvider? = byId[id]

    /**
     * The streaming services this build has, in their usual order: what sign-ins, the welcome and
     * Settings list. Android leaves Spotify out for now, so it is not offered there at all.
     */
    val services: List<ProviderId> = ProviderId.services.filter { it in byId }

    fun canKill(id: ProviderId): Boolean = byId[id] is KillableProvider

    fun isKilled(id: ProviderId): Boolean = (byId[id] as? KillableProvider)?.killed?.value == true

    suspend fun killProvider(id: ProviderId) {
        val killable = byId[id] as? KillableProvider ?: return
        if (_active.value == id) silence()
        runCatching { killable.killKeepData() }
            .onSuccess { confirm("${id.label} killed, data saved") }
            .onFailure { say(it.message ?: "Could not kill ${id.label}") }
    }

    suspend fun reviveProvider(id: ProviderId) {
        val killable = byId[id] as? KillableProvider ?: return
        runCatching { killable.revive() }
            .onSuccess {
                _reviveTick.value += 1
                confirm("${id.label} revived")
            }
            .onFailure { say(it.message ?: "Could not revive ${id.label}") }
    }

    suspend fun connect(id: ProviderId) {
        runCatching { byId[id]?.connect() }.onFailure { say(it.message ?: "Could not connect") }
    }

    suspend fun disconnect(id: ProviderId) {
        byId[id]?.let { provider ->
            if (_active.value == id) runCatching { provider.pause() }
            runCatching { provider.disconnect() }
        }
    }

    /**
     * Fast single-provider artwork lookup for browse cards (moods & genres). Queries one ready
     * non-local service at a time (YouTube Music first for pure-HTTP speed, then SoundCloud, then
     * any other usable service) and returns as soon as [limit] distinct covers are found. Never
     * wakes Spotify's browser and never waits on slow multi-service fan-out.
     */
    suspend fun quickCovers(query: String, limit: Int = 2): List<String> {
        val q = query.trim()
        if (q.isEmpty() || limit <= 0) return emptyList()
        val preferred = listOf(ProviderId.YOUTUBE_MUSIC, ProviderId.SOUNDCLOUD)
        val candidates = (preferred + byId.keys.filter { it !in preferred && it != ProviderId.LOCAL })
            .mapNotNull { id -> byId[id] }
            .filter { it.playsSignedOut || it.session.value is SessionState.Connected }
        val fetchLimit = (limit * 4).coerceAtLeast(6)
        var partial: List<String> = emptyList()
        for (provider in candidates) {
            val urls = withTimeoutOrNull(4_000L) {
                runCatching { provider.search(q, fetchLimit) }
                    .getOrElse { error ->
                        if (error is CancellationException) throw error
                        emptyList()
                    }
                    .mapNotNull { it.artworkUrl?.takeIf(String::isNotBlank) }
                    .distinct()
                    .take(limit)
            }.orEmpty()
            if (urls.size >= limit) return urls
            if (urls.size > partial.size) partial = urls
        }
        return partial
    }

    suspend fun search(query: String, enabled: Set<ProviderId> = byId.keys): List<ProviderSearchResult> {
        if (query.isBlank()) return emptyList()
        return coroutineScope {
            enabled.mapNotNull { byId[it] }.map { provider ->
                async {
                    runCatching { provider.search(query, 25) }
                        .fold(
                            // A service often lists the same recording twice (an album and a
                            // single upload): one row per title and artist keeps the list honest.
                            onSuccess = { ProviderSearchResult(provider.id, it.distinctRecordings()) },
                            onFailure = { ProviderSearchResult(provider.id, error = it.message ?: "Unavailable") },
                        )
                }
            }.awaitAll()
        }
    }

    /**
     * One query, one list. Every enabled service answers in parallel; the answers are merged into
     * a single list where a recording appears once, no matter how many services have it. The copy
     * that is kept — and therefore played — comes from the service highest in [priority], and the
     * others are reported as [SearchHit.alsoOn] so the row can say so.
     *
     * Rows are ordered by how well they matched (a song both services put first beats one only one
     * service found deep in its list), with the user's order breaking ties. A service that fails
     * is left out of the list and reported in [UnifiedSearch.errors]: one refusal never hides the
     * other services' answers.
     */
    suspend fun unifiedSearch(
        query: String,
        enabled: Set<ProviderId> = byId.keys,
        priority: List<ProviderId> = _settings.value.priority,
    ): UnifiedSearch {
        if (query.isBlank()) return UnifiedSearch()
        // A service that cannot play signed out is asked only when it is the one chosen: its copies
        // could not play, and asking it starts its whole web player (Chrome on the desktop).
        val order = priorityOrder(priority).filter { it in enabled }
            .filter { id -> enabled.size == 1 || byId[id]?.let { it.playsSignedOut || it.session.value is SessionState.Connected } == true }
        if (order.isEmpty()) return UnifiedSearch()

        val answers = coroutineScope {
            order.map { id ->
                async { id to runCatching { byId.getValue(id).search(query, 25) } }
            }.awaitAll()
        }

        val errors = LinkedHashMap<ProviderId, String>()
        // copy key -> every service's copy of it, with where that service ranked it
        val copies = LinkedHashMap<String, MutableList<Copy>>()
        for ((id, answer) in answers) {
            val tracks = answer.getOrElse { error ->
                errors[id] = error.message ?: "Unavailable"
                emptyList()
            }
            val rank = order.indexOf(id)
            tracks.distinctBy(::copyKey).forEachIndexed { position, track ->
                copies.getOrPut(copyKey(track)) { mutableListOf() }
                    .add(Copy(track, position, rank))
            }
        }

        val ranked = copies.values.mapNotNull { group ->
            // A copy that can play now wins over one that cannot (a signed-out Spotify), then the
            // person's order, then the service's own rank.
            val preferred = group.minWith(compareBy({ !canPlayNow(it.track) }, { it.providerRank }, { it.position }))
            // The best place any service put the song, so a great match is not buried because the
            // preferred service ranked its own copy lower.
            val position = group.minOf { it.position }
            val alsoOn = group.map { it.track.provider }
                .filter { it != preferred.track.provider }
                .distinct()
            position to SearchHit(preferred.track, alsoOn)
        }
        val hits = ranked
            .sortedWith(compareBy({ it.first }, { !canPlayNow(it.second.track) }, { order.indexOf(it.second.track.provider) }))
            .map { it.second }
            .take(MAX_UNIFIED_RESULTS)
        return UnifiedSearch(hits, errors)
    }

    /**
     * The service order actually used: the files on this device first (a song you have is the copy
     * that plays), then the user's order, cleaned, then any service missing appended.
     */
    fun priorityOrder(priority: List<ProviderId> = _settings.value.priority): List<ProviderId> {
        val seen = LinkedHashSet<ProviderId>(ProviderId.entries.size)
        if (ProviderId.LOCAL in byId) seen += ProviderId.LOCAL
        priority.forEach { if (it in byId) seen += it }
        ProviderId.entries.forEach { if (it in byId) seen += it }
        return seen.toList()
    }

    /** Reorders the services: the first one wins a song that more than one of them has. */
    /**
     * Forgets what Valen keeps of this person: playback stops, the queue empties, the settings go
     * back to their first-start values (so the welcome shows again) and the listening counted is
     * cleared. Playlists are the library's and pictures are files: the caller clears those. Service
     * sign-ins are the browser's and stay.
     */
    suspend fun clearData() {
        startGen++
        startJob?.cancel()
        prepareJob?.cancel()
        _active.value?.let { id -> runCatching { byId[id]?.pause() } }
        _active.value = null
        _queue.value = emptyList()
        _index.value = -1
        _snapshot.value = null
        playingFrom = null
        queueGenerated = false
        offered.clear()
        pendingRoute.clear()
        forgetKeepPlaying()
        unshuffled = null
        resumeAtMs = null
        radioFrom = null
        radioSeedTrack = null
        _sleep.value = null
        synchronized(settingsLock) {
            latestSession = null
            _settings.value = AppSettings()
            soundState.value = SoundEffects()
            settingsStore.save(_settings.value)
        }
        stats.clear()
        // Protect paired peers from ever receiving a destructive empty wipe after local Clear Data.
        runCatching { sync?.unpairAll() }
    }

    fun setOnboarded(done: Boolean = true) = updateSettings {
        it.copy(
            onboarded = done,
            lastSeenVersion = if (done) (it.lastSeenVersion ?: version) else null,
        )
    }

    fun markVersionSeen(seen: String = version) = updateSettings { it.copy(lastSeenVersion = seen) }

    fun setFavourites(artists: List<String>, songs: List<Track>) =
        updateSettings { it.copy(favouriteArtists = artists.distinctBy(Taste::artistKey).take(50), favouriteSongs = songs.distinctBy { s -> s.key }.take(50)) }

    /** The taste as it stands now: what was said, what was played and skipped, what was refused. */
    fun taste(): Taste = Taste(
        log = stats.log.value,
        favouriteArtists = _settings.value.favouriteArtists,
        favouriteSongs = _settings.value.favouriteSongs,
        dislikedArtists = _settings.value.dislikedArtists,
        hiddenTracks = _settings.value.hiddenTracks,
    )

    /**
     * Builds song lists from the taste, leaning on connected cloud services first, plus followed
     * artists across all connected services; new artists come from the ones the artist pages call
     * related (kept pages first, so a page already seen costs nothing).
     */
    fun mixer(): SmartMixer {
        val mixerTaste by lazy { taste() }
        return SmartMixer(
            search = { query -> unifiedSearch(query).tracks },
            follows = { connectedFollows() },
            related = { name ->
                val connected = connectedServiceIds()
                val page = artists.kept(name) ?: runCatching { artists.open(name) }.getOrNull()
                val list = page?.related.orEmpty()
                val preferred = if (connected.isNotEmpty()) {
                    list.filter { artist -> artist.copies.any { it.provider in connected } }.ifEmpty { list }
                } else {
                    list
                }
                preferred.mapIndexedNotNull { rank, artist ->
                    val copy = artist.copies.firstOrNull { it.provider in connected }
                        ?: artist.copies.firstOrNull()
                        ?: return@mapIndexedNotNull null
                    RelatedArtist(artist.name, copy.provider, copy.id, rank)
                }
            },
            relatedSongs = { artist ->
                val profile = runCatching { artists.profile(artist.provider, artist.id) }.getOrNull()
                if (profile == null || (_settings.value.filterAiSlop && AiSlopFilter.isSlopProfile(profile))) {
                    emptyList()
                } else {
                    profile.topTracks
                }
            },
            artistTop = { name ->
                val currentTaste = mixerTaste
                val knownTitles = currentTaste.knownTitlesFor(name)
                val view = runCatching {
                    val cached = artists.kept(name)
                    if (cached != null && (knownTitles.isEmpty() || cached.popular.any { songTitleKey(it.title) in knownTitles })) {
                        cached
                    } else {
                        artists.open(name, knownTitles = knownTitles)
                    }
                }.getOrNull()
                val popular = view?.popular.orEmpty()
                if (!_settings.value.filterAiSlop || popular.isEmpty()) {
                    popular
                } else {
                    val allowedScripts = SmartMixer.allowedScriptsFor(listOf(name), emptyList(), currentTaste)
                    popular.filter { track ->
                        val scripts = SmartMixer.scriptsOf(track.title) + SmartMixer.scriptsOf(track.artist)
                        scripts.all { it in allowedScripts } && !AiSlopFilter.isSlopTrack(track)
                    }
                }
            },
            cloudForYou = { limit -> cloudForYou(limit) },
            cloudArtistRadio = { name, limit -> cloudArtistRadio(name, limit, prebuiltTaste = mixerTaste) },
            connectedProviders = { connectedServiceIds() },
            filterAiSlop = { _settings.value.filterAiSlop },
            hasArtistPages = providers.any { it is ArtistCatalog },
            workDispatcher = scope.coroutineContext[kotlin.coroutines.ContinuationInterceptor] as? kotlinx.coroutines.CoroutineDispatcher,
        )
    }

    private fun connectedServiceIds(): Set<ProviderId> =
        byId.entries
            .filter { it.key.isService && it.value.session.value is SessionState.Connected }
            .mapTo(HashSet()) { it.key }

    private fun connectedRecommendationCatalogs(): List<RecommendationCatalog> {
        val connected = connectedServiceIds()
        return priorityOrder().mapNotNull { id ->
            if (id in connected) byId[id] as? RecommendationCatalog else null
        }
    }

    /**
     * Services eligible to answer track/artist radio: connected accounts first, then public-API
     * radio catalogs ([RecommendationCatalog.supportsAnonymousRadio], such as YouTube Music and
     * SoundCloud) that are active in priority order. Never queries signed-out account-only catalogs.
     */
    private fun radioRecommendationCatalogs(): List<RecommendationCatalog> {
        val connected = connectedServiceIds()
        val ordered = priorityOrder()
        val live = ordered.mapNotNull { id ->
            if (id in connected) byId[id] as? RecommendationCatalog else null
        }
        val publicRadio = ordered.mapNotNull { id ->
            if (id in connected) return@mapNotNull null
            val cat = byId[id] as? RecommendationCatalog ?: return@mapNotNull null
            if (cat.supportsAnonymousRadio) cat else null
        }
        return live + publicRadio
    }

    private suspend fun connectedFollows(): List<String> {
        val connected = connectedServiceIds()
        if (connected.isEmpty()) return emptyList()
        val seen = LinkedHashSet<String>()
        val out = ArrayList<String>()
        val lists = coroutineScope {
            priorityOrder()
                .filter { it in connected }
                .mapNotNull { byId[it] as? ArtistFollows }
                .map { provider ->
                    async {
                        runCatching {
                            withTimeoutOrNull(CLOUD_REC_TIMEOUT_MS) { provider.followedArtists() }.orEmpty()
                        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
                    }
                }
                .awaitAll()
        }
        for (list in lists) {
            for (raw in list) {
                val clean = raw.trim()
                val key = Taste.artistKey(clean)
                if (clean.isNotEmpty() && key.isNotEmpty() && seen.add(key)) out += clean
            }
        }
        return out
    }

    /** Personalized tracks from all connected cloud services, interleaved in priority order. */
    suspend fun cloudForYou(limit: Int = 40): List<Track> {
        if (limit <= 0) return emptyList()
        val catalogs = connectedRecommendationCatalogs()
        if (catalogs.isEmpty()) return emptyList()
        val lists = coroutineScope {
            catalogs.map { catalog ->
                async {
                    runCatching {
                        withTimeoutOrNull(CLOUD_REC_TIMEOUT_MS) { catalog.forYou(limit) }.orEmpty()
                    }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
                }
            }.awaitAll()
        }
        return interleaveCloud(lists, limit)
    }

    private suspend fun cloudTrackRadio(seeds: List<Track>, limit: Int = 30): List<Track> {
        if (limit <= 0 || seeds.isEmpty()) return emptyList()
        val catalogs = radioRecommendationCatalogs()
        if (catalogs.isEmpty()) return emptyList()
        val radioSeeds = seeds.distinctBy { recordingKey(it.title, it.artist) }.take(3)
        val perSeedLimit = ((limit / radioSeeds.size.coerceAtLeast(1)) + 8).coerceIn(minOf(12, limit), limit)
        val lists = coroutineScope {
            catalogs.map { catalog ->
                async {
                    runCatching {
                        withTimeoutOrNull(CLOUD_REC_TIMEOUT_MS) {
                            val perSeed = coroutineScope {
                                radioSeeds.map { seed ->
                                    async {
                                        val seedOnProvider = if (seed.provider == catalog.provider) {
                                            seed
                                        } else {
                                            val provider = byId[catalog.provider] ?: return@async emptyList()
                                            val hits = provider.search(TrackMatcher.query(seed), 10)
                                                .filter { it.provider == catalog.provider }
                                            TrackMatcher.best(seed, hits) ?: return@async emptyList()
                                        }
                                        catalog.trackRadio(seedOnProvider, perSeedLimit)
                                    }
                                }.awaitAll()
                            }.filter { it.isNotEmpty() }
                            if (perSeed.isNotEmpty()) {
                                return@withTimeoutOrNull interleaveCloud(perSeed, limit)
                            }
                            val primaryArtist = artistsIn(radioSeeds.first().artist).firstOrNull()?.let(Taste::cleanName)
                                ?: return@withTimeoutOrNull emptyList()
                            val artistCatalog = byId[catalog.provider] as? ArtistCatalog
                            if (artistCatalog != null) {
                                val wantedKey = Taste.artistKey(primaryArtist)
                                val artist = artistCatalog.findArtists(primaryArtist, 5)
                                    .firstOrNull { Taste.artistKey(it.name) == wantedKey }
                                    ?: return@withTimeoutOrNull emptyList()
                                catalog.artistRadio(artist.id, limit)
                            } else if (catalog.provider == ProviderId.SOUNDCLOUD) {
                                catalog.artistRadio(primaryArtist, limit)
                            } else {
                                emptyList()
                            }
                        }.orEmpty()
                    }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
                }
            }.awaitAll()
        }
        return interleaveCloud(lists, limit)
    }

    private suspend fun cloudArtistRadio(
        artistName: String,
        limit: Int = 20,
        prebuiltTaste: Taste? = null,
    ): List<Track> {
        if (limit <= 0 || artistName.isBlank()) return emptyList()
        val catalogs = radioRecommendationCatalogs()
        if (catalogs.isEmpty()) return emptyList()
        val kept = artists.kept(artistName)
        val wantedKey = Taste.artistKey(artistName)
        val currentTaste = prebuiltTaste ?: taste()
        val knownTitles = currentTaste.knownTitlesFor(artistName)
        val allowedScripts = SmartMixer.allowedScriptsFor(listOf(artistName), emptyList(), currentTaste)
        val hasScriptContext = currentTaste.favouriteArtists.isNotEmpty() ||
            currentTaste.favouriteTracks.isNotEmpty() ||
            currentTaste.topArtists(1).isNotEmpty()
        val aiFilterOn = _settings.value.filterAiSlop
        val lists = coroutineScope {
            catalogs.map { catalog ->
                async {
                    runCatching {
                        withTimeoutOrNull(CLOUD_REC_TIMEOUT_MS) {
                            val artistCatalog = byId[catalog.provider] as? ArtistCatalog
                            val resolvedProfile: ArtistProfile? = if (artistCatalog != null) {
                                val knownId = kept?.sources?.firstOrNull { it.provider == catalog.provider }?.id
                                if (knownId != null) {
                                    runCatching { artists.profile(catalog.provider, knownId) }.getOrNull()
                                } else {
                                    val matches = artistCatalog.findArtists(artistName, 8)
                                        .filter { Taste.artistKey(it.name) == wantedKey }
                                        .distinctBy { it.id }
                                        .take(3)
                                    val profiles = matches.mapNotNull { m ->
                                        runCatching { artists.profile(catalog.provider, m.id) }.getOrNull()
                                    }
                                    profiles.firstOrNull { p ->
                                        knownTitles.isNotEmpty() && (p.topTracks.any { songTitleKey(it.title) in knownTitles } || p.releases.any { songTitleKey(it.title) in knownTitles })
                                    } ?: profiles.filterNot { aiFilterOn && AiSlopFilter.isSlopProfile(it) }
                                        .maxByOrNull { it.monthlyListeners ?: it.followers ?: it.topTracks.size.toLong() }
                                }
                            } else {
                                null
                            }
                            if (artistCatalog != null) {
                                val profile = resolvedProfile ?: return@withTimeoutOrNull emptyList()
                                if (profile.topTracks.isEmpty() && profile.releases.isEmpty()) {
                                    return@withTimeoutOrNull emptyList()
                                }
                                // Short/ambiguous names (<= 4 chars like "kys") must match at least one
                                // known track when we already have listening history for that artist.
                                if (knownTitles.isNotEmpty() && wantedKey.length <= 4) {
                                    val matched = profile.topTracks.any { songTitleKey(it.title) in knownTitles } ||
                                        profile.releases.any { songTitleKey(it.title) in knownTitles }
                                    if (!matched) return@withTimeoutOrNull emptyList()
                                }
                                if (aiFilterOn && AiSlopFilter.isSlopProfile(profile)) {
                                    return@withTimeoutOrNull emptyList()
                                }
                                if (hasScriptContext && profile.topTracks.isNotEmpty()) {
                                    val foreignCount = profile.topTracks.count { t ->
                                        (SmartMixer.scriptsOf(t.title) + SmartMixer.scriptsOf(t.artist))
                                            .any { it !in allowedScripts }
                                    }
                                    if (foreignCount * 2 >= profile.topTracks.size) {
                                        return@withTimeoutOrNull emptyList()
                                    }
                                }
                                catalog.artistRadio(profile.artist.id, limit)
                            } else if (catalog.provider == ProviderId.SOUNDCLOUD) {
                                // Only query SoundCloud by bare artist name if the name is distinctive
                                // (>= 5 chars) or the user has actually played this artist on SoundCloud.
                                val playedOnSoundcloud = stats.log.value.songs.values.any { s ->
                                    s.provider == ProviderId.SOUNDCLOUD && wantedKey in Taste.creditsOf(s.artist)
                                }
                                if (wantedKey.length < 5 && !playedOnSoundcloud) {
                                    return@withTimeoutOrNull emptyList()
                                }
                                catalog.artistRadio(artistName, limit)
                            } else {
                                emptyList()
                            }
                        }.orEmpty()
                    }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
                }
            }.awaitAll()
        }
        return interleaveCloud(lists, limit)
    }

    private fun interleaveCloud(lists: List<List<Track>>, limit: Int): List<Track> {
        if (lists.isEmpty()) return emptyList()
        val out = ArrayList<Track>(limit)
        val seen = HashSet<String>()
        val longest = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until longest) {
            for (list in lists) {
                val track = list.getOrNull(i) ?: continue
                if (!canPlayNow(track)) continue
                val rec = recordingKey(track.title, track.artist)
                if (rec.isEmpty() || !seen.add(rec)) continue
                out += track
                if (out.size >= limit) return out
            }
        }
        return out
    }

    /**
     * Artists the user follows on [provider] (when that provider is connected and supports
     * [ArtistFollows]), most recent first. Returns empty when signed out or on failure.
     */
    suspend fun followedArtists(provider: ProviderId): List<String> {
        val adapter = byId[provider] as? ArtistFollows ?: return emptyList()
        if (sessions.value[provider] !is SessionState.Connected) return emptyList()
        return try {
            adapter.followedArtists()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy(Taste::artistKey)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Finds artist names matching [query] across artist catalogs, supplemented by primary track
     * credits from [unifiedSearch] so services without artist pages (like SoundCloud) still
     * surface matching artists.
     */
    suspend fun searchArtists(query: String, limit: Int = 12): List<String> {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return emptyList()
        return coroutineScope {
            val catalogDeferred = async {
                runCatching { artists.search(cleaned, limit) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrDefault(emptyList())
                    .map { it.name }
            }
            val tracksDeferred = async {
                runCatching { unifiedSearch(cleaned).tracks }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrDefault(emptyList())
                    .map { it.artist }
            }
            val found = LinkedHashMap<String, String>()
            for (name in catalogDeferred.await()) {
                val trimmed = name.trim()
                if (trimmed.isNotEmpty()) found.putIfAbsent(Taste.artistKey(trimmed), trimmed)
            }
            val needle = cleaned.lowercase()
            for (credit in tracksDeferred.await()) {
                val primary = (artistsIn(credit).firstOrNull()?.let(Taste::cleanName) ?: "").trim()
                if (primary.isNotEmpty() && needle in primary.lowercase()) {
                    found.putIfAbsent(Taste.artistKey(primary), primary)
                }
            }
            found.values.take(limit)
        }
    }

    /** Every connected service with followers/following lists: Spotify, then YouTube Music, then SoundCloud. */
    fun socialProviders(): List<ProviderId> {
        val current = sessions.value
        val candidates = listOf(ProviderId.SPOTIFY) + ProviderId.services.filter { it != ProviderId.SPOTIFY }
        return candidates.distinct().filter { id ->
            byId[id] is SocialProfileCatalog && current[id] is SessionState.Connected
        }
    }

    /** First connected service that exposes public profiles, followers, and following lists. */
    fun socialProvider(): ProviderId? = socialProviders().firstOrNull()

    private inline fun <T> withSocialCatalog(
        provider: ProviderId,
        fallback: T,
        block: (SocialProfileCatalog) -> T,
    ): T {
        val catalog = byId[provider] as? SocialProfileCatalog ?: return fallback
        if (sessions.value[provider] !is SessionState.Connected) return fallback
        return try {
            block(catalog)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            fallback
        }
    }

    /** Signed-in social profile for [provider] (or the active [socialProvider] when null). */
    suspend fun mySocialProfile(provider: ProviderId? = null): SocialProfile? {
        val target = provider ?: socialProvider() ?: return null
        return withSocialCatalog(target, null) { it.myProfile() }
    }

    /** Public profile for [userId] on [provider], or null if unavailable. */
    suspend fun socialProfile(provider: ProviderId, userId: String): SocialProfile? =
        withSocialCatalog(provider, null) { it.userProfile(userId) }

    /** Followers for [userId] (or the signed-in user when null) on [provider]. */
    suspend fun socialFollowers(provider: ProviderId, userId: String? = null): List<SocialPerson> =
        withSocialCatalog(provider, emptyList()) { it.followers(userId) }

    /** Accounts followed by [userId] (or the signed-in user when null) on [provider]. */
    suspend fun socialFollowing(provider: ProviderId, userId: String? = null): List<SocialPerson> =
        withSocialCatalog(provider, emptyList()) { it.following(userId) }

    /** Whether the signed-in account follows [userId] on [provider]; null when unknown. */
    suspend fun isFollowingSocialUser(provider: ProviderId, userId: String): Boolean? =
        withSocialCatalog(provider, null) { it.isFollowingUser(userId) }

    /** Follows or unfollows [userId] on [provider]; returns true when the write succeeded. */
    suspend fun setFollowingSocialUser(provider: ProviderId, userId: String, follow: Boolean): Boolean {
        val catalog = byId[provider] as? SocialProfileCatalog ?: return false
        if (sessions.value[provider] !is SessionState.Connected) return false
        return try {
            catalog.setFollowingUser(userId, follow)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /**
     * The song menu's "Less like this": the artists this song credits are left out of everything
     * Valen makes for the person, until it is undone here (or from another song of theirs).
     */
    fun isDisliked(track: Track): Boolean {
        val disliked = _settings.value.dislikedArtists.mapTo(HashSet(), Taste::artistKey)
        return Taste.creditsOf(track.artist).any { it in disliked }
    }

    /** Flips [isDisliked]: returns true when the artists are now left out. */
    fun toggleDisliked(track: Track): Boolean {
        val keys = Taste.creditsOf(track.artist).toSet()
        val was = isDisliked(track)
        updateSettings { settings ->
            val kept = settings.dislikedArtists.filterNot { Taste.artistKey(it) in keys }
            settings.copy(
                dislikedArtists = (if (was) kept else kept + artistsIn(track.artist))
                    .distinctBy(Taste::artistKey).take(200),
            )
        }
        confirm(if (was) "Valen may recommend them again" else "Less like this")
        return !was
    }

    /** Whether this very upload is never to be recommended again ("Don't recommend this song"). */
    fun isHiddenFromMixes(track: Track): Boolean = track.key in _settings.value.hiddenTracks

    /** Flips [isHiddenFromMixes]: returns true when the song is now left out. */
    fun toggleHiddenFromMixes(track: Track): Boolean {
        val was = isHiddenFromMixes(track)
        updateSettings { settings ->
            settings.copy(
                hiddenTracks = if (was) settings.hiddenTracks - track.key else (settings.hiddenTracks + track.key).takeLast(500),
            )
        }
        confirm(if (was) "This song may be recommended again" else "This song will not be recommended")
        return !was
    }

    /** Black and pink (false), or the colour of the cover that is playing (true). */
    fun setCoverColour(on: Boolean) = updateSettings { it.copy(coverColour = on) }

    fun setProfileName(name: String) = updateSettings { it.copy(profileName = name.take(40)) }

    /** A picture already copied into Valen's own folder, as a file URI; null removes it. */
    fun setAvatar(uri: String?) = updateSettings { it.copy(avatar = uri) }

    fun setBanner(uri: String?) = updateSettings { it.copy(banner = uri) }

    @Volatile private var latestSession: SavedSession? = initial.session

    /**
     * Optional observer notified whenever local user settings change (never on [applySyncedSettings]),
     * allowing Wi-Fi Sync to record per-field LWW timestamps and item tombstones without echo loops.
     */
    @Volatile
    var onLocalSettingsChanged: ((previous: AppSettings, next: AppSettings) -> Unit)? = null

    private fun updateSettings(change: (AppSettings) -> AppSettings) {
        // One atomic step: a change made at the same moment elsewhere (a song starting writes the
        // last service) is never lost, nor does it undo this one.
        val pair = synchronized(settingsLock) {
            val prev = _settings.value
            val next = _settings.updateAndGet { current ->
                change(current.copy(session = latestSession))
            }
            latestSession = next.session
            settingsStore.save(next)
            prev to next
        }
        if (pair.first != pair.second) {
            runCatching { onLocalSettingsChanged?.invoke(pair.first, pair.second) }
        }
    }

    /** Updates device-local Wi-Fi Sync preferences. */
    fun updateSyncPrefs(change: (SyncPrefs) -> SyncPrefs) = updateSettings { it.copy(sync = change(it.sync)) }

    /**
     * Applies merged settings received from Wi-Fi Sync without firing [onLocalSettingsChanged],
     * preserving device-local playback session state.
     */
    fun applySyncedSettings(change: (AppSettings) -> AppSettings) {
        synchronized(settingsLock) {
            val next = _settings.updateAndGet { current ->
                change(current.copy(session = latestSession))
            }
            latestSession = next.session
            settingsStore.save(next)
        }
    }

    /** Exposes queue metadata cleanly for Wi-Fi Sync live playback mirroring. */
    fun queueSyncMeta(): QueueSyncMeta = synchronized(queueLock) {
        val list = _queue.value
        val at = _index.value
        val repeat = _settings.value.repeat
        val canPrev = list.isNotEmpty() && (at > 0 || repeat != RepeatMode.OFF)
        val canNext = list.isNotEmpty() && (at < list.lastIndex || repeat != RepeatMode.OFF || _keepPlaying.value.isNotEmpty())
        QueueSyncMeta(
            from = playingFrom,
            generated = queueGenerated,
            canSkipPrevious = canPrev,
            canSkipNext = canNext,
            lent = lent != null,
        )
    }

    /**
     * Releases active playback cleanly before handing off to a paired peer: pauses locally and,
     * for Spotify, stops the local engine (e.g. Android `NativeEngine`) so it immediately yields
     * Spotify Connect and cannot keep playing on this device while the peer pulls playback.
     */
    suspend fun releaseForHandoff() {
        val activeId = _active.value
        val curSnap = _snapshot.value
        if (activeId == ProviderId.SPOTIFY) {
            commands.withLock {
                startGen++
                startJob?.cancel()
                val at = curSnap?.positionMs?.coerceAtLeast(0L) ?: 0L
                runCatching { byId[ProviderId.SPOTIFY]?.stop() }
                if (curSnap != null) {
                    resumeAtMs = at
                    _snapshot.value = curSnap.copy(isPlaying = false, isBuffering = false, positionMs = at)
                }
            }
        } else {
            runCatching { pause() }
        }
    }

    /**
     * Accepts a playback handoff from a paired peer: loads [queue] at [index] and [positionMs],
     * automatically matching the target track onto a playable service (or local copy on this
     * device) if its original service/file is unavailable here.
     *
     * Set [waitForStart] to `false` for remote RPC handoffs so the caller gets immediate
     * confirmation once the queue is loaded and playback starts buffering, instead of blocking
     * the RPC until audio resolution finishes.
     */
    suspend fun acceptHandoff(
        queue: List<Track>,
        index: Int,
        positionMs: Long,
        playing: Boolean,
        from: String? = null,
        generated: Boolean = false,
        shuffle: Boolean = false,
        repeat: RepeatMode = RepeatMode.OFF,
        waitForStart: Boolean = true,
    ): Boolean {
        if (queue.isEmpty() || lent != null) return false
        val targetIndex = index.coerceIn(0, queue.lastIndex)
        val wanted = queue[targetIndex]
        val finalQueue = if (canPlayNow(wanted)) {
            queue
        } else {
            val copy = playableCopy(wanted)
            if (copy == null) {
                say(
                    if (wanted.provider == ProviderId.LOCAL) {
                        "Couldn't find a playable match for \"${wanted.title}\" here"
                    } else {
                        "Sign in to ${wanted.provider.label} to continue this song here"
                    },
                )
                return false
            }
            confirm("Continuing from ${copy.provider.label}")
            queue.mapIndexed { i, t -> if (i == targetIndex) copy else t }
        }
        val fallbackProvider = priorityOrder().firstOrNull { it != ProviderId.LOCAL && canUseProvider(it) }
        radioFrom = null
        radioSeedTrack = null
        applySyncedSettings { it.copy(shuffle = shuffle, repeat = repeat) }
        val startMs = positionMs.coerceAtLeast(0L)
        val job = commands.withLock {
            synchronized(queueLock) {
                playingFrom = from
                queueGenerated = generated
                offered.clear()
                pendingRoute.clear()
                if (fallbackProvider != null) {
                    for (t in finalQueue) {
                        if (!canPlayNow(t)) pendingRoute[t.key] = fallbackProvider
                    }
                }
                forgetKeepPlaying()
                unshuffled = null
                _queue.value = finalQueue
                if (playing) {
                    begin(targetIndex, startMs = startMs)
                } else {
                    _index.value = targetIndex
                    resumeAtMs = startMs
                    val shown = finalQueue[targetIndex]
                    _snapshot.value = PlayerSnapshot(
                        track = shown,
                        isPlaying = false,
                        isBuffering = false,
                        positionMs = startMs,
                        durationMs = shown.durationMs,
                        volume = _settings.value.volume,
                    )
                    saveSession()
                    null
                }
            }
        }
        if (waitForStart) job?.join()
        return true
    }

    fun setPriority(priority: List<ProviderId>) {
        updateSettings { it.copy(priority = priorityOrder(priority)) }
        // The songs found to follow the queue were picked in the old order.
        synchronized(queueLock) {
            forgetKeepPlaying()
            if (_settings.value.keepPlaying) findMoreToKeepPlaying()
        }
    }

    /** One service's copy of a recording: the track, its place in that service's list, and rank. */
    private class Copy(val track: Track, val position: Int, val providerRank: Int)

    /**
     * Starts [track] inside [context] (the whole list becomes the queue). With shuffle on, the
     * chosen song plays first and the rest of the list follows in a shuffled order.
     *
     * [generated] says the list is one Valen made (a mix, a radio, "For you"): its listening is
     * counted apart from what the person chose. Any other play sets it back to false.
     */
    suspend fun play(track: Track, context: List<Track> = listOf(track), from: String? = null, generated: Boolean = false) {
        // A new queue is no radio: it is not refilled behind the person's back.
        radioFrom = null
        radioSeedTrack = null
        // A song whose service cannot play now (a signed-out Spotify) plays from a service that
        // can, when one has the same recording; otherwise the reason is said and the queue is left
        // as it was. Replacing the queue first left the old song on the stage with the tapped one
        // "up next", and nothing playing.
        if (!canPlayNow(track)) {
            val copy = playableCopy(track)
            // A service this build does not have (Spotify on Android, for now) is not "signed out".
            val absent = track.provider !in byId
            if (copy == null) {
                say(if (absent) "${track.provider.label} is not in this version of Valen, and no other service has this song" else "Sign in to ${track.provider.label} to play this")
                return
            }
            confirm(
                if (absent) "This plays from ${copy.provider.label}"
                else "${track.provider.label} is signed out, so this plays from ${copy.provider.label}",
            )
            play(copy, context.map { if (it.key == track.key) copy else it }, from, generated)
            return
        }
        val job = commands.withLock {
            synchronized(queueLock) {
                playingFrom = from
                queueGenerated = generated
                // A new queue: what was found to follow the old one does not follow this one.
                offered.clear()
                pendingRoute.clear()
                forgetKeepPlaying()
                val list = if (context.any { it.key == track.key }) context else context + track
                if (_settings.value.shuffle && list.size > 1) {
                    unshuffled = list
                    _queue.value = shuffledAround(list, track)
                    begin(0)
                } else {
                    unshuffled = null
                    _queue.value = list
                    begin(list.indexOfFirst { it.key == track.key }.coerceAtLeast(0))
                }
            }
        }
        job?.join()
    }

    /**
     * Shuffle on: the playing song stays where it is as the first of the new order, everything else
     * follows shuffled. Off: the list goes back to its own order (songs added meanwhile at the end),
     * still on the same song.
     */
    fun setShuffle(on: Boolean) {
        synchronized(queueLock) {
        if (_settings.value.shuffle == on) return
        val list = _queue.value
        val current = list.getOrNull(_index.value)
        if (on) {
            if (list.size > 1) {
                unshuffled = list
                _queue.value = if (current != null) shuffledAround(list, current) else list.shuffled()
                if (current != null) _index.value = 0
            }
        } else {
            unshuffled?.let { original ->
                val keys = list.mapTo(HashSet()) { it.key }
                val known = original.mapTo(HashSet()) { it.key }
                val restored = original.filter { it.key in keys } + list.filter { it.key !in known }
                _queue.value = restored
                if (current != null) _index.value = restored.indexOfFirst { it.key == current.key }
            }
            unshuffled = null
        }
        _settings.update { it.copy(shuffle = on) }
        saveSession()
        }
    }

    /** Off → all → one → off, the order every player uses. */
    fun cycleRepeat() = setRepeat(
        when (_settings.value.repeat) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        },
    )

    fun setRepeat(mode: RepeatMode) {
        updateSettings { it.copy(repeat = mode) }
        // A queue that repeats never runs out; one that stops repeating may be near its end.
        synchronized(queueLock) { if (mode == RepeatMode.OFF) findMoreToKeepPlaying() else forgetKeepPlaying() }
    }

    /** [AppSettings.keepPlaying]: on, songs like the queue's end are found to follow it; off, it stops. */
    fun setKeepPlaying(on: Boolean) {
        updateSettings { it.copy(keepPlaying = on) }
        synchronized(queueLock) { if (on) findMoreToKeepPlaying() else forgetKeepPlaying() }
    }

    /** [AppSettings.filterAiSlop]: on, filters AI-generated tracks and content farms from mixes and radio. */
    fun setFilterAiSlop(on: Boolean) {
        updateSettings { it.copy(filterAiSlop = on) }
        synchronized(queueLock) {
            forgetKeepPlaying()
            if (_settings.value.keepPlaying) findMoreToKeepPlaying()
        }
    }

    @Volatile private var likedRecordingsSource: () -> Set<String> = { emptySet() }

    /** Supplies the user's Liked Songs recording keys so Auto Skip's Liked / Not Liked rules stay exact. */
    fun setLikedRecordingsProvider(provider: () -> Set<String>) {
        likedRecordingsSource = provider
    }

    private fun currentLikedRecordings(): Set<String> {
        val fromLibrary = runCatching { likedRecordingsSource() }.getOrDefault(emptySet())
        val fromFavourites = _settings.value.favouriteSongs.mapNotNull { recordingKey(it.title, it.artist).ifEmpty { null } }
        return if (fromFavourites.isEmpty()) fromLibrary else fromLibrary + fromFavourites
    }

    /** Master switch for the quick Auto Skip dropdown. */
    fun setAutoSkipEnabled(on: Boolean) {
        updateSettings { it.copy(autoSkip = it.autoSkip.copy(enabled = on)) }
    }

    /** Toggles one Auto Skip category rule (turns Auto Skip on automatically when adding a rule). */
    fun toggleAutoSkipRule(rule: AutoSkipRule) {
        updateSettings { s ->
            val current = s.autoSkip
            val adding = rule !in current.rules
            val nextRules = if (adding) current.rules + rule else current.rules - rule
            // Liked & Not Liked are mutually exclusive.
            val cleaned = when {
                adding && rule == AutoSkipRule.LIKED -> nextRules - AutoSkipRule.NOT_LIKED
                adding && rule == AutoSkipRule.NOT_LIKED -> nextRules - AutoSkipRule.LIKED
                else -> nextRules
            }
            s.copy(autoSkip = current.copy(enabled = if (adding) true else current.enabled, rules = cleaned))
        }
    }

    /** Toggles a genre in Auto Skip (turns Auto Skip on automatically when adding a genre). */
    fun toggleAutoSkipGenre(genre: String) {
        val clean = genre.trim()
        if (clean.isEmpty()) return
        updateSettings { s ->
            val current = s.autoSkip
            val existing = current.skippedGenres.firstOrNull { it.equals(clean, ignoreCase = true) }
            val next = if (existing != null) current.skippedGenres - existing else current.skippedGenres + clean
            s.copy(autoSkip = current.copy(enabled = if (existing == null) true else current.enabled, skippedGenres = next))
        }
    }

    /** Adds [track] to Auto Skip's skipped songs list and skips it immediately if currently playing. */
    fun addAutoSkipSong(track: Track) {
        val rec = recordingKey(track.title, track.artist)
        if (rec.isEmpty()) return
        updateSettings { s ->
            val current = s.autoSkip
            if (current.skippedSongs.any { it.recordingKey == rec }) {
                s.copy(autoSkip = current.copy(enabled = true))
            } else {
                val entry = SkippedSongEntry(rec, track.title, track.artist)
                s.copy(autoSkip = current.copy(enabled = true, skippedSongs = (listOf(entry) + current.skippedSongs).take(100)))
            }
        }
        val playing = _snapshot.value?.track
        if (playing != null && recordingKey(playing.title, playing.artist) == rec) {
            scope.launch { next(auto = true) }
        }
    }

    fun removeAutoSkipSong(recKey: String) {
        updateSettings { s ->
            s.copy(autoSkip = s.autoSkip.copy(skippedSongs = s.autoSkip.skippedSongs.filterNot { it.recordingKey == recKey }))
        }
    }

    fun clearAutoSkip() {
        updateSettings { it.copy(autoSkip = AutoSkipConfig()) }
    }

    /** Tracks early-skipped by hand during this session, for live adaptive Smart Auto-Skip. */
    private val sessionSkippedArtists = HashMap<String, Int>()
    private val sessionSkippedRecordings = HashSet<String>()
    private var consecutiveManualSkips = 0

    /**
     * Songs like the last ones in the queue, found while its last songs play, to follow it when it
     * runs out ([AppSettings.keepPlaying]). They are not in the queue yet: a song added now still
     * goes before them, and the queue page shows them under it. Empty while there is no end near,
     * the queue repeats, or a radio refills itself anyway.
     */
    private val _keepPlaying = MutableStateFlow<List<Track>>(emptyList())
    val keepPlaying: StateFlow<List<Track>> = _keepPlaying.asStateFlow()
    private var keepPlayingJob: Job? = null

    /** The end of the queue [keepPlaying] was found for (its last songs' keys); another end makes it stale. */
    private var keepPlayingFor: String? = null

    /**
     * Looks for songs to follow the queue when its end is near. Like a radio's refill: the artists
     * of its last songs and those related to them, scored by the taste, none already queued.
     * Called under [queueLock].
     */
    private fun findMoreToKeepPlaying() {
        val settings = _settings.value
        if (!settings.keepPlaying || settings.repeat != RepeatMode.OFF || radioFrom != null || lent != null) return
        val list = _queue.value
        if (list.isEmpty() || _index.value !in list.indices) return
        if (list.size - 1 - _index.value > KEEP_PLAYING_LEFT) {
            // Songs were added since: the end they were found for is far off again.
            forgetKeepPlaying()
            return
        }
        val userChosen = list.filter { it.key !in offered }.takeLast(3)
        val currentOrLast = list.getOrNull(_index.value) ?: list.last()
        val seedTracks = (userChosen + currentOrLast).distinctBy { it.key }.takeLast(RADIO_SEED_SONGS)
        val end = seedTracks
        val endKey = end.joinToString("|") { it.key }
        if (endKey == keepPlayingFor) return
        keepPlayingJob?.cancel()
        keepPlayingFor = endKey
        _keepPlaying.value = emptyList()
        val artists = end.flatMap { artistsIn(it.artist) }.distinctBy(Taste::artistKey)
        if (artists.isEmpty()) return
        val avoidRec = list.mapTo(HashSet()) { recordingKey(it.title, it.artist) }
        val avoidKeys = list.mapTo(HashSet()) { it.key }
        keepPlayingJob = scope.launch {
            val currentTaste = taste()
            val mixEngine = mixer()
            val cloud = mixEngine.filterCloud(
                candidates = cloudTrackRadio(seedTracks, KEEP_PLAYING_SONGS + 10),
                taste = currentTaste,
                limit = KEEP_PLAYING_SONGS,
                avoidRecordings = avoidRec,
                avoidKeys = avoidKeys,
                seedTracks = seedTracks,
            )
            val unheardCloud = cloud.count { !currentTaste.heard(it) }
            val combined = if (cloud.size >= KEEP_PLAYING_SONGS / 2 && unheardCloud >= KEEP_PLAYING_SONGS / 3) {
                cloud
            } else {
                val spec = SmartSpec(sources = setOf(SmartSource.Artists), artists = artists, size = KEEP_PLAYING_SONGS, discovery = 0.72f)
                val fallback = runCatching { mixEngine.build(spec, currentTaste, avoid = avoidKeys + avoidRec) }.getOrDefault(emptyList())
                interleaveCloud(listOf(cloud, fallback), KEEP_PLAYING_SONGS)
            }
            synchronized(queueLock) {
                if (keepPlayingFor != endKey) return@launch
                val have = _queue.value.mapTo(HashSet()) { recordingKey(it.title, it.artist) }
                _keepPlaying.value = combined
                    .filter { recordingKey(it.title, it.artist) !in have && canPlayNow(it) }
                    .distinctBy { recordingKey(it.title, it.artist) }
            }
        }
    }

    /** Drops what was found to follow the queue, and any search for it still on its way. */
    private fun forgetKeepPlaying() {
        keepPlayingJob?.cancel()
        keepPlayingJob = null
        keepPlayingFor = null
        _keepPlaying.value = emptyList()
    }

    /**
     * The queue has run out: the songs found to follow it join it, and the first plays. If they are
     * still being looked for, the last song waits on them and the music goes on once they are
     * found (or stops, if none are). Null when there is nothing to go on with. Called under
     * [queueLock].
     */
    private fun keepGoing(): Job? {
        if (!_settings.value.keepPlaying || _settings.value.repeat != RepeatMode.OFF || lent != null) return null
        if (_keepPlaying.value.isNotEmpty()) return joinKeepPlaying(at = 0)
        findMoreToKeepPlaying()
        val finding = keepPlayingJob?.takeIf { it.isActive } ?: return null
        val endKey = keepPlayingFor
        val queueThen = _queue.value
        val indexThen = _index.value
        return scope.launch {
            finding.join()
            val job = commands.withLock {
                synchronized(queueLock) {
                    // Only if nothing else was started meanwhile: the same queue, still at its end.
                    val still = _queue.value === queueThen && _index.value == indexThen && keepPlayingFor == endKey
                    if (!still || _keepPlaying.value.isEmpty()) null else joinKeepPlaying(at = 0)
                }
            }
            job?.join()
        }
    }

    /**
     * [keepPlaying] joins the end of the queue, offered rather than chosen, and the one at [at]
     * among them plays. Called under [queueLock].
     */
    private fun joinKeepPlaying(at: Int): Job? {
        val more = _keepPlaying.value
        if (at !in more.indices) return null
        val list = _queue.value
        more.forEach { offered += it.key }
        val combined = list + more
        val trim = if (radioFrom == null && unshuffled == null && combined.size > 150 && list.size > 100) {
            list.size - 100
        } else 0
        val finalQueue = if (trim > 0) {
            combined.take(trim).forEach { offered.remove(it.key) }
            combined.drop(trim)
        } else combined
        _queue.value = finalQueue
        unshuffled = unshuffled?.let { it + more }?.let { if (trim > 0) it.drop(trim) else it }
        keepPlayingJob = null
        keepPlayingFor = null
        _keepPlaying.value = emptyList()
        return begin(list.size - trim + at, skipUnplayable = true)
    }

    /** Leaves [track] out of what follows the queue (its row's remove, on the queue page). */
    fun dropFromKeepPlaying(track: Track) {
        synchronized(queueLock) { _keepPlaying.value = _keepPlaying.value.filterNot { it.key == track.key } }
    }

    /** A song of [keepPlaying] tapped on the queue page: they all join the queue, and it plays. */
    suspend fun playFromKeepPlaying(track: Track) {
        val job = commands.withLock {
            synchronized(queueLock) {
                val at = _keepPlaying.value.indexOfFirst { it.key == track.key }
                if (at < 0) null else joinKeepPlaying(at)
            }
        }
        job?.join()
    }

    /**
     * Writes the queue and the place in it to the settings, so the next start shows the same song,
     * paused, where it was left. Called on every change of queue or song, on pause, now and then
     * while playing, and by the platform as the app closes.
     */
    fun saveSession(positionOnly: Boolean = false) {
        // While the player is lent, the session on disk stays the person's own.
        if (lent != null) return
        sessionSavedAt = clock()
        val list = _queue.value
        val at = _index.value
        val session = if (list.isEmpty() || at !in list.indices) null else SavedSession(
            queue = list,
            index = at,
            positionMs = _snapshot.value?.takeIf { it.track?.key == list[at].key }?.positionMs ?: 0L,
            from = playingFrom,
            unshuffled = unshuffled,
            generated = queueGenerated,
            offered = list.mapNotNull { t -> t.key.takeIf { it in offered } }.distinct(),
            routed = pendingRoute.toMap(),
        )
        val key = session?.let { s ->
            "${s.index}:${s.from}:${s.generated}:${s.queue.size}:${s.queue.hashCode()}:${s.unshuffled?.size}:${s.routed.size}"
        }
        if (positionOnly && session != null && key == lastSavedSessionKey) {
            settingsStore.savePosition(session.index, session.positionMs)
            return
        }
        lastSavedSessionKey = key
        synchronized(settingsLock) {
            latestSession = session
            settingsStore.save(_settings.value.copy(session = session))
        }
        if (session != null) settingsStore.savePosition(session.index, session.positionMs)
    }

    /** Flushes any pending async settings/session writes to disk. */
    fun flushSettings() {
        settingsStore.flush()
    }

    /**
     * Plays [track] inside [context] routed through [target], matching each track on [target]
     * lazily as it is played or prepared. Tracks already on [target] play directly.
     */
    suspend fun playVia(
        target: ProviderId,
        track: Track,
        context: List<Track> = listOf(track),
        from: String? = null,
        generated: Boolean = false,
    ) {
        if (!canUseProvider(target)) {
            say(if (target !in byId) "${target.label} is not available" else "Sign in to ${target.label} to play through it")
            return
        }
        radioFrom = null
        radioSeedTrack = null
        val job = commands.withLock {
            synchronized(queueLock) {
                playingFrom = from
                queueGenerated = generated
                offered.clear()
                pendingRoute.clear()
                forgetKeepPlaying()
                val list = if (context.any { it.key == track.key }) context else context + track
                for (t in list) {
                    if (t.provider != target) pendingRoute[t.key] = target
                }
                if (_settings.value.shuffle && list.size > 1) {
                    unshuffled = list
                    _queue.value = shuffledAround(list, track)
                    begin(0)
                } else {
                    unshuffled = null
                    _queue.value = list
                    begin(list.indexOfFirst { it.key == track.key }.coerceAtLeast(0))
                }
            }
        }
        job?.join()
    }

    /**
     * Switches the currently playing track to [target] at the current playback position,
     * matching it before interrupting playback.
     */
    suspend fun switchPlaybackSource(target: ProviderId) {
        val current = synchronized(queueLock) {
            _queue.value.getOrNull(_index.value) ?: _snapshot.value?.track
        } ?: return
        if (current.provider == target && _active.value == target) return
        val targetUsable = if (target == ProviderId.LOCAL) byId[ProviderId.LOCAL] != null else canUseProvider(target)
        if (!targetUsable) {
            say(if (target !in byId) "${target.label} is not available" else "Sign in to ${target.label} to play through it")
            return
        }
        val matched = matchOn(current, target)
        if (matched == null) {
            say("Not found on ${target.label}: ${current.title}")
            return
        }
        val resumeMs = _snapshot.value?.positionMs?.coerceAtLeast(0L) ?: 0L
        val job = commands.withLock {
            synchronized(queueLock) {
                val list = _queue.value
                val curIdx = _index.value.takeIf { it in list.indices && list[it].key == current.key }
                    ?: list.indexOfFirst { it.key == current.key }
                if (curIdx !in list.indices) return@synchronized null
                _queue.value = list.toMutableList().also { it[curIdx] = matched }
                unshuffled = unshuffled?.map { if (it.key == current.key) matched else it }
                pendingRoute.remove(current.key)
                begin(curIdx, startMs = resumeMs)
            }
        }
        job?.join()
    }

    /** Whether [id] can play right now (either signed-out capable or connected, and not killed). */
    fun canUseProvider(id: ProviderId): Boolean =
        !isKilled(id) && byId[id]?.let { it.playsSignedOut || it.session.value is SessionState.Connected } == true

    /** Whether [track] can play in the current queue, accounting for any pending cross-provider route. */
    private fun canPlayInQueue(track: Track): Boolean =
        pendingRoute[track.key]?.let(::canUseProvider) ?: canPlayNow(track)

    /** Matches [track] onto [target] using [TrackMatcher.ACCEPT], caching results per song. */
    private suspend fun matchOn(track: Track, target: ProviderId): Track? {
        if (track.provider == target) return track
        // By the song's own key: [recordingKey] is the same for "Pt. 1" and "(Pt. 2)" of a song.
        val key = "${track.key}|${target.name}"
        synchronized(crossMatches) {
            if (crossMatches.containsKey(key)) return crossMatches[key]
        }
        val query = TrackMatcher.query(track)
        if (query.isBlank()) return null
        val found = try {
            byId[target]?.search(query, 10).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        val best = TrackMatcher.best(track, found.filter { it.provider == target }, TrackMatcher.ACCEPT)
        val enriched = best?.copy(
            artworkUrl = best.artworkUrl ?: track.artworkUrl,
            album = best.album ?: track.album,
        )
        if (enriched != null) {
            synchronized(crossMatches) { crossMatches[key] = enriched }
        }
        return enriched
    }

    /**
     * Makes [position] the song, at once: the index, the active service and the session say so
     * before anything plays. The playing itself is a job of its own, returned for the caller to wait
     * on. Starts go one at a time ([starting]); a start that a newer one overtook gives up before it
     * reaches its service, and every other service is silenced inside the same turn, so whatever the
     * order of a crowd of commands, one song sounds and it is the one the queue points at.
     *
     * Called under [queueLock].
     */
    private fun begin(from: Int, startMs: Long = 0L, skipUnplayable: Boolean = false, skipLocal: Boolean = false): Job? {
        val list = _queue.value
        var at = from
        // Moving through the queue passes songs nothing can play right now (a signed-out Spotify);
        // a song asked for by name says why it will not play instead of staying silent.
        if (skipUnplayable) {
            while (at in list.indices && !canPlayInQueue(list[at])) at++
            if (at !in list.indices) {
                list.getOrNull(from)?.let { say("Sign in to ${it.provider.label} to play the rest of the queue") }
                return null
            }
        }
        val track = list.getOrNull(at) ?: return null
        val routeTo = pendingRoute[track.key]?.takeIf { it != track.provider }
        if (routeTo != null) {
            if (!canUseProvider(routeTo)) {
                say("Sign in to ${routeTo.label} to play this")
                return null
            }
            resumeAtMs = null
            val position = at
            val gen = ++startGen
            _index.value = position
            staleKey = null
            asked = track
            staleSince = clock()
            _active.value = null
            _snapshot.value = _snapshot.value?.takeIf { it.track?.key == track.key }?.copy(positionMs = startMs, isBuffering = true)
                ?: PlayerSnapshot(
                    track = track,
                    isPlaying = false,
                    isBuffering = true,
                    positionMs = startMs,
                    durationMs = track.durationMs,
                    volume = _settings.value.volume,
                )
            saveSession()
            lastRaw = null
            startJob?.cancel()
            prepareJob?.cancel()
            val job = scope.launch {
                starting.withLock {
                    if (gen != startGen) return@withLock
                    byId.values.filter { it.id != routeTo }.forEach { withTimeoutOrNull(1_500L) { runCatching { it.stop() } } }
                    val matched = matchOn(track, routeTo)
                    if (gen != startGen) return@withLock
                    if (matched == null) {
                        say("Not found on ${routeTo.label}: ${track.title}")
                        moveOnAfterFailure(gen)
                        return@withLock
                    }
                    val playTarget = targetFor(matched) ?: run {
                        say("${matched.provider.label} is not available")
                        moveOnAfterFailure(gen)
                        return@withLock
                    }
                    synchronized(queueLock) {
                        if (gen != startGen) return@withLock
                        val curList = _queue.value
                        if (position in curList.indices && curList[position].key == track.key) {
                            _queue.value = curList.toMutableList().also { it[position] = matched }
                            unshuffled = unshuffled?.map { if (it.key == track.key) matched else it }
                        }
                        pendingRoute.remove(track.key)
                        staleKey = playTarget.player.value?.track?.key?.takeIf { it != matched.key }
                        asked = matched
                        staleSince = clock()
                        _active.value = playTarget.id
                        _settings.update { it.copy(lastProvider = matched.provider) }
                        _snapshot.value = PlayerSnapshot(
                            track = matched,
                            isPlaying = false,
                            isBuffering = true,
                            positionMs = startMs,
                            durationMs = matched.durationMs,
                            volume = _settings.value.volume,
                        )
                        saveSession()
                    }
                    byId.values.filter { it.id != playTarget.id }.forEach { withTimeoutOrNull(1_500L) { runCatching { it.stop() } } }
                    try {
                        val fadePlan = planFadeFor(position, matched, matched.durationMs)
                        playTarget.setVolume(_settings.value.volume)
                        playTarget.setLoudnessNormalization(_settings.value.normalizeVolume)
                        if (playTarget.effectSupport == EffectSupport.Full) runCatching { playTarget.setEffects(effectiveSoundFor(matched)) }
                        if (gen != startGen) return@withLock
                        playWithPlan(playTarget, matched, startMs, fadePlan)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        handlePlaybackFailure(
                            track = matched,
                            position = position,
                            startMs = startMs,
                            gen = gen,
                            failedTarget = playTarget.id,
                            message = e.message,
                        )
                    }
                }
                if (gen == startGen) prepareNext(gen)
            }
            startJob = job
            return job
        }
        val target = targetFor(track, skipLocal = skipLocal) ?: run {
            say("${track.provider.label} is not available")
            return null
        }
        if (!canPlayNow(track)) {
            say("Sign in to ${track.provider.label} to play this")
            return null
        }
        resumeAtMs = null
        // Clear previous track's A-B loop and SponsorBlock state on track transition.
        if (_abLoop.value?.trackKey != track.key) _abLoop.value = null
        refreshSponsorSegmentsFor(track)
        val effectiveStartMs = if (startMs == 0L && PodcastDetector.isPodcast(track, _settings.value.podcasts)) {
            _settings.value.podcasts.resumePositionsMs[track.key]?.takeIf { it > 5_000L && (track.durationMs <= 0L || it < track.durationMs - 15_000L) } ?: 0L
        } else {
            startMs
        }
        val position = at
        val gen = ++startGen
        _index.value = position
        // What that service shows now is its last song, not this one: kept off the screen.
        staleKey = target.player.value?.track?.key?.takeIf { it != track.key }
        asked = track
        staleSince = clock()
        // The adapter that plays it: its own service's, or this device's when the song is kept here.
        _active.value = target.id
        _settings.update { it.copy(lastProvider = track.provider) }
        // The new song is on show at once, starting: never "nothing" between two songs. A null here
        // read as "the session is over" on Android, which ended its playback service at every song
        // change and, with the screen off, could not start it again for the next one.
        val isLiveTrack = RadioStation.isLiveRadio(track)
        _snapshot.value = _snapshot.value?.takeIf { it.track?.key == track.key }?.copy(positionMs = effectiveStartMs, isBuffering = true, isLive = isLiveTrack, canSeek = !isLiveTrack)
            ?: PlayerSnapshot(
                track = track,
                isPlaying = false,
                isBuffering = true,
                positionMs = effectiveStartMs,
                durationMs = track.durationMs,
                canSeek = !isLiveTrack,
                volume = _settings.value.volume,
                isLive = isLiveTrack,
            )
        saveSession()
        lastRaw = null
        crossfadedKey = null
        crossfadeJob?.cancel()
        startJob?.cancel()
        prepareJob?.cancel()
        val job = scope.launch {
            starting.withLock {
                if (gen != startGen) return@withLock
                byId.values.filter { it.id != target.id }.forEach { withTimeoutOrNull(1_500L) { runCatching { it.stop() } } }
                try {
                    val fadePlan = if (isLiveTrack) CrossmixPlan(0, Long.MAX_VALUE) else planFadeFor(position, track, track.durationMs)
                    target.setVolume(_settings.value.volume)
                    target.setLoudnessNormalization(_settings.value.normalizeVolume)
                    if (target.effectSupport == EffectSupport.Full) runCatching { target.setEffects(effectiveSoundFor(track)) }
                    if (gen != startGen) return@withLock
                    playWithPlan(target, track, effectiveStartMs, fadePlan)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    handlePlaybackFailure(
                        track = track,
                        position = position,
                        startMs = startMs,
                        gen = gen,
                        failedTarget = target.id,
                        message = e.message,
                    )
                }
            }
            if (gen == startGen) prepareNext(gen)
        }
        startJob = job
        return job
    }

    /**
     * The same recording from a service that can apply the effects (YouTube Music, SoundCloud),
     * swapped in for [track] where it stands in the queue and played from the same place. False
     * when no such copy is found (the reason is said).
     */
    suspend fun playWithEffects(track: Track): Boolean {
        val able = providers.filter { it.id != track.provider && it.effectSupport == EffectSupport.Full && (it.playsSignedOut || it.session.value is SessionState.Connected) }
        if (able.isEmpty()) {
            say("No service here can play it with effects")
            return false
        }
        val key = recordingKey(track.title, track.artist)
        val copy = runCatching { unifiedSearch("${track.title} ${track.artist}", able.map { it.id }.toSet()).tracks }
            .getOrDefault(emptyList())
            .firstOrNull { recordingKey(it.title, it.artist) == key && isSong(track, it) }
        if (copy == null) {
            say("Not found on ${able.joinToString(" or ") { it.id.label }}")
            return false
        }
        val at = _snapshot.value?.takeIf { it.track?.key == track.key }?.positionMs ?: 0L
        val job = commands.withLock {
            synchronized(queueLock) {
                val list = _queue.value
                val i = list.indexOfFirst { it.key == track.key }.takeIf { it >= 0 } ?: _index.value
                if (i !in list.indices) {
                    _queue.value = listOf(copy)
                    begin(0, at)
                } else {
                    _queue.value = list.toMutableList().also { it[i] = copy }
                    unshuffled = unshuffled?.map { if (it.key == track.key) copy else it }
                    begin(i, at)
                }
            }
        }
        job?.join()
        return true
    }

    /** [recordingKey] drops what stands in brackets and never sees the length; the matcher reads both. */
    private fun isSong(track: Track, candidate: Track): Boolean =
        TrackMatcher.score(track, candidate) >= TrackMatcher.ACCEPT

    /** The same recording as [track] from another service (or a real local file here) that can play now. */
    private suspend fun playableCopy(track: Track, excludeProviders: Set<ProviderId> = setOf(track.provider)): Track? {
        val key = recordingKey(track.title, track.artist)
        val query = TrackMatcher.query(track).ifBlank { "${track.title} ${track.artist}".trim() }
        if (query.isBlank()) return null

        // When a remote peer hands off a local file, check if THIS device already has the same
        // local recording on disk before falling back to streaming services.
        if (track.provider == ProviderId.LOCAL) {
            val localMatches = runCatching { byId[ProviderId.LOCAL]?.search(query, 8).orEmpty() }
                .getOrDefault(emptyList())
                .filter { it.id.isNotBlank() && java.io.File(it.id).isFile }
            val localBest = if (key.isNotEmpty()) {
                localMatches.firstOrNull { recordingKey(it.title, it.artist) == key && isSong(track, it) }
            } else {
                null
            } ?: TrackMatcher.best(track, localMatches, TrackMatcher.ACCEPT)
            if (localBest != null) return localBest
        }

        val order = priorityOrder()
        val able = order.mapNotNull { byId[it] }
            .filter { it.id != ProviderId.LOCAL && it.id !in excludeProviders && (it.playsSignedOut || it.session.value is SessionState.Connected) }
        if (able.isEmpty()) return null
        val safeFallbackArt = track.artworkUrl?.takeUnless { it.startsWith("file:", ignoreCase = true) }
        return try {
            val found = unifiedSearch(query, able.map { it.id }.toSet()).tracks
            val exact = if (key.isNotEmpty()) {
                found.filter { recordingKey(it.title, it.artist) == key && isSong(track, it) }
                    .minByOrNull { candidate -> order.indexOf(candidate.provider).let { if (it < 0) Int.MAX_VALUE else it } }
            } else {
                null
            }
            val match = exact ?: TrackMatcher.best(track, found, TrackMatcher.ACCEPT) ?: return null
            match.copy(
                artworkUrl = match.artworkUrl ?: safeFallbackArt,
                album = match.album ?: track.album,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun failureSlotKey(track: Track, position: Int): String {
        val rec = recordingKey(track.title, track.artist).ifEmpty { track.key }
        return "$rec@$position"
    }

    private suspend fun handlePlaybackFailure(
        track: Track,
        position: Int,
        startMs: Long,
        gen: Long,
        failedTarget: ProviderId,
        message: String?,
    ) {
        val slotKey = failureSlotKey(track, position)
        val (triedSnapshot, retryOnline) = synchronized(queueLock) {
            if (gen != startGen || failureHandledGen == gen) return
            failureHandledGen = gen
            val tried = failedProvidersBySlot.getOrPut(slotKey) { LinkedHashSet() }
            tried += failedTarget
            if (failedTarget != ProviderId.LOCAL) tried += track.provider
            val canRetryOnline = failedTarget == ProviderId.LOCAL &&
                track.provider != ProviderId.LOCAL &&
                track.provider !in tried &&
                canUseProvider(track.provider)
            tried.toSet() to canRetryOnline
        }
        if (retryOnline) {
            synchronized(queueLock) {
                if (gen == startGen) {
                    val list = _queue.value
                    if (position in list.indices && list[position].key == track.key) {
                        confirm("Streaming from ${track.provider.label}")
                        begin(position, startMs, skipLocal = true)
                        return
                    }
                }
            }
        }
        val copy = withTimeoutOrNull(6_000L) { playableCopy(track, triedSnapshot) }
        if (copy != null) {
            var switched = false
            synchronized(queueLock) {
                if (gen == startGen) {
                    val list = _queue.value
                    if (position in list.indices && list[position].key == track.key) {
                        _queue.value = list.toMutableList().also { it[position] = copy }
                        unshuffled = unshuffled?.map { if (it.key == track.key) copy else it }
                        confirm("Playing from ${copy.provider.label}")
                        begin(position, startMs)
                        switched = true
                    }
                }
            }
            if (switched) return
        }
        if (gen == startGen) {
            say(message ?: "${track.provider.label} could not play this")
            moveOnAfterFailure(gen)
        }
    }

    /**
     * Artist pages from every service that has them and can be used now (Spotify once signed in,
     * YouTube Music always), put together (see [ArtistDirectory]); beside them the services that
     * only search their own sets by name (SoundCloud), so search finds their playlists too.
     */
    val artists: ArtistDirectory = ArtistDirectory(
        catalogs = {
            providers.filterIsInstance<ArtistCatalog>().filter { c ->
                byId[c.provider]?.let { it.playsSignedOut || it.session.value is SessionState.Connected } == true
            }
        },
        priority = { priorityOrder() },
        playable = { canPlayNow(it) },
        // A set search is public data on these services, so being signed in does not gate it.
        playlistSearches = { providers.filterIsInstance<PlaylistSearch>() },
    )

    /**
     * Whether [track] can play now: kept on this device, or its service can play it (one that needs
     * an account, only once signed in).
     */
    fun canPlayNow(track: Track): Boolean {
        if (isKept(track)) return true
        if (isKilled(track.provider)) return false
        if (track.provider == ProviderId.LOCAL) {
            // Live internet radio streams play through LOCAL without a disk file.
            if (RadioStation.isLiveRadio(track)) return byId[ProviderId.LOCAL] != null
            // A local file path synced or handed off from another device is only playable here if
            // that file actually exists on THIS device's filesystem.
            return byId[ProviderId.LOCAL] != null && track.id.isNotBlank() && java.io.File(track.id).isFile
        }
        val provider = byId[track.provider] ?: return false
        return provider.playsSignedOut || provider.session.value is SessionState.Connected
    }

    /** Whether [track] is a downloaded copy on this device that the device's adapter can play. */
    fun isKept(track: Track): Boolean =
        track.provider != ProviderId.LOCAL && ProviderId.LOCAL in byId && offline?.has(track) == true

    /** The adapter that plays [track]: this device's for a kept song, else its own service's. */
    private fun targetFor(track: Track, skipLocal: Boolean = false): MusicProvider? =
        if (!skipLocal && isKept(track)) byId[ProviderId.LOCAL] else byId[track.provider]

    /** No song: whatever was starting gives up, the service lets go, nothing is shown playing. */
    private fun silence() {
        startGen++
        startJob?.cancel()
        prepareJob?.cancel()
        _active.value?.let { id ->
            byId[id]?.let { p ->
                scope.launch {
                    starting.withLock {
                        withTimeoutOrNull(1_500L) { runCatching { p.stop() } }
                    }
                }
            }
        }
        _active.value = null
        _snapshot.value = null
        _abLoop.value = null
        _sponsorSegments.value = emptyList()
        sponsorJob?.cancel()
    }

    /**
     * The next two songs, so a song ending or a skip (even two quick ones) starts without a wait:
     * the next is looked up and kept whole on disk ([MusicProvider.prepare]); the one after it is
     * only looked up ([MusicProvider.warm]), which costs one request and no bytes. A song kept on
     * this device needs neither.
     */
    private fun prepareNext(gen: Long) {
        refillRadio()
        synchronized(queueLock) { findMoreToKeepPlaying() }
        val list = _queue.value
        if (list.isEmpty()) return
        val at = _index.value
        val wraps = _settings.value.repeat == RepeatMode.ALL && list.size > 1
        fun ahead(n: Int): Track? = (at + n).let { i ->
            list.getOrNull(i) ?: if (wraps) list.getOrNull(i % list.size)?.takeIf { (i % list.size) != at } else null
        }
        val next = ahead(1) ?: return
        val then = ahead(2)?.takeIf { it.key != next.key }
        prepareJob = scope.launch {
            suspend fun resolveQueued(track: Track): Track? {
                val routeTo = synchronized(queueLock) { pendingRoute[track.key]?.takeIf { it != track.provider } } ?: return track
                val matched = matchOn(track, routeTo) ?: return null
                if (gen != startGen) return null
                synchronized(queueLock) {
                    val cur = _queue.value
                    val idx = cur.indexOfFirst { it.key == track.key }
                    if (idx >= 0) {
                        _queue.value = cur.toMutableList().also { it[idx] = matched }
                        unshuffled = unshuffled?.map { if (it.key == track.key) matched else it }
                    }
                    pendingRoute.remove(track.key)
                    saveSession()
                }
                return matched
            }
            if (gen != startGen) return@launch
            val resolvedNext = resolveQueued(next)
            if (resolvedNext != null && gen == startGen) {
                targetFor(resolvedNext)?.let { p -> runCatching { p.prepare(resolvedNext) } }
                if (gen == startGen && _settings.value.lyrics && lyrics.hasSources) {
                    runCatching { lyrics.lyricsFor(resolvedNext) }
                }
            }
            if (then == null || gen != startGen) return@launch
            val resolvedThen = resolveQueued(then) ?: return@launch
            if (isKept(resolvedThen) || gen != startGen) return@launch
            targetFor(resolvedThen)?.let { p -> runCatching { p.warm(resolvedThen) } }
        }
    }

    private suspend fun crossfadeToIndex(at: Int, overlapMs: Int, fromPlan: Boolean) {
        val nextTrack = synchronized(queueLock) {
            _queue.value.getOrNull(at) ?: return
        }
        val target = targetFor(nextTrack) ?: return
        if (!canPlayNow(nextTrack)) return
        val oldTarget = _active.value?.let { byId[it] }
        val prevTrack = _snapshot.value?.track
        val gen = ++startGen
        synchronized(queueLock) {
            _index.value = at
            staleKey = target.player.value?.track?.key?.takeIf { it != nextTrack.key }
            asked = nextTrack
            staleSince = clock()
            _active.value = target.id
            _settings.update { it.copy(lastProvider = nextTrack.provider) }
            _snapshot.value = PlayerSnapshot(
                track = nextTrack,
                isPlaying = true,
                isBuffering = true,
                positionMs = 0L,
                durationMs = nextTrack.durationMs,
                volume = _settings.value.volume,
            )
            saveSession()
        }
        lastRaw = null
        startJob?.cancel()
        prepareJob?.cancel()
        starting.withLock {
            if (gen != startGen) return@withLock
            val others = byId.values.filter { it.id != target.id }
            if (oldTarget != null && oldTarget.id != target.id) {
                scope.launch {
                    delay(overlapMs.toLong())
                    if (gen == startGen) withTimeoutOrNull(1_500L) { runCatching { oldTarget.stop() } }
                }
            } else {
                others.forEach { withTimeoutOrNull(1_500L) { runCatching { it.stop() } } }
            }
            try {
                target.setVolume(_settings.value.volume)
                target.setLoudnessNormalization(_settings.value.normalizeVolume)
                val nextEffects = effectiveSoundFor(nextTrack)
                val currentEffects = effectiveSoundFor(oldTarget?.player?.value?.track ?: prevTrack)
                if (target.effectSupport == EffectSupport.Full && nextEffects != currentEffects) {
                    runCatching { target.setEffects(nextEffects) }
                }
                if (gen != startGen) return@withLock
                val incomingPlan = planFadeFor(at, nextTrack, nextTrack.durationMs)
                val planned = target as? PlannedPlayback
                if (planned != null) {
                    noteFadePlan(nextTrack.key, incomingPlan)
                    planned.crossfadeToPlanned(
                        nextTrack,
                        overlapMs,
                        if (incomingPlan.overlapMs > 0) incomingPlan.startFadeOutAtMs else null,
                        if (incomingPlan.overlapMs > 0) incomingPlan.overlapMs else 0,
                        alignToPlan = fromPlan,
                    )
                } else {
                    // Not planned: the tick hands this song its own end fade once it plays.
                    sentFadeKey = null
                    target.crossfadeTo(nextTrack, overlapMs)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handlePlaybackFailure(
                    track = nextTrack,
                    position = at,
                    startMs = 0L,
                    gen = gen,
                    failedTarget = target.id,
                    message = e.message,
                )
            }
        }
        if (gen == startGen) prepareNext(gen)
    }

    /** Songs warmed lately, by key, with when: each is looked up at most once in [WARM_KEEP_MS]. */
    private val warmed = LinkedHashMap<String, Long>()
    private var warmJob: Job? = null

    /**
     * The person is about to pick [track] (a pointer resting on its row, a finger pressing it, its
     * list opened): its address is looked up now, so the tap starts at once. Cheap and bounded —
     * at most one lookup in flight (a newer hint replaces an older one), each song once in a few
     * minutes, at most [WARM_PER_MINUTE] a minute — so scrolling past rows never floods a service.
     * Songs that need nothing (kept, cached, playing, unplayable) are skipped.
     */
    fun warm(track: Track) {
        val now = clock()
        if (_snapshot.value?.track?.key == track.key || isKept(track) || !canPlayNow(track)) return
        val provider = byId[track.provider] ?: return
        if (provider.isCached(track)) return
        synchronized(warmed) {
            warmed[track.key]?.let { if (now - it < WARM_KEEP_MS) return }
            if (warmed.values.count { now - it < 60_000L } >= WARM_PER_MINUTE) return
            warmed[track.key] = now
            if (warmed.size > 64) warmed.entries.iterator().let { it.next(); it.remove() }
        }
        warmJob?.cancel()
        warmJob = scope.launch { runCatching { provider.warm(track) } }
    }

    /** Warms [track] on [target], matching it across providers first when needed. */
    fun warmVia(track: Track, target: ProviderId) {
        if (!canUseProvider(target)) return
        if (track.provider == target) {
            warm(track)
            return
        }
        val now = clock()
        val warmKey = "${track.key}|${target.name}"
        synchronized(warmed) {
            warmed[warmKey]?.let { if (now - it < WARM_KEEP_MS) return }
            if (warmed.values.count { now - it < 60_000L } >= WARM_PER_MINUTE) return
            warmed[warmKey] = now
            if (warmed.size > 64) warmed.entries.iterator().let { it.next(); it.remove() }
        }
        warmJob?.cancel()
        warmJob = scope.launch {
            val matched = matchOn(track, target) ?: return@launch
            runCatching { byId[matched.provider]?.warm(matched) }
        }
    }

    /** Whether [track] plays with no network: downloaded, or kept whole by its service's cache. */
    fun playsOffline(track: Track): Boolean =
        track.provider != ProviderId.LOCAL && (isKept(track) || byId[track.provider]?.isCached(track) == true)

    suspend fun pause() {
        commands.withLock {
            val id = _active.value ?: return@withLock
            val provider = byId[id] ?: return@withLock
            try {
                provider.pause()
                saveSession()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "${provider.id.label} could not do that")
            }
        }
    }

    suspend fun resume() {
        val job = commands.withLock {
            val id = _active.value ?: run {
                return@withLock synchronized(queueLock) {
                    if (_queue.value.isNotEmpty()) begin(_index.value.coerceIn(0, _queue.value.lastIndex), resumeAtMs ?: 0L) else null
                }
            }
            val provider = byId[id] ?: return@withLock null
            try {
                if (provider.player.value?.isPlaying != true) provider.resume()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "${provider.id.label} could not do that")
            }
            null
        }
        job?.join()
    }

    private fun shouldBlendSkip(): Int {
        val cfMs = _settings.value.effectiveCrossfadeMs()
        if (cfMs <= 0 || lent != null) return 0
        val snap = _snapshot.value ?: return 0
        return if (snap.isPlaying && !snap.isBuffering) minOf(cfMs, 3_000) else 0
    }

    private fun canBlendTo(track: Track?): Boolean =
        track != null && pendingRoute[track.key] == null && canPlayNow(track)

    suspend fun skipTo(position: Int) {
        val job = commands.withLock {
            synchronized(queueLock) {
                val list = _queue.value
                if (position !in list.indices) return@synchronized null
                val blendMs = if (position != _index.value) shouldBlendSkip() else 0
                if (blendMs > 0 && canBlendTo(list[position])) {
                    crossfadedKey = _snapshot.value?.track?.key
                    crossfadeJob?.cancel()
                    crossfadeJob = scope.launch { crossfadeToIndex(position, blendMs, fromPlan = false) }
                    crossfadeJob
                } else {
                    begin(position)
                }
            }
        }
        job?.join()
    }

    suspend fun toggle() {
        val job = commands.withLock {
            val id = _active.value ?: run {
                // Nothing has played yet this run: the song shown (restored from last time) starts
                // where it was left.
                return@withLock synchronized(queueLock) {
                    if (_queue.value.isNotEmpty()) begin(_index.value.coerceIn(0, _queue.value.lastIndex), resumeAtMs ?: 0L) else null
                }
            }
            val provider = byId[id] ?: return@withLock null
            val snap = provider.player.value
            // A service that fails here says so; it never takes the app down with it.
            try {
                if (snap?.isPlaying == true || snap?.isBuffering == true) {
                    provider.pause()
                    saveSession()
                } else {
                    provider.resume()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(e.message ?: "${provider.id.label} could not do that")
            }
            null
        }
        job?.join()
    }

    suspend fun next(auto: Boolean = false) {
        val job = commands.withLock { synchronized(queueLock) { decideNext(auto) } }
        job?.join()
    }

    /** What [next] does, decided under the locks: a job to wait on when a song starts. */
    private fun decideNext(auto: Boolean, failed: Boolean = false): Job? {
        // A song left in its first 30 s (or first 40 %) by hand counts against it in the taste,
        // unless private mode is on: then no skip is held against anything.
        val snap = _snapshot.value
        val leaving = snap?.track
        if (!auto && leaving != null && lent == null && !_settings.value.privateMode) {
            val early = minOf(30_000L, (snap.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE) * 2 / 5)
            if (snap.positionMs < early) {
                stats.skip(leaving)
                recordingKey(leaving.title, leaving.artist).takeIf { it.isNotEmpty() }?.let { sessionSkippedRecordings += it }
                Taste.creditsOf(leaving.artist).forEach { credit ->
                    sessionSkippedArtists[credit] = (sessionSkippedArtists[credit] ?: 0) + 1
                }
                consecutiveManualSkips++
                if (consecutiveManualSkips >= 2 && (queueGenerated || radioFrom != null)) {
                    forgetKeepPlaying()
                    findMoreToKeepPlaying()
                }
            } else {
                consecutiveManualSkips = 0
                Taste.creditsOf(leaving.artist).forEach { sessionSkippedArtists.remove(it) }
            }
        } else if (auto && leaving != null) {
            consecutiveManualSkips = 0
            Taste.creditsOf(leaving.artist).forEach { sessionSkippedArtists.remove(it) }
        }
        // A sleep timer set to the end of the song stops here: the next song waits, paused at its start.
        if (auto && _sleep.value == SleepTimer.EndOfSong) {
            _sleep.value = null
            val list = _queue.value
            val after = _index.value + 1
            val park = when {
                // Repeat one: the song that ended is the one waiting.
                !failed && _settings.value.repeat == RepeatMode.ONE && _index.value in list.indices -> _index.value
                after in list.indices -> after
                _settings.value.repeat != RepeatMode.OFF && list.isNotEmpty() -> 0
                else -> _index.value
            }
            val parked = parkAt(park)
            confirm("Paused by the sleep timer")
            return parked
        }
        // Repeat one replays the song when it ends by itself; a press of next still moves on, and so
        // does a song that failed (replaying it would only fail again).
        if (auto && !failed && _settings.value.repeat == RepeatMode.ONE && _index.value in _queue.value.indices) {
            return begin(_index.value)
        }
        val list = _queue.value
        var next = _index.value + 1
        // Auto Skip (user's quick dropdown rules) + always-on default queue hygiene.
        if (auto && !failed && next in list.indices) {
            val currentTaste = taste()
            val settingsNow = _settings.value
            val generated = queueGenerated || radioFrom != null
            val seeds = listOfNotNull(radioSeedTrack?.artist, leaving?.artist)
            val likedRecs = if (settingsNow.autoSkip.enabled &&
                (AutoSkipRule.LIKED in settingsNow.autoSkip.rules || AutoSkipRule.NOT_LIKED in settingsNow.autoSkip.rules)
            ) {
                currentLikedRecordings()
            } else {
                emptySet()
            }
            val sourceFrom = settingsNow.session?.from
            var skippedCount = 0
            var lastSkippedTrack: Track? = null
            var lastReason: String? = null
            while (next in list.indices && skippedCount < SmartAutoSkip.MAX_CONSECUTIVE_SKIPS) {
                val candidate = list[next]
                if (!canPlayInQueue(candidate)) {
                    next++
                    continue
                }
                val decision = SmartAutoSkip.decide(
                    track = candidate,
                    previousTrack = leaving,
                    taste = currentTaste,
                    settings = settingsNow,
                    sessionSkippedArtists = sessionSkippedArtists,
                    sessionSkippedRecordings = sessionSkippedRecordings,
                    generatedQueue = generated,
                    seedArtists = seeds,
                    likedRecordingKeys = likedRecs,
                    sourceFrom = sourceFrom,
                ) ?: break
                lastSkippedTrack = candidate
                lastReason = decision.reason
                skippedCount++
                next++
            }
            if (skippedCount > 0 && lastSkippedTrack != null) {
                val notice = if (skippedCount == 1) {
                    "Skipped · ${lastSkippedTrack.title} ($lastReason)"
                } else {
                    "Skipped $skippedCount songs ($lastReason)"
                }
                confirm(notice)
            }
        }
        val blendMs = if (!auto && !failed) shouldBlendSkip() else 0
        if (next in list.indices && list.drop(next).any(::canPlayInQueue)) {
            if (blendMs > 0 && canBlendTo(list[next])) {
                crossfadedKey = leaving?.key
                crossfadeJob?.cancel()
                crossfadeJob = scope.launch { crossfadeToIndex(next, blendMs, fromPlan = false) }
                return crossfadeJob
            }
            return begin(next, skipUnplayable = true)
        } else if (_settings.value.repeat != RepeatMode.OFF && list.any(::canPlayInQueue)) {
            if (blendMs > 0 && canBlendTo(list.firstOrNull())) {
                crossfadedKey = leaving?.key
                crossfadeJob?.cancel()
                crossfadeJob = scope.launch { crossfadeToIndex(0, blendMs, fromPlan = false) }
                return crossfadeJob
            }
            return begin(0, skipUnplayable = true)
        } else {
            // The end of the queue, unless songs like it are there to go on with.
            keepGoing()?.let { return it }
            // The service is told to stop where it is (waited on off the lock).
            if (auto) {
                _index.value = _queue.value.lastIndex.coerceAtLeast(0)
                _snapshot.value = _snapshot.value?.copy(isPlaying = false, positionMs = 0)
            }
            return _active.value?.let { id -> byId[id]?.let { p -> scope.launch { runCatching { p.pause() } } } }
        }
    }

    /**
     * The song started by [gen] failed: after a moment (so the reason can be read) the next one
     * plays, as if it had ended. Once per start; a run of failures as long as the queue (or
     * [MAX_FAILED_IN_A_ROW]) stops there, with the reason on show — every song failing is a
     * network or service problem that skipping cannot fix.
     */
    private fun moveOnAfterFailure(gen: Long) {
        if (failedGen == gen) return
        failedGen = gen
        failuresInARow++
        if (failuresInARow >= minOf(MAX_FAILED_IN_A_ROW, _queue.value.size)) {
            failuresInARow = 0
            return
        }
        scope.launch {
            delay(FAILED_MOVE_ON_MS)
            val job = commands.withLock {
                synchronized(queueLock) { if (gen != startGen) null else decideNext(auto = true, failed = true) }
            }
            job?.join()
        }
    }

    @Volatile private var failedGen = -1L
    @Volatile private var failuresInARow = 0

    /**
     * Back to the song before this one. [force] is the stage's sideways swipe: the song whose cover
     * was pulled in plays even when this one has only just started, where the transport's button
     * restarts it instead.
     */
    suspend fun previous(force: Boolean = false) {
        var shouldRestart = false
        val job = commands.withLock {
            synchronized(queueLock) {
                val snap = _snapshot.value
                val blendMs = shouldBlendSkip()
                when {
                    !force && snap != null && snap.positionMs > 3_000 -> null
                    _index.value > 0 -> {
                        val prevIdx = _index.value - 1
                        if (blendMs > 0 && canBlendTo(_queue.value.getOrNull(prevIdx))) {
                            crossfadedKey = snap?.track?.key
                            crossfadeJob?.cancel()
                            crossfadeJob = scope.launch { crossfadeToIndex(prevIdx, blendMs, fromPlan = false) }
                            crossfadeJob
                        } else {
                            begin(prevIdx)
                        }
                    }
                    _settings.value.repeat == RepeatMode.ALL && _queue.value.size > 1 -> {
                        val lastIdx = _queue.value.lastIndex
                        if (blendMs > 0 && canBlendTo(_queue.value.getOrNull(lastIdx))) {
                            crossfadedKey = snap?.track?.key
                            crossfadeJob?.cancel()
                            crossfadeJob = scope.launch { crossfadeToIndex(lastIdx, blendMs, fromPlan = false) }
                            crossfadeJob
                        } else {
                            begin(lastIdx)
                        }
                    }
                    else -> null
                }.also { if (it == null) shouldRestart = true }
            }
        }
        if (shouldRestart) {
            seek(0)
        }
        job?.join()
    }

    suspend fun seek(positionMs: Long) {
        val gen = startGen
        commands.withLock {
            if (gen != startGen) return@withLock
            val id = _active.value ?: run {
                // The restored song, not playing yet: move where it will start.
                if (resumeAtMs != null) {
                    resumeAtMs = positionMs.coerceAtLeast(0)
                    _snapshot.value = _snapshot.value?.copy(positionMs = positionMs.coerceAtLeast(0))
                }
                return@withLock
            }
            runCatching { byId[id]?.seek(positionMs) }
        }
    }

    suspend fun setVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        updateSettings { it.copy(volume = v) }
        _active.value?.let { byId[it]?.setVolume(v) }
    }

    suspend fun setQuality(quality: AudioQuality) {
        updateSettings { it.copy(quality = quality) }
        providers.forEach { runCatching { it.setQuality(quality) } }
    }

    /**
     * Shows the song at [position] paused at its start without playing it: nothing is active, so the
     * next play starts it, exactly as a song restored from the last session does.
     */
    private fun parkAt(position: Int): Job? {
        // Nothing that was starting goes on starting.
        startGen++
        startJob?.cancel()
        prepareJob?.cancel()
        val pausing = _active.value?.let { id -> byId[id]?.let { p -> scope.launch { runCatching { p.pause() } } } }
        val song = _queue.value.getOrNull(position) ?: return pausing
        _active.value = null
        _index.value = position
        resumeAtMs = 0L
        _snapshot.value = PlayerSnapshot(track = song, isPlaying = false, durationMs = song.durationMs, volume = _settings.value.volume)
        saveSession()
        return pausing
    }

    /**
     * The player as it stood when something borrowed it to play songs of its own (the weekly
     * recap): the queue, the song, the place in it and whether it was playing. While lent, nothing
     * that plays counts as listening, skips are not held against a song, and the session on disk
     * stays the one the person left.
     */
    private class Lent(
        val queue: List<Track>,
        val index: Int,
        val positionMs: Long,
        val playing: Boolean,
        val from: String?,
        val unshuffled: List<Track>?,
        val generated: Boolean,
        val routed: Map<String, ProviderId>,
    )

    @Volatile private var lent: Lent? = null

    /** Whether the player is lent out ([lend]). */
    val isLent: Boolean get() = lent != null

    /** Borrows the player; [giveBack] returns it as it was. A second lend while lent does nothing. */
    fun lend() {
        synchronized(queueLock) {
            if (lent != null) return
            val snap = _snapshot.value
            val list = _queue.value
            val at = _index.value
            lent = Lent(
                queue = list,
                index = at,
                positionMs = snap?.takeIf { it.track?.key == list.getOrNull(at)?.key }?.positionMs ?: resumeAtMs ?: 0L,
                playing = _active.value != null && (snap?.isPlaying == true || snap?.isBuffering == true),
                from = playingFrom,
                unshuffled = unshuffled,
                generated = queueGenerated,
                routed = pendingRoute.toMap(),
            )
        }
    }

    /**
     * Plays [track] from [startMs] on the lent player, as a queue of its own. A song its service
     * cannot play now plays from one that can when one has the same recording; otherwise nothing
     * plays, quietly (a recap goes on without its song rather than stopping on a message).
     */
    suspend fun playLent(track: Track, startMs: Long = 0L) {
        if (lent == null) return
        val song = if (canPlayNow(track)) track else playableCopy(track) ?: return
        val job = commands.withLock {
            synchronized(queueLock) {
                if (lent == null) return@withLock null
                playingFrom = null
                unshuffled = null
                _queue.value = listOf(song)
                begin(0, startMs.coerceAtLeast(0))
            }
        }
        job?.join()
    }

    /**
     * Gives the player back: the person's queue and song where they were, playing again if they
     * were playing, otherwise shown paused at that place (as a song restored at start is).
     */
    suspend fun giveBack() {
        val job = commands.withLock {
            synchronized(queueLock) {
                val back = lent ?: return@withLock null
                lent = null
                _queue.value = back.queue
                playingFrom = back.from
                unshuffled = back.unshuffled
                queueGenerated = back.generated
                pendingRoute.clear()
                pendingRoute.putAll(back.routed)
                when {
                    back.index !in back.queue.indices -> {
                        _index.value = -1
                        silence()
                        null
                    }
                    back.playing -> begin(back.index, back.positionMs)
                    else -> parkAt(back.index).also {
                        resumeAtMs = back.positionMs
                        _snapshot.value = _snapshot.value?.copy(positionMs = back.positionMs)
                        saveSession()
                    }
                }
            }
        }
        job?.join()
    }

    /**
     * Ends the lend without putting anything back: what plays next is the person's own (the recap's
     * "Play these" starts a queue of its songs with [play] after this).
     */
    fun keepLent() {
        synchronized(queueLock) { lent = null }
    }

    /** Stops the music after [minutes]; setting it again replaces the last one. */
    fun sleepIn(minutes: Int) {
        val m = minutes.coerceIn(1, 24 * 60)
        _sleep.value = SleepTimer.At(endsAt = clock() + m * 60_000L, minutes = m)
    }

    /** Stops the music when the song that is playing ends. */
    fun sleepAtEndOfSong() {
        _sleep.value = SleepTimer.EndOfSong
    }

    fun cancelSleep() {
        _sleep.value = null
    }

    /** Nudges an active timed sleep timer by [deltaMs] (e.g. ±60 000 ms), cancelling if <= 0. */
    fun nudgeSleep(deltaMs: Long) {
        val current = _sleep.value as? SleepTimer.At ?: return
        val nextEnds = current.endsAt + deltaMs
        if (nextEnds <= clock()) {
            _sleep.value = null
        } else {
            val mins = ((nextEnds - clock()) / 60_000L).toInt().coerceAtLeast(1)
            _sleep.value = SleepTimer.At(endsAt = nextEnds, minutes = mins)
        }
    }

    /** What is left on a timed sleep timer, in ms; null for none or the end of the song. */
    fun sleepRemainingMs(): Long? = (_sleep.value as? SleepTimer.At)?.let { (it.endsAt - clock()).coerceAtLeast(0) }

    fun setKeepScreenOn(on: Boolean) = updateSettings { it.copy(keepScreenOn = on) }

    /**
     * Private mode: while it is on, nothing about what is listened to is counted — no stats, no
     * "Your week", no new taste for the mixes, no Discord card. The music itself is untouched, and
     * what was already counted stays.
     */
    fun setPrivateMode(on: Boolean) {
        updateSettings { it.copy(privateMode = on) }
        confirm(if (on) "Private mode on, nothing is counted" else "Private mode off, listening counts again")
    }

    /** Settings → Test: the "Your week" card at any time, not only at the end of the week. */
    fun setRecapAlways(on: Boolean) = updateSettings { it.copy(recapAlways = on) }

    fun setCrossfadeMode(mode: CrossfadeMode) {
        updateSettings {
            val ms = when (mode) {
                CrossfadeMode.OFF -> 0
                CrossfadeMode.AUTO -> 5_000
                CrossfadeMode.MANUAL -> it.crossfadeMs.takeIf { m -> m > 0 }?.coerceIn(1_000, 12_000) ?: 5_000
                CrossfadeMode.CROSSMIX -> it.crossfadeMs.takeIf { m -> m > 0 }?.coerceIn(2_000, 12_000) ?: 6_000
            }
            it.copy(
                crossfadeMode = mode,
                crossmix = (mode == CrossfadeMode.CROSSMIX),
                crossfadeMs = ms,
            )
        }
        syncProviderCrossfade()
    }

    fun setCrossfadeMs(ms: Int) {
        val clamped = ms.coerceIn(0, 12_000)
        updateSettings {
            val nextMode = when {
                clamped == 0 -> CrossfadeMode.OFF
                it.effectiveCrossfadeMode() == CrossfadeMode.CROSSMIX -> CrossfadeMode.CROSSMIX
                else -> CrossfadeMode.MANUAL
            }
            it.copy(
                crossfadeMs = clamped,
                crossfadeMode = nextMode,
                crossmix = (nextMode == CrossfadeMode.CROSSMIX),
            )
        }
        syncProviderCrossfade()
    }

    fun setCrossfadeGaplessAlbums(on: Boolean) = updateSettings { it.copy(crossfadeGaplessAlbums = on) }

    fun setColorPreset(preset: ColorPreset) = updateSettings { it.copy(colorPreset = preset) }

    fun setNowPlayingStyle(style: NowPlayingStyle) = updateSettings { it.copy(nowPlayingStyle = style) }

    fun setNowPlayingMusicVideo(on: Boolean) = updateSettings { it.copy(nowPlayingMusicVideo = on) }

    fun setNowPlayingVisualizer(on: Boolean) = updateSettings { it.copy(nowPlayingVisualizer = on) }

    fun setNavigationStyle(style: NavigationStyle) = updateSettings { it.copy(navigationStyle = style) }

    fun setStageChromeMode(mode: StageChromeMode) = updateSettings { it.copy(stageChromeMode = mode) }

    fun setNavShowQuickSearch(on: Boolean) = updateSettings { it.copy(navShowQuickSearch = on) }

    fun setNavShowPlaylists(on: Boolean) = updateSettings { it.copy(navShowPlaylists = on) }

    fun setCrossmix(on: Boolean) {
        updateSettings {
            val nextMode = if (on) CrossfadeMode.CROSSMIX else if (it.crossfadeMs > 0) CrossfadeMode.MANUAL else CrossfadeMode.OFF
            it.copy(crossmix = on, crossfadeMode = nextMode)
        }
        syncProviderCrossfade()
    }

    private fun syncProviderCrossfade() {
        val ms = _settings.value.effectiveCrossfadeMs()
        byId.values.forEach { runCatching { it.setCrossfadeMs(ms) } }
    }

    /** Whether the library keeps the automatic "Offline" list. */
    fun setOfflineList(on: Boolean) = updateSettings { it.copy(offlineList = on) }

    /** Whether the stage shows the song's words. */
    fun setLyricsShown(on: Boolean) = updateSettings { it.copy(lyrics = on) }

    /** Whether the pen marks sung words of word-timed lyrics. */
    fun setLyricsMarks(on: Boolean) = updateSettings { it.copy(lyricsMarks = on) }

    /** How freely the pen marks sung words. */
    fun setLyricsPenFrequency(frequency: PenFrequency) =
        updateSettings { it.copy(lyricsPenFrequency = frequency) }

    /** Whether sung words and lines move (rise, ripple, pour), or simply light up. */
    fun setLyricsMotion(on: Boolean) = updateSettings { it.copy(lyricsMotion = on) }

    /** In-app animation speed multiplier (0 = off, 0.5..2.0 = scale). */
    fun setMotionSpeed(speed: Float) = updateSettings { it.copy(motionSpeed = speed.coerceIn(0f, 2f)) }

    /** Whether heavy per-element blur (lyrics depth-of-field) is active independently of glass chrome. */
    fun setElementBlur(on: Boolean) = updateSettings { it.copy(elementBlur = on) }

    /** Per-recording lyrics offset in ms, bounded to ±10 s and capped to recent 500 entries. */
    fun setLyricsOffset(track: Track, offsetMs: Long) {
        val k = recordingKey(track.title, track.artist)
        val clamped = offsetMs.coerceIn(-10_000L, 10_000L)
        updateSettings { s ->
            val next = LinkedHashMap(s.lyricsOffsetsMs)
            if (clamped == 0L) next.remove(k) else next[k] = clamped
            while (next.size > 500) next.remove(next.keys.first())
            s.copy(lyricsOffsetsMs = next)
        }
    }

    fun lyricsOffsetFor(track: Track): Long =
        _settings.value.lyricsOffsetsMs[recordingKey(track.title, track.artist)] ?: 0L

    fun setLyricsTranslateLang(lang: String?) = updateSettings { it.copy(lyricsTranslateLang = lang?.takeIf { l -> l.isNotBlank() }) }

    fun setLyricsRomanize(on: Boolean) = updateSettings { it.copy(lyricsRomanize = on) }

    fun setSponsorBlock(change: (SponsorBlockPrefs) -> SponsorBlockPrefs) {
        updateSettings { it.copy(sponsorBlock = change(it.sponsorBlock)) }
        _snapshot.value?.track?.let { refreshSponsorSegmentsFor(it) }
    }

    fun setLocalFolders(change: (FolderFilterPrefs) -> FolderFilterPrefs) =
        updateSettings { it.copy(localFolders = change(it.localFolders)) }

    // ---- Signal Path Inspector ----

    fun signalPath(): SignalPathSnapshot {
        val snap = _snapshot.value
        val track = snap?.track
        val castName = (cast?.state?.value as? CastState.Connected)?.device?.name
        val support = effectSupport(track)
        val rawEffects = effectiveSoundFor(track)
        val effects = if (support == EffectSupport.Full && _settings.value.normalizeVolume && !rawEffects.normalizeVolume) {
            rawEffects.copy(on = true, normalizeVolume = true)
        } else {
            rawEffects
        }
        return SignalPathBuilder.build(
            track = track,
            signal = snap?.signal,
            effects = effects,
            effectSupport = support,
            volume = _settings.value.volume,
            crossfadeMs = _settings.value.effectiveCrossfadeMs(),
            castDeviceName = castName,
            isLive = snap?.isLive == true || RadioStation.isLiveRadio(track),
            keptOffline = track != null && isKept(track),
        )
    }

    /** Toggles Valen's unified `-14 LUFS` loudness normalization live across all native audio sinks. */
    fun setNormalizeVolume(enabled: Boolean) {
        updateSettings { it.copy(normalizeVolume = enabled) }
        byId.values.forEach { runCatching { it.setLoudnessNormalization(enabled) } }
    }

    // ---- A–B Loop ----

    fun setLoopStart(ms: Long? = null) {
        val snap = _snapshot.value ?: return
        val track = snap.track ?: return
        if (snap.isLive) return
        val at = (ms ?: snap.positionMs).coerceAtLeast(0L)
        val cur = _abLoop.value?.takeIf { it.trackKey == track.key } ?: AbLoop(track.key)
        val next = cur.copy(startMs = at, enabled = true).normalized(snap.durationMs)
        _abLoop.value = next
        confirm(if (next.isActive) "A–B loop active" else "Loop start set")
    }

    fun setLoopEnd(ms: Long? = null) {
        val snap = _snapshot.value ?: return
        val track = snap.track ?: return
        if (snap.isLive) return
        val at = (ms ?: snap.positionMs).coerceAtLeast(0L)
        val cur = _abLoop.value?.takeIf { it.trackKey == track.key } ?: AbLoop(track.key, startMs = 0L)
        val next = cur.copy(endMs = at, enabled = true).normalized(snap.durationMs)
        _abLoop.value = next
        if (next.isActive) {
            confirm("A–B loop active")
            val start = next.startMs ?: 0L
            if (snap.positionMs >= (next.endMs ?: Long.MAX_VALUE)) {
                scope.launch { runCatching { seek(start) } }
            }
        } else {
            confirm("Loop end set")
        }
    }

    fun nudgeLoopStart(deltaMs: Long) {
        val snap = _snapshot.value ?: return
        val cur = _abLoop.value ?: return
        val start = ((cur.startMs ?: 0L) + deltaMs).coerceAtLeast(0L)
        _abLoop.value = cur.copy(startMs = start).normalized(snap.durationMs)
    }

    fun nudgeLoopEnd(deltaMs: Long) {
        val snap = _snapshot.value ?: return
        val cur = _abLoop.value ?: return
        val end = ((cur.endMs ?: snap.durationMs) + deltaMs).coerceAtLeast(0L)
        _abLoop.value = cur.copy(endMs = end).normalized(snap.durationMs)
    }

    fun setAbLoopBounds(startMs: Long?, endMs: Long?, enabled: Boolean = true) {
        val snap = _snapshot.value ?: return
        val track = snap.track ?: return
        if (snap.isLive) return
        val cur = _abLoop.value?.takeIf { it.trackKey == track.key } ?: AbLoop(track.key)
        _abLoop.value = cur.copy(startMs = startMs, endMs = endMs, enabled = enabled).normalized(snap.durationMs)
    }

    fun toggleAbLoop() {
        val cur = _abLoop.value ?: return
        _abLoop.value = cur.copy(enabled = !cur.enabled)
    }

    fun clearAbLoop() {
        if (_abLoop.value != null) {
            _abLoop.value = null
            confirm("A–B loop cleared")
        }
    }

    // ---- SponsorBlock ----

    private fun refreshSponsorSegmentsFor(track: Track) {
        sponsorJob?.cancel()
        skippedSponsorUuids.clear()
        val catalog = sponsorBlock
        val prefs = _settings.value.sponsorBlock
        if (catalog == null || !prefs.enabled || track.provider != ProviderId.YOUTUBE_MUSIC || track.id.isBlank()) {
            _sponsorSegments.value = emptyList()
            return
        }
        val videoId = track.id
        sponsorJob = scope.launch {
            val found = runCatching { catalog.segmentsFor(videoId, prefs.categories) }.getOrDefault(emptyList())
            if (_snapshot.value?.track?.key == track.key || asked?.key == track.key) {
                _sponsorSegments.value = found
            }
        }
    }

    // ---- Live Internet Radio ----

    fun playRadioStation(station: RadioStation) {
        val track = station.toTrack()
        scope.launch { play(track, listOf(track), from = "Radio") }
    }

    fun toggleSavedRadioStation(station: RadioStation): Boolean {
        val exists = _settings.value.savedRadioStations.any { it.streamUrl.equals(station.streamUrl, ignoreCase = true) }
        updateSettings { s ->
            val next = if (exists) {
                s.savedRadioStations.filterNot { it.streamUrl.equals(station.streamUrl, ignoreCase = true) }
            } else {
                (listOf(station) + s.savedRadioStations).take(100)
            }
            s.copy(savedRadioStations = next)
        }
        confirm(if (exists) "Removed ${station.name}" else "Saved ${station.name}")
        return !exists
    }

    fun addCustomRadioStation(name: String, streamUrl: String, tags: List<String> = emptyList()): RadioStation {
        val cleanUrl = streamUrl.trim()
        val cleanName = name.trim().ifEmpty { cleanUrl.substringAfter("://").substringBefore('/') }
        val station = RadioStation(
            id = "custom-${cleanUrl.hashCode()}",
            name = cleanName,
            streamUrl = cleanUrl,
            tags = tags.ifEmpty { listOf("Custom") },
            isCustom = true,
        )
        updateSettings { s ->
            val filtered = s.savedRadioStations.filterNot { it.streamUrl.equals(cleanUrl, ignoreCase = true) }
            s.copy(savedRadioStations = (listOf(station) + filtered).take(100))
        }
        confirm("Added $cleanName")
        return station
    }

    fun removeSavedRadioStation(id: String) {
        updateSettings { s -> s.copy(savedRadioStations = s.savedRadioStations.filterNot { it.id == id }) }
    }

    // ---- Dedicated Podcast Controls ----

    fun setPodcasts(change: (PodcastPrefs) -> PodcastPrefs) {
        updateSettings { it.copy(podcasts = change(it.podcasts)) }
        reapplyActiveSoundEffects()
    }

    fun isPodcast(track: Track? = _snapshot.value?.track): Boolean =
        PodcastDetector.isPodcast(track, _settings.value.podcasts)

    fun toggleManualPodcast(track: Track) {
        val on = track.key in _settings.value.podcasts.manualPodcastKeys
        updateSettings { s ->
            val next = if (on) s.podcasts.manualPodcastKeys - track.key else s.podcasts.manualPodcastKeys + track.key
            s.copy(podcasts = s.podcasts.copy(manualPodcastKeys = next))
        }
        reapplyActiveSoundEffects()
        confirm(if (on) "Podcast controls off for this track" else "Podcast controls on")
    }

    fun setPodcastSpeed(track: Track, speed: Float) {
        val clamped = speed.coerceIn(0.5f, 3.0f)
        val key = PodcastDetector.showKey(track)
        updateSettings { s ->
            val next = LinkedHashMap(s.podcasts.showSpeeds)
            next[key] = clamped
            while (next.size > 200) next.remove(next.keys.first())
            s.copy(podcasts = s.podcasts.copy(showSpeeds = next))
        }
        reapplyActiveSoundEffects()
    }

    fun skipBySeconds(seconds: Int) {
        val snap = _snapshot.value ?: return
        if (snap.isLive) return
        val maxDur = snap.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (snap.positionMs + seconds * 1000L).coerceIn(0L, maxDur)
        scope.launch { runCatching { seek(target) } }
    }

    fun addPodcastBookmark(track: Track, positionMs: Long, label: String = "") {
        val bm = PodcastBookmark(
            id = "bm-${clock()}-${positionMs}",
            positionMs = positionMs.coerceAtLeast(0L),
            label = label.trim().ifEmpty { "Bookmark" },
            createdAtMs = clock(),
        )
        updateSettings { s ->
            val cur = s.podcasts.bookmarks[track.key].orEmpty()
            val next = (cur + bm).sortedBy { it.positionMs }.take(50)
            s.copy(podcasts = s.podcasts.copy(bookmarks = s.podcasts.bookmarks + (track.key to next)))
        }
        confirm("Saved bookmark")
    }

    fun removePodcastBookmark(track: Track, bookmarkId: String) {
        updateSettings { s ->
            val cur = s.podcasts.bookmarks[track.key].orEmpty().filterNot { it.id == bookmarkId }
            val nextMap = if (cur.isEmpty()) s.podcasts.bookmarks - track.key else s.podcasts.bookmarks + (track.key to cur)
            s.copy(podcasts = s.podcasts.copy(bookmarks = nextMap))
        }
    }

    private fun savePodcastResume(trackKey: String, positionMs: Long?) {
        updateSettings { s ->
            val next = LinkedHashMap(s.podcasts.resumePositionsMs)
            if (positionMs == null) next.remove(trackKey) else next[trackKey] = positionMs
            while (next.size > 200) next.remove(next.keys.first())
            s.copy(podcasts = s.podcasts.copy(resumePositionsMs = next))
        }
    }

    private fun reapplyActiveSoundEffects() {
        val current = _snapshot.value?.track ?: return
        val id = _active.value ?: return
        val provider = byId[id] ?: return
        if (provider.effectSupport == EffectSupport.Full) {
            scope.launch { runCatching { provider.setEffects(effectiveSoundFor(current)) } }
        }
    }

    /** Refreshes metadata for an edited local track inside the queue and active snapshot. */
    fun notifyTrackTagsUpdated(updated: Track) {
        synchronized(queueLock) {
            _queue.value = _queue.value.map { if (it.key == updated.key) updated else it }
            unshuffled = unshuffled?.map { if (it.key == updated.key) updated else it }
            if (asked?.key == updated.key) asked = updated
            _snapshot.value?.let { snap ->
                if (snap.track?.key == updated.key) _snapshot.value = snap.copy(track = updated)
            }
            saveSession()
        }
        confirm("Saved tags")
    }

    fun setSongTuning(track: Track, tuning: SongTuning?) {
        val k = recordingKey(track.title, track.artist)
        updateSettings { s ->
            val next = LinkedHashMap(s.songTunings)
            if (tuning == null) next.remove(k) else next[k] = tuning
            while (next.size > 500) next.remove(next.keys.first())
            s.copy(songTunings = next)
        }
        val current = nowPlaying.value?.track
        if (current != null && recordingKey(current.title, current.artist) == k) {
            val id = _active.value ?: return
            val provider = byId[id] ?: return
            if (provider.effectSupport == EffectSupport.Full) {
                scope.launch { runCatching { provider.setEffects(effectiveSoundFor(current)) } }
            }
        }
    }

    fun songTuningFor(track: Track): SongTuning? =
        _settings.value.songTunings[recordingKey(track.title, track.artist)]

    fun effectiveSoundFor(track: Track?): SoundEffects {
        val base = _settings.value.sound
        val podcastPrefs = _settings.value.podcasts
        val isPod = track != null && PodcastDetector.isPodcast(track, podcastPrefs)
        val tuning = track?.let { songTuningFor(it) }
        var cur = base
        if (isPod && track != null) {
            val podSpeed = podcastPrefs.speedFor(track)
            val podActive = kotlin.math.abs(podSpeed - 1f) > 0.005f || podcastPrefs.trimSilence || podcastPrefs.voiceBoost
            if (podActive) {
                cur = cur.copy(
                    on = true,
                    speed = podSpeed,
                    skipSilence = cur.skipSilence || podcastPrefs.trimSilence,
                    lowCut = if (podcastPrefs.voiceBoost) maxOf(cur.lowCut, 90f) else cur.lowCut,
                    treble = if (podcastPrefs.voiceBoost && cur.treble == 0f) 2.5f else cur.treble,
                )
            }
        }
        if (tuning == null) return cur.effective()
        val preset = tuning.parametricPreset?.let { name ->
            _settings.value.parametricEqLibrary.presets[name]
                ?: ParametricPresets.all.firstOrNull { it.name == name }
        }
        val tuned = cur.copy(
            on = true,
            speed = tuning.speed,
            pitch = tuning.pitch,
            vinyl = tuning.vinyl,
        ).let { if (preset != null) preset.applyTo(it) else it }
        return tuned.effective()
    }

    /** Whether Valen looks for updates, and takes test builds. */
    fun setUpdates(change: (UpdatePrefs) -> UpdatePrefs) = updateSettings { it.copy(updates = change(it.updates)) }

    /** Discord's card: any change to it (on, the application id, what it shows). */
    fun setPresence(change: (PresenceSettings) -> PresenceSettings) =
        updateSettings { it.copy(presence = change(it.presence)) }

    /** The sound effects as they are set (on or off). */
    private val soundState = MutableStateFlow(initial.sound)
    val sound: StateFlow<SoundEffects> = soundState.asStateFlow()

    /**
     * Sets the sound effects. The value is shown at once; the player gets it a moment later, the
     * last of a quick run of changes only (a slider being dragged), and it is written to disk then.
     */
    fun setEffects(effects: SoundEffects) {
        val next = effects.normalized()
        soundState.value = next
        synchronized(settingsLock) { _settings.update { it.copy(sound = next) } }
        effectsJob?.cancel()
        effectsJob = scope.launch {
            delay(EFFECTS_SETTLE_MS)
            synchronized(settingsLock) { settingsStore.save(_settings.value.copy(session = latestSession)) }
            val id = _active.value ?: return@launch
            val provider = byId[id] ?: return@launch
            if (provider.effectSupport == EffectSupport.Full) runCatching { provider.setEffects(next.effective()) }
        }
    }

    /** Starts from a Valen preset while leaving the independent parametric EQ alone. */
    fun usePreset(preset: SoundPreset) = setEffects(preset.effects.copy(on = true, preset = preset.id, edited = false, parametricEq = soundState.value.parametricEq))

    /** Applies an Astra EQ preset without replacing any of Valen's other effects. */
    fun useParametricPreset(preset: ParametricPreset) = setEffects(preset.applyTo(soundState.value))

    fun saveParametricPreset(id: String, preset: ParametricPreset) {
        require(id.isNotBlank() && preset.name.isNotBlank())
        val normalized = ParametricEq(true, preset.preamp, preset.bands).normalized()
        updateSettings { it.copy(parametricEqLibrary = it.parametricEqLibrary.copy(presets = it.parametricEqLibrary.presets + (id to preset.copy(preamp = normalized.preamp, bands = normalized.bands)))) }
    }

    fun deleteParametricPreset(id: String) = updateSettings {
        it.copy(parametricEqLibrary = it.parametricEqLibrary.copy(presets = it.parametricEqLibrary.presets - id))
    }

    fun saveParametricOutputProfile(outputKey: String) {
        require(outputKey.isNotBlank())
        updateSettings { it.copy(parametricEqLibrary = it.parametricEqLibrary.copy(outputProfiles = it.parametricEqLibrary.outputProfiles + (outputKey to soundState.value.parametricEq.normalized()))) }
    }

    fun restoreParametricOutputProfile(outputKey: String): Boolean {
        val eq = _settings.value.parametricEqLibrary.outputProfiles[outputKey] ?: return false
        setEffects(soundState.value.copy(parametricEq = eq))
        return true
    }

    fun deleteParametricOutputProfile(outputKey: String) = updateSettings {
        it.copy(parametricEqLibrary = it.parametricEqLibrary.copy(outputProfiles = it.parametricEqLibrary.outputProfiles - outputKey))
    }

    /** Whether the service of [track] (the playing one when null) can apply the effects here. */
    fun effectSupport(track: Track? = _snapshot.value?.track): EffectSupport? =
        track?.let { byId[it.provider]?.effectSupport }

    /** How many seconds of song pass per second now: the effects' speed on a service that applies them, else 1. */
    fun currentRate(): Float = _active.value?.let { byId[it] }?.let { playbackRate(it) } ?: 1f

    /** How many seconds of song pass per second while [provider] plays: its speed, if it applies effects. */
    private fun playbackRate(provider: MusicProvider): Float {
        val sound = _settings.value.sound
        return if (sound.on && provider.effectSupport == EffectSupport.Full) sound.normalized().speed else 1f
    }

    /**
     * Puts the song straight after the one playing (moving it there if it is queued further on).
     * With nothing queued it simply plays.
     */
    fun playNext(track: Track) {
        synchronized(queueLock) {
        val list = _queue.value
        if (list.isEmpty()) {
            scope.launch { play(track) }
            return
        }
        val current = list.getOrNull(_index.value)
        if (current?.key == track.key) return
        val without = list.filterNot { it.key == track.key }
        val at = (without.indexOfFirst { it.key == current?.key } + 1).coerceIn(0, without.size)
        _queue.value = without.toMutableList().also { it.add(at, track) }
        if (current != null) _index.value = _queue.value.indexOfFirst { it.key == current.key }
        // Turning shuffle off later keeps it next, too.
        unshuffled?.let { original ->
            val rest = original.filterNot { it.key == track.key }
            val after = (rest.indexOfFirst { it.key == current?.key } + 1).coerceIn(0, rest.size)
            unshuffled = rest.toMutableList().also { it.add(after, track) }
        }
        confirm("Plays next")
        saveSession()
        }
    }

    /**
     * Puts [tracks] straight after the playing song in order (moving any already queued later in
     * the queue). With nothing queued it starts playing them.
     */
    fun playNext(tracks: List<Track>, from: String? = null) {
        val unique = tracks.distinctBy { it.key }
        if (unique.isEmpty()) return
        synchronized(queueLock) {
            val list = _queue.value
            if (list.isEmpty()) {
                scope.launch { play(unique.first(), unique, from = from) }
                return
            }
            val current = list.getOrNull(_index.value)
            val toInsert = if (current == null) unique else unique.filterNot { it.key == current.key }
            if (toInsert.isEmpty()) return
            val insertKeys = toInsert.mapTo(HashSet()) { it.key }
            val without = list.filterNot { it.key in insertKeys }
            val at = (without.indexOfFirst { it.key == current?.key } + 1).coerceIn(0, without.size)
            _queue.value = without.toMutableList().also { it.addAll(at, toInsert) }
            if (current != null) _index.value = _queue.value.indexOfFirst { it.key == current.key }
            unshuffled?.let { original ->
                val rest = original.filterNot { it.key in insertKeys }
                val after = (rest.indexOfFirst { it.key == current?.key } + 1).coerceIn(0, rest.size)
                unshuffled = rest.toMutableList().also { it.addAll(after, toInsert) }
            }
            confirm(if (toInsert.size == 1) "Plays next" else "${toInsert.size} songs play next")
            saveSession()
        }
    }

    /**
     * A radio from one song: it plays now, and more by its artist follow, scored by the taste the
     * way a mix is. The songs are found while the first one plays; if something else was started
     * meanwhile, they are not forced on it.
     */
    suspend fun startRadio(track: Track) {
        play(track, listOf(track))
        val currentTaste = taste()
        val mixEngine = mixer()
        val own = recordingKey(track.title, track.artist)
        val cloud = mixEngine.filterCloud(
            candidates = cloudTrackRadio(listOf(track), 45),
            taste = currentTaste,
            limit = 45,
            avoidRecordings = setOf(own),
            avoidKeys = setOf(track.key),
            seedTracks = listOf(track),
        )
        val unheardCloud = cloud.count { !currentTaste.heard(it) }
        val found = if (cloud.size >= 20 && unheardCloud >= 8) {
            cloud
        } else {
            // The artist and, through their related artists, others like them: a radio, not a discography.
            val spec = SmartSpec(sources = setOf(SmartSource.Artists), artists = artistsIn(track.artist), size = 50, discovery = 0.7f)
            val fallback = runCatching { mixEngine.build(spec, currentTaste, avoid = setOf(track.key, own)) }.getOrDefault(emptyList())
            interleaveCloud(listOf(cloud, fallback), 50)
        }
        val rest = found.filter { recordingKey(it.title, it.artist) != own && it.key != track.key && canPlayNow(it) }
        synchronized(queueLock) {
            val list = _queue.value
            if (list.size != 1 || list.first().key != track.key) return
            if (rest.isEmpty()) {
                say("No more songs found for ${track.artist}")
                return
            }
            val radio = listOf(track) + rest
            if (_settings.value.shuffle) {
                unshuffled = radio
                _queue.value = shuffledAround(radio, track)
            } else {
                unshuffled = null
                _queue.value = radio
            }
            _index.value = 0
            radioFrom = track.key
            radioSeedTrack = track
            // The radio's queue is Valen's: what it gets played counts as offered, not chosen.
            queueGenerated = true
            saveSession()
        }
        prepareNext(startGen)
        confirm("Radio from ${track.artist}")
    }

    /** The song a radio began with, while its queue stands: the queue is refilled before it runs out. */
    @Volatile private var radioFrom: String? = null
    @Volatile private var radioSeedTrack: Track? = null
    private var radioJob: Job? = null

    /**
     * A radio near its end gets more: songs like the original seed and recent played songs, none
     * already in the queue. Only while the queue is still the radio's.
     */
    private fun refillRadio() {
        val origin = radioFrom ?: return
        val list = _queue.value
        if (list.firstOrNull()?.key != origin) {
            radioFrom = null
            radioSeedTrack = null
            return
        }
        if (list.size - 1 - _index.value > RADIO_REFILL_LEFT || radioJob?.isActive == true) return
        val currentTaste = taste()
        val recentPlayed = list.take(_index.value + 1)
            .filter { currentTaste.skips(it) == 0 }
            .takeLast(RADIO_SEED_SONGS)
        // Lead with recently played unskipped tracks so long radios evolve instead of repeating seed #1.
        val seedTracks = (recentPlayed.asReversed() + listOfNotNull(radioSeedTrack)).distinctBy { it.key }.take(RADIO_SEED_SONGS)
        val recent = seedTracks.flatMap { artistsIn(it.artist) }.distinctBy(Taste::artistKey)
        val avoidRec = list.mapTo(HashSet()) { recordingKey(it.title, it.artist) }
        val avoidKeys = list.mapTo(HashSet()) { it.key }
        radioJob = scope.launch {
            val mixEngine = mixer()
            val cloud = mixEngine.filterCloud(
                candidates = cloudTrackRadio(seedTracks, RADIO_REFILL_SONGS + 10),
                taste = currentTaste,
                limit = RADIO_REFILL_SONGS,
                avoidRecordings = avoidRec,
                avoidKeys = avoidKeys,
                seedTracks = seedTracks,
            )
            val unheardCloud = cloud.count { !currentTaste.heard(it) }
            val found = if (cloud.size >= RADIO_REFILL_SONGS / 2 && unheardCloud >= RADIO_REFILL_SONGS / 3) {
                cloud
            } else {
                val spec = SmartSpec(sources = setOf(SmartSource.Artists), artists = recent, size = RADIO_REFILL_SONGS, discovery = 0.78f)
                val fallback = runCatching { mixEngine.build(spec, currentTaste, avoid = avoidKeys + avoidRec) }.getOrDefault(emptyList())
                interleaveCloud(listOf(cloud, fallback), RADIO_REFILL_SONGS)
            }
            val added = synchronized(queueLock) {
                val now = _queue.value
                if (radioFrom != origin || now.firstOrNull()?.key != origin) return@launch
                val have = now.map { recordingKey(it.title, it.artist) }.toSet()
                val more = found.filter { recordingKey(it.title, it.artist) !in have && canPlayNow(it) }
                if (more.isEmpty()) return@launch
                _queue.value = now + more
                unshuffled = unshuffled?.let { it + more }
                saveSession()
                more.size
            }
            if (added > 0) prepareNext(startGen)
        }
    }

    fun enqueue(track: Track) {
        synchronized(queueLock) {
        if (_queue.value.isEmpty()) {
            scope.launch { play(track) }
            return
        }
        if (_queue.value.any { it.key == track.key }) return
        _queue.value = _queue.value + track
        confirm(NOTICE_QUEUED)
        saveSession()
        }
    }

    /** Appends any songs from [tracks] not already in the queue, or starts playing if empty. */
    fun enqueue(tracks: List<Track>, from: String? = null) {
        val unique = tracks.distinctBy { it.key }
        if (unique.isEmpty()) return
        synchronized(queueLock) {
            if (_queue.value.isEmpty()) {
                scope.launch { play(unique.first(), unique, from = from) }
                return
            }
            val have = _queue.value.mapTo(HashSet()) { it.key }
            val fresh = unique.filter { it.key !in have }
            if (fresh.isEmpty()) {
                confirm("Already in queue")
                return
            }
            _queue.value = _queue.value + fresh
            unshuffled = unshuffled?.let { it + fresh }
            confirm(if (fresh.size == 1) NOTICE_QUEUED else "Added ${fresh.size} songs to queue")
            saveSession()
        }
    }

    fun removeAt(position: Int) {
        synchronized(queueLock) {
        val list = _queue.value
        if (position !in list.indices) return
        _queue.value = list.toMutableList().also { it.removeAt(position) }
        when {
            position < _index.value -> _index.value -= 1
            position == _index.value -> {
                // The song playing was taken out: the queue and the speakers must still agree.
                // The service's own state, not the snapshot that is refreshed a quarter second later.
                val wasPlaying = _active.value?.let { byId[it]?.player?.value?.isPlaying } == true || _snapshot.value?.isPlaying == true
                if (_queue.value.isEmpty()) {
                    silence()
                    _index.value = -1
                } else {
                    val at = position.coerceAtMost(_queue.value.lastIndex)
                    if (wasPlaying) begin(at) else parkAt(at)
                }
            }
        }
        saveSession()
        }
    }

    fun move(from: Int, to: Int) {
        synchronized(queueLock) {
        val list = _queue.value.toMutableList()
        if (from !in list.indices || to !in list.indices || from == to) return
        val current = list.getOrNull(_index.value)
        list.add(to, list.removeAt(from))
        _queue.value = list
        if (current != null) _index.value = list.indexOfFirst { it.key == current.key }
        saveSession()
        }
    }

    fun toggleFavouriteArtist(name: String): Boolean {
        val clean = name.trim()
        if (clean.isEmpty()) return false
        val key = Taste.artistKey(clean)
        val currently = _settings.value.favouriteArtists.any { Taste.artistKey(it) == key }
        updateSettings { s ->
            val next = if (currently) {
                s.favouriteArtists.filterNot { Taste.artistKey(it) == key }
            } else {
                (listOf(clean) + s.favouriteArtists.filterNot { Taste.artistKey(it) == key }).take(50)
            }
            s.copy(favouriteArtists = next)
        }
        confirm(if (currently) "Unfollowed $clean" else "Following $clean")
        return !currently
    }

    fun recordRecentSearch(query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        updateSettings { s ->
            val next = (listOf(clean) + s.recentSearches.filterNot { it.equals(clean, ignoreCase = true) }).take(8)
            if (next == s.recentSearches) s else s.copy(recentSearches = next)
        }
    }

    fun clearRecentSearches() {
        updateSettings { s ->
            if (s.recentSearches.isEmpty()) s else s.copy(recentSearches = emptyList())
        }
    }

    fun clearUpNext() {
        synchronized(queueLock) {
            val idx = _index.value
            val list = _queue.value
            if (idx < 0 || idx >= list.lastIndex) return
            val kept = list.take(idx + 1)
            val droppedKeys = list.drop(idx + 1).mapTo(HashSet()) { it.key }
            _queue.value = kept
            unshuffled = unshuffled?.filterNot { it.key in droppedKeys }
            confirm("Cleared up next")
            saveSession()
        }
    }

    fun shuffleUpNext() {
        synchronized(queueLock) {
            val idx = _index.value
            val list = _queue.value
            if (idx < 0 || list.size - idx - 1 <= 1) return
            val head = list.take(idx + 1)
            val tail = list.drop(idx + 1).shuffled()
            _queue.value = head + tail
            confirm("Shuffled up next")
            saveSession()
        }
    }

    fun clearHistory() {
        synchronized(queueLock) {
            val idx = _index.value
            val list = _queue.value
            if (idx <= 0 || idx !in list.indices) return
            val droppedKeys = list.take(idx).mapTo(HashSet()) { it.key }
            _queue.value = list.drop(idx)
            _index.value = 0
            unshuffled = unshuffled?.filterNot { it.key in droppedKeys }
            confirm("Cleared played history")
            saveSession()
        }
    }

    fun clearQueue() {
        synchronized(queueLock) {
        silence()
        offered.clear()
        pendingRoute.clear()
        forgetKeepPlaying()
        _queue.value = emptyList()
        _index.value = -1
        unshuffled = null
        resumeAtMs = null
        saveSession()
        }
    }

    fun clearNotice() {
        _notice.value = null
        _confirmation.value = false
        _noticeAction.value = null
    }

    /** A provider's message or a failure: it stays until it is dismissed. */
    fun say(message: String) {
        _confirmation.value = false
        _noticeAction.value = null
        _notice.value = message
    }

    /** Playlist mutations distinguish confirmed remote success from a persistent failure. */
    fun reportPlaylistAddition(result: PlaylistAddResult) {
        when (result) {
            is PlaylistAddResult.Added -> confirm("Added to ${result.playlist.name}" +
                (result.provider?.let { " on ${it.label}" } ?: ""))
            is PlaylistAddResult.Failed -> say(result.reason)
        }
    }

    fun reportPlaylistRemoval(result: PlaylistRemoveResult) {
        when (result) {
            is PlaylistRemoveResult.Removed -> confirm("Removed from ${result.playlist.name}" +
                (result.provider?.let { " on ${it.label}" } ?: ""))
            is PlaylistRemoveResult.Failed -> say(result.reason)
        }
    }

    fun reportPlaylistRename(result: PlaylistRenameResult) {
        when (result) {
            is PlaylistRenameResult.Renamed -> confirm("Renamed to ${result.playlist.name}" +
                (result.provider?.let { " on ${it.label}" } ?: ""))
            is PlaylistRenameResult.Failed -> say(result.reason)
        }
    }

    fun reportPlaylistCover(result: PlaylistCoverResult) {
        when (result) {
            is PlaylistCoverResult.Updated -> when {
                result.provider != null -> confirm((if (result.removed) "Removed cover on " else "Updated cover on ") + result.provider.label)
                result.localOnlyReason != null -> confirm((if (result.removed) "Removed cover locally" else "Updated cover locally") + ": ${result.localOnlyReason}")
                else -> confirm(if (result.removed) "Removed cover" else "Updated cover")
            }
            is PlaylistCoverResult.Failed -> say(result.reason)
        }
    }

    fun reportPlaylistCreation(result: PlaylistCreateResult) {
        when (result) {
            is PlaylistCreateResult.Created -> confirm("Created ${result.playlist.name}" +
                (result.provider?.let { " on ${it.label}" } ?: ""))
            is PlaylistCreateResult.Failed -> say(result.reason)
        }
    }

    /** A nod that something was done ("Added to queue", "Link copied"): it leaves by itself. */
    fun confirm(message: String) {
        _confirmation.value = true
        _noticeAction.value = null
        _notice.value = message
    }

    /** A confirmation notice paired with a one-tap undo button (e.g. SponsorBlock skip). */
    fun confirm(message: String, undoLabel: String, onUndo: () -> Unit) {
        _confirmation.value = true
        _noticeAction.value = NoticeAction(undoLabel, onUndo)
        _notice.value = message
    }

    /** [current] first, then the rest of [list] in a shuffled order. */
    private fun shuffledAround(list: List<Track>, current: Track): List<Track> =
        listOf(current) + list.filter { it.key != current.key }.shuffled()

    private companion object {
        /** A radio is refilled when this few songs are left after the playing one. */
        const val RADIO_REFILL_LEFT = 3
        /** The last songs whose artists seed a refill, and how many songs it brings. */
        const val RADIO_SEED_SONGS = 5
        const val RADIO_REFILL_SONGS = 25

        /** Songs to follow the queue are looked for once this few (or fewer) are left after the one playing. */
        const val KEEP_PLAYING_LEFT = 2

        /** How many songs are found to follow it, each time. */
        const val KEEP_PLAYING_SONGS = 20

        /** How often the place in a playing song is written down. */
        const val SESSION_SAVE_MS = 10_000L

        /** How long effects wait for the next change before they reach the player. */
        const val EFFECTS_SETTLE_MS = 90L
        /** How long after start the restored song's stream is looked up (the app's first screen comes first). */
        const val RESTORE_PREPARE_MS = 1_500L
        const val WARM_KEEP_MS = 5 * 60_000L
        const val WARM_PER_MINUTE = 12

        /** How long a failed song's reason shows before the next song starts. */
        const val FAILED_MOVE_ON_MS = 1_200L

        /** Failures in a row after which the queue is no longer walked. */
        const val MAX_FAILED_IN_A_ROW = 5

        /** A starting service's own last song is kept off the screen this long at most. */
        const val STALE_SHOW_MS = 10_000L

        /** One page of merged answers; enough to scroll, not so many that a search never ends. */
        const val MAX_UNIFIED_RESULTS = 50
        const val CLOUD_REC_TIMEOUT_MS = 12_000L
    }
}

/** A sleep timer: a time on the clock, or the end of the song that is playing. */
sealed interface SleepTimer {
    data class At(val endsAt: Long, val minutes: Int) : SleepTimer
    data object EndOfSong : SleepTimer
}
