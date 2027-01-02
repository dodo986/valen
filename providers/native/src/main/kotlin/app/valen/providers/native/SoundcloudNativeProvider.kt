/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.native

import app.valen.audio.NativePlayback
import app.valen.audio.SoundcloudAudio
import app.valen.audio.SoundcloudSession
import app.valen.core.ArtistFollows
import app.valen.core.AudioQuality
import app.valen.core.MusicProvider
import app.valen.core.PlannedPlayback
import app.valen.core.PlaylistCatalog
import app.valen.core.PlaylistLink
import app.valen.core.PlaylistRef
import app.valen.core.PlaylistSearch
import app.valen.core.PlayerSnapshot
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.EffectSupport
import app.valen.core.SoundEffects
import app.valen.core.ProviderSignIn
import app.valen.core.ReadPlaylist
import app.valen.core.RecommendationCatalog
import app.valen.core.ServicePlaylist
import app.valen.core.SessionState
import app.valen.core.SocialPerson
import app.valen.core.SocialProfile
import app.valen.core.SocialProfileCatalog
import app.valen.core.Taste
import app.valen.core.Track
import app.valen.core.recordingKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/**
 * SoundCloud on the desktop with no browser: its own API ([SoundcloudAudio]) for search and the
 * stream, FFmpeg for the sound ([NativePlayback]).
 *
 * The API's `client_id` is read from SoundCloud's page at runtime, never stored in the app.
 * Signing in, when the user asks for it, still goes through the private Chrome; playback does not.
 *
 * It has no artist pages (SoundCloud's are accounts, not artists) but it does find its own sets by
 * name ([PlaylistSearch]), which is what puts SoundCloud's playlists and albums in search results.
 */
class SoundcloudNativeProvider(
    private val signIn: ProviderSignIn,
    private val playback: NativePlayback,
    private val audio: SoundcloudAudio,
    /** The account's session from the browser's cookies, when one is signed in; never stored. */
    session: (suspend () -> SoundcloudSession?)? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) : MusicProvider, PlaylistCatalog, PlaylistSearch, ArtistFollows, SocialProfileCatalog, RecommendationCatalog, PlannedPlayback {

    override val id: ProviderId = ProviderId.SOUNDCLOUD

    private val accountSession = session
    private val catalog = SoundcloudPlaylistCatalog(audio, session)
    private val cacheLock = Mutex()
    private var cachedForYou: Pair<List<Track>, Long>? = null

    override val provider: ProviderId get() = id

    override val supportsAnonymousRadio: Boolean get() = true

    override suspend fun followedArtists(): List<String> =
        if (session.value is SessionState.Connected) catalog.followedArtists() else emptyList()

    override suspend fun myProfile(): SocialProfile? =
        if (session.value is SessionState.Connected) catalog.myProfile() else null

    override suspend fun userProfile(userId: String): SocialProfile? =
        if (session.value is SessionState.Connected) catalog.userProfile(userId) else null

    override suspend fun followers(userId: String?): List<SocialPerson> =
        if (session.value is SessionState.Connected) catalog.followers(userId) else emptyList()

    override suspend fun following(userId: String?): List<SocialPerson> =
        if (session.value is SessionState.Connected) catalog.following(userId) else emptyList()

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

    override suspend fun createPlaylist(name: String): PlaylistLink {
        check(session.value is SessionState.Connected) { "Sign in to ${id.label} to create playlists" }
        return catalog.createPlaylist(name)
    }

    override suspend fun findPlaylists(query: String, limit: Int): List<ServicePlaylist> =
        catalog.findPlaylists(query, limit)

    override val session: StateFlow<SessionState> get() = signIn.state

    override val player: StateFlow<PlayerSnapshot?> get() = playback.snapshot

    override val events: SharedFlow<ProviderEvent> get() = playback.events

    override suspend fun connect() = signIn.connect()

    override suspend fun disconnect() {
        cachedForYou = null
        signIn.disconnect()
    }

    override suspend fun forYou(limit: Int): List<Track> {
        if (limit <= 0 || this.session.value !is SessionState.Connected) return emptyList()
        val signedIn = activeSessionOrNull() ?: return emptyList()
        cachedForYou?.let { (tracks, at) ->
            if (clock() - at < FOR_YOU_CACHE_MS && tracks.isNotEmpty()) return tracks.take(limit)
        }
        return cacheLock.withLock {
            cachedForYou?.let { (tracks, at) ->
                if (clock() - at < FOR_YOU_CACHE_MS && tracks.isNotEmpty()) return@withLock tracks.take(limit)
            }
            if (this.session.value !is SessionState.Connected) return@withLock emptyList()
            val (stream, likes) = coroutineScope {
                val streamDeferred = async { quietly { audio.accountStream(signedIn, 30) }.orEmpty() }
                val likesDeferred = async { quietly { audio.accountLikes(signedIn, 30) }.orEmpty() }
                streamDeferred.await() to likesDeferred.await()
            }
            val likedRecs = likes.mapTo(HashSet()) {
                val t = it.toValenTrack()
                recordingKey(t.title, t.artist)
            }
            // Fan out related tracks from up to 3 sampled likes (or stream uploads) instead of
            // dumping already-liked tracks straight back into For You.
            val seedPool = (likes.take(12) + stream.take(6)).distinctBy { it.id }.shuffled(Random.Default).take(3)
            val relatedBuckets = if (seedPool.isNotEmpty()) {
                coroutineScope {
                    seedPool.map { seed ->
                        async {
                            quietly {
                                audio.relatedTracks(seed.id, 18, signedIn)
                                    .map { it.toValenTrack() }
                                    .filter { recordingKey(it.title, it.artist) !in likedRecs }
                            }.orEmpty()
                        }
                    }.awaitAll()
                }
            } else {
                emptyList()
            }
            val freshStream = stream
                .map { it.toValenTrack() }
                .filter { recordingKey(it.title, it.artist) !in likedRecs }
            val buckets = (relatedBuckets + listOf(freshStream)).filter { it.isNotEmpty() }
            val merged = interleaveUnique(buckets, limit)
            if (merged.isNotEmpty()) cachedForYou = merged to clock()
            merged
        }
    }

    override suspend fun trackRadio(track: Track, limit: Int): List<Track> {
        if (limit <= 0 || track.provider != ProviderId.SOUNDCLOUD) return emptyList()
        val signedIn = if (this.session.value is SessionState.Connected) activeSessionOrNull() else null
        val seedRec = recordingKey(track.title, track.artist)
        return quietly {
            audio.relatedTracks(track.id, (limit + 5).coerceAtMost(50), signedIn)
                .map { it.toValenTrack() }
                .filter { it.id != track.id && recordingKey(it.title, it.artist) != seedRec }
                .distinctBy { recordingKey(it.title, it.artist) }
                .take(limit)
        }.orEmpty()
    }

    override suspend fun artistRadio(artistId: String, limit: Int): List<Track> {
        val cleanName = artistId.trim()
        if (limit <= 0 || cleanName.isEmpty()) return emptyList()
        val signedIn = if (this.session.value is SessionState.Connected) activeSessionOrNull() else null
        val targetKey = Taste.artistKey(cleanName)
        val hits = quietly { audio.search(cleanName, 12) }.orEmpty()
        val matchingSeeds = hits
            .filter { sc ->
                val track = sc.toValenTrack()
                targetKey.isNotEmpty() && targetKey in Taste.creditsOf(track.artist)
            }
            .take(6)
            .shuffled(Random.Default)
            .take(2)
        if (matchingSeeds.isEmpty()) return emptyList()
        val seedRecs = matchingSeeds.mapTo(HashSet()) {
            val t = it.toValenTrack()
            recordingKey(t.title, t.artist)
        }
        val buckets = coroutineScope {
            matchingSeeds.map { seed ->
                async {
                    quietly {
                        audio.relatedTracks(seed.id, 18, signedIn)
                            .map { it.toValenTrack() }
                            .filter { it.id != seed.id && recordingKey(it.title, it.artist) !in seedRecs }
                    }.orEmpty()
                }
            }.awaitAll()
        }.filter { it.isNotEmpty() }
        return interleaveUnique(buckets, limit)
    }

    private suspend fun activeSessionOrNull(): SoundcloudSession? = try {
        accountSession?.invoke()?.takeIf { it.accessToken.isNotBlank() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun interleaveUnique(lists: List<List<Track>>, limit: Int): List<Track> {
        if (lists.isEmpty()) return emptyList()
        val out = ArrayList<Track>(limit)
        val seen = HashSet<String>()
        val longest = lists.maxOf { it.size }
        for (i in 0 until longest) {
            for (list in lists) {
                val track = list.getOrNull(i) ?: continue
                val rec = recordingKey(track.title, track.artist)
                if (rec.isEmpty() || !seen.add(rec)) continue
                out += track
                if (out.size >= limit) return out
            }
        }
        return out
    }

    private suspend fun <T> quietly(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val FOR_YOU_CACHE_MS = 5 * 60_000L
    }

    override suspend fun search(query: String, limit: Int): List<Track> {
        if (query.isBlank() || limit <= 0) return emptyList()
        return audio.search(query.trim(), limit).map { it.toValenTrack() }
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

    override suspend fun setQuality(quality: AudioQuality) = playback.setQuality(quality)

    override suspend fun close() = playback.release()
}
