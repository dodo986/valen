/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The answer to an import attempt: the playlist now in the library, or why there is none. */
sealed interface ImportResult {
    data class Imported(val playlist: Playlist) : ImportResult

    /** A sentence for the person; nothing was stored. */
    data class Failed(val reason: String) : ImportResult
}

/** A user-initiated add, confirmed remotely first for service playlists. */
sealed interface PlaylistAddResult {
    data class Added(val playlist: Playlist, val provider: ProviderId? = null) : PlaylistAddResult
    data class Failed(val reason: String) : PlaylistAddResult
}

/** One signed-in service's live playlists as shown in the library. */
data class AccountPlaylists(
    val provider: ProviderId,
    val playlists: List<PlaylistRef> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

/**
 * Gets playlists into Valen's library: reads a pasted address or an account list through the
 * service that owns it, matches what cannot be played here onto the services that can, and stores
 * the result under the source's identity so importing the same list again refreshes it.
 *
 * Signed-in account lists are also loaded live into [accounts] and opened on demand without
 * needing an explicit import; modifying or downloading one saves it into [library] automatically.
 */
class PlaylistManager(
    val library: PlaylistLibrary,
    catalogs: List<PlaylistCatalog> = emptyList(),
    private val search: suspend (provider: ProviderId, query: String, limit: Int) -> List<Track>,
    private val playable: (Track) -> Boolean,
    /** The services to look on, in the user's order: the first one with the song wins. */
    private val priority: () -> List<ProviderId> = { ProviderId.services },
    private val connected: (ProviderId) -> Boolean = { false },
) {
    private val catalogs = catalogs.associateBy { it.provider }
    private val cacheLock = Mutex()
    private val additions = Mutex()
    @Volatile
    private var accountCache: Map<String, Playlist> = emptyMap()

    private val _accounts = MutableStateFlow<Map<ProviderId, AccountPlaylists>>(emptyMap())
    val accounts: StateFlow<Map<ProviderId, AccountPlaylists>> = _accounts.asStateFlow()

    /** Every provider whose playlists this manager can read. */
    val catalogProviders: List<ProviderId> get() = catalogs.keys.toList()

    /** Whether a stored song's service can play it right now (a signed-out service cannot). */
    fun canPlay(track: Track): Boolean = playable(track)

    /** Whether this service's playlists can be read here at all. */
    fun canRead(provider: ProviderId): Boolean = provider in catalogs

    /**
     * Loads playlists for every signed-in service in [connected], dropping any signed-out ones.
     * Already-loaded services are kept unless [force] is true.
     */
    suspend fun loadAccounts(connected: Set<ProviderId>, force: Boolean = false) {
        val disconnected = _accounts.value.keys - connected
        if (disconnected.isNotEmpty()) {
            _accounts.value = _accounts.value - disconnected
            cacheLock.withLock {
                accountCache = accountCache.filterValues { it.source?.provider !in disconnected }
            }
        }
        val toLoad = ProviderId.services.filter { provider ->
            if (provider !in connected || !canRead(provider)) return@filter false
            val existing = _accounts.value[provider]
            force || existing == null || existing.error != null
        }
        if (toLoad.isEmpty()) return
        coroutineScope {
            toLoad.map { provider -> async { loadAccount(provider, force) } }.awaitAll()
        }
    }

    /** Refreshes one signed-in service's playlists in [accounts]. */
    suspend fun loadAccount(provider: ProviderId, force: Boolean = false) {
        if (!canRead(provider)) return
        val current = _accounts.value[provider]
        if (!force && current != null && current.loading) return
        _accounts.value = _accounts.value + (
            provider to AccountPlaylists(
                provider = provider,
                playlists = current?.playlists.orEmpty(),
                loading = true,
                error = null,
            )
        )
        try {
            val choices = accountPlaylists(provider)
            _accounts.value = _accounts.value + (
                provider to AccountPlaylists(
                    provider = provider,
                    playlists = if (choices.error != null) current?.playlists.orEmpty() else choices.playlists,
                    loading = false,
                    error = choices.error,
                )
            )
        } catch (e: CancellationException) {
            _accounts.value = if (current != null) {
                _accounts.value + (provider to current.copy(loading = false))
            } else {
                _accounts.value - provider
            }
            throw e
        }
    }

    /**
     * One service's playlists, or the reason it could not be asked. A service that fails is
     * reported, never hidden behind an empty list: "no playlists" and "could not load" are
     * different things to the person looking at them.
     */
    suspend fun accountPlaylists(provider: ProviderId): PlaylistChoices {
        val catalog = catalogs[provider] ?: return PlaylistChoices(
            provider,
            error = "Reading ${provider.label} playlists is not available on this device",
        )
        return try {
            PlaylistChoices(provider, catalog.playlists())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlaylistChoices(provider, error = e.message ?: "Could not read your ${provider.label} playlists")
        }
    }

    /** Imports whatever playlist the pasted address names. */
    suspend fun importLink(input: String, onProgress: (ImportProgress) -> Unit = {}): ImportResult {
        val link = parsePlaylistLink(input) ?: return ImportResult.Failed(
            "That is not a Spotify, YouTube Music or SoundCloud playlist link, or a playlist file on this device",
        )
        return importFrom(link, onProgress)
    }

    /** Imports a playlist the service itself listed. */
    suspend fun importPlaylist(ref: PlaylistRef, onProgress: (ImportProgress) -> Unit = {}): ImportResult =
        importFrom(ref.link, onProgress)

    /**
     * Opens a live account playlist without persisting it to [library]. If a library copy already
     * exists for [ref], returns (or refreshes) that copy; otherwise reads and caches it in memory.
     */
    suspend fun openAccountPlaylist(
        ref: PlaylistRef,
        force: Boolean = false,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportResult {
        val saved = library.playlists.value.firstOrNull { it.source?.key == ref.sourceKey }
        if (saved != null) {
            return if (force) refresh(saved.id, onProgress) else ImportResult.Imported(saved)
        }
        if (!force) {
            accountCache[ref.sourceKey]?.let { return ImportResult.Imported(it) }
        }
        return when (val read = readAndMatch(
            ref.link, onProgress, matchUnavailable = ref.provider != ProviderId.YOUTUBE_MUSIC,
        )) {
            is ReadResult.Failure -> ImportResult.Failed(read.reason)
            is ReadResult.Success -> {
                val playlist = Playlist(
                    id = "account:${ref.sourceKey}",
                    name = read.imported.name.ifBlank { ref.name },
                    tracks = read.imported.tracks,
                    source = read.source,
                    artworkUrl = read.imported.artworkUrl ?: ref.artworkUrl,
                    unmatched = read.imported.unmatched,
                    note = read.imported.notes.firstOrNull(),
                )
                cacheLock.withLock {
                    val additions = buildMap {
                        put(ref.sourceKey, playlist)
                        read.source.key?.let { put(it, playlist) }
                    }
                    accountCache = accountCache + additions
                }
                ImportResult.Imported(playlist)
            }
        }
    }

    /** Returns an opened account-only playlist currently in the in-memory cache, if any. */
    fun cachedAccountPlaylist(id: String): Playlist? =
        accountCache.values.firstOrNull { it.id == id }

    /**
     * Persists an opened account-only playlist into [library] (for local edits, renames, or
     * downloads) and clears it from the in-memory cache.
     */
    suspend fun ensureSaved(playlist: Playlist): Playlist {
        library.get(playlist.id)?.let { return it }
        playlist.source?.key?.let { key ->
            library.playlists.value.firstOrNull { it.source?.key == key }?.let { return it }
        }
        val saved = library.add(
            name = playlist.name,
            tracks = playlist.tracks,
            source = playlist.source,
            artworkUrl = playlist.artworkUrl,
            unmatched = playlist.unmatched,
            note = playlist.note,
        )
        cacheLock.withLock {
            accountCache = accountCache.filterValues {
                it.id != playlist.id && (playlist.source?.key == null || it.source?.key != playlist.source.key)
            }
        }
        return saved
    }

    /** The source's copy of a cross-service addition should show the same check mark. */
    fun trackIn(playlist: Playlist, track: Track): Track? = playlist.tracks.firstOrNull { it.key == track.key }
        ?: playlist.source?.provider?.takeIf { it != ProviderId.LOCAL && it != track.provider }?.let { provider ->
            playlist.tracks.firstOrNull {
                it.provider == provider && recordingKey(it.title, it.artist) == recordingKey(track.title, track.artist)
            }
        }

    /** Remote success is required before changing the local copy. No implicit offline queue. */
    suspend fun addTrack(playlist: Playlist, track: Track): PlaylistAddResult = additions.withLock {
        val current = library.get(playlist.id)
            ?: playlist.source?.key?.let { key -> library.playlists.value.firstOrNull { it.source?.key == key } }
            ?: cachedAccountPlaylist(playlist.id)
            ?: return@withLock PlaylistAddResult.Failed("That playlist is no longer available")
        addTrackLocked(current, track)
    }

    /**
     * Adds [track] to an unsaved live account playlist [ref] using a single remote read instead of
     * opening and reading it twice. If a library copy already exists, delegates to [addTrack].
     */
    suspend fun addTrack(ref: PlaylistRef, track: Track): PlaylistAddResult {
        library.playlists.value.firstOrNull { it.source?.key == ref.sourceKey }?.let {
            return addTrack(it, track)
        }
        return additions.withLock {
            library.playlists.value.firstOrNull { it.source?.key == ref.sourceKey }?.let {
                // Re-check inside the lock in case another call saved it; release not needed since
                // we can handle the saved copy below without re-entering.
                return@withLock addTrackLocked(it, track)
            }
            val provider = ref.provider
            if (!connected(provider)) return@withLock PlaylistAddResult.Failed("Sign in to ${provider.label} to add songs")
            val catalog = catalogs[provider]
                ?: return@withLock PlaylistAddResult.Failed("Adding songs to ${provider.label} is not available here")
            try {
                var added = track
                if (track.provider != provider) {
                    added = TrackMatcher.best(track, search(provider, TrackMatcher.query(track), 20).filter { it.provider == provider })
                        ?: return@withLock PlaylistAddResult.Failed("No matching recording was found on ${provider.label}; the song was not added")
                }
                val original = catalog.read(ref.link)
                val targetLink = original.link ?: ref.link
                if (original.tracks.none { it.key == added.key }) catalog.addTrack(targetLink, added)
                val imported = PlaylistImporter(search, playable).import(
                    original, priority(), matchUnavailable = false,
                )
                val resolved = original.link?.playlistId?.takeIf { it.isNotBlank() } ?: ref.link.playlistId
                val address = original.link?.url ?: ref.link.url
                val source = PlaylistSource(provider = provider, playlistId = resolved, url = address)
                val built = Playlist(
                    id = "account:${ref.sourceKey}",
                    name = imported.name.ifBlank { ref.name },
                    tracks = imported.tracks,
                    source = source,
                    artworkUrl = imported.artworkUrl ?: ref.artworkUrl,
                    unmatched = imported.unmatched,
                    note = imported.notes.firstOrNull(),
                )
                val saved = ensureSaved(built)
                library.addTracks(saved.id, listOf(added))
                PlaylistAddResult.Added(library.get(saved.id) ?: saved, provider)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PlaylistAddResult.Failed(addFailureReason(provider, e))
            }
        }
    }

    private suspend fun addTrackLocked(playlist: Playlist, track: Track): PlaylistAddResult {
        if (!playlist.takesSongs) return PlaylistAddResult.Failed("This playlist cannot take songs")
        val wasSaved = library.get(playlist.id) != null
        val provider = playlist.source?.provider?.takeIf { it != ProviderId.LOCAL }
        return try {
            var added = track
            if (provider != null) {
                if (!connected(provider)) return PlaylistAddResult.Failed("Sign in to ${provider.label} to add songs")
                val catalog = catalogs[provider]
                    ?: return PlaylistAddResult.Failed("Adding songs to ${provider.label} is not available here")
                val link = playlist.source.link()
                    ?: return PlaylistAddResult.Failed("This playlist has no source address")
                if (track.provider != provider) {
                    added = TrackMatcher.best(track, search(provider, TrackMatcher.query(track), 20).filter { it.provider == provider })
                        ?: return PlaylistAddResult.Failed("No matching recording was found on ${provider.label}; the song was not added")
                }
                if (provider == ProviderId.SOUNDCLOUD && !link.playlistId.isNullOrBlank()) {
                    catalog.addTrack(link, added)
                } else {
                    val original = catalog.read(link)
                    if (original.tracks.none { it.key == added.key }) catalog.addTrack(original.link ?: link, added)
                }
            }
            if (wasSaved && library.get(playlist.id) == null) return PlaylistAddResult.Failed(
                "The song is on ${provider?.label ?: "the source"}, but the local playlist was removed while adding it",
            )
            val saved = ensureSaved(playlist)
            library.addTracks(saved.id, listOf(added))
            PlaylistAddResult.Added(library.get(saved.id) ?: saved, provider)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlaylistAddResult.Failed(addFailureReason(provider, e))
        }
    }

    private fun addFailureReason(provider: ProviderId?, error: Exception): String {
        if (provider == null) return error.message ?: "Could not add the song"
        val message = error.message?.trim()
        if (error is UnsupportedOperationException) {
            return message?.takeIf { it.isNotEmpty() } ?: "Adding songs to ${provider.label} is not available here"
        }
        // Surface specific user-facing explanations (owner checks, incomplete SoundCloud lists,
        // startup waits, edit permission refusals) instead of hiding them behind a generic failure.
        if ((error is IllegalStateException || error is IllegalArgumentException) &&
            !message.isNullOrEmpty() && message.contains(' ')
        ) {
            return message
        }
        return "Could not confirm the addition on ${provider.label}. Check your sign-in, connection and playlist edit permission, then try again."
    }

    /** Reads a stored playlist's source again, keeping its place and id in the library. */
    suspend fun refresh(id: String, onProgress: (ImportProgress) -> Unit = {}): ImportResult {
        val playlist = library.get(id) ?: return ImportResult.Failed("That playlist is not in the library any more")
        val link = playlist.source?.link() ?: return ImportResult.Failed(
            "This playlist was made in Valen, so there is no source to refresh it from",
        )
        return importFrom(link, onProgress)
    }

    private suspend fun importFrom(link: PlaylistLink, onProgress: (ImportProgress) -> Unit): ImportResult {
        val read = when (val result = readAndMatch(link, onProgress)) {
            is ReadResult.Failure -> return ImportResult.Failed(result.reason)
            is ReadResult.Success -> result
        }
        val imported = read.imported
        if (imported.tracks.isEmpty() && imported.unmatched.isEmpty()) {
            return ImportResult.Failed(
                if (link.provider == ProviderId.LOCAL) "That playlist has no songs Valen can read" else "That ${link.provider.label} playlist is empty",
            )
        }
        val playlist = library.add(
            name = imported.name,
            tracks = imported.tracks,
            source = read.source,
            artworkUrl = imported.artworkUrl,
            unmatched = imported.unmatched,
            note = imported.notes.firstOrNull(),
        )
        return ImportResult.Imported(playlist)
    }

    private sealed interface ReadResult {
        data class Success(val imported: ImportedPlaylist, val source: PlaylistSource) : ReadResult
        data class Failure(val reason: String) : ReadResult
    }

    private suspend fun readAndMatch(
        link: PlaylistLink,
        onProgress: (ImportProgress) -> Unit,
        matchUnavailable: Boolean = true,
    ): ReadResult {
        val catalog = catalogs[link.provider] ?: return ReadResult.Failure(
            "Reading ${link.provider.label} playlists is not available on this device",
        )
        val source = try {
            catalog.read(link)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ReadResult.Failure(
                e.message ?: if (link.provider == ProviderId.LOCAL) "Could not read that playlist" else "Could not read that ${link.provider.label} playlist",
            )
        }

        // A fresh importer per run: its cache is only good for the songs of this one import.
        val imported = PlaylistImporter(search, playable).import(
            source, priority(), matchUnavailable = matchUnavailable, onProgress = onProgress,
        )
        // The reader's own address wins: it is the list's identity, not the share link's.
        val resolved = source.link?.playlistId?.takeIf { it.isNotBlank() } ?: link.playlistId
        val address = source.link?.url ?: link.url
        val playlistSource = PlaylistSource(provider = link.provider, playlistId = resolved, url = address)
        return ReadResult.Success(imported, playlistSource)
    }
}
