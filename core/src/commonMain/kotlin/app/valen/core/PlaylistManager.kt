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

/** A user-initiated removal, confirmed remotely first for service playlists. */
sealed interface PlaylistRemoveResult {
    data class Removed(val playlist: Playlist, val provider: ProviderId? = null) : PlaylistRemoveResult
    data class Failed(val reason: String) : PlaylistRemoveResult
}

/** A user-initiated rename, confirmed remotely first for service playlists. */
sealed interface PlaylistRenameResult {
    data class Renamed(val playlist: Playlist, val provider: ProviderId? = null) : PlaylistRenameResult
    data class Failed(val reason: String) : PlaylistRenameResult
}

/** A user-initiated cover update: synced to a service when possible, or kept locally with a reason. */
sealed interface PlaylistCoverResult {
    data class Updated(
        val playlist: Playlist,
        val removed: Boolean = false,
        val provider: ProviderId? = null,
        val localOnlyReason: String? = null,
    ) : PlaylistCoverResult
    data class Failed(val reason: String) : PlaylistCoverResult
}

/** A user-initiated creation, confirmed remotely first when targeting a service. */
sealed interface PlaylistCreateResult {
    data class Created(val playlist: Playlist, val provider: ProviderId? = null) : PlaylistCreateResult
    data class Failed(val reason: String) : PlaylistCreateResult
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
    private val externalReader: ExternalPlaylistReader? = null,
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
        val link = parsePlaylistLink(input)
        if (link != null) return importFrom(link, onProgress)
        val ext = parseExternalPlaylistLink(input) ?: return ImportResult.Failed(
            "That is not a Spotify, YouTube Music, SoundCloud, Apple Music or Deezer playlist link, or a playlist file on this device",
        )
        if (externalReader == null) {
            return ImportResult.Failed("Reading ${ext.host.label} playlists is not available on this device")
        }
        return importFrom(
            PlaylistLink(ProviderId.LOCAL, "${ext.host.name.lowercase()}:${ext.id}", ext.url),
            onProgress,
        )
    }

    /** Imports a playlist from CSV text (TuneMyMusic / Exportify / Valen CSV). */
    suspend fun importCsv(name: String, csv: String, onProgress: (ImportProgress) -> Unit = {}): ImportResult {
        val parsed = CsvTransfer.parse(name, csv)
        if (parsed.tracks.isEmpty()) return ImportResult.Failed("That CSV file has no songs Valen can read")
        val imported = PlaylistImporter(search, playable).import(
            parsed, priority(), matchUnavailable = true, onProgress = onProgress,
        )
        if (imported.tracks.isEmpty() && imported.unmatched.isEmpty()) {
            return ImportResult.Failed("No matching songs were found for that CSV")
        }
        val playlist = library.add(
            name = imported.name,
            tracks = imported.tracks,
            artworkUrl = imported.artworkUrl,
            unmatched = imported.unmatched,
            note = imported.notes.firstOrNull(),
        )
        return ImportResult.Imported(playlist)
    }

    /** Returns true if [track] (by key or normalized title+artist) is already in [playlistId]. */
    fun hasDuplicate(playlistId: String, track: Track): Boolean {
        val playlist = library.get(playlistId) ?: cachedAccountPlaylist(playlistId) ?: return false
        val normTitle = track.title.trim().lowercase()
        val normArtist = track.artist.trim().lowercase()
        return playlist.tracks.any {
            it.key == track.key ||
                (it.title.trim().lowercase() == normTitle && it.artist.trim().lowercase() == normArtist)
        }
    }

    /** Re-syncs [id] from its source and returns the previous snapshot alongside the result for Undo. */
    suspend fun refreshWithUndo(id: String, onProgress: (ImportProgress) -> Unit = {}): Pair<ImportResult, Playlist?> {
        val before = library.get(id)
        return refresh(id, onProgress) to before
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
                PlaylistAddResult.Failed(mutationFailureReason("addition", provider, e))
            }
        }
    }

    /** Remote success is required before removing from the local copy. */
    suspend fun removeTrack(playlist: Playlist, track: Track): PlaylistRemoveResult = additions.withLock {
        val current = library.get(playlist.id)
            ?: playlist.source?.key?.let { key -> library.playlists.value.firstOrNull { it.source?.key == key } }
            ?: cachedAccountPlaylist(playlist.id)
            ?: return@withLock PlaylistRemoveResult.Failed("That playlist is no longer available")
        val wasSaved = library.get(current.id) != null
        val provider = current.source?.provider?.takeIf { it != ProviderId.LOCAL }
        val localTarget = trackIn(current, track) ?: track
        try {
            if (provider != null && localTarget.provider == provider) {
                if (!connected(provider)) return@withLock PlaylistRemoveResult.Failed("Sign in to ${provider.label} to remove songs")
                val catalog = catalogs[provider]
                    ?: return@withLock PlaylistRemoveResult.Failed("Removing songs from ${provider.label} is not available here")
                val link = current.source.link()
                    ?: return@withLock PlaylistRemoveResult.Failed("This playlist has no source address")
                catalog.removeTrack(link, localTarget)
            }
            if (wasSaved && library.get(current.id) == null) return@withLock PlaylistRemoveResult.Failed(
                "The song was removed on ${provider?.label ?: "the source"}, but the local playlist was removed while updating it",
            )
            val saved = ensureSaved(current)
            library.removeTrack(saved.id, localTarget.key)
            PlaylistRemoveResult.Removed(library.get(saved.id) ?: saved, provider)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlaylistRemoveResult.Failed(mutationFailureReason("removal", provider, e))
        }
    }

    /** Remote success is required before renaming the local copy. */
    suspend fun renamePlaylist(playlist: Playlist, name: String): PlaylistRenameResult = additions.withLock {
        val clean = name.trim().take(80)
        if (clean.isEmpty()) return@withLock PlaylistRenameResult.Failed("Playlist name cannot be empty")
        val current = library.get(playlist.id)
            ?: playlist.source?.key?.let { key -> library.playlists.value.firstOrNull { it.source?.key == key } }
            ?: cachedAccountPlaylist(playlist.id)
            ?: return@withLock PlaylistRenameResult.Failed("That playlist is no longer available")
        if (current.name == clean) return@withLock PlaylistRenameResult.Renamed(current, null)
        val wasSaved = library.get(current.id) != null
        val provider = current.source?.provider?.takeIf { it != ProviderId.LOCAL }
        try {
            if (provider != null) {
                if (!connected(provider)) return@withLock PlaylistRenameResult.Failed("Sign in to ${provider.label} to rename playlists")
                val catalog = catalogs[provider]
                    ?: return@withLock PlaylistRenameResult.Failed("Renaming playlists on ${provider.label} is not available here")
                val link = current.source.link()
                    ?: return@withLock PlaylistRenameResult.Failed("This playlist has no source address")
                catalog.renamePlaylist(link, clean)
            }
            if (wasSaved && library.get(current.id) == null) return@withLock PlaylistRenameResult.Failed(
                "The playlist was renamed on ${provider?.label ?: "the source"}, but the local playlist was removed while updating it",
            )
            val saved = ensureSaved(current)
            library.rename(saved.id, clean)
            PlaylistRenameResult.Renamed(library.get(saved.id) ?: saved, provider)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlaylistRenameResult.Failed(mutationFailureReason("rename", provider, e))
        }
    }

    /**
     * Changes or clears a playlist's cover. For service-backed playlists, syncs to the cloud when
     * signed in and supported; falls back to saving the custom cover locally with a reason when
     * cloud sync is unavailable or refused.
     */
    suspend fun setCover(playlist: Playlist, artworkUrl: String?, jpeg: ByteArray? = null): PlaylistCoverResult = additions.withLock {
        val current = library.get(playlist.id)
            ?: playlist.source?.key?.let { key -> library.playlists.value.firstOrNull { it.source?.key == key } }
            ?: cachedAccountPlaylist(playlist.id)
            ?: return@withLock PlaylistCoverResult.Failed("That playlist is no longer available")
        if (!current.takesSongs) return@withLock PlaylistCoverResult.Failed("This playlist's cover cannot be changed")
        val cleanUrl = artworkUrl?.trim()?.takeIf { it.isNotEmpty() }
        val wasSaved = library.get(current.id) != null
        val provider = current.source?.provider?.takeIf { it != ProviderId.LOCAL }
        var syncedProvider: ProviderId? = null
        var localOnlyReason: String? = null
        if (provider != null) {
            val catalog = catalogs[provider]
            val link = current.source.link()
            when {
                !connected(provider) -> localOnlyReason = "Sign in to ${provider.label} to sync covers"
                catalog == null -> localOnlyReason = "Changing covers on ${provider.label} is not available here"
                link == null -> localOnlyReason = "This playlist has no source address"
                cleanUrl != null && (jpeg == null || jpeg.isEmpty()) ->
                    localOnlyReason = "Could not encode cover for ${provider.label}"
                else -> try {
                    catalog.setCover(link, if (cleanUrl == null) null else jpeg)
                    syncedProvider = provider
                } catch (e: CancellationException) {
                    throw e
                } catch (_: UnsupportedOperationException) {
                    localOnlyReason = "${provider.label} does not support cover sync"
                } catch (e: Exception) {
                    localOnlyReason = mutationFailureReason("cover update", provider, e)
                }
            }
        }
        if (wasSaved && library.get(current.id) == null) {
            return@withLock PlaylistCoverResult.Failed(
                if (syncedProvider != null) {
                    "The cover was updated on ${syncedProvider.label}, but the local playlist was removed while updating it"
                } else {
                    "That playlist was removed while updating its cover"
                },
            )
        }
        val saved = ensureSaved(current)
        library.setCover(saved.id, artworkUrl = cleanUrl, custom = cleanUrl != null && syncedProvider == null)
        PlaylistCoverResult.Updated(
            playlist = library.get(saved.id) ?: saved,
            removed = cleanUrl == null,
            provider = syncedProvider,
            localOnlyReason = localOnlyReason,
        )
    }

    /** Creates a local playlist, or creates one in [provider] first and tracks it locally. */
    suspend fun createPlaylist(name: String, provider: ProviderId? = null): PlaylistCreateResult = additions.withLock {
        val clean = name.trim().ifBlank { "New playlist" }.take(80)
        val target = provider?.takeIf { it != ProviderId.LOCAL }
        if (target == null) {
            return@withLock PlaylistCreateResult.Created(library.create(clean), null)
        }
        try {
            if (!connected(target)) return@withLock PlaylistCreateResult.Failed("Sign in to ${target.label} to create playlists")
            val catalog = catalogs[target]
                ?: return@withLock PlaylistCreateResult.Failed("Creating playlists on ${target.label} is not available here")
            val link = catalog.createPlaylist(clean)
            val source = PlaylistSource(provider = target, playlistId = link.playlistId, url = link.url)
            val saved = library.add(name = clean, tracks = emptyList(), source = source)
            PlaylistCreateResult.Created(saved, target)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlaylistCreateResult.Failed(mutationFailureReason("creation", target, e))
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
            PlaylistAddResult.Failed(mutationFailureReason("addition", provider, e))
        }
    }

    private fun mutationFailureReason(action: String, provider: ProviderId?, error: Exception): String {
        if (provider == null) return error.message ?: "Could not update the playlist"
        val message = error.message?.trim()
        if (error is UnsupportedOperationException) {
            return message?.takeIf { it.isNotEmpty() } ?: "This playlist action on ${provider.label} is not available here"
        }
        // Surface specific user-facing explanations (owner checks, incomplete SoundCloud lists,
        // startup waits, edit permission refusals) instead of hiding them behind a generic failure.
        if ((error is IllegalStateException || error is IllegalArgumentException) &&
            !message.isNullOrEmpty() && message.contains(' ')
        ) {
            return message
        }
        return "Could not confirm the $action on ${provider.label}. Check your sign-in, connection and playlist edit permission, then try again."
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
        val extRef = if (link.provider == ProviderId.LOCAL) parseExternalPlaylistLink(link.url) else null
        val source = if (extRef != null) {
            val reader = externalReader ?: return ReadResult.Failure(
                "Reading ${extRef.host.label} playlists is not available on this device",
            )
            try {
                reader.read(extRef)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ReadResult.Failure(e.message ?: "Could not read that ${extRef.host.label} playlist")
            }
        } else {
            val catalog = catalogs[link.provider] ?: return ReadResult.Failure(
                "Reading ${link.provider.label} playlists is not available on this device",
            )
            try {
                catalog.read(link)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ReadResult.Failure(
                    e.message ?: if (link.provider == ProviderId.LOCAL) "Could not read that playlist" else "Could not read that ${link.provider.label} playlist",
                )
            }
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
