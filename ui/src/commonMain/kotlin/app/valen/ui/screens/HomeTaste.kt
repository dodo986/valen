/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import app.valen.core.AppSettings
import app.valen.core.ExploreGenre
import app.valen.core.HomeEngine
import app.valen.core.HomeMixRecipe
import app.valen.core.HomeMood
import app.valen.core.HomePulse
import app.valen.core.ListeningLog
import app.valen.core.PlaybackCoordinator
import app.valen.core.ProviderId
import app.valen.core.SessionState
import app.valen.core.SmartSource
import app.valen.core.SmartSpec
import app.valen.core.Taste
import app.valen.core.Track
import app.valen.core.WeekRecap
import app.valen.core.localEpochDay
import app.valen.core.recapDue
import app.valen.core.week
import app.valen.ui.util.currentHour
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Filter pills at the top of Home to narrow the wall without leaving it. */
enum class HomeFilter(val label: String) {
    All("All"),
    Mixes("Mixes"),
    Artists("Artists"),
    Playlists("Playlists"),
    Explore("Explore"),
}

/**
 * What Home shows from the taste, kept above the screens so leaving Home and coming back never
 * recomputes Taste or searches again on Frame 1. Made again when what it was made from changes,
 * after [RemakeAfterPlays] more songs were played, or after [StaleMs].
 */
@Stable
class HomeFeed {
    @Immutable
    internal data class PreparedHome(
        val key: Any,
        val taste: Taste,
        val artists: List<String>,
        val artistArtwork: Map<String, String?>,
        val repeat: List<Track>,
        val rediscover: List<Track>,
        val dailyMixes: List<HomeMixRecipe>,
        val artistMixes: List<HomeMixRecipe>,
        val moods: List<HomeMood>,
        val pulse: HomePulse,
        val weekRecap: WeekRecap?,
    )

    var forYou by mutableStateOf<List<Track>>(emptyList())
    internal var madeFrom: Any? = null
    internal var madeAt = 0L
    internal var madeAtPlays = 0
    /** What "For you" has already shown lately: a rebuild prefers songs it has not offered yet. */
    internal var shown: Set<String> = emptySet()
    var loading by mutableStateOf(false)

    var moreLikeArtist by mutableStateOf<String?>(null)
    var moreLikeAvatar by mutableStateOf<String?>(null)
    var moreLikeTracks by mutableStateOf<List<Track>>(emptyList())
    internal var moreLikeSeededKey: String? = null

    /** Recipe, mood, or genre currently resolving so the tapped card can show [LiquidWait]. */
    var buildingId by mutableStateOf<String?>(null)
    var followedByService by mutableStateOf<Map<ProviderId, List<String>>>(emptyMap())
        private set
    var loadingFollows by mutableStateOf<ProviderId?>(null)
        private set

    private val mixCache = HashMap<String, List<Track>>()
    private var currentTaste: Taste? = null

    // Cached across Home visits as one atomic snapshot so returning from another tab never
    // rebuilds Taste on Frame 1 and concurrent updates cannot tear fields apart.
    private var prepared by mutableStateOf<PreparedHome?>(null)
    private val tasteLock = Mutex()

    internal val cachedArtists: List<String> get() = prepared?.artists.orEmpty()
    internal val cachedRepeat: List<Track> get() = prepared?.repeat.orEmpty()
    internal val artistArtwork: Map<String, String?> get() = prepared?.artistArtwork.orEmpty()
    internal val cachedRediscover: List<Track> get() = prepared?.rediscover.orEmpty()
    internal val cachedDailyMixes: List<HomeMixRecipe> get() = prepared?.dailyMixes.orEmpty()
    internal val cachedArtistMixes: List<HomeMixRecipe> get() = prepared?.artistMixes.orEmpty()
    internal val cachedMoods: List<HomeMood> get() = prepared?.moods.orEmpty()
    internal val cachedPulse: HomePulse? get() = prepared?.pulse
    internal val cachedWeekRecap: WeekRecap? get() = prepared?.weekRecap

    internal suspend fun tasteFor(key: Any, log: ListeningLog, settings: AppSettings): Taste =
        tasteFor(key, log, settings, localEpochDay(), currentHour())

    internal suspend fun tasteFor(
        key: Any,
        log: ListeningLog,
        settings: AppSettings,
        today: Long,
        hour: Int,
    ): Taste {
        prepared?.takeIf { it.key == key }?.let { return it.taste }
        return tasteLock.withLock {
            prepared?.takeIf { it.key == key }?.let { return@withLock it.taste }
            val trivial = log.songs.isEmpty() &&
                settings.favouriteArtists.isEmpty() &&
                settings.favouriteSongs.isEmpty()
            val next = if (trivial) {
                buildPrepared(key, log, settings, today, hour)
            } else {
                withContext(Dispatchers.Default) {
                    buildPrepared(key, log, settings, today, hour)
                }
            }
            val previous = prepared
            val artistsChanged = previous == null || previous.artists != next.artists ||
                previous.dailyMixes.map { it.id } != next.dailyMixes.map { it.id }
            if (artistsChanged) {
                mixCache.clear()
                if (next.artists.isEmpty()) {
                    moreLikeArtist = null
                    moreLikeAvatar = null
                    moreLikeTracks = emptyList()
                    moreLikeSeededKey = null
                }
            }
            prepared = next
            currentTaste = next.taste
            next.taste
        }
    }

    private fun buildPrepared(
        key: Any,
        log: ListeningLog,
        settings: AppSettings,
        today: Long,
        hour: Int,
    ): PreparedHome {
        val built = Taste(
            log,
            settings.favouriteArtists,
            settings.favouriteSongs,
            settings.dislikedArtists,
            settings.hiddenTracks,
        )
        val artists = built.topArtists(12)
        val artistArt = artists.associateWith { log.artworkFor(it) }
        return PreparedHome(
            key = key,
            taste = built,
            artists = artists,
            artistArtwork = artistArt,
            repeat = built.onRepeat(12),
            rediscover = HomeEngine.rediscover(log, built, today),
            dailyMixes = HomeEngine.dailyMixes(built, log, settings.favouriteSongs, today, hour),
            artistMixes = HomeEngine.artistMixes(built, log, settings.favouriteSongs, today),
            moods = HomeEngine.moods(hour, hasTaste = artists.isNotEmpty()),
            pulse = HomeEngine.pulse(log, today),
            weekRecap = if (settings.recapAlways || recapDue(today)) log.week(today) else null,
        )
    }

    /** Builds (or plays from cache) one of Home's Daily / Artist / Discovery / Time-of-day mixes. */
    suspend fun playMix(recipe: HomeMixRecipe, coordinator: PlaybackCoordinator) {
        if (buildingId != null) return
        val cached = mixCache[recipe.id]?.takeIf { it.isNotEmpty() }
        if (cached != null) {
            coordinator.play(cached.first(), cached, from = recipe.title, generated = true)
            return
        }
        buildingId = recipe.id
        try {
            val taste = currentTaste ?: coordinator.taste()
            val tracks = runCatching {
                coordinator.mixer().build(recipe.spec, taste, avoid = shown)
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                emptyList()
            }
            if (tracks.isNotEmpty()) {
                mixCache[recipe.id] = tracks
                shown = (shown + tracks.map { it.key }).toList().takeLast(120).toSet()
                coordinator.play(tracks.first(), tracks, from = recipe.title, generated = true)
            } else {
                coordinator.say("Nothing found for ${recipe.title}")
            }
        } finally {
            if (buildingId == recipe.id) buildingId = null
        }
    }

    /** Builds and plays a curated mood queue from the Mood Tuner widget. */
    suspend fun playMood(mood: HomeMood, coordinator: PlaybackCoordinator) {
        if (buildingId != null) return
        val cached = mixCache[mood.id]?.takeIf { it.isNotEmpty() }
        if (cached != null) {
            coordinator.play(cached.first(), cached, from = mood.label, generated = true)
            return
        }
        buildingId = mood.id
        try {
            val taste = currentTaste ?: coordinator.taste()
            val tracks = runCatching {
                coordinator.mixer().build(mood.spec, taste, avoid = shown)
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                emptyList()
            }
            if (tracks.isNotEmpty()) {
                mixCache[mood.id] = tracks
                shown = (shown + tracks.map { it.key }).toList().takeLast(120).toSet()
                coordinator.play(tracks.first(), tracks, from = mood.label, generated = true)
            } else {
                coordinator.say("Nothing found for ${mood.label}")
            }
        } finally {
            if (buildingId == mood.id) buildingId = null
        }
    }

    /** Builds and plays a sound/genre queue from Explore by sound. */
    suspend fun playGenre(genre: ExploreGenre, coordinator: PlaybackCoordinator) {
        val key = "genre:${genre.name}"
        if (buildingId != null) return
        val cached = mixCache[key]?.takeIf { it.isNotEmpty() }
        if (cached != null) {
            coordinator.play(cached.first(), cached, from = genre.name, generated = true)
            return
        }
        buildingId = key
        try {
            val taste = currentTaste ?: coordinator.taste()
            val spec = SmartSpec(
                sources = setOf(SmartSource.Genres),
                genres = listOf(genre.name),
                size = 25,
                discovery = 0.75f,
            )
            val tracks = runCatching {
                coordinator.mixer().build(spec, taste, avoid = shown)
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                emptyList()
            }
            if (tracks.isNotEmpty()) {
                mixCache[key] = tracks
                shown = (shown + tracks.map { it.key }).toList().takeLast(120).toSet()
                coordinator.play(tracks.first(), tracks, from = genre.name, generated = true)
            } else {
                coordinator.say("Nothing found for ${genre.name}")
            }
        } finally {
            if (buildingId == key) buildingId = null
        }
    }

    /** Starts an instant surprise queue from "For you" or the lead Daily Mix. */
    suspend fun surpriseMe(coordinator: PlaybackCoordinator) {
        if (buildingId != null) return
        val currentForYou = forYou
        if (currentForYou.isNotEmpty()) {
            val shuffled = currentForYou.shuffled()
            coordinator.play(shuffled.first(), shuffled, from = "For you", generated = true)
            return
        }
        val leadMix = cachedDailyMixes.firstOrNull()
        if (leadMix != null) {
            playMix(leadMix, coordinator)
            return
        }
        buildingId = "surprise"
        try {
            val taste = currentTaste ?: coordinator.taste()
            val spec = SmartSpec(
                sources = setOf(SmartSource.Genres),
                genres = listOf("Indie", "Electronic", "Alternative"),
                size = 25,
                discovery = 0.75f,
            )
            val tracks = runCatching {
                coordinator.mixer().build(spec, taste, avoid = shown)
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                emptyList()
            }
            if (tracks.isNotEmpty()) {
                coordinator.play(tracks.first(), tracks, from = "Surprise mix", generated = true)
            } else {
                coordinator.say("Nothing found right now. Try searching a song.")
            }
        } finally {
            if (buildingId == "surprise") buildingId = null
        }
    }

    /** Loads and caches followed artists for [provider] when non-empty, allowing transient empty replies to retry. */
    internal suspend fun loadFollowed(provider: ProviderId, coordinator: PlaybackCoordinator): List<String> {
        followedByService[provider]?.let { return it }
        loadingFollows = provider
        return try {
            val loaded = coordinator.followedArtists(provider)
            if (loaded.isNotEmpty()) {
                followedByService = followedByService + (provider to loaded)
            }
            loaded
        } finally {
            if (loadingFollows == provider) loadingFollows = null
        }
    }

    /** Drops cached mixes (e.g. when a cloud service connects or disconnects). */
    internal fun clearMixCache() {
        mixCache.clear()
    }

    /** Drops cached follows for any service that has signed out. */
    internal fun pruneDisconnectedFollows(connected: Set<ProviderId>) {
        if (followedByService.keys.any { it !in connected }) {
            followedByService = followedByService.filterKeys { it in connected }
        }
    }
}

val LocalHomeFeed = staticCompositionLocalOf { HomeFeed() }

private const val StaleMs = 30 * 60_000L

/** Songs played after which "For you" is made again, to follow what is being played now. */
private const val RemakeAfterPlays = 5

private data class HomeTasteSettings(
    val favouriteArtists: List<String>,
    val favouriteSongs: List<Track>,
    val dislikedArtists: List<String>,
    val hiddenTracks: List<String>,
    val recapAlways: Boolean,
)

private fun AppSettings.tasteSlice() = HomeTasteSettings(
    favouriteArtists = favouriteArtists,
    favouriteSongs = favouriteSongs,
    dislikedArtists = dislikedArtists,
    hiddenTracks = hiddenTracks,
    recapAlways = recapAlways,
)

/**
 * Keeps [LocalHomeFeed] synchronized off the main thread without subscribing HomeScreen to raw
 * settings/session writes or 2-second listening ticks.
 */
@Composable
fun SyncHomeFeed(coordinator: PlaybackCoordinator) {
    val feed = LocalHomeFeed.current
    val settingsFlow = remember(coordinator) {
        coordinator.settings.map { it.tasteSlice() }.distinctUntilChanged()
    }
    val slice by settingsFlow.collectAsState(coordinator.settings.value.tasteSlice())
    val homeLog = remember(coordinator) {
        coordinator.stats.log.homeUpdates()
    }
    val log by homeLog.collectAsState(initial = coordinator.stats.log.value)
    val connectedProviders by remember(coordinator) {
        coordinator.sessions.map { map ->
            map.entries
                .filter { it.key.isService && it.value is SessionState.Connected }
                .map { it.key }
                .sortedBy { it.ordinal }
        }.distinctUntilChanged()
    }.collectAsState(emptyList())
    val today = localEpochDay()
    val hour = currentHour()

    val tasteKey = remember(
        log.since,
        log.plays,
        log.totalMs / 30_000,
        log.songs.size,
        log.skips,
        slice,
        today,
        hour,
    ) {
        listOf(
            log.since,
            log.plays,
            log.totalMs / 30_000,
            log.songs.size,
            log.skips,
            slice,
            today,
            hour,
        )
    }

    val fullSettings = remember(slice) {
        AppSettings(
            favouriteArtists = slice.favouriteArtists,
            favouriteSongs = slice.favouriteSongs,
            dislikedArtists = slice.dislikedArtists,
            hiddenTracks = slice.hiddenTracks,
            recapAlways = slice.recapAlways,
        )
    }

    LaunchedEffect(tasteKey) {
        feed.tasteFor(tasteKey, log, fullSettings, today, hour)
    }

    LaunchedEffect(connectedProviders) {
        feed.clearMixCache()
    }

    val seed = Triple(slice.favouriteArtists, slice.favouriteSongs.map { it.key }, connectedProviders)
    LaunchedEffect(seed, log.plays / RemakeAfterPlays) {
        val readyTaste = feed.tasteFor(tasteKey, log, fullSettings, today, hour)
        val now = System.currentTimeMillis()
        val fresh = now - feed.madeAt < StaleMs && log.plays - feed.madeAtPlays < RemakeAfterPlays
        if (feed.madeFrom == seed && fresh && feed.forYou.isNotEmpty()) return@LaunchedEffect
        if (feed.cachedArtists.isEmpty() && connectedProviders.isEmpty()) return@LaunchedEffect
        feed.loading = true
        val made = try {
            runCatching {
                coordinator.mixer().build(
                    SmartSpec(sources = setOf(SmartSource.Favourites, SmartSource.MostPlayed), size = 20, discovery = 0.65f),
                    readyTaste,
                    avoid = feed.shown,
                )
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                emptyList()
            }
        } finally {
            feed.loading = false
        }
        if (made.isNotEmpty()) {
            feed.forYou = made
            feed.shown = (feed.shown + made.map { it.key }).toList().takeLast(120).toSet()
            feed.madeFrom = seed
            feed.madeAt = now
            feed.madeAtPlays = log.plays
        }
    }

    val top = feed.cachedArtists.take(4)
    val seedArtist = if (top.isEmpty()) null else top[Math.floorMod(today, top.size.toLong()).toInt()]
    LaunchedEffect(seedArtist) {
        if (seedArtist == null || feed.moreLikeSeededKey == seedArtist) return@LaunchedEffect
        val tracks = try {
            runCatching {
                coordinator.mixer().build(
                    SmartSpec(
                        sources = setOf(SmartSource.Artists),
                        artists = listOf(seedArtist),
                        size = 14,
                        discovery = 0.65f,
                    ),
                    feed.tasteFor(tasteKey, log, fullSettings, today, hour),
                    avoid = feed.shown,
                )
            }.getOrDefault(emptyList())
        } catch (e: CancellationException) {
            throw e
        }
        if (tracks.isNotEmpty()) {
            feed.moreLikeArtist = seedArtist
            feed.moreLikeAvatar = feed.artistArtwork[seedArtist] ?: coordinator.artists.kept(seedArtist)?.imageUrl
            feed.moreLikeTracks = tracks
            feed.moreLikeSeededKey = seedArtist
        }
    }
}

/** Suppress time-only log ticks, retaining explicit changes to the listening history. */
internal fun Flow<ListeningLog>.homeUpdates(): Flow<ListeningLog> = distinctUntilChanged { old, new ->
    old.since == new.since && old.plays == new.plays &&
        old.totalMs / 30_000 == new.totalMs / 30_000 &&
        old.songs.size == new.songs.size && old.skips == new.skips
}
