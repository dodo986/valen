/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.net.URLDecoder
import java.net.URLEncoder

/** Platform kind of a synced Valen instance. */
@Serializable
enum class SyncPlatform(val label: String) {
    DESKTOP("Desktop"),
    ANDROID("Android"),
}

/**
 * Device-local preferences for Wi-Fi Sync. Secrets and paired keys never live in [AppSettings] —
 * they live in a separate `0600` `sync.json` store and are excluded from backup archives.
 */
@Serializable
data class SyncPrefs(
    /** Whether LAN Wi-Fi Sync is active on this device. */
    val enabled: Boolean = true,
    /** Pause the paired device automatically when playback starts locally on this device. */
    val autoPausePeer: Boolean = true,
    /** Sync visual theme (colour preset, cover colour, stage style) across paired devices. */
    val syncAppearance: Boolean = true,
    /** Sync playback preferences (crossfade, lyrics, auto-skip, source priority, keep playing). */
    val syncPlaybackPrefs: Boolean = true,
    /** Optional custom name for this device shown to paired peers (blank = system default). */
    val deviceName: String = "",
)

/** A paired Valen device on the local Wi-Fi network. */
@Serializable
data class PairedPeer(
    val deviceId: String,
    val name: String,
    val platform: SyncPlatform,
    val lastHost: String? = null,
    val lastPort: Int = 0,
    val pairedAtMs: Long = 0L,
    val lastSeenAtMs: Long = 0L,
    val connected: Boolean = false,
)

/**
 * An active QR pairing offer hosted by Desktop (or any server peer).
 * Carries an ephemeral 256-bit secret encoded into [code] that expires at [expiresAtMs].
 */
data class SyncPairingOffer(
    val code: String,
    val deviceId: String,
    val deviceName: String,
    val hosts: List<String>,
    val port: Int,
    val expiresAtMs: Long,
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs >= expiresAtMs
}

/** Overall connection/sync state shown in Settings → Sync, Welcome, and remote controls. */
sealed interface SyncConnectionState {
    /** No peers paired yet, or sync disabled. */
    data object Idle : SyncConnectionState

    /** Server is listening and waiting for a paired peer or a QR scan. */
    data object Waiting : SyncConnectionState

    /** Activating a new pairing via QR code / manual code. */
    data class Pairing(val peerName: String? = null) : SyncConnectionState

    /** Reconnecting to a paired peer over Wi-Fi. */
    data class Connecting(val peerName: String? = null) : SyncConnectionState

    /** Exchanging and merging profile, playlists, taste, and listening data. */
    data class Syncing(val peerName: String) : SyncConnectionState

    /** Connected to one or more paired peers over encrypted LAN transport. */
    data class Connected(val peerNames: List<String>, val lastSyncAtMs: Long) : SyncConnectionState

    /** Paired, but currently not on Wi-Fi (e.g. phone on cellular) or peer is unreachable. */
    data class Offline(val reason: String? = null) : SyncConnectionState

    /** A user-actionable pairing or connection error (plain language, never raw stack traces). */
    data class Failed(val message: String) : SyncConnectionState
}

/**
 * Live playback snapshot mirrored from a connected peer.
 *
 * Position is anchored against [receivedAtLocalMs] (the receiver's own clock, corrected for half
 * the measured RTT) so clock skew between desktop and phone never causes progress bar jumps.
 */
@Serializable
data class RemotePlaybackState(
    val deviceId: String,
    val deviceName: String,
    val platform: SyncPlatform,
    val track: Track? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackRate: Float = 1f,
    val volume: Float = 0.85f,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val canSkipPrevious: Boolean = false,
    val canSkipNext: Boolean = false,
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = -1,
    val playingFrom: String? = null,
    val generated: Boolean = false,
    /** Local receiver clock timestamp when this state arrived; never trusted across devices. */
    val receivedAtLocalMs: Long = 0L,
) {
    /** Smoothly interpolated playback position using only the local clock. */
    fun interpolatedPositionMs(nowLocalMs: Long = System.currentTimeMillis()): Long {
        val base = positionMs.coerceAtLeast(0L)
        if (!isPlaying || isBuffering || receivedAtLocalMs <= 0L) return base
        val elapsed = (nowLocalMs - receivedAtLocalMs).coerceAtLeast(0L)
        val rate = playbackRate.coerceIn(0.25f, 4f)
        val advanced = base + (elapsed * rate).toLong()
        return if (durationMs > 0L) advanced.coerceIn(0L, durationMs) else advanced
    }
}

/** Playback control commands sent over the encrypted Wi-Fi channel to a connected peer. */
@Serializable
sealed interface RemoteCommand {
    @Serializable
    data object Toggle : RemoteCommand

    @Serializable
    data object Play : RemoteCommand

    @Serializable
    data object Pause : RemoteCommand

    @Serializable
    data object Next : RemoteCommand

    @Serializable
    data object Previous : RemoteCommand

    @Serializable
    data class Seek(val positionMs: Long) : RemoteCommand

    @Serializable
    data class SetVolume(val volume: Float) : RemoteCommand

    @Serializable
    data class SetShuffle(val on: Boolean) : RemoteCommand

    @Serializable
    data object CycleRepeat : RemoteCommand

    @Serializable
    data class SkipTo(val index: Int) : RemoteCommand

    @Serializable
    data class PlayTrack(
        val track: Track,
        val context: List<Track> = emptyList(),
        val from: String? = null,
        val startMs: Long = 0L,
    ) : RemoteCommand

    @Serializable
    data class Enqueue(val track: Track) : RemoteCommand

    @Serializable
    data class PlayNext(val track: Track) : RemoteCommand

    @Serializable
    data class HandoffPush(
        val queue: List<Track>,
        val index: Int,
        val positionMs: Long,
        val playing: Boolean,
        val from: String? = null,
        val generated: Boolean = false,
        val shuffle: Boolean = false,
        val repeat: RepeatMode = RepeatMode.OFF,
    ) : RemoteCommand
}

/** Summary emitted when a fresh install finishes its first sync during Welcome. */
data class SyncOnboardingResult(
    val peerName: String,
    val peerPlatform: SyncPlatform,
    val profileName: String,
    val playlistsCount: Int,
    val artistsCount: Int,
    val songsHeardCount: Int,
    val hadPeerProfile: Boolean,
)

/** Queue context snapshot exposed by [PlaybackCoordinator] for live sync mirroring. */
data class QueueSyncMeta(
    val from: String? = null,
    val generated: Boolean = false,
    val canSkipPrevious: Boolean = false,
    val canSkipNext: Boolean = false,
    val lent: Boolean = false,
)

/**
 * Platform-neutral Wi-Fi Sync contract consumed by `:ui` and [PlaybackCoordinator].
 * Concrete encrypted LAN networking lives in `:libs:sync`.
 */
interface SyncController {
    val localDeviceId: String
    val localPlatform: SyncPlatform
    val localDeviceName: StateFlow<String>
    val state: StateFlow<SyncConnectionState>
    val peers: StateFlow<List<PairedPeer>>
    val remotePlayback: StateFlow<Map<String, RemotePlaybackState>>
    val activeRemote: StateFlow<RemotePlaybackState?>
    val pairingOffer: StateFlow<SyncPairingOffer?>
    val lastSyncAtMs: StateFlow<Long>
    val onboardingSync: StateFlow<SyncOnboardingResult?>

    /** Opens or rotates a fresh 5-minute QR pairing offer (Desktop host). */
    fun startPairingOffer(): SyncPairingOffer?

    /** Closes the active QR pairing offer. */
    fun stopPairingOffer()

    /** Pairs with a peer using the QR code string or manually entered pairing code. */
    suspend fun pairWithCode(rawCode: String): Result<PairedPeer>

    /** Triggers an immediate full profile + playlist + listening merge with all connected peers. */
    suspend fun syncNow(): Result<Unit>

    /** Sends a live playback control command to a connected peer. */
    suspend fun sendCommand(peerId: String, command: RemoteCommand): Result<Unit>

    /** Pulls active playback (queue + exact position) from [peerId] onto this device and pauses the peer. */
    suspend fun handoffToHere(peerId: String): Result<Unit>

    /** Pushes this device's active playback (queue + exact position) to [peerId] and pauses locally. */
    suspend fun handoffToPeer(peerId: String): Result<Unit>

    /** Unpairs a single peer (notifying it if connected) and forgets its key. */
    suspend fun unpair(peerId: String)

    /** Unpairs all peers locally (used on Clear Data so other devices are never wiped). */
    suspend fun unpairAll()

    /** Clears the one-shot Welcome onboarding sync card once acknowledged. */
    fun clearOnboardingSync()

    /** Called by platform lifecycle when Wi-Fi becomes available or app returns to foreground. */
    fun onNetworkAvailable()

    /** Called by platform lifecycle on foreground/background transitions. */
    fun onForegroundChanged(foreground: Boolean)
}

/** Parsed fields of a Valen pairing QR payload (`valen:s1:...`). */
data class ParsedPairingCode(
    val version: Int,
    val deviceId: String,
    val secretBase64: String,
    val port: Int,
    val hosts: List<String>,
    val deviceName: String,
)

/**
 * Compact, URL-safe QR pairing payload codec.
 *
 * Format: `valen:s1:<deviceId>:<secretB64Url>:<port>:<ip1,ip2>:<urlEncodedName>`
 * Kept around ~100-130 ASCII bytes so even with Error Correction Level H (30% damage recovery
 * for the centered Valen emblem), the QR stays low-density and scans cleanly in low light.
 */
object SyncPairingCode {
    const val PREFIX = "valen:s1:"
    const val PROTOCOL_VERSION = 1

    private val SAFE_ID = Regex("^[A-Za-z0-9_-]{8,64}$")
    private val SAFE_SECRET = Regex("^[A-Za-z0-9_-]{32,128}$")
    private val SAFE_IPV4 = Regex("^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$")

    fun encode(
        deviceId: String,
        secretBase64: String,
        port: Int,
        hosts: List<String>,
        deviceName: String,
    ): String {
        val cleanHosts = hosts.filter { SAFE_IPV4.matches(it) }.distinct().take(4).joinToString(",")
        val base = "$PREFIX$deviceId:$secretBase64:$port:$cleanHosts:"
        // Keep full QR payload <= 216 UTF-8 bytes so Version 15 ECC-H (capacity 220 bytes) never overflows,
        // even for multi-byte CJK/emoji device names that expand under URL percent-encoding.
        val maxNameBytes = (216 - base.toByteArray(Charsets.UTF_8).size).coerceAtLeast(5)
        var cleanName = deviceName.trim().take(24).ifEmpty { "Valen" }
        var encodedName = URLEncoder.encode(cleanName, "UTF-8")
        while (encodedName.length > maxNameBytes && cleanName.length > 1) {
            cleanName = cleanName.dropLast(1)
            encodedName = URLEncoder.encode(cleanName, "UTF-8")
        }
        if (encodedName.length > maxNameBytes) encodedName = "Valen"
        return "$base$encodedName"
    }

    fun decode(raw: String): ParsedPairingCode? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith(PREFIX, ignoreCase = false)) return null
        if (trimmed.length > 512) return null
        val rest = trimmed.removePrefix(PREFIX)
        val parts = rest.split(':', limit = 5)
        if (parts.size != 5) return null
        val deviceId = parts[0]
        val secret = parts[1]
        val port = parts[2].toIntOrNull() ?: return null
        val hostsRaw = parts[3]
        val nameRaw = parts[4]
        if (!SAFE_ID.matches(deviceId)) return null
        if (!SAFE_SECRET.matches(secret)) return null
        if (port !in 1..65535) return null
        val hosts = hostsRaw.split(',')
            .map { it.trim() }
            .filter { SAFE_IPV4.matches(it) }
            .distinct()
            .take(6)
        val name = runCatching { URLDecoder.decode(nameRaw, "UTF-8") }
            .getOrDefault("Valen")
            .trim()
            .take(32)
            .ifEmpty { "Valen" }
        return ParsedPairingCode(
            version = PROTOCOL_VERSION,
            deviceId = deviceId,
            secretBase64 = secret,
            port = port,
            hosts = hosts,
            deviceName = name,
        )
    }
}
