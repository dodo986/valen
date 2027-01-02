/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

/**
 * Where a song plays from: the three services Valen speaks to, and the files on this device. The
 * UI never switches on these for playback.
 */
@kotlinx.serialization.Serializable
enum class ProviderId(val label: String, val short: String) {
    SPOTIFY("Spotify", "Spotify"),
    YOUTUBE_MUSIC("YouTube Music", "YT Music"),
    SOUNDCLOUD("SoundCloud", "SoundCloud"),

    /**
     * A file on this device. Its [Track.id] is the file's absolute path; it needs no account, no
     * network, and is never something to sign in to.
     */
    LOCAL("This device", "Device"),
    ;

    /** A streaming service with an account (sign-in, account playlists, a place in the order). */
    val isService: Boolean get() = this != LOCAL

    companion object {
        /** The three services, in their usual order: what Settings, the welcome and sign-ins list. */
        val services: List<ProviderId> = entries.filter { it.isService }
    }
}

/** One playable song, independent of the service it came from. */
@kotlinx.serialization.Serializable
data class Track(
    val provider: ProviderId,
    val id: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val artworkUrl: String? = null,
    val durationMs: Long = 0L,
    val explicit: Boolean = false,
    /** Provider-specific opaque uri/token (Spotify uri, YTM video id, SoundCloud id). */
    val uri: String? = null,
    /** The song's own page on its service, when the service gave one (SoundCloud's permalink). */
    val link: String? = null,
) {
    val key: String get() = "${provider.name}:$id"
}

/**
 * The address of the song's page on its service, to share or open: the one the service gave, or
 * the one its id makes. SoundCloud's ids make no address, so a SoundCloud song saved before its
 * permalink was kept has none.
 */
fun Track.webLink(): String? = link?.takeIf { it.startsWith("https://") } ?: when (provider) {
    ProviderId.SPOTIFY -> id.takeIf { it.isNotBlank() }?.let { "https://open.spotify.com/track/$it" }
    ProviderId.YOUTUBE_MUSIC -> id.takeIf { it.isNotBlank() }?.let { "https://music.youtube.com/watch?v=$it" }
    ProviderId.SOUNDCLOUD -> null
    ProviderId.LOCAL -> null
}

private const val GOOGLE_ARTWORK_PX = 640
private val GOOGLE_WH = Regex("""=w(\d+)-h(\d+)(?=-|$|\?)""")
private val GOOGLE_S = Regex("""=s(\d+)(?=-|$|\?)""")

/**
 * Upgrades Google/YouTube thumbnail addresses (`googleusercontent.com`, `ggpht.com`, `ytimg.com`)
 * to a crisp display size without shrinking images that are already larger or distorting non-square
 * banners.
 */
fun largestArtworkUrl(url: String?): String? {
    if (url.isNullOrBlank()) return url
    val host = url.substringAfter("://", "").substringBefore('/').substringBefore('?').lowercase()
    return when {
        host.endsWith("googleusercontent.com") || host.endsWith("ggpht.com") -> {
            val queryIdx = url.indexOf('?')
            val path = if (queryIdx >= 0) url.substring(0, queryIdx) else url
            val query = if (queryIdx >= 0) url.substring(queryIdx) else ""
            val upgraded = GOOGLE_WH.replace(path) { m ->
                val w = m.groupValues[1].toIntOrNull() ?: 0
                val h = m.groupValues[2].toIntOrNull() ?: 0
                when {
                    w > 0 && h > 0 && maxOf(w, h) >= GOOGLE_ARTWORK_PX -> m.value
                    w > 0 && h > 0 && w != h -> {
                        val nw = if (w > h) GOOGLE_ARTWORK_PX else kotlin.math.round(w.toDouble() * GOOGLE_ARTWORK_PX / h).toInt().coerceAtLeast(1)
                        val nh = if (h > w) GOOGLE_ARTWORK_PX else kotlin.math.round(h.toDouble() * GOOGLE_ARTWORK_PX / w).toInt().coerceAtLeast(1)
                        "=w$nw-h$nh"
                    }
                    else -> "=w$GOOGLE_ARTWORK_PX-h$GOOGLE_ARTWORK_PX"
                }
            }.let { p ->
                if (p != path) p else GOOGLE_S.replace(p) { m ->
                    val s = m.groupValues[1].toIntOrNull() ?: 0
                    if (s >= GOOGLE_ARTWORK_PX) m.value else "=s$GOOGLE_ARTWORK_PX"
                }
            }
            upgraded + query
        }
        host.endsWith("ytimg.com") && "/vi/" in url -> {
            val path = url.substringBefore('?')
            if (path.endsWith("/default.jpg")) path.removeSuffix("/default.jpg") + "/hqdefault.jpg"
            else url
        }
        else -> url
    }
}

internal fun Track.withLargestArtwork(): Track {
    val upgraded = largestArtworkUrl(artworkUrl)
    return if (upgraded == artworkUrl) this else copy(artworkUrl = upgraded)
}

sealed interface SessionState {
    data object SignedOut : SessionState
    data object Connecting : SessionState
    data class Connected(val accountName: String? = null) : SessionState
    data class Unavailable(val reason: String) : SessionState
}

/**
 * An external-browser sign-in prompt shown while [ProviderSignIn.connect] waits for cookies from
 * the user's real browser or an imported/pasted fallback.
 */
data class SignInPrompt(
    val provider: ProviderId,
    val loginUrl: String,
    val status: String,
    val hasBrowserProfile: Boolean,
    val cookieHint: String,
    val error: String? = null,
    val onOpenBrowser: () -> Unit,
    val onCheckNow: () -> Unit,
    val onImportFile: (String) -> Unit,
    val onPasteCookie: (String) -> Unit,
    val onCancel: () -> Unit,
)

data class PlayerSnapshot(
    val track: Track? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val canSeek: Boolean = true,
    val canSkip: Boolean = true,
    val volume: Float = 1f,
    val error: String? = null,
    val signal: AudioSignalInfo? = null,
    val isLive: Boolean = false,
)

sealed interface ProviderEvent {
    /**
     * The song with [key] ([Track.key]) ended by itself. The key says which one: an end that
     * arrives after the app has moved on, or one reported once the service is already on another
     * song (Spotify's page does that), must be matched to the song it belongs to. Null when the
     * adapter cannot tell; the song on show is assumed then.
     */
    data class TrackEnded(val key: String? = null) : ProviderEvent

    /** The song with [key] (null: the one playing) could not be played, said in [message]. */
    data class Failed(val message: String, val key: String? = null) : ProviderEvent
    data object SessionLost : ProviderEvent
}

/**
 * Sign-in lives on the platform (a WebView on Android, a Chrome tab on the desktop) and is handed
 * to an adapter as this small contract, so an adapter never knows how a page is shown.
 */
interface ProviderSignIn {
    val state: kotlinx.coroutines.flow.StateFlow<SessionState>
    suspend fun connect()
    suspend fun disconnect()
}

/**
 * One adapter per service. Everything the UI and the queue need is expressed here; the service,
 * its sign-in and its transport stay behind it.
 */
interface MusicProvider {
    val id: ProviderId
    val session: kotlinx.coroutines.flow.StateFlow<SessionState>
    val player: kotlinx.coroutines.flow.StateFlow<PlayerSnapshot?>
    val events: kotlinx.coroutines.flow.SharedFlow<ProviderEvent>

    /**
     * Whether a song plays here with no account signed in. YouTube Music and SoundCloud do; Spotify
     * plays only for a signed-in account, so a signed-out Spotify is never picked to play a song
     * another service could play, and is never asked to play one silently.
     */
    val playsSignedOut: Boolean get() = true

    /** Opens the service's own sign-in page. Never takes credentials itself. */
    suspend fun connect()

    suspend fun disconnect()

    /** Searches the service. Signed-out services may still answer; throw only when truly unavailable. */
    suspend fun search(query: String, limit: Int = 25): List<Track>

    /** Plays exactly this song, replacing whatever the adapter was playing. */
    suspend fun play(track: Track, startMs: Long = 0L)

    suspend fun pause()
    suspend fun resume()

    /** Starts [track] with an overlapping crossfade of [durationMs] ms when supported. */
    suspend fun crossfadeTo(track: Track, durationMs: Int) {
        play(track, 0L)
    }

    /**
     * Lets go of the song altogether (another service's song is starting): nothing kept sounding,
     * nothing kept open. A service that cannot let go pauses.
     */
    suspend fun stop() = pause()

    /**
     * The song likely to come next: an adapter that needs time to find a stream may find it now,
     * so the song starts without a gap when it comes. Only a hint; nothing plays.
     */
    suspend fun prepare(track: Track) {}

    /**
     * A song the person is about to pick (a pointer resting on it, a finger down, a list opened):
     * the adapter may look its address up now, and nothing more — no bytes are fetched. Only a
     * hint; the coordinator keeps how often it is given within a small budget.
     */
    suspend fun warm(track: Track) {}

    /** Whether the whole song is kept on disk by this adapter's own cache, to play with no network. */
    fun isCached(track: Track): Boolean = false

    suspend fun seek(positionMs: Long)
    suspend fun setVolume(volume: Float)

    /** Audio quality is a preference; an adapter that cannot honour it keeps its own. */
    suspend fun setQuality(quality: AudioQuality) {}

    /** Configures opt-in crossfade duration (0 = off) on adapters that manage their own transitions. */
    fun setCrossfadeMs(ms: Int) {}

    /** Whether this service's player can take Valen's sound effects here, and why not. */
    val effectSupport: EffectSupport get() = EffectSupport.None("This service plays its own sound")

    /**
     * Applies [effects] (already [SoundEffects.effective]: flat when they are off) to what plays now
     * and to every song after it, until changed. An adapter without [EffectSupport.Full] ignores it.
     */
    suspend fun setEffects(effects: SoundEffects) {}

    /** Enables or disables Valen's `-14 LUFS` cross-source loudness unification live. */
    fun setLoudnessNormalization(enabled: Boolean) {}

    suspend fun close()
}

/**
 * An adapter whose player can fade a song out on its own clock, without seeking a second stream
 * into place: the coordinator hands it the end fade with the song, so the fade starts where the
 * song really is. Only adapters that play through NativePlayback (libs/audio) implement this;
 * any other adapter is simply played through [MusicProvider.play] and [MusicProvider.crossfadeTo].
 */
interface PlannedPlayback {
    /**
     * Plays [track] with the fade-out the coordinator planned for its end ([fadeOutAtMs] in song
     * time, [fadeOverlapMs] long; null when there is no fade).
     */
    suspend fun playPlanned(track: Track, startMs: Long, fadeOutAtMs: Long?, fadeOverlapMs: Int)

    /**
     * Starts [track] with an overlapping crossfade and its own planned end fade-out.
     * [alignToPlan] true: the outgoing song was pre-armed and fades itself on time (the automatic
     * end of a song). False: the person skipped now, so the outgoing fades immediately.
     */
    suspend fun crossfadeToPlanned(
        track: Track,
        durationMs: Int,
        fadeOutAtMs: Long?,
        fadeOverlapMs: Int,
        alignToPlan: Boolean,
    )

    /** Updates the planned end fade-out of the song playing now (null disarms it). */
    suspend fun setFadeOutPlan(atMs: Long?, overlapMs: Int)
}

enum class AudioQuality(val label: String) {
    AUTO("Auto"),
    STANDARD("Standard"),
    HIGH("High"),
}

/**
 * How freely the pen marks the words: [SPARSE] holds it back, [STANDARD] is about one word in
 * five, [FREQUENT] marks nearly every eligible word the spacing rule allows.
 */
@kotlinx.serialization.Serializable
enum class PenFrequency { SPARSE, STANDARD, FREQUENT }

@kotlinx.serialization.Serializable
enum class CrossfadeMode { OFF, AUTO, MANUAL, CROSSMIX }

@kotlinx.serialization.Serializable
enum class NowPlayingStyle { IMMERSIVE, CLASSIC, ROOM, DECK, BEDSIDE, DRIVE }

@kotlinx.serialization.Serializable
enum class NavigationStyle(val label: String) {
    SIDEBAR("Sidebar"),
    TOP_BAR("Top bar"),
    STUDIO_FRAME("Studio frame"),
    UNIFIED_DOCK("Unified dock"),
}

@kotlinx.serialization.Serializable
enum class StageChromeMode(val label: String) {
    ALWAYS("Always visible"),
    PEEK("Peek on hover"),
    MINIMAL("Minimal pill"),
}

@kotlinx.serialization.Serializable
enum class ColorPreset(val label: String, val seedHex: Long) {
    VALEN_PINK("Valen Pink", 0xFFE84C8B),
    CRIMSON("Crimson", 0xFFE53955),
    SUNSET("Sunset", 0xFFF07B3F),
    AMBER("Amber Gold", 0xFFEAB308),
    EMERALD("Emerald", 0xFF34D399),
    CYAN("Electric Cyan", 0xFF22D3EE),
    COBALT("Cobalt Blue", 0xFF5B8DEF),
    INDIGO("Indigo", 0xFF818CF8),
    VIOLET("Violet", 0xFFA855F7),
    ORCHID("Orchid", 0xFFD946EF),
    ROSE("Rose", 0xFFF472B6),
    MONOCHROME("Monochrome", 0xFFD4D4DC),
}

@kotlinx.serialization.Serializable
data class AppSettings(
    val quality: AudioQuality = AudioQuality.AUTO,
    val volume: Float = 0.85f,
    /** Unifies perceived loudness to −14 LUFS across Spotify, YouTube Music, SoundCloud, local files, and radio. */
    val normalizeVolume: Boolean = true,
    val lastProvider: ProviderId? = null,
    /**
     * The order services are preferred in, for search results and for which copy of a song plays
     * when more than one service has it. Missing services are appended in their usual order.
     */
    val priority: List<ProviderId> = ProviderId.services,
    /**
     * The app's one colour. False (the default) is black and pink; true seeds the colour from the
     * cover that is playing.
     */
    val coverColour: Boolean = false,
    /** The profile: a name, and the pictures chosen for it, as file URIs in Valen's own folder. */
    val profileName: String = "",
    val avatar: String? = null,
    val banner: String? = null,
    /** Whether the welcome has been walked through; it shows once, on the first start. */
    val onboarded: Boolean = false,
    /** What the person said they love, on the welcome or later: the taste starts from these. */
    val favouriteArtists: List<String> = emptyList(),
    val favouriteSongs: List<Track> = emptyList(),
    /** Artists the person said to leave out of generated lists (the song menu's "Less like this"). */
    val dislikedArtists: List<String> = emptyList(),
    /** Songs the person said never to recommend ("Don't recommend this song"), by [Track.key]. */
    val hiddenTracks: List<String> = emptyList(),
    /** Whether a list started from here plays in a shuffled order. */
    val shuffle: Boolean = false,
    /** What happens at the end of a song and of the queue. */
    val repeat: RepeatMode = RepeatMode.OFF,
    /**
     * When the queue runs out (and nothing repeats), songs like its last ones play on, as a radio
     * would; off, the music stops with the last song.
     */
    val keepPlaying: Boolean = true,
    /**
     * Keeps AI-generated music, Suno/Udio content farms, and release-flood slop out of mixes,
     * radio, autoplay, and Home recommendations. On by default.
     */
    val filterAiSlop: Boolean = true,
    /**
     * Quick-toggle Auto Skip rules (Spicetify-style categories, skipped genres, and skipped songs)
     * accessible directly from the player and stage dropdown.
     */
    val autoSkip: AutoSkipConfig = AutoSkipConfig(),
    /** The queue and the place in it when Valen last closed, so the next start picks up there. */
    val session: SavedSession? = null,
    /** Keep the screen awake while the player is open (where the platform allows it). */
    val keepScreenOn: Boolean = false,
    /**
     * Nothing about what is listened to is counted while this is on: no stats, no weekly recap, no
     * new taste for the mixes, and no Discord card. Playback itself is unchanged, and what was
     * already counted stays (the switch stops the counting, it does not erase it).
     */
    val privateMode: Boolean = false,
    /** Whether the library shows "Offline": every song downloaded or kept whole by the cache. */
    val offlineList: Boolean = true,
    /** The stage shows the song's words beside (or instead of) its cover. */
    val lyrics: Boolean = false,
    /** The pen goes over some words of word-timed lyrics once they are sung (struck, circled…). */
    val lyricsMarks: Boolean = true,
    /** How freely the pen marks those words: sparse, standard or frequent. */
    val lyricsPenFrequency: PenFrequency = PenFrequency.STANDARD,
    /** Sung words rise a little, held notes ripple and the lines pour after each other. */
    val lyricsMotion: Boolean = true,
    /** In-app animation speed multiplier (0.5x..2.0x; 0 = off). */
    val motionSpeed: Float = 1f,
    /** Depth-of-field blur on lyrics and decorative elements (independent of glass chrome). */
    val elementBlur: Boolean = true,
    /** Per-recording lyrics timing offset in milliseconds, keyed by [recordingKey]. */
    val lyricsOffsetsMs: Map<String, Long> = emptyMap(),
    /** Target language code for inline lyrics translation (null = off). */
    val lyricsTranslateLang: String? = null,
    /** Show romanized readings under non-Latin lyrics (Japanese, Korean, Cyrillic, Chinese, Greek). */
    val lyricsRomanize: Boolean = false,
    /** SponsorBlock segment skipping on YouTube Music tracks. */
    val sponsorBlock: SponsorBlockPrefs = SponsorBlockPrefs(),
    /** Folder blacklist/whitelist rules for local device scanning and browsing. */
    val localFolders: FolderFilterPrefs = FolderFilterPrefs(),
    /** Dedicated podcast controls, per-show speed, resume points, and bookmarks. */
    val podcasts: PodcastPrefs = PodcastPrefs(),
    /** Saved live internet radio stations (favorites and custom stream URLs). */
    val savedRadioStations: List<RadioStation> = emptyList(),
    /** Per-recording speed/pitch/preset overrides ("This song only"), keyed by [recordingKey]. */
    val songTunings: Map<String, SongTuning> = emptyMap(),
    /** Opt-in crossfade duration in milliseconds (0 = gapless/off). */
    val crossfadeMs: Int = 6_000,
    /** Opt-in DJ Crossmix mode (energy/duration-aware overlap windows). */
    val crossmix: Boolean = true,
    /** Selected crossfade mode (Off, Auto, Manual, Crossmix). */
    val crossfadeMode: CrossfadeMode = CrossfadeMode.CROSSMIX,
    /** When true, consecutive tracks from the same album stay gapless even when crossfade is on. */
    val crossfadeGaplessAlbums: Boolean = false,
    /** Selected accent color preset when [coverColour] is false. */
    val colorPreset: ColorPreset = ColorPreset.VALEN_PINK,
    /** Now Playing screen layout style (Immersive default, Classic, or Room CRT scene). */
    val nowPlayingStyle: NowPlayingStyle = NowPlayingStyle.IMMERSIVE,
    /** Whether lightweight music videos play on the Immersive Now Playing stage when available. */
    val nowPlayingMusicVideo: Boolean = true,
    /** Whether the beat-reactive graffiti visualizer sprays across Now Playing backgrounds. */
    val nowPlayingVisualizer: Boolean = true,
    /** Wide-window navigation layout (Sidebar default, Top bar, Studio frame, or Unified dock). */
    val navigationStyle: NavigationStyle = NavigationStyle.SIDEBAR,
    /** How navigation behaves while on the Now Playing stage. */
    val stageChromeMode: StageChromeMode = StageChromeMode.ALWAYS,
    /** Whether Top bar and Studio frame show the inline quick-search pill. */
    val navShowQuickSearch: Boolean = true,
    /** Whether navigation surfaces quick playlist access (sidebar shelf, rail, or crate). */
    val navShowPlaylists: Boolean = true,
    /** The sound effects, for every song a player can apply them to. */
    val sound: SoundEffects = SoundEffects(),
    val parametricEqLibrary: ParametricEqLibrary = ParametricEqLibrary(),
    /** What Discord shows while Valen plays (desktop), off until it is turned on. */
    val presence: PresenceSettings = PresenceSettings(),
    /**
     * Settings → Test: the "Your week" card on Home and in the profile at any time, not only at
     * the end of the week ([recapDue]). Off until turned on.
     */
    val recapAlways: Boolean = false,
    /** Whether Valen looks for new releases, and whether test builds count (Settings → About). */
    val updates: UpdatePrefs = UpdatePrefs(),
    /** Last app version whose What's New showcase was seen or completed at onboarding. */
    val lastSeenVersion: String? = null,
    /** Persisted recent search queries, newest first. */
    val recentSearches: List<String> = emptyList(),
    /** Device-local Wi-Fi Sync preferences (keys/peers stay in `sync.json`, never here). */
    val sync: SyncPrefs = SyncPrefs(),
) {
    fun effectiveCrossfadeMode(): CrossfadeMode = when {
        crossfadeMode != CrossfadeMode.OFF -> crossfadeMode
        crossfadeMs > 0 && crossmix -> CrossfadeMode.CROSSMIX
        crossfadeMs > 0 -> CrossfadeMode.MANUAL
        else -> CrossfadeMode.OFF
    }

    fun effectiveCrossfadeMs(): Int = when (effectiveCrossfadeMode()) {
        CrossfadeMode.OFF -> 0
        CrossfadeMode.AUTO -> 5_000
        CrossfadeMode.MANUAL -> crossfadeMs.coerceIn(1_000, 12_000)
        CrossfadeMode.CROSSMIX -> crossfadeMs.takeIf { it > 0 }?.coerceIn(2_000, 12_000) ?: 6_000
    }
}

@kotlinx.serialization.Serializable
data class SongTuning(
    val speed: Float = 1f,
    val pitch: Float = 0f,
    val vinyl: Boolean = false,
    val parametricPreset: String? = null,
)

/** Whether a service's player can apply Valen's sound effects. */
sealed interface EffectSupport {
    data object Full : EffectSupport
    data class None(val reason: String) : EffectSupport
}

/** Off: the queue ends. All: it starts again from the top. One: the song plays again. */
@kotlinx.serialization.Serializable
enum class RepeatMode { OFF, ALL, ONE }

/**
 * Where listening stopped: the queue, the song in it and how far in, plus the order the list had
 * before it was shuffled (so turning shuffle off after a restart still puts it back).
 */
@kotlinx.serialization.Serializable
enum class AutoSkipRule(val label: String) {
    ACOUSTIC("Acoustic songs"),
    ACAPELLA("Acapella songs"),
    COVERS("Cover songs"),
    INSTRUMENTAL("Instrumental songs"),
    REMIXES("Remix songs"),
    LIVE("Live songs"),
    SPED_UP("Sped up songs"),
    SLOWED_DOWN("Slowed down songs"),
    RADIO_CENSORED("Radio / Censored songs"),
    CHRISTMAS("Christmas songs"),
    LIKED("Liked songs"),
    NOT_LIKED("Not liked songs"),
}

@kotlinx.serialization.Serializable
data class SkippedSongEntry(
    val recordingKey: String,
    val title: String,
    val artist: String,
)

@kotlinx.serialization.Serializable
data class AutoSkipConfig(
    val enabled: Boolean = false,
    val rules: Set<AutoSkipRule> = emptySet(),
    val skippedGenres: List<String> = emptyList(),
    val skippedSongs: List<SkippedSongEntry> = emptyList(),
) {
    val activeCount: Int
        get() = if (!enabled) 0 else rules.size + skippedGenres.size + skippedSongs.size
}

@kotlinx.serialization.Serializable
data class SavedSession(
    val queue: List<Track>,
    val index: Int,
    val positionMs: Long = 0L,
    val from: String? = null,
    val unshuffled: List<Track>? = null,
    /** The queue was made by the engine (a mix, a radio, "For you"): its listening is counted apart. */
    val generated: Boolean = false,
    /** Songs Valen added to the queue to keep it going ([AppSettings.keepPlaying]), by [Track.key]. */
    val offered: List<String> = emptyList(),
    /** Pending cross-provider playback routes keyed by original [Track.key]. */
    val routed: Map<String, ProviderId> = emptyMap(),
)
