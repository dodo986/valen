/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.native

import app.myspoti.api.account.SignedOut
import app.myspoti.ytmusic.InnerTube
import app.myspoti.ytmusic.YtmParse
import app.valen.audio.NativePlayback
import app.valen.core.AudioQuality
import app.valen.core.ArtistCatalog
import app.valen.core.ArtistFollows
import app.valen.core.MusicProvider
import app.valen.core.PlannedPlayback
import app.valen.core.PlaylistCatalog
import app.valen.core.PlaylistLink
import app.valen.core.PlaylistRef
import app.valen.core.PlayerSnapshot
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.EffectSupport
import app.valen.core.SoundEffects
import app.valen.core.ProviderSignIn
import app.valen.core.ReadPlaylist
import app.valen.core.RecommendationCatalog
import app.valen.core.SessionState
import app.valen.core.SocialPerson
import app.valen.core.SocialProfile
import app.valen.core.SocialProfileCatalog
import app.valen.core.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient

/**
 * YouTube Music on the desktop with no browser: the web app's search API ([InnerTube]) for
 * looking, NewPipeExtractor for the stream ([YoutubeAudio]), and FFmpeg for the sound
 * ([NativePlayback]).
 *
 * Signing in is still the browser's job, and only when asked: [signIn] opens the private Chrome on
 * its own page on `connect()` and never on a play, so a machine with no browser at all still plays,
 * searches and skips.
 */
/**
 * What the provider can ask of the host when YouTube Music stops honouring the saved sign-in: the
 * host knows where a newer copy of the account's cookies might be (the desktop: the person's own
 * browser), and how to tell the person.
 */
interface SessionRecovery {
    /** Looks, silently, for a different session than the one refused; true when one is stored now. */
    suspend fun renew(): Boolean

    /** Nothing could renew the session: it is no longer a sign-in, and the person must be told. */
    suspend fun expired()
}

class YtmusicNativeProvider(
    private val signIn: ProviderSignIn,
    private val playback: NativePlayback,
    scope: CoroutineScope,
    /** The client the account's requests go through; the tests' own where no network is wanted. */
    accountHttp: OkHttpClient = OkHttpClient(),
    private val api: InnerTube = InnerTube(accountHttp, cookies = { null }),
    /**
     * The browser's cookies for YouTube Music, when one is signed in. The account's own playlists
     * are read on that session; a null or empty answer is a signed-out machine, and the playlists
     * screen then says so instead of opening a browser.
     */
    cookies: (suspend () -> String?)? = null,
    /** Renews a session YouTube refuses; none where the session cannot be renewed from outside. */
    private val recovery: SessionRecovery? = null,
) : MusicProvider, PlaylistCatalog, ArtistCatalog, ArtistFollows, SocialProfileCatalog, RecommendationCatalog, PlannedPlayback {

    override val id: ProviderId = ProviderId.YOUTUBE_MUSIC

    private val accountApi: InnerTube? = cookies?.let { InnerTube(accountHttp, it) }

    private val catalog = YtmusicPlaylistCatalog(api, accountApi)

    private val recommendations = YtmusicRecommendations(
        accountApi = { accountApi },
        isConnected = { session.value is SessionState.Connected },
        publicApi = api,
    )

    override val supportsAnonymousRadio: Boolean get() = true

    /**
     * Runs a read against [accountApi] when connected, silently falling back to the signed-out
     * [api] if the cookies are refused so public search/artist browsing never breaks.
     */
    private suspend fun <T> preferAccount(call: suspend (InnerTube) -> T): T {
        val active = accountApi?.takeIf { session.value is SessionState.Connected }
        if (active != null) {
            try {
                return call(active)
            } catch (_: SignedOut) {
            }
        }
        return call(api)
    }

    /**
     * An account call. When YouTube refuses the session it is not simply failed: a newer copy is
     * looked for, and the account is asked a plain question — a session that answers it is fine
     * and the call is made again once; one that does not is expired, which the host publishes, so
     * the person sees a service to sign in to again rather than lists that never come.
     */
    private suspend fun <T> account(call: suspend () -> T): T {
        try {
            return call()
        } catch (refused: SignedOut) {
            val host = recovery ?: throw refused
            host.renew()
            val session = accountApi ?: throw refused
            val alive = try {
                session.browse(LIBRARY_CHECK)
                true
            } catch (_: SignedOut) {
                false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline or a hiccup says nothing about the session.
                true
            }
            if (!alive) {
                host.expired()
                throw IllegalStateException(SESSION_EXPIRED)
            }
            try {
                return call()
            } catch (_: SignedOut) {
                throw IllegalStateException("YouTube Music refused that request; check this account can open it")
            }
        }
    }

    override val provider: ProviderId get() = id

    /** The songs, artists, albums and playlists of a query come in one reply, asked for once. */
    private val searches = YtmSearches(fetch = { q -> preferAccount { it.search(q) } }, scope = scope)

    private val artists = YtmusicArtists(browse = { id -> preferAccount { it.browse(id) } }, searches = searches)

    override suspend fun findArtists(query: String, limit: Int) = artists.find(query, limit)

    override suspend fun findReleases(query: String, limit: Int) = artists.findReleases(query, limit)

    override suspend fun findPlaylists(query: String, limit: Int) = artists.findPlaylists(query, limit)

    override suspend fun artist(id: String) = artists.artist(id)

    override suspend fun release(id: String) = artists.release(id)

    override suspend fun followedArtists(): List<String> =
        if (session.value is SessionState.Connected) catalog.followedArtists() else emptyList()

    override suspend fun myProfile(): SocialProfile? {
        if (session.value !is SessionState.Connected) return null
        val following = catalog.followedAccounts()
        return SocialProfile(
            provider = id,
            id = "me",
            name = "YouTube Music",
            followingCount = following.size,
            isSelf = true,
        )
    }

    override suspend fun userProfile(userId: String): SocialProfile? = null

    override suspend fun followers(userId: String?): List<SocialPerson> = emptyList()

    override suspend fun following(userId: String?): List<SocialPerson> =
        if (session.value is SessionState.Connected) catalog.followedAccounts() else emptyList()

    override suspend fun playlists(): List<PlaylistRef> = account { catalog.playlists() }

    override suspend fun read(link: PlaylistLink): ReadPlaylist = account { catalog.read(link) }

    override suspend fun addTrack(link: PlaylistLink, track: Track) {
        check(session.value is SessionState.Connected) { "Sign in to ${id.label} to add songs" }
        account { catalog.addTrack(link, track) }
    }

    override suspend fun removeTrack(link: PlaylistLink, track: Track) {
        check(session.value is SessionState.Connected) { "Sign in to ${id.label} to remove songs" }
        account { catalog.removeTrack(link, track) }
    }

    override suspend fun renamePlaylist(link: PlaylistLink, name: String) {
        check(session.value is SessionState.Connected) { "Sign in to ${id.label} to rename playlists" }
        account { catalog.renamePlaylist(link, name) }
    }

    override suspend fun setCover(link: PlaylistLink, jpeg: ByteArray?) {
        check(session.value is SessionState.Connected) { "Sign in to ${id.label} to change playlist covers" }
        account { catalog.setCover(link, jpeg) }
    }

    override suspend fun createPlaylist(name: String): PlaylistLink {
        check(session.value is SessionState.Connected) { "Sign in to ${id.label} to create playlists" }
        return account { catalog.createPlaylist(name) }
    }

    override val session: StateFlow<SessionState> get() = signIn.state

    override val player: StateFlow<PlayerSnapshot?> get() = playback.snapshot

    override val events: SharedFlow<ProviderEvent> get() = playback.events

    override suspend fun connect() = signIn.connect()

    override suspend fun disconnect() {
        searches.clear()
        recommendations.clearCache()
        signIn.disconnect()
    }

    override suspend fun forYou(limit: Int): List<Track> =
        if (session.value !is SessionState.Connected) emptyList()
        else try {
            account { recommendations.forYou(limit) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }

    override suspend fun trackRadio(track: Track, limit: Int): List<Track> =
        try {
            if (session.value is SessionState.Connected) {
                account { recommendations.trackRadio(track, limit) }
            } else {
                recommendations.trackRadio(track, limit)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }

    override suspend fun artistRadio(artistId: String, limit: Int): List<Track> =
        try {
            if (session.value is SessionState.Connected) {
                account { recommendations.artistRadio(artistId, limit) }
            } else {
                recommendations.artistRadio(artistId, limit)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }

    override suspend fun search(query: String, limit: Int): List<Track> {
        if (query.isBlank() || limit <= 0) return emptyList()
        return YtmParse.search(searches.answer(query))
            .filterIsInstance<YtmParse.Item.Song>()
            .mapNotNull { it.track.toValenTrack() }
            .distinctBy { it.id }
            .take(limit)
    }

    override suspend fun play(track: Track, startMs: Long) = playback.play(track, startMs)

    override suspend fun crossfadeTo(track: Track, durationMs: Int) = playback.crossfadeTo(track, durationMs)

    override suspend fun playPlanned(track: Track, startMs: Long, fadeOutAtMs: Long?, fadeOverlapMs: Int) =
        playback.playPlanned(track, startMs, fadeOutAtMs, fadeOverlapMs)

    override suspend fun crossfadeToPlanned(
        track: Track,
        durationMs: Int,
        fadeOutAtMs: Long?,
        fadeOverlapMs: Int,
        alignToPlan: Boolean,
    ) = playback.crossfadeToPlanned(track, durationMs, fadeOutAtMs, fadeOverlapMs, alignToPlan)

    override suspend fun setFadeOutPlan(atMs: Long?, overlapMs: Int) = playback.setFadeOutPlan(atMs, overlapMs)

    override suspend fun pause() = playback.pause()

    override suspend fun resume() = playback.resume()

    override suspend fun seek(positionMs: Long) = playback.seek(positionMs)

    override suspend fun setVolume(volume: Float) = playback.setVolume(volume)

    /** FFmpeg applies the effects; without ffplay nothing plays here at all. */
    override val effectSupport: EffectSupport
        get() = if (playback.takesEffects) EffectSupport.Full else EffectSupport.None("Needs FFmpeg's ffplay")

    override suspend fun setEffects(effects: SoundEffects) = playback.setEffects(effects)

    override fun setLoudnessNormalization(enabled: Boolean) = playback.setLoudnessNormalization(enabled)

    /** Another service's song starts: this one's stream is let go, not left paused and open. */
    override suspend fun stop() = playback.stop()

    /** Finds the next song's stream now, so it starts without a gap. */
    override suspend fun prepare(track: Track) = playback.prepare(track)
    override suspend fun warm(track: Track) = playback.warm(track)
    override fun isCached(track: Track): Boolean = playback.isCached(track)

    /** The next song is resolved at the new quality; the current one keeps its stream. */
    override suspend fun setQuality(quality: AudioQuality) = playback.setQuality(quality)

    override suspend fun close() = playback.release()

    private companion object {
        /** A plain account question: the library's own list of playlists. */
        const val LIBRARY_CHECK = "FEmusic_liked_playlists"
        const val SESSION_EXPIRED = "YouTube Music signed you out. Press Retry in Settings to sign in again."
    }
}
