/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.native

import app.myspoti.api.Image
import app.myspoti.api.Track as CatalogTrack
import app.myspoti.ytmusic.InnerTube
import app.myspoti.ytmusic.Ytm
import app.myspoti.ytmusic.YtmParse
import app.valen.core.PlaylistCatalog
import app.valen.core.PlaylistLink
import app.valen.core.PlaylistRef
import app.valen.core.ProviderId
import app.valen.core.ReadPlaylist
import app.valen.core.SocialAccountKind
import app.valen.core.SocialPerson
import app.valen.core.Taste
import app.valen.core.Track
import app.valen.core.largestArtworkUrl
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The largest picture, upgraded when YouTube serves a small size token in the address. */
internal fun List<Image>.largestYoutubeArtwork(): String? {
    val picked = fold<Image, Image?>(null) { best, img ->
        if (best == null || (img.width ?: 0) >= (best.width ?: 0)) img else best
    } ?: return null
    val url = picked.url
    val host = url.substringAfter("://", "").substringBefore('/').substringBefore('?').lowercase()
    if (host.endsWith("ytimg.com") && "/vi/" in url && (picked.width ?: 0) in 1 until 300) {
        val path = url.substringBefore('?')
        if (path.endsWith("/default.jpg")) return path.removeSuffix("/default.jpg") + "/hqdefault.jpg"
        if ("?sqp=" in url) return path
    }
    return largestArtworkUrl(url)
}

/** One of the web app's songs as Valen's track, with the YouTube Music cover as its artwork. */
internal fun CatalogTrack.toValenTrack(): Track? {
    val videoId = uri.substringAfterLast(':').takeIf { Ytm.isVideoId(it) } ?: return null
    val artwork = (album?.images?.takeIf { it.isNotEmpty() } ?: images).largestYoutubeArtwork()
        ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
    return Track(
        provider = ProviderId.YOUTUBE_MUSIC,
        id = videoId,
        title = name,
        artist = artists.joinToString(", ") { it.name }.ifBlank { "YouTube Music" },
        album = album?.name?.takeIf { it.isNotBlank() },
        artworkUrl = artwork,
        durationMs = durationMs,
        explicit = explicit,
        uri = "${Ytm.PROVIDER}:track:$videoId",
    )
}

/**
 * YouTube Music playlists, read through the web app's own API.
 *
 * A pasted playlist is public data and is read signed out ([api]); the account's own lists exist
 * only on its session ([account], the same client with the page's cookies). Nothing here opens a
 * browser: a signed-out machine reads any shared playlist, and the account lists say what is
 * missing instead of starting Chrome.
 */
class YtmusicPlaylistCatalog(
    private val api: InnerTube,
    private val account: InnerTube? = null,
) : PlaylistCatalog {

    override val provider: ProviderId = ProviderId.YOUTUBE_MUSIC

    override suspend fun playlists(): List<PlaylistRef> {
        val session = account
            ?: throw IllegalStateException("Sign in to YouTube Music to see your playlists")
        // The library answers one page of cards at a time; keep reading until a page adds nothing.
        val found = LinkedHashMap<String, PlaylistRef>()
        var answer: JsonElement = session.browse(LIKED_PLAYLISTS)
        var pages = 0
        while (true) {
            YtmParse.cards(answer).filterIsInstance<YtmParse.Item.PlaylistItem>()
                .mapNotNull { it.playlist.toRef() }
                .forEach { found.putIfAbsent(it.key, it) }
            val token = YtmParse.continuation(answer) ?: break
            if (++pages >= MAX_LIST_PAGES) break
            answer = session.browseMore(token)
        }
        return found.values.toList()
    }

    /** Artists subscribed/followed on the signed-in YouTube Music account; empty if signed out. */
    suspend fun followedArtists(): List<String> = followedAccounts().map { it.name }

    /**
     * Subscribed and library artists on the signed-in YouTube Music account, scanning rows, cards,
     * grids (`gridRenderer`), and sections (`itemSectionRenderer`) across both corpus endpoints.
     */
    suspend fun followedAccounts(): List<SocialPerson> {
        val session = account ?: return emptyList()
        val seen = LinkedHashMap<String, SocialPerson>()
        suspend fun readEndpoint(endpoint: String, maxPages: Int, params: String? = null) {
            var answer: JsonElement = session.browse(endpoint, params)
            var pages = 0
            while (seen.size < MAX_FOLLOWED_ARTISTS) {
                val items = YtmParse.rows(answer) + YtmParse.cards(answer)
                for (item in items) {
                    if (item !is YtmParse.Item.ArtistItem) continue
                    val name = item.artist.name.trim()
                    if (name.isEmpty()) continue
                    val id = item.artist.uri.substringAfterLast(':').removePrefix("MPLA").ifBlank { name }
                    seen.putIfAbsent(
                        Taste.artistKey(name),
                        SocialPerson(
                            provider = provider,
                            id = id,
                            name = name,
                            imageUrl = item.artist.images.largestYoutubeArtwork(),
                            kind = SocialAccountKind.ARTIST,
                            uri = item.artist.uri,
                        ),
                    )
                }
                for (person in deepFollowedArtists(answer)) {
                    seen.putIfAbsent(Taste.artistKey(person.name), person)
                }
                if (seen.size >= MAX_FOLLOWED_ARTISTS) break
                val token = YtmParse.continuation(answer) ?: break
                if (++pages >= maxPages) break
                answer = session.browseMore(token)
            }
        }
        suspend fun tryEndpoint(endpoint: String, maxPages: Int, params: String? = null) {
            try {
                readEndpoint(endpoint, maxPages, params)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("valen: ytmusic followedAccounts($endpoint) failed: ${e.message}")
            }
        }

        tryEndpoint(SUBSCRIBED_ARTISTS, MAX_FOLLOWED_PAGES)
        if (seen.size < MAX_FOLLOWED_ARTISTS) {
            tryEndpoint(CORPUS_TRACK_ARTISTS, MAX_TRACK_ARTIST_PAGES)
        }
        if (seen.isEmpty()) {
            tryEndpoint(SUBSCRIPTIONS, MAX_FOLLOWED_PAGES)
        }
        if (seen.isEmpty()) {
            val discovered = runCatching { discoverArtistChips(session.browse(LIBRARY_LANDING)) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrDefault(emptyList())
            for ((chipBrowseId, chipParams) in discovered) {
                if (seen.size >= MAX_FOLLOWED_ARTISTS) break
                tryEndpoint(chipBrowseId, MAX_FOLLOWED_PAGES, chipParams)
            }
        }
        return seen.values.take(MAX_FOLLOWED_ARTISTS)
    }

    override suspend fun addTrack(link: PlaylistLink, track: Track) {
        require(link.provider == provider && track.provider == provider)
        val session = account ?: throw IllegalStateException("Sign in to YouTube Music to add songs")
        val id = link.playlistId ?: throw IllegalArgumentException("This YouTube Music playlist has no id")
        session.addPlaylistTrack(id, track.id)
    }

    override suspend fun removeTrack(link: PlaylistLink, track: Track) {
        require(link.provider == provider && track.provider == provider)
        val session = account ?: throw IllegalStateException("Sign in to YouTube Music to remove songs")
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("This YouTube Music playlist has no id")
        val matching = withContext(Dispatchers.Default) {
            fetchPlaylist(session, id).tracks.filter { it.uri.substringAfterLast(':') == track.id }
        }
        if (matching.isEmpty()) return
        val setIds = matching.map { it.uid?.takeIf(String::isNotBlank) }
        check(setIds.none { it == null }) {
            "YouTube Music did not provide an item id to remove this song; check playlist edit permission"
        }
        for (setId in setIds) {
            session.removePlaylistTrack(id, track.id, setId!!)
        }
    }

    override suspend fun renamePlaylist(link: PlaylistLink, name: String) {
        require(link.provider == provider && name.isNotBlank())
        val session = account ?: throw IllegalStateException("Sign in to YouTube Music to rename playlists")
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("This YouTube Music playlist has no id")
        session.renamePlaylist(id, name.trim())
    }

    override suspend fun setCover(link: PlaylistLink, jpeg: ByteArray?) {
        require(link.provider == provider)
        val session = account ?: throw IllegalStateException("Sign in to YouTube Music to change playlist covers")
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("This YouTube Music playlist has no id")
        session.setPlaylistCover(id, jpeg)
    }

    override suspend fun createPlaylist(name: String): PlaylistLink {
        require(name.isNotBlank())
        val session = account ?: throw IllegalStateException("Sign in to YouTube Music to create playlists")
        val id = session.createPlaylist(name.trim())
        return PlaylistLink(provider, id, "https://music.youtube.com/playlist?list=$id")
    }

    override suspend fun read(link: PlaylistLink): ReadPlaylist = withContext(Dispatchers.Default) {
        val id = link.playlistId?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("That link does not name a YouTube Music playlist")
        // The account's client reads a private list the account owns; signed out it is the same
        // (cookie-less) read a shared playlist needs.
        val fetched = fetchPlaylist(account ?: api, id)
        val name = fetched.header?.title?.takeIf { it.isNotBlank() } ?: "YouTube Music playlist"
        val mapped = fetched.tracks.mapNotNull { it.toValenTrack() }
        ReadPlaylist(
            name = name,
            tracks = mapped,
            artworkUrl = fetched.header?.images?.largestYoutubeArtwork(),
            note = if (fetched.truncated) "Only the first ${mapped.size} songs of this playlist were read" else null,
            link = PlaylistLink(provider, id, "https://music.youtube.com/playlist?list=$id"),
            blocked = fetched.blocked,
        )
    }

    private data class FetchedPlaylist(
        val header: YtmParse.Header?,
        val tracks: List<CatalogTrack>,
        val blocked: Set<String>,
        val truncated: Boolean,
    )

    private suspend fun fetchPlaylist(session: InnerTube, id: String): FetchedPlaylist {
        var answer: JsonElement = session.browse("VL$id")
        val header = YtmParse.header(answer)
        val tracks = ArrayList<CatalogTrack>()
        val blocked = LinkedHashSet<String>()
        var pages = 0
        var truncated = false
        var continuation = false
        var targetId: String? = null
        val seenTokens = HashSet<String>()
        while (true) {
            val shelves = playlistShelves(answer, continuation, targetId)
            if (shelves.isEmpty()) {
                throw IllegalStateException("YouTube Music returned an unreadable playlist page; try importing it again")
            }
            targetId = targetId ?: shelves.firstNotNullOfOrNull { it["targetId"]?.jsonPrimitive?.contentOrNull }
            for (item in playlistRows(shelves).filterIsInstance<YtmParse.Item.Song>()) {
                tracks += item.track
                if (!item.track.playable) {
                    item.track.toValenTrack()?.let { blocked += it.key }
                }
            }
            val token = playlistContinuation(answer, shelves) ?: break
            if (!seenTokens.add(token)) {
                throw IllegalStateException("YouTube Music repeated a playlist page; try importing it again")
            }
            if (++pages >= MAX_SONG_PAGES) {
                truncated = true
                break
            }
            answer = session.browseMore(token)
            continuation = true
        }
        return FetchedPlaylist(header, tracks, blocked, truncated)
    }

    private fun playlistContinuation(answer: JsonElement, shelves: List<JsonObject>): String? {
        shelves.firstNotNullOfOrNull(YtmParse::continuation)?.let { return it }
        // An owned playlist's enclosing section continues into suggestions/related playlists,
        // even when all its songs have been read. It is not the next page of the song shelf.
        // Only the legacy continuation format (one unwrapped musicShelfRenderer) keeps the
        // songs' token on its parent section. Retain that narrowly scoped compatibility path.
        return YtmParse.deep(answer, "sectionListContinuation").firstNotNullOfOrNull { section ->
            val onlyItem = (section["contents"] as? JsonArray)?.singleOrNull() as? JsonObject
            val legacyShelf = onlyItem?.get("musicShelfRenderer") as? JsonObject
            if (legacyShelf != null && shelves.singleOrNull() === legacyShelf) {
                section["continuations"]?.let(YtmParse::continuation)
            } else null
        }
    }

    /**
     * The playlist's own shelf only: a playlist page also carries a "recommended" shelf of songs,
     * and those are not part of the list even though the generic row reader would return them.
     */
    private fun playlistShelves(answer: JsonElement, continuation: Boolean, targetId: String?): List<JsonObject> {
        val shelves = YtmParse.deep(answer, "musicPlaylistShelfRenderer") +
            YtmParse.deep(answer, "musicPlaylistShelfContinuation")
        if (shelves.isNotEmpty() || !continuation) return shelves

        // Newer account responses append rows directly rather than returning a playlist shelf.
        // Keep these fallbacks on continuation responses so an initial recommendations shelf
        // can never be mistaken for the playlist itself.
        val appended = YtmParse.deep(answer, "appendContinuationItemsAction").filter { action ->
            val target = action["targetId"]?.jsonPrimitive?.contentOrNull
            action["continuationItems"] is JsonArray && (targetId == null || target == null || target == targetId)
        }
        if (targetId == null && appended.size > 1 &&
            appended.map { it["targetId"]?.jsonPrimitive?.contentOrNull }.toSet().let { it.size > 1 || null in it }
        ) {
            throw IllegalStateException("YouTube Music returned ambiguous playlist pages; try importing it again")
        }
        if (appended.isNotEmpty()) return appended
        val legacy = YtmParse.deep(answer, "musicShelfContinuation")
        if (legacy.isNotEmpty()) return legacy
        return YtmParse.deep(answer, "sectionListContinuation").flatMap {
            YtmParse.deep(it, "musicShelfRenderer")
        }
    }

    private fun playlistRows(shelves: List<JsonObject>): List<YtmParse.Item> =
        shelves.flatMap { shelf ->
            YtmParse.deep(shelf, "musicResponsiveListItemRenderer").mapNotNull { YtmParse.row(it) }
        }

    private fun app.myspoti.api.Playlist.toRef(): PlaylistRef? {
        val id = uri.removePrefix("${Ytm.PROVIDER}:playlist:").takeIf { it.isNotBlank() && it != uri } ?: return null
        return PlaylistRef(
            name = name,
            trackCount = trackCount,
            artworkUrl = images.largestYoutubeArtwork(),
            owner = owner,
            link = PlaylistLink(provider, id, "https://music.youtube.com/playlist?list=$id"),
        )
    }

    private fun discoverArtistChips(answer: JsonElement): List<Pair<String, String?>> {
        val skipped = setOf(LIKED_PLAYLISTS, SUBSCRIBED_ARTISTS, CORPUS_TRACK_ARTISTS, SUBSCRIPTIONS)
        val found = LinkedHashMap<String, String?>()
        for (chip in YtmParse.deep(answer, "chipCloudChipRenderer")) {
            val browse = ((chip["navigationEndpoint"] as? JsonObject)?.get("browseEndpoint") as? JsonObject)
                ?: continue
            val browseId = browse["browseId"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: continue
            if (browseId in skipped) continue
            val label = YtmParse.text(chip["text"] as? JsonObject)?.lowercase().orEmpty()
            val idLower = browseId.lowercase()
            if ("artist" in idLower || "subscri" in idLower || "artist" in label || "subscri" in label) {
                val params = browse["params"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                found.putIfAbsent(browseId, params)
            }
        }
        return found.entries.map { it.key to it.value }
    }

    private fun deepFollowedArtists(answer: JsonElement): List<SocialPerson> {
        fun parseBrowse(browse: JsonObject?): Pair<String, String?>? {
            browse ?: return null
            val browseId = browse["browseId"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: return null
            val pageType = ((browse["browseEndpointContextSupportedConfigs"] as? JsonObject)
                ?.get("browseEndpointContextMusicConfig") as? JsonObject)
                ?.get("pageType")?.jsonPrimitive?.contentOrNull
            return browseId to pageType
        }

        fun browseEndpointOf(obj: JsonObject?): Pair<String, String?>? {
            if (obj == null) return null
            val direct = (obj["navigationEndpoint"] as? JsonObject)?.get("browseEndpoint") as? JsonObject
            parseBrowse(direct)?.let { return it }
            val onTap = ((obj["onTap"] as? JsonObject)?.get("innertubeCommand") as? JsonObject)
                ?.get("browseEndpoint") as? JsonObject
            return parseBrowse(onTap)
        }

        fun isArtistEndpoint(browseId: String, pageType: String?): Boolean =
            pageType in ARTIST_PAGE_TYPES || browseId.startsWith("UC") || browseId.startsWith("MPLAUC")

        fun menuBrowseEndpointOf(obj: JsonObject?): Pair<String, String?>? {
            val items = ((obj?.get("menu") as? JsonObject)?.get("menuRenderer") as? JsonObject)
                ?.get("items") as? JsonArray ?: return null
            for (item in items) {
                val nav = (item as? JsonObject)?.get("menuNavigationItemRenderer") as? JsonObject ?: continue
                val parsed = browseEndpointOf(nav) ?: continue
                if (isArtistEndpoint(parsed.first, parsed.second)) return parsed
            }
            return null
        }

        fun runBrowseEndpoint(textObj: JsonObject?): Pair<String, String?>? {
            val runs = textObj?.get("runs") as? JsonArray ?: return null
            for (run in runs) {
                val found = browseEndpointOf(run as? JsonObject)
                if (found != null) return found
            }
            return null
        }

        fun toPerson(browseId: String, name: String, thumbContainer: JsonObject?): SocialPerson {
            val id = browseId.removePrefix("MPLA").ifBlank { browseId }
            val imageUrl = YtmParse.images(thumbContainer).largestYoutubeArtwork()
            return SocialPerson(
                provider = provider,
                id = id,
                name = name,
                imageUrl = imageUrl,
                kind = SocialAccountKind.ARTIST,
                uri = "${Ytm.PROVIDER}:artist:$id",
            )
        }

        val rows = YtmParse.deep(answer, "musicResponsiveListItemRenderer").mapNotNull { row ->
            val firstCol = (row["flexColumns"] as? JsonArray)?.firstOrNull() as? JsonObject
            val textObj = (firstCol?.get("musicResponsiveListItemFlexColumnRenderer") as? JsonObject)
                ?.get("text") as? JsonObject
            val name = YtmParse.text(textObj)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val (browseId, pageType) = browseEndpointOf(row)
                ?: runBrowseEndpoint(textObj)
                ?: menuBrowseEndpointOf(row)
                ?: return@mapNotNull null
            if (!isArtistEndpoint(browseId, pageType)) return@mapNotNull null
            toPerson(browseId, name, row["thumbnail"] as? JsonObject)
        }

        val cards = YtmParse.deep(answer, "musicTwoRowItemRenderer").mapNotNull { card ->
            val titleObj = card["title"] as? JsonObject
            val name = YtmParse.text(titleObj)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val (browseId, pageType) = browseEndpointOf(card)
                ?: runBrowseEndpoint(titleObj)
                ?: menuBrowseEndpointOf(card)
                ?: return@mapNotNull null
            if (!isArtistEndpoint(browseId, pageType)) return@mapNotNull null
            val thumb = (card["thumbnailRenderer"] ?: card["thumbnail"]) as? JsonObject
            toPerson(browseId, name, thumb)
        }
        return rows + cards
    }

    private companion object {
        /** The account library's playlists, as InnerTune and Metrolist read them. */
        const val LIKED_PLAYLISTS = "FEmusic_liked_playlists"

        /** A playlist's rows come ~100 a page; this reads up to 4,000 songs. */
        const val MAX_SONG_PAGES = 40

        /** The library's own list of playlists; a few pages cover a very large account. */
        const val MAX_LIST_PAGES = 10

        /** Subscribed artists on the account's library; fallback/merge reads corpus track artists and landing chips. */
        const val SUBSCRIBED_ARTISTS = "FEmusic_library_corpus_artists"
        const val CORPUS_TRACK_ARTISTS = "FEmusic_library_corpus_track_artists"
        const val SUBSCRIPTIONS = "FEmusic_library_subscriptions"
        const val LIBRARY_LANDING = "FEmusic_library_landing"
        val ARTIST_PAGE_TYPES = setOf(
            "MUSIC_PAGE_TYPE_ARTIST",
            "MUSIC_PAGE_TYPE_USER_CHANNEL",
            "MUSIC_PAGE_TYPE_LIBRARY_ARTIST",
            "MUSIC_PAGE_TYPE_PRIVATELY_OWNED_ARTIST",
        )
        const val MAX_FOLLOWED_ARTISTS = 50
        const val MAX_FOLLOWED_PAGES = 3
        const val MAX_TRACK_ARTIST_PAGES = 2
    }
}
