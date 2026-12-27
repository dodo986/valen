/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class PipLyricsStatus {
    LOOKING,
    FOUND,
    MISSING,
    FAILED,
}

@Serializable
enum class PipStyle(val label: String) {
    STREET_POSTER("Poster"),
    VINYL_DECK("Vinyl"),
    STREAM_HUD("Broadcast"),
    FULL_BLEED("Full"),
}

@Serializable
enum class PipBackdrop(val label: String) {
    AMBIENT("Ambient"),
    OLED("OLED"),
    CHROMA_GREEN("Chroma"),
}

/**
 * User-customizable appearance and behavior for the floating Picture-in-Picture mini player.
 * Persisted locally in `mini-player.json`.
 */
@Serializable
data class PipConfig(
    val style: PipStyle = PipStyle.STREET_POSTER,
    val backdrop: PipBackdrop = PipBackdrop.AMBIENT,
    val lyricsMode: Boolean = false,
    val showIdleLyrics: Boolean = true,
    val showVisualizer: Boolean = true,
    val showTag: Boolean = true,
    val showTime: Boolean = true,
    val alwaysOnTop: Boolean = true,
    val cleanObsMode: Boolean = false,
    val accentOverride: ColorPreset? = null,
)

@Serializable
data class PipSizePreset(
    val label: String,
    val width: Int,
    val height: Int,
) {
    companion object {
        val ALL: List<PipSizePreset> = listOf(
            PipSizePreset("Poster", 340, 380),
            PipSizePreset("Square", 320, 320),
            PipSizePreset("Banner", 460, 136),
            PipSizePreset("Lyrics", 360, 480),
        )
    }
}

/**
 * Complete snapshot pushed from the main Valen process to the isolated Picture-in-Picture mini
 * player process over authenticated loopback IPC.
 */
@Serializable
data class PipState(
    val track: Track? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val canSkip: Boolean = true,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackRate: Float = 1f,
    val volume: Float = 1f,
    val liked: Boolean = false,
    val followCover: Boolean = false,
    val colorPreset: ColorPreset = ColorPreset.VALEN_PINK,
    val musicVideoEnabled: Boolean = true,
    val videoUrl: String? = null,
    val lyricsStatus: PipLyricsStatus = PipLyricsStatus.MISSING,
    val lyrics: Lyrics? = null,
    val lyricsTranslations: List<String>? = null,
    val lyricsError: String? = null,
    val lyricsOffsetMs: Long = 0L,
    val lyricsMarks: Boolean = true,
    val lyricsPenFrequency: PenFrequency = PenFrequency.STANDARD,
    val lyricsMotion: Boolean = true,
)

/**
 * Envelope sent from the main process to the mini player child process.
 */
@Serializable
data class PipHostMessage(
    val type: String,
    val state: PipState? = null,
    val positionMs: Long? = null,
    val durationMs: Long? = null,
    val isPlaying: Boolean? = null,
    val isBuffering: Boolean? = null,
)

/**
 * Command sent from the mini player child process back to the main Valen process.
 */
@Serializable
data class PipClientMessage(
    val type: String,
    val token: String? = null,
    val positionMs: Long? = null,
    val volume: Float? = null,
)

object PipProtocol {
    const val TYPE_AUTH = "auth"
    const val TYPE_STATE = "state"
    const val TYPE_POSITION = "position"
    const val TYPE_CLOSE = "close"
    const val TYPE_RESTORE = "restore"
    const val TYPE_TOGGLE = "toggle"
    const val TYPE_PREVIOUS = "previous"
    const val TYPE_NEXT = "next"
    const val TYPE_SEEK = "seek"
    const val TYPE_VOLUME = "volume"
    const val TYPE_LIKE = "like"
    const val TYPE_RETRY_LYRICS = "retry_lyrics"

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encodeHost(message: PipHostMessage): String = json.encodeToString(PipHostMessage.serializer(), message)
    fun decodeHost(line: String): PipHostMessage = json.decodeFromString(PipHostMessage.serializer(), line)

    fun encodeClient(message: PipClientMessage): String = json.encodeToString(PipClientMessage.serializer(), message)
    fun decodeClient(line: String): PipClientMessage = json.decodeFromString(PipClientMessage.serializer(), line)

    fun encodeConfig(config: PipConfig): String = json.encodeToString(PipConfig.serializer(), config)
    fun decodeConfig(raw: String): PipConfig = json.decodeFromString(PipConfig.serializer(), raw)
}
