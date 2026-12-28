/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

/** A related artist exactly as one service's artist page named them: id = that artist there. */
data class RelatedArtist(
    val name: String,
    val provider: ProviderId,
    val id: String,
    /** Position in that service's own related list, 0 = best. */
    val rank: Int,
)

/** Where a candidate in a mix came from, so scoring knows how much of the person's taste stands behind it. */
enum class Origin { CLOUD, SEED, RELATED, GENRE, LOVED }

/**
 * What the candidate list knows about itself: how known each recording is, where each was found, and
 * which artists are the seeds' own or new discoveries. [pick] scores only from this and the taste; the
 * network work is done before it, in [SmartMixer.build].
 */
class Context(
    /** By recording key: how known the recording is (1 for an artist's first page hit, falling). */
    val known: Map<String, Float> = emptyMap(),
    /** By recording key: the layer that offered it. */
    val origins: Map<String, Origin> = emptyMap(),
    /** Artist keys that may only be in the mix as discoveries (related artists, genre finds). */
    val newArtists: Set<String> = emptySet(),
    /** The seed artists' keys: their songs are the person's own choice. */
    val seedArtists: Set<String> = emptySet(),
    /** Artist keys in the user's related-artist neighborhood (for taste-aligned genre scoring). */
    val tasteNeighbors: Set<String> = emptySet(),
)

/**
 * Makes song lists from a taste: Home's "For you", artist mixes, a radio and smart playlists.
 *
 * Every layer is entity-exact, so the next mix cannot be polluted by this one:
 * - a **seed artist's** songs come only from its merged artist page's popular songs ([artistTop]) and
 *   from the person's own loved/on-repeat recordings, never from an unfiltered name search (which is
 *   how fan uploads and unrelated same-named acts used to get in);
 * - **new artists** come from the services' own related lists, carried as [RelatedArtist] with the
 *   service and its id ([related]), and their songs only from that exact service page ([relatedSongs]).
 *   A related list can still name a genuinely unrelated act, so a discovery is accepted only when it
 *   is corroborated: 2+ seed artists named it, or it is rank 0 for one, or (single-seed mixes where
 *   corroboration is impossible) it is in the first [SINGLE_SEED_MAX_RELATED_RANK] places;
 * - **genres** search, but a stranger's track is accepted only when the artist's own page confirms the
 *   recording belongs to them (catalogue membership) or the same artist appears twice in the search.
 *
 * Then the hard gates (hidden, disliked, derivative, cover-by-title, skipped away, recording dedupe)
 * and the anti-slop quotas (at most half new artists scaled by discovery, at most two songs per new
 * artist, at least a quarter from familiar artists, an artist cap) run before scoring, and the list is
 * spread so no artist plays twice in a row. Songs already served in the last rebuilds ([avoid]) are
 * left out when enough candidates remain. Listening from a generated list never promotes its own
 * artists: [Taste.trust] leaves it out.
 */
class SmartMixer(
    private val search: suspend (String) -> List<Track>,
    private val follows: suspend () -> List<String> = { emptyList() },
    /** Related artists of a seed artist, across services, with their identity and rank. */
    private val related: suspend (String) -> List<RelatedArtist> = { emptyList() },
    /** EXACT-entity artist page top tracks (never a name search; no other artist with that name). */
    private val relatedSongs: suspend (RelatedArtist) -> List<Track> = { emptyList() },
    /** Verified catalogue of an artist by name (merged artist page popular tracks). */
    private val artistTop: suspend (String) -> List<Track> = { emptyList() },
    /** Personalized tracks from connected cloud services ("For you", home picks, top tracks). */
    private val cloudForYou: suspend (Int) -> List<Track> = { emptyList() },
    /** Radio tracks from connected cloud services for a named seed artist. */
    private val cloudArtistRadio: suspend (String, Int) -> List<Track> = { _, _ -> emptyList() },
    /** Connected cloud streaming services; empty when none are signed in. */
    private val connectedProviders: () -> Set<ProviderId> = { emptySet() },
    /** Whether to filter AI-generated slop tracks and content farms (default on). */
    private val filterAiSlop: () -> Boolean = { true },
    /**
     * When true (production [PlaybackCoordinator]), an artist whose verified artist page returned
     * nothing will NOT fall back to an unfiltered name search (which would pull random SoundCloud
     * reuploaders sharing a short name like "kys"). False in lightweight search-only unit tests.
     */
    private val hasArtistPages: Boolean = false,
    private val random: Random = Random.Default,
    private val workDispatcher: CoroutineDispatcher? = null,
) {
    /** The last [pick]'s knowledge of which artists are new, for [spread] to space them apart. */
    private var lastPlan: Plan? = null

    /**
     * The artists a [spec] asks for (best first) and the genre words it asks for. Seed artists are
     * drawn by weight, not always the same top-N, so "For you" rebuilds differ without losing taste.
     */
    suspend fun seeds(spec: SmartSpec, taste: Taste): Pair<List<String>, List<String>> {
        val named = ArrayList<String>()
        val found = ArrayList<String>()
        fun add(out: MutableList<String>, name: String) {
            val key = Taste.artistKey(name)
            if (key.isEmpty()) return
            if (out.any { Taste.artistKey(it) == key }) return
            out += Taste.cleanName(name).ifEmpty { name }
        }
        // Named on purpose (an artist mix, a radio seed): kept ahead of everything, dislike or not.
        if (SmartSource.Artists in spec.sources) spec.artists.forEach { add(named, it) }
        if (SmartSource.Favourites in spec.sources) {
            taste.favouriteArtists.forEach { add(found, it) }
            taste.topArtists(12).filter { taste.artistScore(it) >= 3f }.forEach { add(found, it) }
        }
        if (SmartSource.MostPlayed in spec.sources) {
            // The slop shield: an artist heard on one day only (or only from generated lists) does not
            // seed a mix, however many songs that one session added. Favourites are always trusted.
            taste.topArtists(16).filter { taste.trust(it) >= Taste.SEED_TRUST }.forEach { add(found, it) }
        }
        if (SmartSource.SpotifyFollows in spec.sources ||
            ((SmartSource.Favourites in spec.sources || SmartSource.MostPlayed in spec.sources) && named.size + found.size < 6)
        ) {
            safe(emptyList<String>()) { follows() }.take(15).forEach { add(found, it) }
        }
        // A fresh user (or old log): nothing has passed the trust gate yet, so fall back to the score.
        if (named.size + found.size < 3) taste.topArtists(8).forEach { add(found, it) }
        val disliked = found.filter { taste.dislikes(it) }.toSet()
        val audible = found.filterNot { it in disliked }
        val genres = if (SmartSource.Genres in spec.sources) spec.genres.map { it.trim() }.filter { it.isNotEmpty() }.distinct() else emptyList()
        // Named artists keep their order; the rest are sampled by weight, so each rebuild varies.
        return (named + weightedOrder(audible, taste)).distinctBy(Taste::artistKey) to genres
    }

    /**
     * Builds the candidate layers, then [pick]s and [spread]s them. Each source runs inside its own
     * guard: a service that fails is skipped, not fatal, so a mix still comes back from what answered.
     */
    suspend fun build(
        spec: SmartSpec,
        taste: Taste,
        onProgress: (Float) -> Unit = {},
        avoid: Set<String> = emptySet(),
        excludeHeard: Boolean = false,
    ): List<Track> {
        val dispatcher = workDispatcher
        return if (dispatcher != null) {
            withContext(dispatcher) { buildOffMain(spec, taste, onProgress, avoid, excludeHeard) }
        } else {
            buildOffMain(spec, taste, onProgress, avoid, excludeHeard)
        }
    }

    private suspend fun buildOffMain(
        spec: SmartSpec,
        taste: Taste,
        onProgress: (Float) -> Unit,
        avoid: Set<String>,
        excludeHeard: Boolean,
    ): List<Track> {
        val d = spec.discovery.coerceIn(0f, 1f)
        val size = spec.size.coerceIn(1, MAX_SIZE)
        fun isAvoided(track: Track): Boolean =
            track.key in avoid || recordingKey(track.title, track.artist) in avoid
        fun report(value: Float) {
            try {
                onProgress(value.coerceIn(0f, 1f))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Progress is a courtesy; a listener that fails must not fail the mix.
            }
        }
        report(0f)
        val (seedNames, genres) = seeds(spec, taste)
        val seedArtists = seedNames.take(MAX_ARTIST_SEEDS)
        report(0.05f)
        val seedKeys = seedArtists.map(Taste::artistKey).filter { it.isNotEmpty() }.toSet()
        val candidates = ArrayList<Track>()
        val known = HashMap<String, Float>()
        val origins = HashMap<String, Origin>()

        fun offer(track: Track, origin: Origin, rank: Float) {
            val rec = recordingKey(track.title, track.artist)
            if (rec.isEmpty()) return
            val score = rank.coerceIn(0f, 1f)
            val previous = origins[rec]
            if (previous == null) {
                origins[rec] = origin
                known[rec] = score
                candidates += track
            } else if (score > (known[rec] ?: 0f)) {
                known[rec] = score
            }
        }

        val allowedScripts = allowedScriptsFor(seedArtists, genres, taste)
        val hasScriptContext = seedArtists.isNotEmpty() ||
            taste.favouriteArtists.isNotEmpty() ||
            taste.favouriteTracks.isNotEmpty() ||
            taste.topArtists(1).isNotEmpty() ||
            genres.isNotEmpty()
        val aiFilterOn = filterAiSlop()
        fun scriptAllowed(track: Track): Boolean {
            if (!hasScriptContext || taste.played(track)) return true
            val scripts = scriptsOf(track.title) + scriptsOf(track.artist)
            return scripts.all { it in allowedScripts }
        }
        fun aiAllowed(track: Track): Boolean =
            !aiFilterOn || taste.played(track) ||
                (!AiSlopFilter.isSlopTrack(track) && !AiSlopFilter.isCreditStuffedSlop(track, seedKeys, taste))

        // 0. Connected cloud services first (when discovery > 0): their own personalization and
        // artist radios are far more accurate than speculative local guesses.
        val wantsPersonalCloud = SmartSource.Favourites in spec.sources ||
            SmartSource.MostPlayed in spec.sources ||
            SmartSource.SpotifyFollows in spec.sources
        if (d > 0f && wantsPersonalCloud) {
            val cloudPool = safe(emptyList<Track>()) {
                cloudForYou((size * 1.5f).toInt().coerceIn(25, MAX_SIZE))
            }
            cloudPool.forEachIndexed { idx, track ->
                if (!scriptAllowed(track) || !aiAllowed(track)) return@forEachIndexed
                if (!taste.played(track) && derivative(track, taste)) return@forEachIndexed
                offer(track, Origin.CLOUD, 1f - idx / cloudPool.size.coerceAtLeast(1).toFloat())
            }
        }
        val personalCloudUnheard = candidates.count { track ->
            !isAvoided(track) && !taste.heard(track) && origins[recordingKey(track.title, track.artist)] == Origin.CLOUD
        }
        val wantsArtistRadio = d > 0f && seedArtists.isNotEmpty() && (
            SmartSource.Artists in spec.sources ||
                (wantsPersonalCloud && personalCloudUnheard < (size * 0.5f).toInt().coerceAtLeast(6))
            )
        if (wantsArtistRadio) {
            val connectedNow = connectedProviders()
            val radioCount = if (SmartSource.Artists in spec.sources) CLOUD_RADIO_SEEDS else 2
            val radioLimit = if (connectedNow.isEmpty()) 12 else 20
            val radioSeeds = seedArtists.take(radioCount)
            for (seed in radioSeeds) {
                val radioPool = safe(emptyList<Track>()) { cloudArtistRadio(seed, radioLimit) }
                radioPool.forEachIndexed { idx, track ->
                    if (!scriptAllowed(track) || !aiAllowed(track)) return@forEachIndexed
                    if (!taste.played(track) && derivative(track, taste)) return@forEachIndexed
                    offer(track, Origin.CLOUD, 1f - idx / radioPool.size.coerceAtLeast(1).toFloat())
                }
            }
        }

        if (seedArtists.isEmpty() && genres.isEmpty() && candidates.isEmpty()) {
            report(1f)
            return emptyList()
        }

        // 1. The seeds' own songs: their artist page's popular tracks, never a name search — unless the
        // page answered nothing at all (offline, or a test/old caller with only `search`), where a
        // credit-filtered search for this seed is the only layer left.
        seedArtists.forEachIndexed { index, seed ->
            val key = Taste.artistKey(seed)
            val top = safe(emptyList<Track>()) { artistTop(seed) }
            val fromTop = top.isNotEmpty()
            // Never fall back to raw name search when real artist pages exist (avoids random
            // SoundCloud leaker accounts sharing short names like "kys").
            val pool = when {
                fromTop -> top
                hasArtistPages -> emptyList()
                else -> safe(emptyList<Track>()) { search(seed) }
            }
            var kept = 0
            for ((position, track) in pool.withIndex()) {
                if (kept >= PER_SEED_SONGS) break
                val credits = Taste.creditsOf(track.artist)
                if (key !in credits) continue
                // Guard against credit-stuffed features where an unknown primary act tags a seed
                // name in a 3+ artist pileup (e.g. "igor bird, Loko G, Maniac, Coyote Winter Summer").
                if (credits.firstOrNull() != key && credits.size >= 3 && !taste.played(track)) continue
                if (!scriptAllowed(track) || !aiAllowed(track)) continue
                if (!taste.played(track) && derivative(track, taste)) continue
                val rank = if (fromTop) 1f - position / PER_SEED_SONGS.toFloat() else 1f - position / (PER_SEED_SONGS * 1.5f)
                offer(track, Origin.SEED, rank)
                kept++
            }
            report(0.05f + 0.25f * (index + 1) / seedArtists.size)
        }

        // 2. New artists from the related lists, aggregated by artist identity and accepted only when
        // corroborated. Its songs come from the exact service artist page and nowhere else.
        // Skipped when connected cloud services already supplied enough fresh, unheard candidates.
        val cloudCount = candidates.count { track ->
            !isAvoided(track) && !taste.heard(track) && origins[recordingKey(track.title, track.artist)] == Origin.CLOUD
        }
        val skipSpeculativeRelated = !excludeHeard && cloudCount >= (size * 0.6f).toInt().coerceAtLeast(8)
        val connected = connectedProviders()
        val newArtists = LinkedHashSet<String>()
        val newCap = if (excludeHeard) (size * 0.85f).toInt().coerceAtLeast(2) else newSongBudget(size, d)
        if (d > 0f && newCap > 0 && seedArtists.isNotEmpty() && !skipSpeculativeRelated) {
            val byArtist = LinkedHashMap<String, RelatedCandidate>()
            val seedsAsked = seedArtists.take(RELATED_FROM)
            for ((index, seed) in seedsAsked.withIndex()) {
                val seedKey = Taste.artistKey(seed)
                for (entry in safe(emptyList<RelatedArtist>()) { related(seed) }) {
                    val key = Taste.artistKey(entry.name)
                    if (key.isEmpty() || key in seedKeys) continue
                    if (channelish(entry.name)) continue
                    if (taste.explicitlyDisliked(entry.name) || taste.restingArtist(entry.name)) continue
                    // Someone the taste already knows is not a discovery: they come back through love/on-repeat.
                    if (taste.trust(entry.name) >= CONFIDENT_TRUST) continue
                    val previous = byArtist[key]
                    if (previous == null) {
                        byArtist[key] = RelatedCandidate(key, entry.name, entry, entry.rank, mutableSetOf(seedKey))
                    } else {
                        if (entry.rank < previous.rank) {
                            previous.best = entry
                            previous.rank = entry.rank
                        }
                        previous.seeds.add(seedKey)
                    }
                }
                report(0.30f + 0.15f * (index + 1) / seedsAsked.size)
            }
            val multiSeed = seedsAsked.size >= 2
            val strictAccepted = byArtist.values
                .filter { candidate ->
                    if (!multiSeed) {
                        candidate.rank <= SINGLE_SEED_MAX_RELATED_RANK
                    } else {
                        candidate.seeds.size >= 2 || (candidate.rank == 0 && (connected.isEmpty() || candidate.best.provider in connected))
                    }
                }
            val accepted = (if (multiSeed && strictAccepted.size < 4) {
                strictAccepted + byArtist.values.filter { it !in strictAccepted && it.rank == 1 }
            } else {
                strictAccepted
            }).sortedWith(compareByDescending<RelatedCandidate> { it.seeds.size }.thenBy { it.rank }.thenBy { it.key })
            // Spend the discovery budget on the most corroborated peers first.
            val wantedArtists = minOf((2 + (8 * d).roundToInt()).coerceIn(2, MAX_RELATED), (newCap + 1) / 2)
            var admitted = 0
            for (candidate in accepted) {
                if (admitted >= wantedArtists) break
                val songs = safe(emptyList<Track>()) { relatedSongs(candidate.best) }
                // The related list named an artist we cannot read exactly: drop them (empty beats slop).
                if (songs.isEmpty()) continue
                // The rank in the related list is the only quality signal for a new artist; being
                // named by multiple seeds is worth more than a good rank in one list.
                val rankScore = 0.45f / (1f + candidate.rank)
                val corroborationBonus = if (candidate.seeds.size >= 2) {
                    0.35f + 0.20f * min(1f, (candidate.seeds.size - 2) / 2f)
                } else {
                    0f
                }
                val relation = (rankScore + corroborationBonus).coerceIn(0f, 1f)
                val eligible = songs.withIndex().filter { (_, track) ->
                    candidate.key in Taste.creditsOf(track.artist) &&
                        scriptAllowed(track) &&
                        aiAllowed(track) &&
                        (taste.played(track) || !derivative(track, taste))
                }
                val selected = if (eligible.size <= RELATED_SONGS_PER_ARTIST) {
                    eligible
                } else {
                    val deeper = eligible.drop(1).take(7)
                    val second = deeper[random.nextInt(deeper.size)]
                    listOf(eligible.first(), second)
                }
                var taken = 0
                for ((slot, indexed) in selected.withIndex()) {
                    if (taken >= RELATED_SONGS_PER_ARTIST) break
                    offer(indexed.value, Origin.RELATED, relation * (1f - slot * 0.2f))
                    taken++
                }
                if (taken > 0) {
                    admitted++
                    newArtists.add(candidate.key)
                }
                report(0.45f + 0.20f * admitted / wantedArtists)
            }
        }

        // 3. The person's own loved/on-repeat recordings that belong to the mix, so it is never only
        // strangers (and a fresh user with no artist page still gets something).
        var lovedOffered = 0
        for (track in taste.onRepeat(MAX_LOVED) + taste.favouriteTracks) {
            if (lovedOffered >= MAX_LOVED) break
            if (seedKeys.isNotEmpty() && Taste.creditsOf(track.artist).none { it in seedKeys }) continue
            offer(track, Origin.LOVED, 1f)
            lovedOffered++
        }
        report(0.65f)

        // 4. Genres: taste-anchored so "Indie rock" matches the listener's own taste neighborhood
        // instead of generic mainstream hits. Strangers still require artist-page confirmation,
        // taste-neighborhood backing, or strong repetition.
        val tasteNeighbors = LinkedHashSet<String>()
        if (genres.isNotEmpty()) {
            val asked = genres.take(MAX_GENRES)
            val tasteAnchors = if (d > 0f) {
                weightedOrder(
                    taste.topArtists(6).filter { !taste.dislikes(it) },
                    taste,
                ).take(2)
            } else {
                emptyList()
            }
            for (anchor in tasteAnchors) {
                safe(emptyList<RelatedArtist>()) { related(anchor) }
                    .take(8)
                    .forEach { rel -> Taste.artistKey(rel.name).takeIf { it.isNotEmpty() }?.let { tasteNeighbors += it } }
            }
            for ((index, genre) in asked.withIndex()) {
                val baseHits = safe(emptyList<Track>()) { search(genre) }.take(GENRE_HITS)
                val anchoredHits = if (tasteAnchors.isNotEmpty()) {
                    tasteAnchors.flatMap { anchor ->
                        safe(emptyList<Track>()) { search("$anchor $genre") }.take(8)
                    }
                } else {
                    emptyList()
                }
                val anchoredRecs = anchoredHits.mapTo(HashSet()) { recordingKey(it.title, it.artist) }
                // Taste-anchored hits first, deduplicated by recording before counting artist frequency.
                val hits = (anchoredHits + baseHits).distinctBy { recordingKey(it.title, it.artist) }
                val usable = hits.filter { !taste.hidden(it) && (taste.played(it) || (!derivative(it, taste) && !taste.isCover(it))) }
                    .filter { track -> Taste.creditsOf(track.artist).none(::channelish) }
                    .filter(::scriptAllowed)
                    .filter(::aiAllowed)
                val byArtist = usable.groupBy { Taste.artistKey(it.artist) }
                val accepted = ArrayList<Track>()
                for (track in usable) {
                    if (accepted.size >= PER_GENRE_SONGS) break
                    val key = Taste.artistKey(track.artist)
                    val familiar = key in seedKeys || key in tasteNeighbors || taste.trust(track.artist) >= CONFIDENT_TRUST || taste.artistScore(track.artist) >= 1f
                    // One genre search turning a name up twice can be a compilation channel or a
                    // coincidence of tags; a real new artist is asked for its own page below.
                    val repeated = (byArtist[key]?.size ?: 0) >= 3
                    if (familiar || repeated) accepted += track
                }
                if (accepted.size < PER_GENRE_SONGS) {
                    // Catalogue membership, asked once per artist page: the recording is really theirs.
                    val checked = HashMap<String, Set<String>>()
                    for (track in usable) {
                        if (accepted.size >= PER_GENRE_SONGS) break
                        if (track in accepted) continue
                        val key = Taste.artistKey(track.artist)
                        if (key in seedKeys || taste.trust(track.artist) >= CONFIDENT_TRUST) continue
                        val rec = recordingKey(track.title, track.artist)
                        val top = checked.getOrPut(key) {
                            safe(emptyList<Track>()) { artistTop(track.artist) }.mapTo(HashSet()) { recordingKey(it.title, it.artist) }
                        }
                        if (rec in top) accepted += track
                    }
                }
                accepted.forEachIndexed { position, track ->
                    val rec = recordingKey(track.title, track.artist)
                    val tasteBoost = if (rec in anchoredRecs || Taste.artistKey(track.artist) in tasteNeighbors) 0.25f else 0f
                    offer(track, Origin.GENRE, (1f - position / (GENRE_HITS + 8).toFloat() + tasteBoost).coerceAtMost(1f))
                }
                report(0.65f + 0.25f * (index + 1) / asked.size)
            }
        }

        report(0.9f)
        if (candidates.isEmpty()) {
            report(1f)
            return emptyList()
        }
        val context = Context(
            known = known,
            origins = origins,
            newArtists = newArtists,
            seedArtists = seedKeys,
            tasteNeighbors = tasteNeighbors,
        )
        val pool = if (excludeHeard) candidates.filter { !taste.heard(it) } else candidates
        val effectivePool = if (pool.isNotEmpty()) pool else candidates
        // Keep every un-avoided pick first, topping up only the shortfall from avoided history so
        // previously shown songs never crowd out fresh tracks.
        val preferred = effectivePool.filterNot(::isAvoided)
        val picked = if (preferred.size >= size) {
            pick(preferred, spec, taste, context, excludeHeard = excludeHeard)
        } else {
            val fromPreferred = pick(preferred, spec, taste, context, excludeHeard = excludeHeard)
            val firstNew = lastPlan?.newArtists.orEmpty()
            if (fromPreferred.size < size && preferred.size < effectivePool.size) {
                val keptRecs = fromPreferred.mapTo(HashSet()) { recordingKey(it.title, it.artist) }
                val remainder = effectivePool.filter { recordingKey(it.title, it.artist) !in keptRecs }
                val topUp = pick(
                    remainder,
                    spec.copy(size = size - fromPreferred.size),
                    taste,
                    context,
                    excludeHeard = excludeHeard,
                )
                lastPlan = Plan(firstNew + lastPlan?.newArtists.orEmpty())
                fromPreferred + topUp
            } else {
                fromPreferred
            }
        }
        val result = spread(picked)
        report(1f)
        return result
    }

    /**
     * Scores, gates and fills [candidates] into at most [SmartSpec.size] songs, best first. This is
     * pure (no network): all candidate finding happened in [build].
     *
     * The anti-slop quotas are kept here, before any ordering: a new artist (one the person's own
     * listening never chose) may take at most two songs and at most `min(0.5, 0.6 × discovery)` of the
     * list, at most a quarter of the list is one artist, and at least a quarter comes from the seeds
     * and loved songs when there are that many.
     */
    fun pick(
        candidates: List<Track>,
        spec: SmartSpec,
        taste: Taste,
        context: Context = Context(),
        excludeHeard: Boolean = false,
    ): List<Track> {
        val size = spec.size.coerceIn(1, MAX_SIZE)
        val d = spec.discovery.coerceIn(0f, 1f)
        val named = spec.artists.map(Taste::artistKey).filter { it.isNotEmpty() }.toSet()
        val connected = connectedProviders()
        val aiFilterOn = filterAiSlop()
        val allowedScripts = allowedScriptsFor(spec.artists, spec.genres, taste)
        val hasScriptContext = spec.artists.isNotEmpty() ||
            spec.genres.isNotEmpty() ||
            taste.favouriteArtists.isNotEmpty() ||
            taste.favouriteTracks.isNotEmpty() ||
            taste.topArtists(1).isNotEmpty()
        val gated = candidates.asSequence()
            .filter { Taste.creditsOf(it.artist).isNotEmpty() }
            .filter { !taste.hidden(it) }
            .filter { taste.played(it) || !derivative(it, taste) }
            .filter { taste.played(it) || !taste.isCover(it) }
            .filter { !aiFilterOn || taste.played(it) || (!AiSlopFilter.isSlopTrack(it) && !AiSlopFilter.isCreditStuffedSlop(it, context.seedArtists, taste)) }
            .filter { track ->
                if (!hasScriptContext || taste.played(track)) return@filter true
                val scripts = scriptsOf(track.title) + scriptsOf(track.artist)
                scripts.all { it in allowedScripts }
            }
            .filter { track ->
                val credits = Taste.creditsOf(track.artist)
                // A feature by an artist the person said "less like this" to does not ride in on a
                // collaborator they named; only naming that very artist overrides the dislike.
                if (credits.any { taste.explicitlyDisliked(it) && it !in named }) return@filter false
                credits.any { it in named } || !taste.dislikes(track.artist)
            }
            // Skipped away: two or more early skips and never as many plays. A low rate is just taste.
            .filter { taste.skips(it) < 2 || taste.skips(it) < taste.plays(it) }
            // One copy per recording, the first found (a seed page's copy before a genre hit's).
            .distinctBy { recordingKey(it.title, it.artist) }
            .filter { track ->
                d > 0f || context.origins[recordingKey(track.title, track.artist)] != Origin.CLOUD ||
                    Taste.creditsOf(track.artist).any { credit ->
                        credit in context.seedArtists || taste.trust(credit) >= CONFIDENT_TRUST || taste.artistScore(credit) >= 1f
                    }
            }
            .toList()
        if (gated.isEmpty()) {
            lastPlan = null
            return emptyList()
        }
        fun familiar(artist: String): Boolean = Taste.creditsOf(artist).any { credit ->
            credit in context.seedArtists || taste.trust(credit) >= CONFIDENT_TRUST || taste.artistScore(credit) >= 1f
        }
        val scored = gated.map { track ->
            val rec = recordingKey(track.title, track.artist)
            val origin = context.origins[rec] ?: Origin.SEED
            val trustedCloud = origin == Origin.CLOUD && track.provider in connected
            val isNew = !trustedCloud && !familiar(track.artist)
            // The taste's own score, tempered gently as discovery rises so unheard songs can win.
            val affinity = taste.artistScore(track.artist).coerceIn(0f, 5f) *
                taste.trust(track.artist).coerceIn(0f, 1f) *
                (1f - 0.45f * d)
            val love = taste.loved(track) * (1f - d)
            val fresh = !taste.heard(track)
            val trustMix = when {
                !isNew -> 1f
                // A discovery is only as good as the relationship behind it; a genre find of an
                // unknown artist is weakest.
                origin == Origin.CLOUD -> 0.55f + 0.45f * (context.known[rec] ?: 0f)
                origin == Origin.RELATED -> 0.35f + 0.65f * (0.55f + 0.45f * (context.known[rec] ?: 0f)).coerceIn(0f, 1f)
                else -> 0.35f + 0.65f * 0.5f * (context.known[rec] ?: 0f)
            }
            val novelty = (if (fresh) d else 1f - d) * 2.4f * trustMix + (if (fresh && d >= 0.5f) 0.45f * d else 0f)
            val connectedBoost = if (connected.isNotEmpty() && track.provider in connected) 0.35f else 0f
            val genreTasteBoost = if (origin == Origin.GENRE && Taste.creditsOf(track.artist).any { it in context.tasteNeighbors }) 0.85f else 0f
            val quality = (context.known[rec] ?: 0f) * 0.8f + connectedBoost + genreTasteBoost + when {
                trustedCloud -> 0.75f
                origin == Origin.CLOUD -> 0.35f
                origin == Origin.SEED -> 0.6f
                origin == Origin.LOVED -> 0.5f
                origin == Origin.RELATED -> 0.3f
                else -> 0.2f
            }
            val fatigue = when {
                taste.resting(track) -> -2.4f
                !fresh && taste.playedRecently(track, days = 1) -> -1.15f
                else -> 0f
            }
            val score = affinity + love + novelty + quality + fatigue - taste.skips(track) * 0.5f + random.nextFloat() * 0.35f
            Scored(
                track,
                score,
                new = isNew,
                strong = origin == Origin.SEED || origin == Origin.LOVED || (trustedCloud && d > 0f) ||
                    Taste.creditsOf(track.artist).any { it in context.seedArtists },
            )
        }.sortedByDescending { it.score }

        val artistCap = if (excludeHeard) 2 else (size / 4).coerceAtLeast(3)
        val newSongs = if (excludeHeard) (size * 0.85f).toInt().coerceAtLeast(2) else newSongBudget(size, d)
        val counts = HashMap<String, Int>()
        val newCounts = HashMap<String, Int>()
        val chosen = ArrayList<Scored>(size)
        var newTaken = 0
        for (scoredTrack in scored) {
            if (chosen.size >= size) break
            val key = Taste.artistKey(scoredTrack.track.artist)
            if ((counts[key] ?: 0) >= artistCap) continue
            if (scoredTrack.new) {
                if (newTaken >= newSongs) continue
                if ((newCounts[key] ?: 0) >= RELATED_SONGS_PER_ARTIST) continue
            }
            chosen += scoredTrack
            counts[key] = (counts[key] ?: 0) + 1
            if (scoredTrack.new) {
                newTaken++
                newCounts[key] = (newCounts[key] ?: 0) + 1
            }
        }
        // The familiar floor: at least a quarter of the list from the seeds/loved songs, even when
        // novelty scores the discoveries higher. Skipped for explicit unheard-only discovery shelves.
        val strongTarget = if (excludeHeard) 0 else minOf(size / 4, scored.count { it.strong })
        if (strongTarget > 0 && chosen.count { it.strong } < strongTarget) {
            val weak = chosen.filter { !it.strong }.sortedBy { it.score }.toMutableList()
            val better = scored.filter { it.strong && it !in chosen }
            var shortfall = strongTarget - chosen.count { it.strong }
            for (candidate in better) {
                if (shortfall <= 0) break
                if (weak.isEmpty()) break
                val replacement = weak.removeAt(0)
                val candidateKey = Taste.artistKey(candidate.track.artist)
                if ((counts[candidateKey] ?: 0) >= artistCap) continue
                chosen.remove(replacement)
                val replacementKey = Taste.artistKey(replacement.track.artist)
                counts[replacementKey] = (counts[replacementKey] ?: 1) - 1
                if (replacement.new) {
                    newTaken--
                    newCounts[replacementKey] = (newCounts[replacementKey] ?: 1) - 1
                }
                chosen += candidate
                counts[candidateKey] = (counts[candidateKey] ?: 0) + 1
                shortfall--
            }
        }
        // Fill short lists with what the gates already cleared: familiar first, then known artists'
        // finds. A new artist is never added here in normal mixes, so the discovery budget holds.
        if (chosen.size < size) {
            val have = chosen.mapTo(HashSet()) { recordingKey(it.track.title, it.track.artist) }
            fun fill(pool: List<Scored>, allowNew: Boolean = false) {
                for (scoredTrack in pool) {
                    if (chosen.size >= size) break
                    val rec = recordingKey(scoredTrack.track.title, scoredTrack.track.artist)
                    if (rec in have) continue
                    if (scoredTrack.new && !allowNew) continue
                    val key = Taste.artistKey(scoredTrack.track.artist)
                    if ((counts[key] ?: 0) >= artistCap) continue
                    if (scoredTrack.new && (newCounts[key] ?: 0) >= RELATED_SONGS_PER_ARTIST) continue
                    chosen += scoredTrack
                    have += rec
                    counts[key] = (counts[key] ?: 0) + 1
                    if (scoredTrack.new) {
                        newTaken++
                        newCounts[key] = (newCounts[key] ?: 0) + 1
                    }
                }
            }
            fill(scored.filter { it.strong })
            fill(scored.filter { !it.new })
            if (excludeHeard) fill(scored, allowNew = true)
        }
        lastPlan = Plan(chosen.filter { it.new }.mapTo(HashSet()) { Taste.artistKey(it.track.artist) })
        return chosen.sortedByDescending { it.score }.map { it.track }
    }

    /**
     * Filters and lightly spaces cloud-returned radio/autoplay candidates through Valen's safety
     * gates (hidden, disliked, resting, skipped, derivative, cover-by-title, avoid sets, and
     * per-artist cap) while preserving the cloud service's ranking order and preferring tracks
     * not played today.
     */
    fun filterCloud(
        candidates: List<Track>,
        taste: Taste,
        limit: Int,
        avoidRecordings: Set<String> = emptySet(),
        avoidKeys: Set<String> = emptySet(),
        seedTracks: List<Track> = emptyList(),
    ): List<Track> {
        if (candidates.isEmpty() || limit <= 0) return emptyList()
        val aiFilterOn = filterAiSlop()
        val seedNames = seedTracks.flatMap { listOf(it.title, it.artist) }
        val allowedScripts = allowedScriptsFor(seedNames, emptyList(), taste)
        val hasScriptContext = seedTracks.isNotEmpty() ||
            taste.favouriteArtists.isNotEmpty() ||
            taste.favouriteTracks.isNotEmpty() ||
            taste.topArtists(1).isNotEmpty()
        val artistCap = (limit / 3).coerceAtLeast(3)
        val counts = HashMap<String, Int>()
        val fresh = ArrayList<Track>(minOf(candidates.size, limit))
        val recentCooldown = ArrayList<Track>()
        val restingFallback = ArrayList<Track>()
        val seenRec = HashSet<String>(avoidRecordings)
        for (track in candidates) {
            if (track.key in avoidKeys) continue
            val credits = Taste.creditsOf(track.artist)
            if (credits.isEmpty()) continue
            if (taste.hidden(track)) continue
            if (credits.any { taste.explicitlyDisliked(it) } || taste.dislikes(track.artist)) continue
            if (taste.skips(track) >= 2 && taste.skips(track) >= taste.plays(track)) continue
            if (!taste.played(track) && (derivative(track, taste) || taste.isCover(track))) continue
            if (aiFilterOn && !taste.played(track) && (AiSlopFilter.isSlopTrack(track) || AiSlopFilter.isCreditStuffedSlop(track, seedTracks.flatMap { Taste.creditsOf(it.artist) }.toSet(), taste))) continue
            if (hasScriptContext && !taste.played(track)) {
                val scripts = scriptsOf(track.title) + scriptsOf(track.artist)
                if (scripts.any { it !in allowedScripts }) continue
            }
            val rec = recordingKey(track.title, track.artist)
            if (rec.isEmpty() || !seenRec.add(rec)) continue
            val artistKey = Taste.artistKey(track.artist)
            if ((counts[artistKey] ?: 0) >= artistCap) continue
            counts[artistKey] = (counts[artistKey] ?: 0) + 1
            when {
                taste.resting(track) -> restingFallback += track
                taste.playedRecently(track, days = 1) -> recentCooldown += track
                else -> fresh += track
            }
        }
        val ordered = ArrayList<Track>(limit).apply {
            addAll(fresh)
            if (size < limit) addAll(recentCooldown)
            if (size < minOf(4, limit)) addAll(restingFallback)
        }
        if (ordered.size <= 2) return ordered.take(limit)
        val remaining = ordered.toMutableList()
        val out = ArrayList<Track>(minOf(ordered.size, limit))
        while (remaining.isNotEmpty() && out.size < limit) {
            val lastArtist = out.lastOrNull()?.let { Taste.artistKey(it.artist) }
            val idx = remaining.indexOfFirst { Taste.artistKey(it.artist) != lastArtist }.let { if (it < 0) 0 else it }
            out += remaining.removeAt(idx)
        }
        return out
    }

    /**
     * The same songs, reordered so artists and new discoveries are spaced apart: no artist twice in a
     * row, no two new artists in a row and no two takes of one song back to back where the list allows
     * it; it opens on the strongest familiar song when it has one.
     */
    fun spread(tracks: List<Track>): List<Track> {
        if (tracks.size < 2) return tracks
        val newArtists = lastPlan?.newArtists.orEmpty()
        fun artist(track: Track) = Taste.artistKey(track.artist)
        fun isNew(track: Track) = artist(track) in newArtists
        fun sameSong(a: Track, b: Track): Boolean {
            val one = songTitleKey(a.title)
            return one.isNotEmpty() && one == songTitleKey(b.title)
        }
        val left = tracks.toMutableList()
        val out = ArrayList<Track>(tracks.size)
        if (newArtists.isNotEmpty()) {
            val strongestFamiliar = left.indexOfFirst { !isNew(it) }
            if (strongestFamiliar > 0) out += left.removeAt(strongestFamiliar)
        }
        while (left.isNotEmpty()) {
            val last = out.lastOrNull()
            val lastArtist = last?.let(::artist)
            val lastNew = last?.let(::isNew) ?: false
            var index = left.indexOfFirst { track ->
                artist(track) != lastArtist && !(lastNew && isNew(track)) && (last == null || !sameSong(track, last))
            }
            if (index < 0) index = left.indexOfFirst { artist(it) != lastArtist }
            if (index < 0) index = left.indexOfFirst { last == null || !sameSong(it, last) }
            if (index < 0) index = 0
            out += left.removeAt(index)
        }
        return out
    }

    private class Plan(val newArtists: Set<String>)

    private class Scored(val track: Track, val score: Float, val new: Boolean, val strong: Boolean)

    private class RelatedCandidate(
        val key: String,
        val name: String,
        var best: RelatedArtist,
        var rank: Int,
        val seeds: MutableSet<String>,
    )

    /** Efraimidis–Spirakis weighted sampling: each seed can rise, the taste still weighs. */
    private fun weightedOrder(names: List<String>, taste: Taste): List<String> {
        if (names.size < 2) return names
        return names.map { name ->
            val weight = (1.0 + taste.artistScore(name).coerceAtLeast(0f)) * (0.5 + 0.5 * taste.trust(name))
            name to random.nextDouble().pow(1.0 / weight.coerceAtLeast(0.05))
        }.sortedByDescending { it.second }.map { it.first }
    }

    /** Songs a new artist may take of a list of [size] at [d]iscovery: `min(0.5, 0.6 × d)`, floored. */
    private fun newSongBudget(size: Int, d: Float): Int = (size * min(MAX_NEW_SHARE, NEW_SHARE_PER_DISCOVERY * d)).toInt()

    /** A channel's name, not an artist's: a playlist/compilation archive or a word glued to "music". */
    private fun channelish(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return true
        if (CHANNELISH.containsMatchIn(trimmed)) return true
        val lower = trimmed.lowercase()
        return lower.length > 5 && lower.endsWith("music") && !lower.endsWith(" music")
    }

    private suspend fun <T> safe(fallback: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        fallback
    }

    companion object {
        /** One artist's first page hit is 1, the eighteenth 0: the quality prior for a page's songs. */
        private const val PER_SEED_SONGS = 18
        private const val MAX_ARTIST_SEEDS = 14
        private const val CLOUD_RADIO_SEEDS = 3
        private const val PER_GENRE_SONGS = 8
        private const val GENRE_HITS = 15
        private const val MAX_GENRES = 8
        private const val MAX_LOVED = 40
        private const val MAX_SIZE = 200

        /** Related artists asked for at most (at full discovery), from the first seeds. */
        private const val RELATED_FROM = 6
        private const val MAX_RELATED = 12
        /** Songs one related artist may contribute. */
        private const val RELATED_SONGS_PER_ARTIST = 2

        /** A single-seed mix (one artist) can only take the first few places of its related list. */
        private const val SINGLE_SEED_MAX_RELATED_RANK = 5

        /** An artist the taste already trusts this much is not a discovery but an old friend. */
        private const val CONFIDENT_TRUST = 0.5f

        /** Discovery 1 may make at most half the list new artists; the share grows with discovery. */
        private const val MAX_NEW_SHARE = 0.5f
        private const val NEW_SHARE_PER_DISCOVERY = 0.6f

        /** A clip shorter than a minute, or an upload longer than twelve: not a song. */
        private const val MIN_SONG_MS = 60_000L
        private const val MAX_SONG_MS = 12 * 60_000L

        /**
         * An upload that is not the song as released: offered only once that very upload was played
         * here. Keeps official `(Official Audio)`, `(Visualizer)`, `(Lyric Video)`, and indie
         * SoundCloud instrumentals/mixtapes intact so YTM and SoundCloud catalogs are not starved.
         */
        private val DERIVATIVE = Regex(
            """\b(cover|covered by|karaoke|nightcore|slowed|sped ?up|speed ?up|8d|8d audio|type beat|reaction|""" +
                """tutorial|lesson|backing track|1 hour|10 hours?|hour loop|full album|mashup|unreleased|""" +
                """leak|leaked|bootleg|re-?upload|official music|teaser|snippet|acapella|a cappella|tiktok)\b""",
        )
        private val CHANNELISH = Regex("""(#\d+|archive|playlist|compilation|records? channel)""", RegexOption.IGNORE_CASE)

        /**
         * Too short, too long or a derivative upload of the song: kept out of generated lists unless
         * this very upload was played here. A cover whose title looks ordinary is caught by
         * [Taste.isCover], so re-uploads cannot ride in on the song's own title.
         */
        fun derivative(track: Track, taste: Taste): Boolean {
            if (taste.played(track)) return false
            if (DERIVATIVE.containsMatchIn(track.title.lowercase())) return true
            if (taste.isCover(track)) return true
            val ms = track.durationMs
            return ms in 1 until MIN_SONG_MS || ms > MAX_SONG_MS
        }

        internal enum class WritingScript {
            HAN, KANA, HANGUL, CYRILLIC, ARABIC, DEVANAGARI, THAI, GREEK, HEBREW, TURKIC_KURDISH, VIETNAMESE
        }

        /** Distinctive Turkish/Kurdish markers when paired with `ç/ö/ü` (never triggers on English/German/Nordic). */
        private val TURKIC_LEXICON = Regex(
            """(?i)\b(?:aşk\p{L}*|sevda\p{L}*|üstüne|umut\p{L}*|türkü\p{L}*|şarkı\p{L}*|halay\p{L}*|""" +
                """stran\p{L}*|kurd\p{L}*|welat\p{L}*|canım|kurban|hasret|özlem|yürek\p{L}*|gözler\p{L}*|""" +
                """yağmur\p{L}*|değil|için|seni|beni|senin|benim|güzel\p{L}*|çelik|kaya|yılmaz|devrim|doruk\p{L}*)\b""",
        )
        private val NAIVE_WORD = Regex("""(?i)\bna[ïî]ve\b""")

        internal fun scriptsOf(text: String): Set<WritingScript> {
            if (text.isEmpty()) return emptySet()
            val out = HashSet<WritingScript>()
            val cleaned = NAIVE_WORD.replace(text, "")
            var hasTurkicAccent = false
            for (ch in cleaned) {
                val c = ch.code
                when (c) {
                    in 0x4E00..0x9FFF, in 0x3400..0x4DBF, in 0xF900..0xFAFF -> out += WritingScript.HAN
                    in 0x3040..0x309F, in 0x30A0..0x30FF, in 0x31F0..0x31FF -> out += WritingScript.KANA
                    in 0xAC00..0xD7AF, in 0x1100..0x11FF, in 0x3130..0x318F -> out += WritingScript.HANGUL
                    in 0x0400..0x04FF, in 0x0500..0x052F -> out += WritingScript.CYRILLIC
                    in 0x0600..0x06FF, in 0x0750..0x077F, in 0x08A0..0x08FF -> out += WritingScript.ARABIC
                    in 0x0900..0x097F -> out += WritingScript.DEVANAGARI
                    in 0x0E00..0x0E7F -> out += WritingScript.THAI
                    in 0x0370..0x03FF, in 0x1F00..0x1FFF -> out += WritingScript.GREEK
                    in 0x0590..0x05FF -> out += WritingScript.HEBREW
                    // Uniquely Turkic/Kurdish characters: ğ Ğ ş Ş ı İ and Kurdish î Î û Û
                    0x011E, 0x011F, 0x015E, 0x015F, 0x0130, 0x0131, 0x00CE, 0x00EE, 0x00DB, 0x00FB ->
                        out += WritingScript.TURKIC_KURDISH
                    // Shared diacritics (ç Ç ö Ö ü Ü) that signal Turkish/Kurdish only when paired with Turkish lexicon
                    0x00C7, 0x00E7, 0x00D6, 0x00F6, 0x00DC, 0x00FC -> hasTurkicAccent = true
                    // Uniquely Vietnamese letters and stacked tone vowels
                    0x0102, 0x0103, 0x0110, 0x0111, 0x01A0, 0x01A1, 0x01AF, 0x01B0, in 0x1EA0..0x1EF9 ->
                        out += WritingScript.VIETNAMESE
                }
            }
            if (hasTurkicAccent && TURKIC_LEXICON.containsMatchIn(cleaned)) {
                out += WritingScript.TURKIC_KURDISH
            }
            return out
        }

        internal fun nonLatinScripts(text: String): Set<WritingScript> = scriptsOf(text)

        internal fun allowedScriptsFor(
            seedArtists: List<String>,
            genres: List<String>,
            taste: Taste,
        ): Set<WritingScript> {
            val allowed = HashSet<WritingScript>()
            seedArtists.forEach { allowed += scriptsOf(it) }
            taste.favouriteArtists.forEach { allowed += scriptsOf(it) }
            taste.favouriteTracks.forEach { allowed += scriptsOf(it.title); allowed += scriptsOf(it.artist) }
            taste.onRepeat(40).forEach { allowed += scriptsOf(it.title); allowed += scriptsOf(it.artist) }
            taste.topArtists(30).forEach { allowed += scriptsOf(it) }
            for (genre in genres) {
                allowed += scriptsOf(genre)
                val g = genre.lowercase()
                if ("k-pop" in g || "kpop" in g || "korean" in g) allowed += WritingScript.HANGUL
                if ("j-pop" in g || "jpop" in g || "anime" in g || "japanese" in g) {
                    allowed += WritingScript.KANA
                    allowed += WritingScript.HAN
                }
                if ("c-pop" in g || "cpop" in g || "mandopop" in g || "cantopop" in g || "chinese" in g) {
                    allowed += WritingScript.HAN
                }
                if ("russian" in g) allowed += WritingScript.CYRILLIC
                if ("arabic" in g || "habibi" in g) allowed += WritingScript.ARABIC
                if ("bollywood" in g || "hindi" in g) allowed += WritingScript.DEVANAGARI
                if ("thai" in g) allowed += WritingScript.THAI
                if ("greek" in g) allowed += WritingScript.GREEK
                if ("hebrew" in g) allowed += WritingScript.HEBREW
                if ("turkish" in g || "türk" in g || "kurdish" in g || "kurd" in g || "anatolian" in g || "arabesk" in g) {
                    allowed += WritingScript.TURKIC_KURDISH
                }
                if ("viet" in g || "v-pop" in g || "vpop" in g) allowed += WritingScript.VIETNAMESE
            }
            return allowed
        }
    }
}
