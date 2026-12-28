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
import app.valen.core.recordingKey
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
        val exploreGenres: List<ExploreGenre>,
        val pulse: HomePulse,
        val weekRecap: WeekRecap?,
    )

    var forYou by mutableStateOf<List<Track>>(emptyList())
    internal var madeFrom: Any? = null
    internal var madeAt = 0L
    internal var madeAtPlays = 0
    /** Recording keys already shown on Home lately so rebuilds and refreshes avoid repeats. */
    internal var shown: Set<String> = emptySet()
    var loading by mutableStateOf(false)

    /** Taste-matched songs the listener has never heard yet ("Fresh for your taste"). */
    var freshDiscoveries by mutableStateOf<List<Track>>(emptyList())
    var freshLoading by mutableStateOf(false)
    internal var freshMadeFrom: Any? = null
    internal var freshMadeAt = 0L

    /** Unheard cuts from the listener's own favourite artists ("Beyond the hits"). */
    var deepCuts by mutableStateOf<List<Track>>(emptyList())
    var deepCutsLoading by mutableStateOf(false)
    internal var deepCutsMadeFrom: Any? = null

    var moreLikeArtist by mutableStateOf<String?>(null)
    var moreLikeAvatar by mutableStateOf<String?>(null)
    var moreLikeTracks by mutableStateOf<List<Track>>(emptyList())
    var moreLikeLoading by mutableStateOf(false)
    internal var moreLikeSeededKey: String? = null
    private var moreLikeCursor = 0

    /** Recipe, mood, or genre currently resolving so the tapped card can show [LiquidWait]. */
    var buildingId by mutableStateOf<String?>(null)
    var followedByService by mutableStateOf<Map<ProviderId, List<String>>>(emptyMap())
        private set
    var loadingFollows by mutableStateOf<ProviderId?>(null)
        private set

    private data class CachedMix(val tracks: List<Track>, val madeAt: Long)
    private val mixCache = HashMap<String, CachedMix>()
    private var currentTaste: Taste? = null

    internal fun rememberShown(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val recs = tracks.mapNotNull { recordingKey(it.title, it.artist).ifEmpty { null } }
        shown = (shown + recs).toList().takeLast(MAX_SHOWN_MEMORY).toSet()
    }

    private fun cachedMixTracks(id: String): List<Track>? {
        val entry = mixCache[id] ?: return null
        if (System.currentTimeMillis() - entry.madeAt > MixCacheTtlMs || entry.tracks.isEmpty()) {
            mixCache.remove(id)
            return null
        }
        return entry.tracks
    }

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
    internal val cachedExploreGenres: List<ExploreGenre> get() = prepared?.exploreGenres.orEmpty()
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
                    freshDiscoveries = emptyList()
                    freshMadeFrom = null
                    deepCuts = emptyList()
                    deepCutsMadeFrom = null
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
            exploreGenres = HomeEngine.exploreGenresFor(built, log),
            pulse = HomeEngine.pulse(log, today),
            weekRecap = if (settings.recapAlways || recapDue(today)) log.week(today) else null,
        )
    }

    /** Builds (or plays from cache) one of Home's Daily / Artist / Discovery / Time-of-day mixes. */
    suspend fun playMix(recipe: HomeMixRecipe, coordinator: PlaybackCoordinator) {
        if (buildingId != null) return
        val cached = cachedMixTracks(recipe.id)
        if (cached != null) {
            coordinator.play(cached.first(), cached, from = recipe.title, generated = true)
            return
        }
        buildingId = recipe.id
        try {
            val taste = currentTaste ?: coordinator.taste()
            val tracks = runCatching {
                coordinator.mixer().build(
                    recipe.spec,
                    taste,
                    avoid = shown,
                    excludeHeard = recipe.kind == app.valen.core.HomeMixKind.Discovery,
                )
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                emptyList()
            }
            if (tracks.isNotEmpty()) {
                mixCache[recipe.id] = CachedMix(tracks, System.currentTimeMillis())
                rememberShown(tracks)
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
        val cached = cachedMixTracks(mood.id)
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
                mixCache[mood.id] = CachedMix(tracks, System.currentTimeMillis())
                rememberShown(tracks)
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
        val cached = cachedMixTracks(key)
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
                discovery = 0.78f,
            )
            val tracks = runCatching {
                coordinator.mixer().build(spec, taste, avoid = shown)
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                emptyList()
            }
            if (tracks.isNotEmpty()) {
                mixCache[key] = CachedMix(tracks, System.currentTimeMillis())
                rememberShown(tracks)
                coordinator.play(tracks.first(), tracks, from = genre.name, generated = true)
            } else {
                coordinator.say("Nothing found for ${genre.name}")
            }
        } finally {
            if (buildingId == key) buildingId = null
        }
    }

    /** Refreshes "For you" on demand, avoiding what was already shown. */
    suspend fun refreshForYou(coordinator: PlaybackCoordinator) {
        if (loading) return
        loading = true
        try {
            val taste = currentTaste ?: coordinator.taste()
            val made = runCatching {
                coordinator.mixer().build(
                    SmartSpec(sources = setOf(SmartSource.Favourites, SmartSource.MostPlayed), size = 20, discovery = 0.72f),
                    taste,
                    avoid = shown,
                )
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                emptyList()
            }
            if (made.isNotEmpty()) {
                forYou = made
                rememberShown(made)
                madeAt = System.currentTimeMillis()
            }
        } finally {
            loading = false
        }
    }

    /** Rebuilds the unheard "Fresh for your taste" discovery rail on demand. */
    suspend fun refreshFreshDiscoveries(coordinator: PlaybackCoordinator) {
        if (freshLoading) return
        freshLoading = true
        try {
            val taste = currentTaste ?: coordinator.taste()
            val made = runCatching {
                coordinator.mixer().build(
                    SmartSpec(sources = setOf(SmartSource.Favourites, SmartSource.MostPlayed), size = 18, discovery = 0.92f),
                    taste,
                    avoid = shown,
                    excludeHeard = true,
                )
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                emptyList()
            }
            if (made.isNotEmpty()) {
                freshDiscoveries = made
                rememberShown(made)
                freshMadeAt = System.currentTimeMillis()
            }
        } finally {
            freshLoading = false
        }
    }

    /** Rotates the "More like {Artist}" shelf to another favourite artist on demand. */
    suspend fun spinMoreLike(coordinator: PlaybackCoordinator) {
        if (moreLikeLoading) return
        val pool = cachedArtists.take(10)
        if (pool.size < 2) return
        moreLikeLoading = true
        try {
            val currentIdx = pool.indexOfFirst { it.equals(moreLikeArtist, ignoreCase = true) }
            val nextIdx = if (currentIdx >= 0) (currentIdx + 1) % pool.size else (moreLikeCursor++ % pool.size)
            val nextArtist = pool[nextIdx]
            val taste = currentTaste ?: coordinator.taste()
            val tracks = runCatching {
                coordinator.mixer().build(
                    SmartSpec(
                        sources = setOf(SmartSource.Artists),
                        artists = listOf(nextArtist),
                        size = 14,
                        discovery = 0.78f,
                    ),
                    taste,
                    avoid = shown,
                    excludeHeard = true,
                )
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                emptyList()
            }
            if (tracks.isNotEmpty()) {
                moreLikeArtist = nextArtist
                moreLikeAvatar = artistArtwork[nextArtist] ?: coordinator.artists.kept(nextArtist)?.imageUrl
                moreLikeTracks = tracks
                moreLikeSeededKey = nextArtist
                rememberShown(tracks)
            }
        } finally {
            moreLikeLoading = false
        }
    }

    /** Starts an instant surprise discovery queue rooted in the listener's taste. */
    suspend fun surpriseMe(coordinator: PlaybackCoordinator) {
        if (buildingId != null) return
        val taste = currentTaste ?: coordinator.taste()
        buildingId = "surprise"
        try {
            val hasTaste = cachedArtists.isNotEmpty() || taste.favouriteArtists.isNotEmpty() || taste.favouriteTracks.isNotEmpty()
            val spec = if (hasTaste) {
                SmartSpec(
                    sources = setOf(SmartSource.Favourites, SmartSource.MostPlayed),
                    size = 25,
                    discovery = 0.88f,
                )
            } else {
                SmartSpec(
                    sources = setOf(SmartSource.Genres),
                    genres = listOf("Indie", "Electronic", "Alternative"),
                    size = 25,
                    discovery = 0.85f,
                )
            }
            val built = runCatching {
                coordinator.mixer().build(spec, taste, avoid = shown, excludeHeard = hasTaste)
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                emptyList()
            }
            val queue = built.ifEmpty { freshDiscoveries.ifEmpty { forYou.shuffled() } }
            if (queue.isNotEmpty()) {
                rememberShown(queue)
                coordinator.play(queue.first(), queue, from = "Surprise mix", generated = true)
            } else {
                val leadMix = cachedDailyMixes.firstOrNull()
                if (leadMix != null) {
                    buildingId = null
                    playMix(leadMix, coordinator)
                } else {
                    coordinator.say("Nothing found right now. Try searching a song.")
                }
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

    /** The order of services the shelves were made in. */
    private var madeInOrder: List<ProviderId>? = null

    /**
     * A new [order] of services makes every shelf again: their songs name the service they play
     * from, and it was picked in the old order.
     */
    internal fun follow(order: List<ProviderId>) {
        if (madeInOrder == order) return
        if (madeInOrder != null) {
            deepCutsMadeFrom = null
            moreLikeSeededKey = null
        }
        madeInOrder = order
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

private const val StaleMs = 20 * 60_000L
private const val MixCacheTtlMs = 20 * 60_000L
private const val MAX_SHOWN_MEMORY = 240

/** Songs played after which "For you" is made again, to follow what is being played now. */
private const val RemakeAfterPlays = 5

private data class HomeTasteSettings(
    val favouriteArtists: List<String>,
    val favouriteSongs: List<Track>,
    val dislikedArtists: List<String>,
    val hiddenTracks: List<String>,
    val recapAlways: Boolean,
    val filterAiSlop: Boolean,
    val priority: List<ProviderId>,
)

private fun AppSettings.tasteSlice() = HomeTasteSettings(
    favouriteArtists = favouriteArtists,
    favouriteSongs = favouriteSongs,
    dislikedArtists = dislikedArtists,
    hiddenTracks = hiddenTracks,
    recapAlways = recapAlways,
    filterAiSlop = filterAiSlop,
    priority = priority,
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

    LaunchedEffect(connectedProviders, slice.filterAiSlop, slice.priority) {
        feed.clearMixCache()
    }

    val seed = remember(slice.favouriteArtists, slice.favouriteSongs, connectedProviders, slice.filterAiSlop, slice.priority) {
        listOf(slice.favouriteArtists, slice.favouriteSongs.map { it.key }, connectedProviders, slice.filterAiSlop, slice.priority)
    }
    val playBucket = log.plays / RemakeAfterPlays
    LaunchedEffect(seed, playBucket, tasteKey) {
        feed.follow(slice.priority)
        val readyTaste = feed.tasteFor(tasteKey, log, fullSettings, today, hour)
        val now = System.currentTimeMillis()

        // 1. Primary "For you" shelf first, off the main thread.
        val forYouFresh = now - feed.madeAt < StaleMs && log.plays - feed.madeAtPlays < RemakeAfterPlays
        if ((feed.madeFrom != seed || !forYouFresh || feed.forYou.isEmpty()) &&
            (feed.cachedArtists.isNotEmpty() || connectedProviders.isNotEmpty())
        ) {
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
                feed.rememberShown(made)
                feed.madeFrom = seed
                feed.madeAt = now
                feed.madeAtPlays = log.plays
            }
        }

        // 2. Dedicated unheard discovery rail ("Fresh for your taste") — runs sequentially after
        //    For You so startup never fires 4 simultaneous mix/network storms on mobile CPUs.
        val freshValid = now - feed.freshMadeAt < StaleMs
        if ((feed.freshMadeFrom != seed || !freshValid || feed.freshDiscoveries.isEmpty()) &&
            (feed.cachedArtists.isNotEmpty() || connectedProviders.isNotEmpty())
        ) {
            if (app.valen.ui.isAndroid) kotlinx.coroutines.delay(250L)
            feed.freshLoading = true
            val made = try {
                runCatching {
                    coordinator.mixer().build(
                        SmartSpec(sources = setOf(SmartSource.Favourites, SmartSource.MostPlayed), size = 18, discovery = 0.92f),
                        readyTaste,
                        avoid = feed.shown + feed.forYou.map { recordingKey(it.title, it.artist) },
                        excludeHeard = true,
                    )
                }.getOrElse { error ->
                    if (error is CancellationException) throw error
                    emptyList()
                }
            } finally {
                feed.freshLoading = false
            }
            if (made.isNotEmpty()) {
                feed.freshDiscoveries = made
                feed.rememberShown(made)
                feed.freshMadeFrom = seed
                feed.freshMadeAt = System.currentTimeMillis()
            }
        }

        // 3. Unheard deep cuts from the listener's own favourite artists ("Beyond the hits").
        val deepSeed = feed.cachedArtists.take(8)
        if (deepSeed.isNotEmpty() && feed.deepCutsMadeFrom != deepSeed) {
            if (app.valen.ui.isAndroid) kotlinx.coroutines.delay(250L)
            feed.deepCutsLoading = true
            val made = try {
                runCatching {
                    coordinator.mixer().build(
                        SmartSpec(
                            sources = setOf(SmartSource.Artists),
                            artists = deepSeed,
                            size = 14,
                            discovery = 0.35f,
                        ),
                        readyTaste,
                        avoid = feed.shown + feed.forYou.map { recordingKey(it.title, it.artist) } +
                            feed.freshDiscoveries.map { recordingKey(it.title, it.artist) },
                        excludeHeard = true,
                    )
                }.getOrElse { error ->
                    if (error is CancellationException) throw error
                    emptyList()
                }
            } finally {
                feed.deepCutsLoading = false
            }
            if (made.isNotEmpty()) {
                feed.deepCuts = made
                feed.rememberShown(made)
                feed.deepCutsMadeFrom = deepSeed
            }
        }

        // 4. "More like {Artist}" shelf.
        val top = feed.cachedArtists.take(6)
        val seedArtist = if (top.isEmpty()) null else top[Math.floorMod(today, top.size.toLong()).toInt()]
        if (seedArtist != null && feed.moreLikeSeededKey != seedArtist) {
            if (app.valen.ui.isAndroid) kotlinx.coroutines.delay(250L)
            val tracks = try {
                runCatching {
                    coordinator.mixer().build(
                        SmartSpec(
                            sources = setOf(SmartSource.Artists),
                            artists = listOf(seedArtist),
                            size = 14,
                            discovery = 0.78f,
                        ),
                        readyTaste,
                        avoid = feed.shown + feed.forYou.map { recordingKey(it.title, it.artist) } +
                            feed.freshDiscoveries.map { recordingKey(it.title, it.artist) },
                        excludeHeard = true,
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
                feed.rememberShown(tracks)
            }
        }
    }
}

/** Suppress time-only log ticks, retaining explicit changes to the listening history. */
internal fun Flow<ListeningLog>.homeUpdates(): Flow<ListeningLog> = distinctUntilChanged { old, new ->
    old.since == new.since && old.plays == new.plays &&
        old.totalMs / 30_000 == new.totalMs / 30_000 &&
        old.songs.size == new.songs.size && old.skips == new.skips
}
