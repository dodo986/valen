/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.native

import app.valen.audio.AudioPlayer
import app.valen.audio.NativePlayback
import app.valen.audio.ResolvedStream
import app.valen.core.AudioQuality
import app.valen.core.EffectSupport
import app.valen.core.FolderFilterMode
import app.valen.core.FolderFilterPrefs
import app.valen.core.FolderListing
import app.valen.core.FolderSummary
import app.valen.core.LocalFolderCatalog
import app.valen.core.LocalPlaylistExtensions
import app.valen.core.MusicProvider
import app.valen.core.PlannedPlayback
import app.valen.core.PlayerSnapshot
import app.valen.core.PlaylistCatalog
import app.valen.core.PlaylistLink
import app.valen.core.PlaylistRef
import app.valen.core.ProviderEvent
import app.valen.core.ProviderId
import app.valen.core.RadioStation
import app.valen.core.ReadPlaylist
import app.valen.core.SessionState
import app.valen.core.SoundEffects
import app.valen.core.Track
import app.valen.core.fileTitle
import app.valen.core.isAudioPath
import app.valen.core.parseLocalPlaylist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * The files on this device as one more source: songs whose id is their path, played by the same
 * native sink as YouTube Music and SoundCloud (so the sound effects apply), and playlists read from
 * playlist files (`m3u`, `m3u8`, `pls`, `xspf`) or whole folders.
 *
 * It also plays every song the [kept] shelf has a file for — a Spotify song downloaded as its
 * YouTube Music copy included — under that song's own [Track], so the queue, the likes and the
 * stage never see the difference.
 *
 * A playlist entry whose file is not here (a list made on another machine) is still listed: it is
 * marked [ReadPlaylist.blocked], so the importer looks for the same recording on the services.
 */
class LocalProvider(
    private val playback: NativePlayback,
    private val tags: LocalTags,
    /** The device songs Valen already knows (the library's), which search looks through. */
    private val known: () -> List<Track>,
    /** Where playlist files are looked for when the import screen asks ("~/Music"). */
    private val musicFolder: File?,
    private val home: String = System.getProperty("user.home"),
) : MusicProvider, PlaylistCatalog, PlannedPlayback, LocalFolderCatalog {

    override val id: ProviderId = ProviderId.LOCAL
    override val provider: ProviderId get() = id

    private val _session = MutableStateFlow<SessionState>(SessionState.Connected("This device"))
    override val session: StateFlow<SessionState> = _session.asStateFlow()

    override val player: StateFlow<PlayerSnapshot?> get() = playback.snapshot
    override val events: SharedFlow<ProviderEvent> get() = playback.events

    override suspend fun connect() {}
    override suspend fun disconnect() {}

    override suspend fun search(query: String, limit: Int): List<Track> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty() || limit <= 0) return emptyList()
        return known().asSequence()
            .filter { it.provider == ProviderId.LOCAL }
            .distinctBy { it.key }
            .mapNotNull { t ->
                val title = t.title.lowercase()
                val hay = "$title ${t.artist.lowercase()} ${t.album.orEmpty().lowercase()}"
                if (words.all { it in hay }) t to words.count { it in title } else null
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(limit)
            .toList()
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
    override suspend fun stop() = playback.stop()
    override suspend fun prepare(track: Track) {}
    override suspend fun seek(positionMs: Long) = playback.seek(positionMs)
    override suspend fun setVolume(volume: Float) = playback.setVolume(volume)
    override suspend fun setQuality(quality: AudioQuality) {}

    override val effectSupport: EffectSupport
        get() = if (playback.takesEffects) EffectSupport.Full else EffectSupport.None("Needs FFmpeg's ffplay")

    override suspend fun setEffects(effects: SoundEffects) = playback.setEffects(effects)

    override fun setLoudnessNormalization(enabled: Boolean) = playback.setLoudnessNormalization(enabled)

    override suspend fun close() = playback.release()

    /** Playlist files in the music folder (two levels down), newest first. */
    override suspend fun playlists(): List<PlaylistRef> = withContext(Dispatchers.IO) {
        val root = musicFolder?.takeIf { it.isDirectory } ?: return@withContext emptyList()
        root.walkTopDown().maxDepth(3)
            .filter { it.isFile && it.extension.lowercase() in LocalPlaylistExtensions }
            .sortedByDescending { it.lastModified() }
            .take(MAX_LISTED)
            .map { f ->
                val count = runCatching {
                    parseLocalPlaylist(f.readText(), f.parentFile.absolutePath, f.extension).entries.size
                }.getOrDefault(0)
                PlaylistRef(
                    name = f.nameWithoutExtension,
                    trackCount = count,
                    owner = f.parentFile.toRelativeStringOr(home),
                    link = PlaylistLink(ProviderId.LOCAL, f.absolutePath, f.absolutePath),
                )
            }
            .toList()
    }

    override suspend fun read(link: PlaylistLink): ReadPlaylist = withContext(Dispatchers.IO) {
        val target = File(expand(link.playlistId ?: link.url)).let { runCatching { it.canonicalFile }.getOrDefault(it) }
        if (!target.exists()) throw IOException("${target.path} is not on this device")
        val (name, entries) = when {
            target.isDirectory -> target.name to folderEntries(target)
            target.extension.lowercase() in LocalPlaylistExtensions -> {
                val parsed = parseLocalPlaylist(target.readText(), target.parentFile.absolutePath, target.extension)
                (parsed.name ?: target.nameWithoutExtension) to parsed.entries.map { Entry(File(expand(it.path)), it.title, it.artist, it.durationMs) }
            }
            isAudioPath(target.path) -> fileTitle(target.path) to listOf(Entry(target))
            else -> throw IOException("Choose a playlist file (m3u, pls, xspf) or a folder of songs")
        }
        val blocked = HashSet<String>()
        val tracks = readAll(entries) { track, present -> if (!present) blocked += track.key }
        val missing = blocked.size
        ReadPlaylist(
            name = name,
            tracks = tracks,
            artworkUrl = tracks.firstNotNullOfOrNull { t -> t.artworkUrl?.takeIf { t.key !in blocked } },
            note = when (missing) {
                0 -> null
                1 -> "1 song is not on this device, so Valen looked for it on your services."
                else -> "$missing songs are not on this device, so Valen looked for them on your services."
            },
            link = PlaylistLink(ProviderId.LOCAL, target.absolutePath, target.absolutePath),
            blocked = blocked,
        )
    }

    private class Entry(val file: File, val title: String? = null, val artist: String? = null, val durationMs: Long = 0L)

    private fun folderEntries(folder: File): List<Entry> =
        folder.walkTopDown().maxDepth(8)
            .filter { it.isFile && isAudioPath(it.name) }
            .sortedWith(compareBy(NaturalOrder) { it.relativeTo(folder).path })
            .take(MAX_SONGS)
            .map { Entry(it) }
            .toList()

    /** Every entry as a song, its tags read a few files at a time; [mark] says which files are here. */
    private suspend fun readAll(entries: List<Entry>, mark: (Track, Boolean) -> Unit): List<Track> = coroutineScope {
        val gate = Semaphore(TAG_READERS)
        entries.map { e ->
            async {
                val present = e.file.isFile
                val tag = if (present) gate.withPermit { runCatching { tags.read(e.file) }.getOrNull() } else null
                val named = FfprobeTags.fromName(e.file)
                Track(
                    provider = ProviderId.LOCAL,
                    id = e.file.absolutePath,
                    title = tag?.title ?: e.title ?: named.title ?: fileTitle(e.file.path),
                    artist = tag?.artist ?: e.artist ?: named.artist ?: "",
                    album = tag?.album,
                    artworkUrl = tag?.artworkUrl,
                    durationMs = tag?.durationMs?.takeIf { it > 0 } ?: e.durationMs,
                ) to present
            }
        }.awaitAll().map { (track, present) ->
            mark(track, present)
            track
        }
    }

    private fun expand(path: String): String = if (path.startsWith("~/")) home + path.substring(1) else path

    // ---- LocalFolderCatalog (true nested folder-tree browser) ----

    override suspend fun rootFolders(filter: FolderFilterPrefs): List<FolderSummary> = withContext(Dispatchers.IO) {
        val seen = HashSet<String>()
        val results = ArrayList<FolderSummary>()
        val rootDir = musicFolder?.takeIf { it.isDirectory }?.let { canonicalOrSelf(it) }

        fun addFolderSummary(dir: File) {
            val canon = canonicalOrSelf(dir)
            if (!seen.add(canon.absolutePath)) return
            val summary = summarizeFolder(canon, filter, depth = 0, visited = HashSet())
            if (summary != null && summary.totalTrackCount > 0) {
                results += summary
            }
        }

        if (rootDir != null) {
            val allowedRoot = filter.allows(rootDir.absolutePath, rootDir.name)
            val directInRoot = if (allowedRoot) directAudioFiles(rootDir) else emptyList()
            val childDirs = rootDir.listFiles()?.filter { it.isDirectory }.orEmpty()
                .sortedWith(compareBy(NaturalOrder) { it.name })

            for (child in childDirs) {
                if (filter.allows(child.absolutePath, child.name) || filter.isAncestorOfIncluded(child.absolutePath)) {
                    addFolderSummary(child)
                }
            }
            if (directInRoot.isNotEmpty()) {
                val rootSummary = FolderSummary(
                    path = rootDir.absolutePath,
                    name = rootDir.name.ifBlank { rootDir.absolutePath },
                    directTrackCount = directInRoot.size,
                    subfolderCount = results.size,
                    totalTrackCount = directInRoot.size + results.sumOf { it.totalTrackCount },
                    coverUrl = FfprobeTags.folderCover(rootDir) ?: results.firstNotNullOfOrNull { it.coverUrl },
                    excluded = false,
                )
                if (seen.add(rootDir.absolutePath)) {
                    results.add(0, rootSummary)
                }
            }
        }

        // Also surface any explicitly whitelisted folders (e.g. external SD card or folders outside musicFolder).
        if (filter.mode == FolderFilterMode.WHITELIST) {
            for (raw in filter.includedFolders) {
                val expanded = expand(raw.trim())
                if (expanded.isEmpty()) continue
                val dir = File(expanded).takeIf { it.isDirectory } ?: continue
                val canon = canonicalOrSelf(dir)
                // If already inside rootDir and covered by a discovered root subfolder, don't duplicate.
                val underRoot = rootDir != null && (
                    canon.absolutePath == rootDir.absolutePath ||
                        canon.absolutePath.startsWith(rootDir.absolutePath + File.separator)
                    )
                if (!underRoot || results.isEmpty()) {
                    addFolderSummary(canon)
                }
            }
        }

        results
    }

    override suspend fun listFolder(path: String, filter: FolderFilterPrefs): FolderListing = withContext(Dispatchers.IO) {
        val dir = canonicalOrSelf(File(expand(path)))
        val rootCanon = musicFolder?.takeIf { it.isDirectory }?.let { canonicalOrSelf(it) }
        val parentPath = if (rootCanon != null && dir.absolutePath == rootCanon.absolutePath) {
            null
        } else {
            dir.parentFile?.absolutePath
        }
        if (!dir.isDirectory) {
            return@withContext FolderListing(
                path = dir.absolutePath,
                name = dir.name.ifBlank { dir.absolutePath },
                parentPath = parentPath,
                subfolders = emptyList(),
                tracks = emptyList(),
            )
        }

        val allowedHere = filter.allows(dir.absolutePath, dir.name)
        val childDirs = dir.listFiles()?.filter { it.isDirectory }.orEmpty()
            .sortedWith(compareBy(NaturalOrder) { it.name })
        val subfolders = childDirs.mapNotNull { child ->
            val childCanon = canonicalOrSelf(child)
            if (!filter.allows(childCanon.absolutePath, childCanon.name) &&
                !filter.isAncestorOfIncluded(childCanon.absolutePath)
            ) {
                return@mapNotNull null
            }
            summarizeFolder(childCanon, filter, depth = 0, visited = HashSet())
                ?.takeIf { it.totalTrackCount > 0 }
        }

        val tracks = if (allowedHere) {
            val files = directAudioFiles(dir).sortedWith(compareBy(NaturalOrder) { it.name }).take(MAX_SONGS)
            readAll(files.map { Entry(it) }) { _, _ -> }
        } else {
            emptyList()
        }

        FolderListing(
            path = dir.absolutePath,
            name = dir.name.ifBlank { dir.absolutePath },
            parentPath = parentPath,
            subfolders = subfolders,
            tracks = tracks,
        )
    }

    override suspend fun collectTracks(
        path: String,
        recursive: Boolean,
        filter: FolderFilterPrefs,
    ): List<Track> = withContext(Dispatchers.IO) {
        val dir = canonicalOrSelf(File(expand(path)))
        if (!dir.isDirectory) return@withContext emptyList()
        val files = if (!recursive) {
            if (!filter.allows(dir.absolutePath, dir.name)) {
                emptyList()
            } else {
                directAudioFiles(dir).sortedWith(compareBy(NaturalOrder) { it.name }).take(MAX_SONGS)
            }
        } else {
            val visited = HashSet<String>()
            val collected = ArrayList<File>()
            fun walk(current: File, depth: Int) {
                if (depth > MAX_FOLDER_DEPTH || collected.size >= MAX_SONGS) return
                val canon = canonicalOrSelf(current)
                if (!visited.add(canon.absolutePath)) return
                val allowed = filter.allows(canon.absolutePath, canon.name)
                if (!allowed && !filter.isAncestorOfIncluded(canon.absolutePath)) return
                if (allowed) {
                    directAudioFiles(canon)
                        .sortedWith(compareBy(NaturalOrder) { it.name })
                        .forEach { if (collected.size < MAX_SONGS) collected += it }
                }
                canon.listFiles()?.filter { it.isDirectory }.orEmpty()
                    .sortedWith(compareBy(NaturalOrder) { it.name })
                    .forEach { walk(it, depth + 1) }
            }
            walk(dir, 0)
            collected.sortedWith(compareBy(NaturalOrder) { it.relativeTo(dir).path })
        }
        readAll(files.map { Entry(it) }) { _, _ -> }
    }

    private fun summarizeFolder(
        dir: File,
        filter: FolderFilterPrefs,
        depth: Int,
        visited: MutableSet<String>,
    ): FolderSummary? {
        if (depth > MAX_FOLDER_DEPTH) return null
        val canon = canonicalOrSelf(dir)
        if (!visited.add(canon.absolutePath)) return null
        val allowed = filter.allows(canon.absolutePath, canon.name)
        val ancestor = filter.isAncestorOfIncluded(canon.absolutePath)
        if (!allowed && !ancestor) return null

        // Single directory listing pass for both audio counts and subdirectories
        val entries = canon.listFiles() ?: emptyArray()
        var directCount = 0
        val children = ArrayList<File>()
        for (entry in entries) {
            when {
                entry.isDirectory -> children += entry
                allowed && entry.isFile && isAudioPath(entry.name) -> directCount++
            }
        }
        var subWithAudio = 0
        var subTracks = 0
        val collectedCovers = LinkedHashSet<String>(4)
        FfprobeTags.folderCover(canon)?.let { collectedCovers += it }
        for (child in children) {
            val sub = summarizeFolder(child, filter, depth + 1, visited) ?: continue
            if (sub.totalTrackCount > 0) {
                subWithAudio++
                subTracks += sub.totalTrackCount
                for (c in sub.coverUrls) {
                    if (collectedCovers.size < 3) collectedCovers += c
                }
            }
        }
        val covers = collectedCovers.take(3)
        return FolderSummary(
            path = canon.absolutePath,
            name = canon.name.ifBlank { canon.absolutePath },
            directTrackCount = directCount,
            subfolderCount = subWithAudio,
            totalTrackCount = directCount + subTracks,
            coverUrl = covers.firstOrNull(),
            coverUrls = covers,
            excluded = !allowed && !ancestor,
        )
    }

    private fun directAudioFiles(dir: File): List<File> =
        dir.listFiles()?.filter { it.isFile && isAudioPath(it.name) }.orEmpty()

    private fun canonicalOrSelf(file: File): File =
        runCatching { file.canonicalFile }.getOrDefault(file)

    private fun File.toRelativeStringOr(base: String): String =
        absolutePath.let { if (it.startsWith(base)) "~" + it.removePrefix(base) else it }

    companion object {
        private const val TAG_READERS = 6
        private const val MAX_SONGS = 5_000
        private const val MAX_LISTED = 60
        private const val MAX_FOLDER_DEPTH = 8

        /**
         * The device's player: a live radio stream resolves to its HTTP stream URL, a local song
         * resolves to its own path, and any other song to the file the shelf keeps for it ([kept]).
         * A file that has gone says so in words.
         */
        fun playback(sink: AudioPlayer, scope: CoroutineScope, kept: (Track) -> String?): NativePlayback =
            NativePlayback(
                player = sink,
                scope = scope,
                idFor = { t ->
                    RadioStation.streamUrlOf(t)?.let { "${RadioStation.RADIO_TRACK_PREFIX}$it" }
                        ?: if (t.provider == ProviderId.LOCAL) t.id else kept(t) ?: t.id
                },
            ) { path, _ -> localStream(path) }

        fun localStream(path: String): ResolvedStream {
            if (path.startsWith(RadioStation.RADIO_TRACK_PREFIX)) {
                val streamUrl = path.removePrefix(RadioStation.RADIO_TRACK_PREFIX).trim()
                if (streamUrl.isEmpty()) throw IOException("Missing radio stream URL")
                return ResolvedStream(url = streamUrl, durationMs = 0L, checkEarlyEnd = false)
            }
            val file = File(path)
            if (!file.isFile) throw IOException("${file.name} is not on this device any more")
            return ResolvedStream(
                url = file.absolutePath,
                loudnessDb = FfprobeTags.readLoudnessDb(file),
            )
        }

        /** Zero-allocation two-pointer natural order: "Track 2" before "Track 10". */
        private val NaturalOrder = Comparator<String> { a, b ->
            var ia = 0
            var ib = 0
            val la = a.length
            val lb = b.length
            while (ia < la && ib < lb) {
                val ca = a[ia]
                val cb = b[ib]
                if (ca in '0'..'9' && cb in '0'..'9') {
                    // Skip leading zeros so "02" and "2" compare numerically equal
                    var za = ia
                    while (za < la && a[za] == '0') za++
                    var ea = za
                    while (ea < la && a[ea] in '0'..'9') ea++

                    var zb = ib
                    while (zb < lb && b[zb] == '0') zb++
                    var eb = zb
                    while (eb < lb && b[eb] in '0'..'9') eb++

                    val lenDiff = (ea - za) - (eb - zb)
                    if (lenDiff != 0) return@Comparator lenDiff
                    for (k in 0 until (ea - za)) {
                        val d = a[za + k] - b[zb + k]
                        if (d != 0) return@Comparator d
                    }
                    ia = ea
                    ib = eb
                } else {
                    val d = ca.lowercaseChar() - cb.lowercaseChar()
                    if (d != 0) return@Comparator d
                    ia++
                    ib++
                }
            }
            (la - ia) - (lb - ib)
        }
    }
}
