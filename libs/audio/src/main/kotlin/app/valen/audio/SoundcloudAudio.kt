/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import app.valen.core.AudioQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** One of SoundCloud's tracks, as its API describes it. */
data class SoundcloudTrack(
    val id: String,
    val title: String,
    val artist: String,
    val artworkUrl: String?,
    val durationMs: Long,
    val permalink: String?,
)

/** One of SoundCloud's sets, as its API describes it; [tracks] is empty in an account listing. */
data class SoundcloudPlaylist(
    val id: String,
    val name: String,
    val artworkUrl: String?,
    val trackCount: Int,
    val permalink: String?,
    /** The account that made the set ("overtonight"); null where SoundCloud did not say. */
    val owner: String? = null,
    val tracks: List<SoundcloudTrack> = emptyList(),
    /** The set says it holds more rows than SoundCloud sent: a private or region-locked part. */
    val truncated: Boolean = false,
)

/** A signed-in SoundCloud session: the access token, and the refresh token that renews it. */
data class SoundcloudSession(
    val accessToken: String,
    /** SoundCloud hands this out beside the access token; it renews an expired one. */
    val refreshToken: String? = null,
)

/** A SoundCloud user or creator returned by `/me`, `/users/{id}/followings`, and `/users/{id}/followers`. */
data class SoundcloudUser(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
    val followersCount: Int? = null,
    val followingsCount: Int? = null,
)

/** The session is refused and cannot be renewed: the person signs in again. */
class SoundcloudSessionExpired(message: String = "SoundCloud session expired; sign in again") : IllegalStateException(message)

/**
 * SoundCloud without a browser: its public API, called the way its own player calls it.
 *
 * The API wants a `client_id`, which the site hands out at runtime. It is read from the
 * `soundcloud.com` document (the same `hydratable` block the web app boots from) and kept here for
 * a while; it is never written into the app, and a rejected id is re-read once.
 *
 * An account's own reads want the session the browser holds. SoundCloud's access token now lasts a
 * day and comes with a refresh token, so an expired one is renewed here
 * (`secure.soundcloud.com/oauth/token`) and the renewed pair is written back through [persist]
 * when the platform can (the browser's cookie, so the web session and Valen stay in step); without
 * it the renewed pair is kept for this run only. A refused renewal is [SoundcloudSessionExpired].
 *
 * Streams come in two shapes. Older tracks expose a progressive MP3; newer ones only a segmented
 * (HLS) AAC stream. Both are handed to FFmpeg as they are, so a track the old page-based adapter
 * refused as "HLS-only" now plays.
 */
class SoundcloudAudio(
    private val http: OkHttpClient = defaultHttp(),
    private val now: () -> Long = System::currentTimeMillis,
    /** Where a renewed session is written back (the browser's cookie); best effort, never required. */
    private val persist: (suspend (SoundcloudSession) -> Unit)? = null,
) {

    @Volatile private var clientId: String? = null
    @Volatile private var clientIdAt: Long = 0L
    private val clientIdMutex = Mutex()
    /** The last session known good, so a renewed access token is not thrown away between calls. */
    @Volatile private var session: SoundcloudSession? = null

    /** Search results, in SoundCloud's own order. */
    suspend fun search(query: String, limit: Int): List<SoundcloudTrack> = withContext(Dispatchers.IO) {
        val json = api(
            "https://api-v2.soundcloud.com/search/tracks" +
                "?q=${encode(query)}&limit=${limit.coerceIn(1, 50)}&offset=0&linked_partitioning=0",
        )
        // A track SoundCloud streams only copy-protected cannot play here: it is left out of a
        // search, so the same song on another service is the copy offered instead.
        (json["collection"] as? JsonArray).orEmpty().filterNot { protectedOnly(it) }.mapNotNull { row(it) }
    }

    /**
     * Sets whose name matches [query], in SoundCloud's own order: playlists and albums, which it
     * keeps as one kind (`kind: "playlist"`, `is_album`). A search is public data, so the runtime
     * client id is all it takes here — the same request answers signed in or out.
     */
    suspend fun searchPlaylists(query: String, limit: Int): List<SoundcloudPlaylist> = withContext(Dispatchers.IO) {
        val json = api(
            "https://api-v2.soundcloud.com/search/playlists" +
                "?q=${encode(query)}&limit=${limit.coerceIn(1, 50)}&offset=0&linked_partitioning=0",
        )
        setsWithCovers((json["collection"] as? JsonArray).orEmpty())
    }

    /**
     * One set by its page address. A public set needs nothing but the runtime client id; a
     * [session] also reads a private set the account owns, and a refused session is retried
     * anonymously so a stale cookie never blocks importing a public set.
     *
     * SoundCloud inlines only a set's first rows and sends the rest as bare ids (`{id, kind,
     * policy}`), so those ids are fetched whole before the set is returned. A set with no cover of
     * its own shows the first song's, the way SoundCloud's own pages do.
     */
    suspend fun playlist(url: String, session: SoundcloudSession? = null): SoundcloudPlaylist = withContext(Dispatchers.IO) {
        val resolve = "https://api-v2.soundcloud.com/resolve?url=${encode(url)}"
        var token: String? = null
        val resolved = if (session == null) {
            api(resolve)
        } else {
            try {
                authenticated(session) { used -> token = used; api(resolve, used) }
            } catch (_: SoundcloudSessionExpired) {
                token = null
                api(resolve)
            }
        }
        val kind = resolved.str("kind")
        if (kind == "track") throw IllegalStateException("That SoundCloud link is a track, not a set")
        if (kind != null && kind != "playlist") throw IllegalStateException("That SoundCloud link is not a set")
        val id = resolved.str("id") ?: throw IllegalStateException("SoundCloud did not recognise that set")
        val declared = resolved["track_count"]?.jsonPrimitive?.intOrNull ?: 0
        val tracks = hydrate((resolved["tracks"] as? JsonArray).orEmpty(), token)
        SoundcloudPlaylist(
            id = id,
            name = resolved.str("title") ?: "SoundCloud set",
            artworkUrl = artwork(resolved.str("artwork_url")) ?: tracks.firstNotNullOfOrNull { it.artworkUrl },
            trackCount = maxOf(declared, tracks.size),
            permalink = resolved.str("permalink_url"),
            owner = (resolved["user"] as? JsonObject)?.str("username"),
            tracks = tracks,
            truncated = declared > tracks.size,
        )
    }

    /**
     * A set's rows made whole: rows SoundCloud sent in full are read as they are, and the bare ids
     * it sent for the rest are fetched ([tracksById]). Missing rows are left out of the answer, so
     * a set whose private or removed songs cannot be read says so through [SoundcloudPlaylist.truncated].
     */
    private suspend fun hydrate(rows: List<JsonElement>, token: String?): List<SoundcloudTrack> {
        val out = arrayOfNulls<SoundcloudTrack>(rows.size)
        val missing = ArrayList<Pair<Int, String>>()
        rows.forEachIndexed { index, element ->
            val item = element as? JsonObject ?: return@forEachIndexed
            val kind = item.str("kind")
            if (kind != null && kind != "track") return@forEachIndexed
            val id = item.str("id") ?: return@forEachIndexed
            if (item.str("title") == null) {
                missing += index to id
            } else {
                out[index] = row(item)
            }
        }
        if (missing.isNotEmpty()) {
            val found = try {
                tracksById(missing.map { it.second }, token)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
            for ((index, id) in missing) out[index] = found[id]
        }
        return out.filterNotNull()
    }

    /** Whole rows for a set's bare ids, in any order; what SoundCloud will not answer is left out. */
    private suspend fun tracksById(ids: List<String>, token: String?): Map<String, SoundcloudTrack> {
        val out = LinkedHashMap<String, SoundcloudTrack>()
        for (chunk in ids.chunked(TRACKS_BY_IDS_MAX)) {
            val path = "https://api-v2.soundcloud.com/tracks?ids=${chunk.joinToString(",")}"
            val answer = try {
                apiArray(path, token)
            } catch (e: SoundcloudUnauthorized) {
                if (token == null) throw e
                apiArray(path, null)
            }
            for (element in answer) row(element)?.let { out[it.id] = it }
        }
        return out
    }

    /**
     * Sets with the first song's cover standing in for a set that has none of its own: SoundCloud's
     * own cards do the same, and the listing rows only carry the songs' ids.
     */
    private suspend fun setsWithCovers(rows: List<JsonElement>): List<SoundcloudPlaylist> {
        val sets = rows.mapNotNull { it.asSetOrNull() }
        if (sets.none { it.artworkUrl == null }) return sets
        val firstIds = HashMap<String, String>()
        for (element in rows) {
            val setRow = element as? JsonObject ?: continue
            val setId = setRow.str("id") ?: continue
            val first = (setRow["tracks"] as? JsonArray).orEmpty().firstNotNullOfOrNull { track ->
                val item = track as? JsonObject ?: return@firstNotNullOfOrNull null
                val kind = item.str("kind")
                if (kind != null && kind != "track") null else item.str("id")
            } ?: continue
            firstIds[setId] = first
        }
        val needed = sets.filter { it.artworkUrl == null }.mapNotNull { firstIds[it.id] }.distinct()
        if (needed.isEmpty()) return sets
        val covers = try {
            tracksById(needed, token = null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
        return sets.map { set ->
            if (set.artworkUrl != null) {
                set
            } else {
                firstIds[set.id]?.let { covers[it]?.artworkUrl }?.let { set.copy(artworkUrl = it) } ?: set
            }
        }
    }

    /**
     * The sets of the signed-in account, in its own order. SoundCloud answers this with the
     * account's session, and now lists them under the account's own `/users/{id}/playlists`
     * (`/me/playlists` answers 404 to these tokens even when `/me` itself is known); the id comes
     * from `/me` once, and `/me/playlists` is the fallback for a server that still serves it.
     */
    suspend fun accountPlaylists(session: SoundcloudSession, limit: Int = 100): List<SoundcloudPlaylist> = withContext(Dispatchers.IO) {
        authenticated(session) { token -> accountPlaylistsWith(token, limit) }
    }

    /** Accounts/artists the signed-in SoundCloud user follows, paginated up to [limit]. */
    suspend fun accountFollowings(session: SoundcloudSession, limit: Int = 50): List<String> =
        accountFollowingUsers(session, limit = limit).map { it.name }

    /** Tracks related to [trackId] on SoundCloud, optionally authenticated with [session]. */
    suspend fun relatedTracks(
        trackId: String,
        limit: Int = 25,
        session: SoundcloudSession? = null,
    ): List<SoundcloudTrack> = withContext(Dispatchers.IO) {
        val cleanId = trackId.trim()
        if (cleanId.isEmpty() || limit <= 0) return@withContext emptyList()
        val url = "https://api-v2.soundcloud.com/tracks/${encode(cleanId)}/related?limit=${limit.coerceIn(1, 50)}&offset=0"
        val json = if (session == null) {
            api(url)
        } else {
            try {
                authenticated(session) { token -> api(url, token) }
            } catch (_: SoundcloudSessionExpired) {
                api(url)
            }
        }
        (json["collection"] as? JsonArray).orEmpty().filterNot { protectedOnly(it) }.mapNotNull { row(it) }
    }

    /** Tracks liked by the signed-in SoundCloud account. */
    suspend fun accountLikes(session: SoundcloudSession, limit: Int = 30): List<SoundcloudTrack> = withContext(Dispatchers.IO) {
        if (limit <= 0) return@withContext emptyList()
        authenticated(session) { token ->
            val userId = meUserIdOrNull(token)
            val base = if (userId != null) {
                "https://api-v2.soundcloud.com/users/$userId/track_likes"
            } else {
                "https://api-v2.soundcloud.com/me/track_likes"
            }
            val json = api("$base?limit=${limit.coerceIn(1, 50)}&offset=0&linked_partitioning=1", token)
            (json["collection"] as? JsonArray).orEmpty().mapNotNull { item ->
                val track = (item as? JsonObject)?.get("track") ?: return@mapNotNull null
                if (protectedOnly(track)) null else row(track)
            }
        }
    }

    /** Recent tracks from the signed-in SoundCloud user's stream (followed creators). */
    suspend fun accountStream(session: SoundcloudSession, limit: Int = 30): List<SoundcloudTrack> = withContext(Dispatchers.IO) {
        if (limit <= 0) return@withContext emptyList()
        authenticated(session) { token ->
            val json = api("https://api-v2.soundcloud.com/stream?limit=${limit.coerceIn(1, 50)}", token)
            (json["collection"] as? JsonArray).orEmpty().mapNotNull { item ->
                val track = (item as? JsonObject)?.get("track") ?: return@mapNotNull null
                if (protectedOnly(track)) null else row(track)
            }
        }
    }

    /** Signed-in SoundCloud user profile (`/me`). */
    suspend fun accountMe(session: SoundcloudSession): SoundcloudUser? = withContext(Dispatchers.IO) {
        authenticated(session) { token ->
            api("https://api-v2.soundcloud.com/me", token).asUserOrNull()
        }
    }

    /** SoundCloud public user profile (`/users/{userId}`). */
    suspend fun accountUser(session: SoundcloudSession, userId: String): SoundcloudUser? = withContext(Dispatchers.IO) {
        val cleanId = userId.trim()
        if (cleanId.isEmpty()) return@withContext null
        authenticated(session) { token ->
            api("https://api-v2.soundcloud.com/users/${encode(cleanId)}", token).asUserOrNull()
        }
    }

    /** Accounts followed by [userId] (or signed-in account when null), paginated up to [limit]. */
    suspend fun accountFollowingUsers(
        session: SoundcloudSession,
        userId: String? = null,
        limit: Int = 50,
    ): List<SoundcloudUser> = withContext(Dispatchers.IO) {
        authenticated(session) { token -> accountUsersWith(token, userId, "followings", limit) }
    }

    /** Followers of [userId] (or signed-in account when null), paginated up to [limit]. */
    suspend fun accountFollowers(
        session: SoundcloudSession,
        userId: String? = null,
        limit: Int = 50,
    ): List<SoundcloudUser> = withContext(Dispatchers.IO) {
        authenticated(session) { token -> accountUsersWith(token, userId, "followers", limit) }
    }

    private suspend fun meUserIdOrNull(token: String): String? = try {
        api("https://api-v2.soundcloud.com/me", token).str("id")
    } catch (e: SoundcloudUnauthorized) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun JsonObject.asUserOrNull(): SoundcloudUser? {
        val name = str("username")?.trim()?.takeIf { it.isNotEmpty() }
            ?: str("full_name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        val id = str("id")?.trim()?.takeIf { it.isNotEmpty() } ?: name
        return SoundcloudUser(
            id = id,
            name = name,
            avatarUrl = artwork(str("avatar_url")),
            followersCount = this["followers_count"]?.jsonPrimitive?.intOrNull,
            followingsCount = this["followings_count"]?.jsonPrimitive?.intOrNull,
        )
    }

    private suspend fun accountPlaylistsWith(token: String, limit: Int): List<SoundcloudPlaylist> {
        val userId = meUserIdOrNull(token)
        val base = if (userId != null) {
            "https://api-v2.soundcloud.com/users/$userId/playlists"
        } else {
            "https://api-v2.soundcloud.com/me/playlists"
        }
        val out = ArrayList<SoundcloudPlaylist>()
        val rows = ArrayList<JsonElement>()
        var path: String? = "$base?limit=${limit.coerceIn(1, 200)}&offset=0&linked_partitioning=1"
        while (path != null && out.size < limit) {
            val answer = api(withoutClientId(path), token)
            for (element in (answer["collection"] as? JsonArray).orEmpty()) {
                rows += element
                element.asSetOrNull()?.let(out::add)
            }
            path = answer["next_href"]?.jsonPrimitive?.contentOrNull
        }
        return setsWithCovers(rows).distinctBy { it.id }
    }

    private suspend fun accountUsersWith(token: String, targetUserId: String?, edge: String, limit: Int): List<SoundcloudUser> {
        val resolvedId = targetUserId?.trim()?.takeIf { it.isNotEmpty() } ?: meUserIdOrNull(token)
        val base = if (resolvedId != null) {
            "https://api-v2.soundcloud.com/users/$resolvedId/$edge"
        } else {
            "https://api-v2.soundcloud.com/me/$edge"
        }
        val out = LinkedHashMap<String, SoundcloudUser>()
        var path: String? = "$base?limit=${limit.coerceIn(1, 200)}&offset=0&linked_partitioning=1"
        while (path != null && out.size < limit) {
            val answer = api(withoutClientId(path), token)
            for (element in (answer["collection"] as? JsonArray).orEmpty()) {
                val user = (element as? JsonObject)?.asUserOrNull() ?: continue
                out.putIfAbsent(user.id, user)
                if (out.size >= limit) break
            }
            path = answer["next_href"]?.jsonPrimitive?.contentOrNull
        }
        return out.values.toList()
    }

    private val playlistWrites = Mutex()

    /** SoundCloud replaces the track-id array: preserve even unavailable/unresolved rows. */
    suspend fun addPlaylistTrack(playlistId: String, trackId: String, session: SoundcloudSession) = playlistWrites.withLock {
        require(playlistId.toLongOrNull() != null && trackId.toLongOrNull() != null)
        withContext(Dispatchers.IO) {
            authenticated(session) { token ->
                val (path, current) = ownedPlaylist(playlistId, token)
                val ids = completeTrackIds(current)
                if (trackId in ids) return@authenticated
                replacePlaylistTracks(path, playlistId, token, ids + trackId, "addition")
            }
        }
    }

    /** Removes every copy of [trackId] while preserving all other IDs (including unavailable rows). */
    suspend fun removePlaylistTrack(playlistId: String, trackId: String, session: SoundcloudSession) = playlistWrites.withLock {
        require(playlistId.toLongOrNull() != null && trackId.toLongOrNull() != null)
        withContext(Dispatchers.IO) {
            authenticated(session) { token ->
                val (path, current) = ownedPlaylist(playlistId, token)
                val ids = completeTrackIds(current)
                if (trackId !in ids) return@authenticated
                replacePlaylistTracks(path, playlistId, token, ids.filterNot { it == trackId }, "removal")
            }
        }
    }

    /** Renames an owned SoundCloud playlist. */
    suspend fun renamePlaylist(playlistId: String, name: String, session: SoundcloudSession) = playlistWrites.withLock {
        val clean = name.trim()
        require(playlistId.toLongOrNull() != null && clean.isNotEmpty())
        withContext(Dispatchers.IO) {
            authenticated(session) { token ->
                val (path, _) = ownedPlaylist(playlistId, token)
                val body = buildJsonObject { putJsonObject("playlist") { put("title", clean) } }
                val answer = sendPlaylistWrite("PUT", "$path?client_id=${clientId()}", token, body, "rename")
                check(answer.str("id") == playlistId && answer.str("title") == clean) {
                    "SoundCloud did not confirm the playlist rename"
                }
            }
        }
    }

    /** Creates a private SoundCloud playlist and returns its id and permalink URL. */
    suspend fun createPlaylist(name: String, session: SoundcloudSession): Pair<String, String> = playlistWrites.withLock {
        val clean = name.trim()
        require(clean.isNotEmpty())
        withContext(Dispatchers.IO) {
            authenticated(session) { token ->
                val body = buildJsonObject {
                    putJsonObject("playlist") {
                        put("title", clean)
                        put("sharing", "private")
                        put("tracks", JsonArray(emptyList()))
                    }
                }
                val answer = sendPlaylistWrite(
                    "POST",
                    "https://api-v2.soundcloud.com/playlists?client_id=${clientId()}",
                    token,
                    body,
                    "creation",
                )
                val id = answer.str("id")?.takeIf { it.isNotBlank() }
                    ?: throw IllegalStateException("SoundCloud did not return a playlist id")
                val url = answer.str("permalink_url")?.takeIf { it.isNotBlank() }
                    ?: "https://soundcloud.com/playlists/$id"
                id to url
            }
        }
    }

    private suspend fun ownedPlaylist(playlistId: String, token: String): Pair<String, JsonObject> {
        val path = "https://api-v2.soundcloud.com/playlists/$playlistId"
        val me = api("https://api-v2.soundcloud.com/me", token).str("id")
        val current = api(path, token)
        check(me != null && (current["user"] as? JsonObject)?.str("id") == me) {
            "Only the owner can edit this SoundCloud playlist"
        }
        return path to current
    }

    private fun completeTrackIds(current: JsonObject): List<String> {
        val rows = current["tracks"] as? JsonArray
            ?: throw IllegalStateException("SoundCloud did not send the complete playlist")
        val ids = rows.map { (it as? JsonObject)?.str("id") }
        check(ids.none { it?.toLongOrNull() == null } && current["track_count"]?.jsonPrimitive?.intOrNull == ids.size) {
            "SoundCloud sent an incomplete playlist; no changes were made"
        }
        return ids.map { it!! }
    }

    private suspend fun replacePlaylistTracks(path: String, playlistId: String, token: String, nextIds: List<String>, action: String) {
        val body = buildJsonObject {
            putJsonObject("playlist") {
                put("tracks", JsonArray(nextIds.map { id -> buildJsonObject { put("id", id.toLong()) } }))
            }
        }
        val answer = sendPlaylistWrite("PUT", "$path?client_id=${clientId()}", token, body, action)
        val written = (answer["tracks"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.str("id") }
        check(answer.str("id") == playlistId && written == nextIds) {
            "SoundCloud did not confirm the playlist $action"
        }
    }

    private fun sendPlaylistWrite(method: String, url: String, token: String, body: JsonObject, action: String): JsonObject {
        val requestBody = body.toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(url)
            .header("Authorization", "OAuth $token").header("User-Agent", USER_AGENT)
            .header("Origin", "https://soundcloud.com").header("Referer", "https://soundcloud.com/")
            .method(method, requestBody).build()
        return http.newBuilder().retryOnConnectionFailure(false).followRedirects(false).build()
            .newCall(request).execute().use { response ->
                check(response.isSuccessful) { "SoundCloud refused the playlist $action (${response.code})" }
                Json.parseToJsonElement(response.body.string()).jsonObject
            }
    }

    /** One track, ready to play at [quality]. */
    suspend fun resolve(trackId: String, quality: AudioQuality): ResolvedStream = withContext(Dispatchers.IO) {
        val token = session?.accessToken
        val track = api("https://api-v2.soundcloud.com/tracks/${encode(trackId)}", token = token)
        val duration = track["duration"]?.jsonPrimitive?.longOrNull ?: 0L
        val policy = track["policy"]?.jsonPrimitive?.contentOrNull
        if (policy == "BLOCK") {
            throw IllegalStateException("SoundCloud does not allow this track to be streamed")
        }
        val authorization = track["track_authorization"]?.jsonPrimitive?.contentOrNull
        val transcodings = (track["media"] as? JsonObject)?.get("transcodings")?.jsonArray
            ?: throw IllegalStateException("SoundCloud has no stream for this track")
        val chosen = pick(transcodings, quality)
            ?: throw IllegalStateException(unplayable(transcodings))
        val base = chosen["url"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("SoundCloud sent a stream without an address")
        val separator = if (base.contains('?')) '&' else '?'
        val url = buildString {
            append(base).append(separator).append("client_id=").append(clientId())
            if (!authorization.isNullOrBlank()) append("&track_authorization=").append(encode(authorization))
        }
        val authHeader = token?.takeIf { it.isNotBlank() }?.let { "OAuth $it" }
        val answer = get(url, accept = "application/json", authorization = authHeader)
        val streamUrl = runCatching {
            Json.parseToJsonElement(answer).jsonObject["url"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: throw IllegalStateException("SoundCloud did not answer with a stream address")
        val snipped = policy == "SNIP" || chosen["snipped"]?.jsonPrimitive?.booleanOrNull == true
        ResolvedStream(url = streamUrl, durationMs = duration, checkEarlyEnd = !snipped, preview = snipped)
    }

    // ── The API's client id ──

    private suspend fun clientId(force: Boolean = false): String {
        if (!force) {
            val cached = clientId
            if (cached != null && now() - clientIdAt < CLIENT_ID_TTL_MS) return cached
        }
        return clientIdMutex.withLock {
            val cached = clientId
            val fresh = cached != null && now() - clientIdAt < CLIENT_ID_TTL_MS
            if (!force && fresh) return@withLock cached!!
            val html = get(HOME, accept = "text/html")
            val id = CLIENT_ID.find(html)?.groupValues?.get(1)
                ?: scrapeClientIdFromBundles(html)
                ?: throw IllegalStateException("SoundCloud did not hand out a client id")
            clientId = id
            clientIdAt = now()
            id
        }
    }

    private suspend fun scrapeClientIdFromBundles(html: String): String? {
        val scripts = SCRIPT_SRC.findAll(html).map { it.groupValues[1] }.toList()
        for (src in scripts.asReversed().take(3)) {
            val js = runCatching { get(src, accept = "*/*") }.getOrNull() ?: continue
            BUNDLE_CLIENT_ID.find(js)?.groupValues?.get(1)?.let { return it }
        }
        return null
    }

    private suspend fun api(path: String, token: String? = null): JsonObject {
        val separator = if (path.contains('?')) '&' else '?'
        val url = "$path${separator}client_id=${clientId()}"
        val body = get(url, accept = "application/json", authorization = token?.takeIf { it.isNotBlank() }?.let { "OAuth $it" })
        val parsed = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
        if (parsed == null) {
            // A stale id answers 401/403; get() throws for those, so this is a malformed answer.
            throw IllegalStateException("SoundCloud sent an answer Valen could not read")
        }
        return parsed
    }

    /** Like [api], for the endpoints that answer with a bare array (`/tracks?ids=…`). */
    private suspend fun apiArray(path: String, token: String? = null): JsonArray {
        val separator = if (path.contains('?')) '&' else '?'
        val url = "$path${separator}client_id=${clientId()}"
        val body = get(url, accept = "application/json", authorization = token?.takeIf { it.isNotBlank() }?.let { "OAuth $it" })
        return runCatching { Json.parseToJsonElement(body).jsonArray }.getOrNull()
            ?: throw IllegalStateException("SoundCloud sent an answer Valen could not read")
    }

    private suspend fun get(url: String, accept: String, authorization: String? = null): String {
        var currentUrl = url
        var attempt = 0
        while (attempt < 2) {
            val request = Request.Builder()
                .url(currentUrl)
                .header("Accept", accept)
                .header("User-Agent", USER_AGENT)
                .apply { if (authorization != null) header("Authorization", authorization) }
                .build()
            var refreshId = false
            val bodyOrNull = http.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) return@use body
                val expired = response.code == 401 || response.code == 403
                if (expired && authorization != null) {
                    // A bad token is the session's, not the client id's: asking for a new id would
                    // only repeat the same refusal. The caller may renew the session and try again.
                    throw SoundcloudUnauthorized(response.code)
                }
                if (expired && attempt == 0) {
                    refreshId = true
                    return@use null
                }
                if (expired) throw IllegalStateException("SoundCloud refused the request (${response.code})")
                throw IllegalStateException("SoundCloud answered ${response.code}")
            }
            if (bodyOrNull != null) return bodyOrNull
            if (refreshId) {
                // Response is already closed before suspending to scrape a fresh client id.
                clientId(force = true)
                attempt++
                currentUrl = withClientId(currentUrl)
            }
        }
        throw IllegalStateException("SoundCloud refused the request (401)")
    }

    /** A request the account's session was refused: renewable when a refresh token is held. */
    internal class SoundcloudUnauthorized(code: Int) : Exception("SoundCloud refused the signed-in session ($code)")

    // ── The account's session ──

    /**
     * [session] made usable: a token still good is taken as it is, an expired one is renewed with
     * its refresh token, and a renewed session is preferred over a cookie the browser has not
     * caught up with yet. No refresh token and an expired access token is [SoundcloudSessionExpired].
     */
    private suspend fun usableSession(session: SoundcloudSession): SoundcloudSession {
        this.session?.let { held ->
            if (held.accessToken != session.accessToken && !expired(held.accessToken)) return held
        }
        if (!expired(session.accessToken)) {
            this.session = session
            return session
        }
        val refreshToken = session.refreshToken ?: this.session?.refreshToken
        if (refreshToken.isNullOrBlank()) throw SoundcloudSessionExpired()
        return refreshSession(refreshToken, session.accessToken)
    }

    /** [block] with a usable access token; a refused one is renewed once and tried again. */
    private suspend fun <T> authenticated(session: SoundcloudSession, block: suspend (String) -> T): T {
        val usable = usableSession(session)
        return try {
            block(usable.accessToken)
        } catch (e: SoundcloudUnauthorized) {
            val refreshToken = usable.refreshToken ?: session.refreshToken
            if (refreshToken.isNullOrBlank()) throw SoundcloudSessionExpired()
            val renewed = refreshSession(refreshToken, usable.accessToken)
            try {
                block(renewed.accessToken)
            } catch (_: SoundcloudUnauthorized) {
                throw SoundcloudSessionExpired()
            }
        }
    }

    /**
     * A new session from SoundCloud's token endpoint, kept and written back through [persist]. It is
     * asked for as the client [accessToken] was issued to: a phone signs in on m.soundcloud.com,
     * which is another client than the desktop site [clientId] is read from.
     */
    private suspend fun refreshSession(refreshToken: String, accessToken: String): SoundcloudSession {
        val request = Request.Builder()
            .url(REFRESH_URL)
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .header("Origin", "https://soundcloud.com")
            .header("Referer", "https://soundcloud.com/")
            .post(
                FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("refresh_token", refreshToken)
                    .add("client_id", tokenClientId(accessToken) ?: clientId())
                    .build(),
            )
            .build()
        val (code, body) = try {
            http.newCall(request).execute().use { response -> response.code to response.body?.string().orEmpty() }
        } catch (e: java.io.IOException) {
            throw SoundcloudSessionExpired("SoundCloud could not be reached to renew the session")
        }
        val json = if (code in 200..299) {
            runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
        } else {
            null
        }
        val access = json?.str("access_token") ?: throw SoundcloudSessionExpired()
        val renewed = SoundcloudSession(access, json.str("refresh_token") ?: refreshToken)
        session = renewed
        // Best effort: a browser that cannot be written to (or is not running) still has the token
        // for this run, and the next start reads whatever the cookie jar holds then.
        runCatching { persist?.invoke(renewed) }
        return renewed
    }

    /** An access token whose own `exp` has passed (a legacy opaque token never says it is expired). */
    private fun expired(token: String): Boolean {
        val expires = tokenExpiresAtMs(token) ?: return false
        return now() >= expires - EXPIRY_MARGIN_MS
    }

    private suspend fun withClientId(url: String): String =
        url.replace(CLIENT_ID_IN_URL, "$1client_id=${clientId()}")

    /** The progressive MP3 when there is one, the AAC 160 stream otherwise. */
    /** Why none of [transcodings] plays, in words. */
    private fun unplayable(transcodings: JsonArray): String {
        val kinds = transcodings.mapNotNull { protocolOf(it) }.distinct()
        return if (kinds.isNotEmpty() && kinds.all { it.contains("encrypted") }) {
            "SoundCloud only streams this track copy-protected, which Valen cannot play"
        } else {
            "SoundCloud has no playable stream for this track (it offers: ${kinds.joinToString().ifEmpty { "nothing" }})"
        }
    }

    private fun protocolOf(transcoding: JsonElement): String? =
        ((transcoding as? JsonObject)?.get("format") as? JsonObject)?.get("protocol")?.jsonPrimitive?.contentOrNull

    /**
     * A row whose streams are all copy-protected (newer label releases come as encrypted HLS only).
     * A row that lists no streams at all is not judged here: it is resolved when played.
     */
    internal fun protectedOnly(row: JsonElement): Boolean {
        val transcodings = ((row as? JsonObject)?.get("media") as? JsonObject)?.get("transcodings") as? JsonArray
        if (transcodings.isNullOrEmpty()) return false
        return transcodings.none { protocolOf(it) in PLAYABLE_PROTOCOLS }
    }

    private fun pick(transcodings: JsonArray, quality: AudioQuality): JsonObject? {
        val all = transcodings.mapNotNull { it as? JsonObject }
        fun protocol(t: JsonObject) = (t["format"] as? JsonObject)?.get("protocol")?.jsonPrimitive?.contentOrNull
        fun preset(t: JsonObject) = t["preset"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val progressive = all.filter { protocol(it) == "progressive" }
        val segmented = all.filter { protocol(it) == "hls" }
        return when (quality) {
            AudioQuality.STANDARD -> segmented.firstOrNull { preset(it).contains("96") }
                ?: progressive.firstOrNull() ?: segmented.firstOrNull()
            AudioQuality.HIGH -> segmented.firstOrNull { preset(it).contains("160") }
                ?: progressive.firstOrNull() ?: segmented.firstOrNull()
            AudioQuality.AUTO -> progressive.firstOrNull()
                ?: segmented.firstOrNull { preset(it).contains("160") } ?: segmented.firstOrNull()
        }
    }

    /** A SoundCloud row as the app's track; rows that are not tracks are skipped. */
    private fun row(element: kotlinx.serialization.json.JsonElement): SoundcloudTrack? {
        val object0 = element as? JsonObject ?: return null
        val id = object0["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val kind = object0["kind"]?.jsonPrimitive?.contentOrNull
        if (kind != null && kind != "track") return null
        val title = object0["title"]?.jsonPrimitive?.contentOrNull ?: return null
        val user = (object0["user"] as? JsonObject)?.get("username")?.jsonPrimitive?.contentOrNull
        val artwork = object0["artwork_url"]?.jsonPrimitive?.contentOrNull
        return SoundcloudTrack(
            id = id,
            title = title,
            artist = user ?: "SoundCloud",
            artworkUrl = artwork?.replace("-large.", "-t500x500."),
            durationMs = object0["duration"]?.jsonPrimitive?.longOrNull ?: 0L,
            permalink = object0["permalink_url"]?.jsonPrimitive?.contentOrNull,
        )
    }

    /** One set of an account listing or a search answer, without its songs: a row only needs the address and the name. */
    private fun JsonElement.asSetOrNull(): SoundcloudPlaylist? {
        val row = this as? JsonObject ?: return null
        val kind = row.str("kind")
        if (kind != null && kind != "playlist") return null
        val id = row.str("id") ?: return null
        return SoundcloudPlaylist(
            id = id,
            name = row.str("title") ?: "SoundCloud set",
            artworkUrl = artwork(row.str("artwork_url")),
            trackCount = row["track_count"]?.jsonPrimitive?.intOrNull ?: 0,
            permalink = row.str("permalink_url"),
            owner = (row["user"] as? JsonObject)?.str("username"),
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }

    /** A set's cover in a size a screen can use; the API gives an artwork listed at 100px. */
    private fun artwork(url: String?): String? = url?.replace("-large.", "-t500x500.")

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** A `next_href` already names the client id it was built with; our own is appended. */
    private fun withoutClientId(url: String): String =
        url.replace(CLIENT_ID_IN_URL, "$1").replace("?&", "?").replace("&&", "&").trimEnd('?', '&')

    companion object {
        const val HOME = "https://soundcloud.com/"
        private const val REFRESH_URL = "https://secure.soundcloud.com/oauth/token"
        private const val USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64; rv:128.0) Gecko/20100101 Firefox/128.0"
        private const val CLIENT_ID_TTL_MS = 45 * 60_000L

        /** How many ids one `/tracks?ids=` request takes. */
        private const val TRACKS_BY_IDS_MAX = 50

        /** A token this close to its `exp` is renewed before it is used, not after it is refused. */
        internal const val EXPIRY_MARGIN_MS = 60_000L
        private val CLIENT_ID_IN_URL = Regex("([?&])client_id=[^&]*")
        private val PLAYABLE_PROTOCOLS = setOf("progressive", "hls")

        /** The web app's own boot data: {"hydratable":"apiClient","data":{"id":"…","isExpiring":true}}. */
        internal val CLIENT_ID = Regex("\"hydratable\":\"apiClient\"\\s*,\\s*\"data\"\\s*:\\s*\\{[^}]*\"id\"\\s*:\\s*\"([A-Za-z0-9]{16,40})\"")
        private val SCRIPT_SRC = Regex("<script[^>]+src=\"(https://a-v2\\.sndcdn\\.com/assets/[^\"]+\\.js)\"")
        private val BUNDLE_CLIENT_ID = Regex("client_id\\s*:\\s*\"([A-Za-z0-9]{16,40})\"")

        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * When a JWT access token says it expires, in epoch milliseconds; null for a token that states no
 * time (SoundCloud's older opaque tokens never do). The signature is not checked here: the server
 * does that, this only says when to renew.
 */
internal fun tokenExpiresAtMs(token: String): Long? =
    tokenClaims(token)?.get("exp")?.jsonPrimitive?.longOrNull?.takeIf { it > 0 }?.times(1000)

/** The client a JWT access token was issued to, the only one its refresh token is good for. */
internal fun tokenClientId(token: String): String? =
    (tokenClaims(token)?.get("client_id") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun tokenClaims(token: String): JsonObject? {
    val parts = token.split('.')
    if (parts.size != 3) return null
    val payload = runCatching { java.util.Base64.getUrlDecoder().decode(parts[1]) }.getOrNull() ?: return null
    return runCatching { Json.parseToJsonElement(String(payload, Charsets.UTF_8)).jsonObject }.getOrNull()
}

private fun JsonArray?.orEmpty(): List<kotlinx.serialization.json.JsonElement> = this ?: emptyList()
