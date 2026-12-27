/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.sync

import app.valen.core.AsyncJsonWriter
import app.valen.core.AutoSkipConfig
import app.valen.core.ColorPreset
import app.valen.core.CrossfadeMode
import app.valen.core.ListeningLog
import app.valen.core.NowPlayingStyle
import app.valen.core.PairedPeer
import app.valen.core.ParametricEqLibrary
import app.valen.core.PenFrequency
import app.valen.core.Playlist
import app.valen.core.ProviderId
import app.valen.core.RemoteCommand
import app.valen.core.RemotePlaybackState
import app.valen.core.SafeJsonFile
import app.valen.core.SongTuning
import app.valen.core.SyncPlatform
import app.valen.core.Track
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/** Content-addressed reference to a local profile picture, banner, or custom playlist cover. */
@Serializable
data class SyncAssetRef(
    val sha256: String,
    val ext: String,
    val sizeBytes: Int,
)

/** Last-write-wins timestamped scalar register. */
@Serializable
data class LwwValue<T>(
    val value: T,
    val updatedAtMs: Long = 0L,
    val deviceId: String = "",
)

/** Last-write-wins set entry supporting conflict-free adds AND removals (tombstones). */
@Serializable
data class LwwSetEntry<T>(
    val present: Boolean,
    val updatedAtMs: Long = 0L,
    val deviceId: String = "",
    val value: T? = null,
)

/** Tracked playlist record with update/deletion timestamps and optional content-addressed cover. */
@Serializable
data class SyncPlaylistRecord(
    val id: String,
    val sourceKey: String? = null,
    val playlist: Playlist? = null,
    val updatedAtMs: Long = 0L,
    val deletedAtMs: Long = 0L,
    val deviceId: String = "",
    val coverAsset: SyncAssetRef? = null,
) {
    val isDeleted: Boolean get() = deletedAtMs > 0L && deletedAtMs >= updatedAtMs
}

/**
 * All synced profile, taste, algorithm, and preference fields as independent LWW registers and
 * tombstone-aware sets so concurrent edits on different fields on Desktop and Android never clobber
 * each other.
 */
@Serializable
data class SyncedProfileState(
    val profileName: LwwValue<String>? = null,
    val avatarAsset: LwwValue<SyncAssetRef?>? = null,
    val bannerAsset: LwwValue<SyncAssetRef?>? = null,

    // Taste & algorithm sets (keyed canonically so add/remove never resurrects deleted items)
    val favouriteArtists: Map<String, LwwSetEntry<String>> = emptyMap(),
    val favouriteSongs: Map<String, LwwSetEntry<Track>> = emptyMap(),
    val dislikedArtists: Map<String, LwwSetEntry<String>> = emptyMap(),
    val hiddenTracks: Map<String, LwwSetEntry<String>> = emptyMap(),
    val recentSearches: Map<String, LwwSetEntry<String>> = emptyMap(),

    // Algorithm & playback preferences
    val filterAiSlop: LwwValue<Boolean>? = null,
    val autoSkip: LwwValue<AutoSkipConfig>? = null,
    val priority: LwwValue<List<ProviderId>>? = null,
    val keepPlaying: LwwValue<Boolean>? = null,
    val lyrics: LwwValue<Boolean>? = null,
    val lyricsMarks: LwwValue<Boolean>? = null,
    val lyricsPenFrequency: LwwValue<PenFrequency>? = null,
    val lyricsMotion: LwwValue<Boolean>? = null,
    val lyricsTranslateLang: LwwValue<String?>? = null,
    val lyricsOffsetsMs: Map<String, LwwValue<Long>> = emptyMap(),
    val songTunings: Map<String, LwwValue<SongTuning?>> = emptyMap(),
    val crossfadeMs: LwwValue<Int>? = null,
    val crossmix: LwwValue<Boolean>? = null,
    val crossfadeMode: LwwValue<CrossfadeMode>? = null,
    val crossfadeGaplessAlbums: LwwValue<Boolean>? = null,
    val parametricEqLibrary: LwwValue<ParametricEqLibrary>? = null,

    // Visual appearance
    val coverColour: LwwValue<Boolean>? = null,
    val colorPreset: LwwValue<ColorPreset>? = null,
    val nowPlayingStyle: LwwValue<NowPlayingStyle>? = null,
    val nowPlayingMusicVideo: LwwValue<Boolean>? = null,
    val nowPlayingVisualizer: LwwValue<Boolean>? = null,
)

/**
 * Complete conflict-free sync snapshot exchanged over the encrypted LAN channel.
 *
 * - [listeningByDevice]: Per-device monotonic G-Counter ledger. Each device only mutates its own
 *   entry; peers take field-wise max per deviceId and sum across devices => ZERO double counting.
 * - [likedTracks]: Per-track LWW-Element-Set for "Liked songs" so offline likes/unlikes merge cleanly.
 * - [playlists]: Non-offline, non-liked playlists with update timestamps & deletion tombstones.
 * - [profile]: Per-field LWW registers + per-item taste sets + asset hashes.
 * - [freshOnboarding]: True when this device is brand-new (`!onboarded`, empty library & history)
 *   so its empty defaults never overwrite an existing peer's profile.
 */
@Serializable
data class SyncSnapshot(
    val version: Int = SyncCrypto.PROTOCOL_VERSION,
    val senderDeviceId: String,
    val senderName: String,
    val senderPlatform: SyncPlatform,
    val freshOnboarding: Boolean = false,
    val sentAtMs: Long = 0L,
    val profile: SyncedProfileState = SyncedProfileState(),
    val likedTracks: Map<String, LwwSetEntry<Track>> = emptyMap(),
    val playlists: Map<String, SyncPlaylistRecord> = emptyMap(),
    val listeningByDevice: Map<String, ListeningLog> = emptyMap(),
)

/** Encrypted wire messages carried over [EncryptedChannel]. */
@Serializable
sealed interface SyncWireMessage {
    @Serializable
    data class Ping(val sentAtMs: Long) : SyncWireMessage

    @Serializable
    data class Pong(val echoSentAtMs: Long) : SyncWireMessage

    @Serializable
    data class StatePush(val digest: String, val snapshot: SyncSnapshot) : SyncWireMessage

    @Serializable
    data class StateAck(val digest: String) : SyncWireMessage

    @Serializable
    data class AssetRequest(val sha256: String) : SyncWireMessage

    @Serializable
    data class AssetResponse(
        val sha256: String,
        val ext: String,
        val dataBase64: String,
    ) : SyncWireMessage

    @Serializable
    data class AssetMissing(val sha256: String) : SyncWireMessage

    @Serializable
    data class PlaybackMirror(val state: RemotePlaybackState) : SyncWireMessage

    @Serializable
    data class CommandRequest(
        val requestId: String,
        val command: RemoteCommand,
    ) : SyncWireMessage

    @Serializable
    data class CommandReply(
        val requestId: String,
        val ok: Boolean,
        val message: String? = null,
    ) : SyncWireMessage

    @Serializable
    data class Unpair(val reason: String = "Unpaired") : SyncWireMessage
}

/** Stored secret + metadata for one paired peer inside `sync.json` (`0600`). */
@Serializable
data class StoredPeerRecord(
    val deviceId: String,
    val name: String,
    val platform: SyncPlatform,
    val sharedKeyBase64: String,
    val lastHost: String? = null,
    val lastPort: Int = 0,
    val pairedAtMs: Long = 0L,
    val lastSeenAtMs: Long = 0L,
) {
    fun toPairedPeer(connected: Boolean = false): PairedPeer = PairedPeer(
        deviceId = deviceId,
        name = name,
        platform = platform,
        lastHost = lastHost,
        lastPort = lastPort,
        pairedAtMs = pairedAtMs,
        lastSeenAtMs = lastSeenAtMs,
        connected = connected,
    )
}

/** On-disk state in `$XDG_DATA_HOME/valen/sync.json` or Android `filesDir/sync.json`. */
@Serializable
data class SyncDiskState(
    val version: Int = 1,
    val localDeviceId: String = "",
    val peers: List<StoredPeerRecord> = emptyList(),
    val lastSyncAtMs: Long = 0L,
    val profile: SyncedProfileState = SyncedProfileState(),
    val likedTracks: Map<String, LwwSetEntry<Track>> = emptyMap(),
    val playlists: Map<String, SyncPlaylistRecord> = emptyMap(),
    val listeningByDevice: Map<String, ListeningLog> = emptyMap(),
    /** Maps asset content SHA-256 hex -> local `file://` URI so unchanged images are never resent. */
    val localAssetsByHash: Map<String, String> = emptyMap(),
    /** Whether this device's initial pre-sync listening history has been seeded into [listeningByDevice]. */
    val ledgerSeeded: Boolean = false,
)

/** Safe atomic JSON persistence for `sync.json`, enforcing `0600` permissions on POSIX platforms. */
class SyncStore(
    private val file: File,
    private val async: Boolean = true,
) {
    private val safe = SafeJsonFile(file, ownerOnly = true)
    private val writer = AsyncJsonWriter(safe)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    /**
     * Reads `localDeviceId` in <1ms without deserializing full playlists/listening history on the
     * caller's thread (e.g. Android `Application.onCreate`). Falls back cleanly if absent.
     */
    fun peekDeviceId(): String? {
        val idFile = File(file.parentFile, "${file.nameWithoutExtension}.id")
        runCatching {
            if (idFile.isFile) {
                val cached = idFile.readText(Charsets.UTF_8).trim()
                if (cached.length in 12..64 && cached.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
                    return cached
                }
            }
        }
        val candidates = listOf(file, safe.backup, safe.temp)
        for (candidate in candidates) {
            if (!candidate.isFile || candidate.length() <= 0L) continue
            val found = runCatching {
                val buf = ByteArray(512)
                val read = candidate.inputStream().use { it.read(buf) }
                if (read > 0) {
                    val head = String(buf, 0, read, Charsets.UTF_8)
                    DEVICE_ID_REGEX.find(head)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
            }.getOrNull()
            if (found != null) return found
        }
        return null
    }

    fun cacheDeviceId(deviceId: String) {
        if (deviceId.isBlank()) return
        runCatching {
            val parent = file.parentFile
            if (parent != null) parent.mkdirs()
            val idFile = File(parent, "${file.nameWithoutExtension}.id")
            if (!idFile.isFile || runCatching { idFile.readText(Charsets.UTF_8).trim() }.getOrNull() != deviceId) {
                idFile.writeText(deviceId, Charsets.UTF_8)
                restrictPermissions(idFile)
            }
        }
    }

    fun load(fallbackDeviceId: String? = null): SyncDiskState {
        val loaded = runCatching {
            safe.load(
                decode = { text -> json.decodeFromString<SyncDiskState>(text) },
                default = { SyncDiskState() },
            )
        }.getOrElse { SyncDiskState() }
        return if (loaded.localDeviceId.isBlank()) {
            val id = fallbackDeviceId?.takeIf { it.isNotBlank() } ?: SyncCrypto.newDeviceId()
            val initialized = loaded.copy(localDeviceId = id)
            cacheDeviceId(id)
            saveAsync(initialized)
            initialized
        } else {
            cacheDeviceId(loaded.localDeviceId)
            loaded
        }
    }

    fun saveAsync(state: SyncDiskState) {
        if (!async) {
            save(state)
            return
        }
        writer.enqueue { json.encodeToString(state) }
    }

    fun save(state: SyncDiskState) {
        val encoded = json.encodeToString(state)
        runCatching {
            safe.save(encoded)
            restrictPermissions(file)
        }.onFailure {
            System.err.println("valen: could not save ${file.name}: ${it.message}")
        }
    }

    fun flush() {
        writer.flush()
    }

    private fun restrictPermissions(target: File) {
        runCatching {
            if (target.exists()) {
                Files.setPosixFilePermissions(target.toPath(), PosixFilePermissions.fromString("rw-------"))
            }
        }
    }

    companion object {
        private val DEVICE_ID_REGEX = Regex(""""localDeviceId"\s*:\s*"([A-Za-z0-9_-]{8,64})"""")
    }
}
