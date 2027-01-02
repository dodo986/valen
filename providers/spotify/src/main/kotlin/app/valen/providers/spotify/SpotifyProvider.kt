/* SPDX-License-Identifier: GPL-3.0-only */
// Valen, GPL-3.0. Playback goes through the Orpheon Web Player implementation vendored in
// :libs:spotify (https://github.com/kota-zo/Orpheon); see NOTICE.
package app.valen.providers.spotify

import app.valen.core.Lyrics
import app.valen.core.LyricsCatalog
import app.valen.core.LyricsQuery
import app.valen.core.LyricsSkipped
import app.valen.core.ArtistFollows
import app.valen.core.ArtistCatalog
import app.myspoti.api.ItemKind
import app.myspoti.api.NowPlaying
import app.myspoti.api.PlayerState
import app.myspoti.spotify.AccountPlan
import app.myspoti.spotify.SpotifyApi
import app.myspoti.spotify.bridge.AdBlock
import app.myspoti.spotify.bridge.AdSchedule
import app.myspoti.spotify.bridge.BridgeHost
import app.myspoti.spotify.bridge.PageDevice
import app.myspoti.spotify.gql.ClientTokenStore
import app.valen.core.AudioQuality
import app.valen.core.AudioSignalInfo
import app.valen.core.MusicProvider
import app.valen.core.PlaylistCatalog
import app.valen.core.PlaylistLink
import app.valen.core.PlaylistRef
import app.valen.core.PlayerSnapshot
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.ProviderSignIn
import app.valen.core.ReadPlaylist
import app.valen.core.RecommendationCatalog
import app.valen.core.SessionState
import app.valen.core.SignalSourceType
import app.valen.core.SocialPerson
import app.valen.core.SocialProfile
import app.valen.core.SocialProfileCatalog
import app.valen.core.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient

/**
 * Spotify behind [MusicProvider], on the vendored Web Player implementation in `:libs:spotify`.
 *
 * [host] runs the official Web Player page (Android WebView or desktop Chrome); sign-in belongs to
 * the platform's [ProviderSignIn]. The adapter plays one track at a time by using its uri as the
 * play context: Valen owns the queue, Spotify never gets one.
 */
class SpotifyProvider(
    private val host: BridgeHost,
    private val signIn: ProviderSignIn,
    scope: CoroutineScope,
    private val http: OkHttpClient = OkHttpClient(),
    /**
     * Asks the host to load the Web Player when it is not up: Android loads it late, on first
     * need, instead of at every start. A no-op where the page is always there.
     */
    private val wake: () -> Unit = {},
    private val userAgent: String? = null,
    private val deviceId: String? = null,
    private val tokenStore: ClientTokenStore? = null,
    private val waitForDevice: suspend () -> Boolean = { true },
    private val playWaitMs: Long = PLAY_WAIT_MS,
) : MusicProvider, PlaylistCatalog, ArtistFollows, ArtistCatalog, LyricsCatalog, SocialProfileCatalog, RecommendationCatalog {

    override val id: ProviderId = ProviderId.SPOTIFY

    /** Child of the caller's scope, so [close] stops this adapter's watchers, API and snapshot flow. */
    private val job = SupervisorJob(scope.coroutineContext[Job])
    private val ownScope = CoroutineScope(scope.coroutineContext + job)

    /** The vendored API. Hosts call [SpotifyApi.onPageLoaded] after each page load and [SpotifyApi.onPageStarting] when a load starts. */
    val api: SpotifyApi = SpotifyApi(host, ownScope, http, userAgent = userAgent, deviceId = deviceId, tokenStore = tokenStore)

    private val catalog = SpotifyPlaylistCatalog(api, http) { awaitReady(BOOT_WAIT_MS) }

    private val social = SpotifySocial(api.users, api.library) {
        session.value is SessionState.Connected && awaitReady(BOOT_WAIT_MS)
    }

    private val recommendations = SpotifyRecommendations(
        api = { api },
        isConnected = { session.value is SessionState.Connected },
        awaitReady = { awaitReady(BOOT_WAIT_MS) },
    )

    /**
     * Waits for the Web Player to be ready, first waking it when it is not up. A page that has to
     * boot first (late loading, a reopened browser) gets [ms]; a page that is up answers at once.
     */
    private suspend fun awaitReady(ms: Long): Boolean {
        if (api.ready.value) return true
        wake()
        withTimeoutOrNull(ms) { api.ready.first { it } }
        return api.ready.value
    }

    override val provider: ProviderId get() = id

    private val artists = SpotifyArtists({ api }) {
        if (!awaitReady(BOOT_WAIT_MS)) throw IllegalStateException("Spotify is still starting; try again in a moment")
    }

    override suspend fun findArtists(query: String, limit: Int) = artists.find(query, limit)

    override suspend fun artist(id: String) = artists.artist(id)

    override suspend fun release(id: String) = artists.release(id)

    override suspend fun findReleases(query: String, limit: Int) = artists.findReleases(query, limit)

    override suspend fun findPlaylists(query: String, limit: Int) = artists.findPlaylists(query, limit)

    /**
     * The song's words from Spotify's lyrics card, for a signed-in account. Never wakes the Web
     * Player: a page that is not up yet is skipped, and the song is asked about again later.
     */
    override suspend fun serviceLyrics(query: LyricsQuery): Lyrics? {
        if (session.value !is SessionState.Connected) return null
        if (!api.ready.value && !api.http.hasToken()) throw LyricsSkipped("Spotify's player is not up")
        val id = api.copyOf(query) ?: return null
        return api.extras.lyrics("spotify:track:$id")?.toValen(query.durationMs)
    }

    override suspend fun playlists(): List<PlaylistRef> = catalog.playlists()

    override suspend fun read(link: PlaylistLink): ReadPlaylist = catalog.read(link)

    override suspend fun addTrack(link: PlaylistLink, track: Track) {
        check(session.value is SessionState.Connected) { "Sign in to ${id.label} to add songs" }
        catalog.addTrack(link, track)
    }

    override suspend fun removeTrack(link: PlaylistLink, track: Track) {
        check(session.value is SessionState.Connected) { "Sign in to ${id.label} to remove songs" }
        catalog.removeTrack(link, track)
    }

    override suspend fun renamePlaylist(link: PlaylistLink, name: String) {
        check(session.value is SessionState.Connected) { "Sign in to ${id.label} to rename playlists" }
        catalog.renamePlaylist(link, name)
    }

    override suspend fun setCover(link: PlaylistLink, jpeg: ByteArray?) {
        check(session.value is SessionState.Connected) { "Sign in to ${id.label} to change playlist covers" }
        catalog.setCover(link, jpeg)
    }

    override suspend fun createPlaylist(name: String): PlaylistLink {
        check(session.value is SessionState.Connected) { "Sign in to ${id.label} to create playlists" }
        return catalog.createPlaylist(name)
    }

    override val session: StateFlow<SessionState> = signIn.state

    /** The Web Player plays for a signed-in account only. */
    override val playsSignedOut: Boolean get() = false

    /** The artists the account follows, from Revera's social following list with library fallback. */
    override suspend fun followedArtists(): List<String> = social.followedArtists()

    override suspend fun myProfile(): SocialProfile? = social.myProfile()

    override suspend fun userProfile(userId: String): SocialProfile? = social.userProfile(userId)

    override suspend fun followers(userId: String?): List<SocialPerson> = social.followers(userId)

    override suspend fun following(userId: String?): List<SocialPerson> = social.following(userId)

    override suspend fun isFollowingUser(userId: String): Boolean? = social.isFollowingUser(userId)

    override suspend fun setFollowingUser(userId: String, follow: Boolean) = social.setFollowingUser(userId, follow)

    override suspend fun forYou(limit: Int): List<Track> = recommendations.forYou(limit)

    override suspend fun trackRadio(track: Track, limit: Int): List<Track> = recommendations.trackRadio(track, limit)

    override suspend fun artistRadio(artistId: String, limit: Int): List<Track> = recommendations.artistRadio(artistId, limit)

    private val _events = MutableSharedFlow<ProviderEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<ProviderEvent> = _events

    @Volatile private var volume: Float = 1f

    /** When the page's own volume was last set: a play right after it does not ask again. */
    @Volatile private var volumeSetAt = 0L

    /** Set by [pause] and cleared by [play]/[resume]: a pause the user asked for is never a track end. */
    @Volatile private var pausedByUser = false

    @Volatile private var playGen = 0L
    private var retryLostJob: Job? = null
    @Volatile private var endedByAdBypassUri: String? = null

    /** True while another Spotify Connect device owns playback and our local native engine does not. */
    private fun isPlayingElsewhere(): Boolean =
        api.player.playsElsewhere.value && api.player.audio?.holdsPlayback != true

    override val player: StateFlow<PlayerSnapshot?> = combine(
        api.player.state,
        api.player.playsElsewhere,
    ) { state, elsewhere ->
        val snap = state?.toSnapshot() ?: return@combine null
        // Never report another Spotify Connect device's playback (paired Valen peer, TV, etc.) as
        // local playback — prevents double-counting, fake Wi-Fi mirroring, and pause ping-pong.
        if (elsewhere && api.player.audio?.holdsPlayback != true) {
            snap.copy(isPlaying = false, isBuffering = false)
        } else {
            snap
        }
    }.stateIn(ownScope, SharingStarted.Eagerly, null)

    private fun syncAdBlock() {
        val connected = session.value is SessionState.Connected
        val on = connected && AdBlock.activeFor(
            elsewhere = api.player.playsElsewhere.value,
            activeId = null,
            chosenId = null,
            jamMember = api.jam.member,
            premium = AccountPlan.isPremium,
            mirroring = false,
        )
        AdBlock.setActive(on)
    }

    init {
        val bypassTrackEnded: (String?) -> Boolean = { songUri ->
            if (songUri != null && (songUri.startsWith("spotify:track:") || songUri.startsWith("spotify:episode:"))) {
                val id = songUri.substringAfterLast(':')
                endedByAdBypassUri = songUri
                _events.tryEmit(ProviderEvent.TrackEnded("${ProviderId.SPOTIFY.name}:$id"))
                true
            } else {
                false
            }
        }
        api.player.onAdDueBypass = { songUri, _ -> bypassTrackEnded(songUri) }
        api.player.onAdStuckRecovered = { songUri -> bypassTrackEnded(songUri) }
        syncAdBlock()

        ownScope.launch { watchPlayback() }
        ownScope.launch { watchSession() }
        ownScope.launch {
            session.collect { state ->
                if (state is SessionState.Connected) {
                    syncAdBlock()
                } else {
                    AccountPlan.set(null)
                    AdSchedule.clear()
                    AdBlock.setActive(false)
                }
            }
        }
        ownScope.launch { api.player.playsElsewhere.collect { syncAdBlock() } }
        ownScope.launch { AccountPlan.premium.collect { syncAdBlock() } }
        ownScope.launch {
            api.ready.filter { it }.collect {
                if (session.value is SessionState.Connected) {
                    val delays = longArrayOf(2_000L, 5_000L)
                    for (attempt in 0..delays.size) {
                        if (session.value !is SessionState.Connected) break
                        val ok = try {
                            val answer = api.raw.gql("accountAttributes", buildJsonObject {})
                            val plan = AccountPlan.fromAnswer(answer)
                            if (plan != null) {
                                AccountPlan.set(plan)
                                true
                            } else false
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            false
                        }
                        if (ok || attempt == delays.size) break
                        delay(delays[attempt])
                    }
                    syncAdBlock()
                }
            }
        }
        // Spotify's own answer when it will not play: Orpheon's wording, shown as it is.
        ownScope.launch {
            api.player.refused.collect { _events.emit(ProviderEvent.Failed("Spotify refused to play this")) }
        }
        ownScope.launch {
            api.player.refusedAll.collect { _events.emit(ProviderEvent.Failed("Spotify refused to play this")) }
        }
        ownScope.launch {
            api.player.licencesRefused.collect { _events.emit(ProviderEvent.Failed("Spotify refused to play this")) }
        }
        ownScope.launch {
            api.player.drmMissing.filter { it }.collect {
                _events.emit(ProviderEvent.Failed("This device cannot play Spotify's protected audio. Update Android System WebView and Chrome."))
            }
        }
    }

    override suspend fun connect() = signIn.connect()

    override suspend fun disconnect() {
        runCatching { api.player.audio?.stop() }
        AccountPlan.set(null)
        AdSchedule.clear()
        AdBlock.setActive(false)
        social.forgetAccount()
        recommendations.clearCache()
        signIn.disconnect()
    }

    override suspend fun search(query: String, limit: Int): List<Track> {
        // A search at startup often beat the Web Player's own start: give it a moment instead of
        // refusing with "not ready".
        if (!api.http.hasToken() && !awaitReady(BOOT_WAIT_MS)) throw IllegalStateException("Spotify is still starting; try again in a moment")
        return api.search.tracks(query, 0, limit).items.mapNotNull { it.toValenTrack() }
    }

    /** Reports an asynchronous native playback failure so [PlaybackCoordinator] can fall back. */
    fun reportNativeFailure(message: String, trackUri: String? = null) {
        val key = trackUri
            ?.takeIf { it.startsWith("spotify:track:") || it.startsWith("spotify:episode:") }
            ?.substringAfterLast(':')
            ?.takeIf { it.isNotBlank() }
            ?.let { "${ProviderId.SPOTIFY.name}:$it" }
        _events.tryEmit(ProviderEvent.Failed(message, key))
    }

    override suspend fun play(track: Track, startMs: Long) {
        val uri = spotifyTrackUri(track)
        endedByAdBypassUri = null
        val gen = ++playGen
        retryLostJob?.cancel()
        val nativeAudio = api.player.audio
        if (nativeAudio?.on == true) {
            if (!api.http.hasToken() && !awaitReady(playWaitMs)) {
                throw IllegalStateException("Spotify is still starting; try again in a moment")
            }
            pausedByUser = false
            if (System.currentTimeMillis() - volumeSetAt > VOLUME_FRESH_MS) {
                api.player.setVolumeQuickly(volume.toDouble())
                volumeSetAt = System.currentTimeMillis()
            }
            val nativeOk = try {
                nativeAudio.play(
                    contextUri = uri,
                    trackUri = null,
                    index = null,
                    positionMs = startMs.takeIf { it > 0 },
                    order = null,
                    shuffle = null,
                )
                api.player.audio?.on == true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (nativeOk) return
        }
        // A page that was just reopened (its browser was closed and is being restarted) is not
        // ready for a play yet. Waiting here is better than losing the song the user asked for.
        if (!awaitReady(playWaitMs)) {
            throw IllegalStateException("Spotify is still starting; try again in a moment")
        }
        waitForDevice()
        // A hidden Web Player tab never loads the media the play asks for.
        runCatching { host.activate() }
        pausedByUser = false
        // Before the play: the page starts every song at its own level otherwise. Its own answer is
        // slow on an idle page (30 s, the first play of a session), its level is not: never wait,
        // and not twice in a row (the queue sets the volume just before it plays).
        if (System.currentTimeMillis() - volumeSetAt > VOLUME_FRESH_MS) {
            api.player.setVolumeQuickly(volume.toDouble())
            volumeSetAt = System.currentTimeMillis()
        }
        val sentAt = System.currentTimeMillis()
        // If another Spotify Connect device (e.g. a paired Valen phone or TV) is currently the
        // active Connect device, pull Connect to THIS Web Player first — otherwise `player.play`
        // resumes playback right back on that other device!
        val elsewhereNow = api.player.playsElsewhere.value || runCatching {
            withTimeoutOrNull(2_000L) { api.devices.refresh() }
            api.devices.devices.value.any { it.active && !it.local }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrDefault(false)
        if (elsewhereNow) {
            runCatching { withTimeoutOrNull(3_000L) { api.devices.pullHere() } }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            delay(350L)
        }
        // A track uri is a valid one-song context for the Web Player, which reuses its play call.
        api.player.play(uri, positionMs = startMs.takeIf { it > 0 })
        retryLostJob = ownScope.launch {
            val lost = withTimeoutOrNull(DEVICE_LOST_WAIT_MS) {
                while (PageDevice.commandLostAt < sentAt) delay(100)
                true
            } ?: false
            if (!lost || gen != playGen || pausedByUser) return@launch
            waitForDevice()
            if (gen != playGen || pausedByUser) return@launch
            runCatching { api.player.play(uri, positionMs = startMs.takeIf { it > 0 }) }
        }
    }

    override suspend fun pause() {
        playGen++
        retryLostJob?.cancel()
        pausedByUser = true
        // Another Spotify Connect device (e.g. a paired Valen peer or smart TV) owns playback now:
        // calling api.player.pause() would send a Connect pause to THAT device instead of here.
        if (isPlayingElsewhere()) return
        api.player.pause()
    }

    override suspend fun stop() {
        playGen++
        retryLostJob?.cancel()
        pausedByUser = true
        // Release the native Spotify Connect engine on Android immediately so handing off or
        // switching away cannot keep playing audio on this device.
        val native = api.player.audio
        if (native != null && (native.on || native.holdsPlayback)) {
            runCatching { native.stop() }
            return
        }
        if (isPlayingElsewhere()) return
        runCatching { api.player.pause() }
    }

    override suspend fun resume() {
        pausedByUser = false
        api.player.resume()
    }

    override suspend fun seek(positionMs: Long) = api.player.seek(positionMs)

    override suspend fun setVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        this.volume = v
        // Do not alter another Spotify Connect device's volume while it owns playback.
        if (isPlayingElsewhere()) return
        // A drag sends these one after another: the page's slow answer is not worth waiting for.
        api.player.setVolumeQuickly(v.toDouble())
        volumeSetAt = System.currentTimeMillis()
    }

    /** Spotify picks the stream's quality itself; the Web Player keeps its own setting. */
    override suspend fun setQuality(quality: AudioQuality) {}

    override fun setCrossfadeMs(ms: Int) {
        api.player.crossfadeSeconds = (ms / 1000).coerceIn(0, 12)
    }

    override suspend fun crossfadeTo(track: Track, durationMs: Int) {
        if (durationMs <= 0) {
            play(track, 0L)
            return
        }
        val targetVol = volume
        val halfMs = minOf(durationMs / 2L, 1_600L).coerceAtLeast(200L)
        val steps = 10
        val stepMs = (halfMs / steps).coerceAtLeast(20L)
        try {
            for (i in 1..steps) {
                val frac = 1f - (i.toFloat() / steps)
                api.player.setVolumeQuickly((targetVol * frac).toDouble())
                delay(stepMs)
            }
            play(track, 0L)
            for (i in 1..steps) {
                val frac = i.toFloat() / steps
                api.player.setVolumeQuickly((targetVol * frac).toDouble())
                delay(stepMs)
            }
        } finally {
            api.player.setVolumeQuickly(targetVol.toDouble())
            volumeSetAt = System.currentTimeMillis()
        }
    }

    override suspend fun close() {
        retryLostJob?.cancel()
        runCatching { api.player.audio?.stop() }
        // The vendored API has no close of its own: its work runs in the caller's scope. Stopping this
        // adapter's child scope ends the snapshot flow and both watchers.
        ownScope.cancel()
    }

    // ---- mapping -------------------------------------------------------------------------

    private fun NowPlaying.toCore(): Track = Track(
        provider = ProviderId.SPOTIFY,
        id = uri.substringAfterLast(':'),
        title = name,
        artist = artists.joinToString(", ") { it.name },
        album = album?.name?.takeIf { it.isNotBlank() },
        artworkUrl = imageUrl,
        durationMs = durationMs,
        explicit = explicit,
        uri = uri,
    )

    private fun PlayerState.toSnapshot(): PlayerSnapshot {
        val item = item?.takeIf { it.kind != ItemKind.AD }
        return PlayerSnapshot(
            track = item?.toCore(),
            isPlaying = item != null && !isPaused,
            isBuffering = isBuffering,
            positionMs = item?.let { positionAt(System.currentTimeMillis()) } ?: 0L,
            durationMs = item?.durationMs ?: 0L,
            canSeek = restrictions.canSeek,
            // The adapter plays a one-song context; the queue is Valen's, so a skip is always
            // possible: the coordinator plays the next entry, whatever the page allows itself.
            canSkip = true,
            volume = volume,
            signal = item?.let { SPOTIFY_SIGNAL },
        )
    }

    // ---- events --------------------------------------------------------------------------

    /**
     * [ProviderEvent.TrackEnded] when a song that was playing stops at (or past) its end, or gives way
     * to the page's next song. A pause the user asked for is not an end.
     */
    private suspend fun watchPlayback() {
        var previous: PlayerState? = null
        api.player.state.collect { state ->
            val before = previous
            previous = state
            if (isPlayingElsewhere()) return@collect
            if (before == null || before.isPaused) return@collect
            val item = before.item?.takeIf { it.kind != ItemKind.AD } ?: return@collect
            val stopped = state == null || state.isPaused || state.item?.uri != item.uri
            if (!stopped || pausedByUser) return@collect
            val at = before.positionAt(System.currentTimeMillis())
            val nearEnd = item.durationMs <= 0L || at >= item.durationMs - END_TOLERANCE_MS
            // The song that ended, not the one the page shows now: it may already be on another.
            if (nearEnd) {
                if (item.uri == endedByAdBypassUri) {
                    endedByAdBypassUri = null
                } else {
                    _events.emit(ProviderEvent.TrackEnded(item.toCore().key))
                }
            }
        }
    }

    /**
     * [ProviderEvent.SessionLost] when the page stops being ready for good. A quick page reload also
     * drops readiness, so the loss is only reported once it lasts [LOST_AFTER_MS].
     */
    private suspend fun watchSession() {
        var wasReady = false
        api.ready.collect { ready ->
            if (ready) {
                wasReady = true
                return@collect
            }
            if (!wasReady) return@collect
            delay(LOST_AFTER_MS)
            while (!api.ready.value && (api.player.isReloading || api.player.audio?.holdsPlayback == true || (api.player.audio?.on == true && api.http.hasToken()))) {
                delay(LOST_AFTER_MS)
            }
            if (!api.ready.value) {
                wasReady = false
                social.forgetAccount()
                recommendations.clearCache()
                _events.emit(ProviderEvent.SessionLost)
            }
        }
    }

    internal companion object {
        /** Normalizes a [Track] into a canonical `spotify:track:<id>` (or episode) URI. */
        internal fun spotifyTrackUri(track: Track): String {
            val raw = track.uri?.trim().orEmpty()
            if (raw.startsWith("spotify:track:") || raw.startsWith("spotify:episode:")) {
                return raw
            }
            val fromUrl = Regex("""https?://open\.spotify\.com/(?:intl-[^/]+/)?(track|episode)/([A-Za-z0-9]+)""")
                .find(raw)
                ?.let { m -> "spotify:${m.groupValues[1]}:${m.groupValues[2]}" }
            if (fromUrl != null) return fromUrl
            val id = track.id.trim().substringAfterLast(':')
            require(id.isNotEmpty()) { "Missing Spotify track id" }
            return "spotify:track:$id"
        }

        /** How long a search or a library read waits for a Web Player that has to boot first. */
        const val BOOT_WAIT_MS = 25_000L
        /** How long a play waits for it (the song asked for is not dropped for a slow start). */
        const val PLAY_WAIT_MS = 30_000L
        /** A song that stops this close to its end (or past it) is over, not paused. */
        const val END_TOLERANCE_MS = 1_500L
        /** How long the page may stay not-ready (a reload) before the session counts as lost. */
        const val LOST_AFTER_MS = 10_000L
        /** A volume set this recent is not asked for again before a play. */
        const val VOLUME_FRESH_MS = 1_000L
        /** How long after a play we watch for an asynchronous 404 DEVICE_NOT_FOUND from the relay. */
        const val DEVICE_LOST_WAIT_MS = 6_000L

        internal val SPOTIFY_SIGNAL = AudioSignalInfo(
            codec = "AAC / Vorbis",
            container = "Web Player",
            sampleRateHz = 44_100,
            channels = 2,
            sourceType = SignalSourceType.DRM_PLAYER,
            outputSink = "Spotify Web Player",
        )
    }
}
