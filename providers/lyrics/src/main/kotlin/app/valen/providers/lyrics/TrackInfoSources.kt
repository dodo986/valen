/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.lyrics

import app.valen.core.Track
import app.valen.core.TrackInfo
import app.valen.core.TrackInfoCatalog
import app.valen.core.TrackInfoLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.LinkedHashMap
import java.util.Locale

/**
 * Aggregates keyless public track, album, and artist editorial facts from Genius,
 * Wikidata/Wikipedia, and Apple Music's public web catalog.
 */
class AggregatedTrackInfoCatalog(private val http: OkHttpClient) : TrackInfoCatalog {
    private val genius = GeniusInfoSource(http)
    private val wiki = WikipediaInfoSource(http)
    private val apple = AppleEditorialSource(http)
    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, TrackInfo>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TrackInfo>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    /** Drops cached editorial facts (used on low-memory trim). */
    fun clearCache() = synchronized(cacheLock) { cache.clear() }

    override suspend fun infoFor(track: Track): TrackInfo? = coroutineScope {
        val cacheKey = "${track.title.lowercase()}|${track.artist.lowercase()}"
        synchronized(cacheLock) { cache[cacheKey] }?.let { return@coroutineScope it }

        val gDef = async(Dispatchers.IO) { runCatching { genius.lookup(track.title, track.artist) }.getOrNull() }
        val wDef = async(Dispatchers.IO) { runCatching { wiki.lookup(track.title, track.artist) }.getOrNull() }
        val aDef = async(Dispatchers.IO) {
            track.album?.takeIf { it.isNotBlank() }?.let { album ->
                runCatching { apple.albumNote(album, track.artist) }.getOrNull()
            }
        }

        val g = gDef.await()
        val w = wDef.await()
        val a = aDef.await()
        if (g == null && w == null && a == null) return@coroutineScope null

        val links = buildList {
            g?.pageUrl?.takeIf { it.isNotBlank() }?.let { add(TrackInfoLink("Genius", it)) }
            w?.articleUrl?.takeIf { it.isNotBlank() }?.let { add(TrackInfoLink("Wikipedia", it)) }
            g?.spotifyId?.takeIf { it.isNotBlank() }?.let { add(TrackInfoLink("Spotify", "https://open.spotify.com/track/$it")) }
            g?.appleMusicId?.takeIf { it.isNotBlank() }?.let { add(TrackInfoLink("Apple Music", "https://music.apple.com/song/$it")) }
        }
        val info = TrackInfo(
            title = track.title,
            artist = track.artist,
            about = g?.about ?: w?.about,
            albumNote = a,
            releaseDate = g?.releaseDate ?: w?.releaseDate,
            label = w?.label,
            writers = (g?.writers.orEmpty() + w?.writers.orEmpty()).distinct(),
            producers = (g?.producers.orEmpty() + w?.producers.orEmpty()).distinct(),
            genres = (g?.genres.orEmpty() + w?.genres.orEmpty()).distinct(),
            links = links,
        )
        synchronized(cacheLock) { cache[cacheKey] = info }
        info
    }

    private companion object {
        const val MAX_CACHE_ENTRIES = 128
    }
}

private data class GeniusData(
    val about: String?,
    val releaseDate: String?,
    val writers: List<String>,
    val producers: List<String>,
    val genres: List<String>,
    val pageUrl: String,
    val spotifyId: String?,
    val appleMusicId: String?,
)

private class GeniusInfoSource(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun lookup(title: String, artist: String): GeniusData? {
        val leadArtist = artist.substringBefore(",").substringBefore("&").trim()
        val searchUrl = "https://genius.com/api/search/multi?per_page=5&q=${URLEncoder.encode("$leadArtist $title", "UTF-8")}"
        val search = getJson(searchUrl) ?: return null
        val hits = (search["response"] as? JsonObject)?.get("sections")?.let { it as? JsonArray }.orEmpty()
            .filter { (it as? JsonObject)?.str("type") == "song" }
            .flatMap { ((it as JsonObject)["hits"] as? JsonArray).orEmpty() }
            .mapNotNull { (it as? JsonObject)?.get("result") as? JsonObject }
        val best = hits.map { it to score(it, title, leadArtist) }.filter { it.second >= 60 }.maxByOrNull { it.second }?.first
            ?: return null
        val id = (best["id"] as? JsonPrimitive)?.longOrNull ?: return null
        val song = (getJson("https://genius.com/api/songs/$id?text_format=plain")?.get("response") as? JsonObject)
            ?.get("song") as? JsonObject ?: return null

        val about = (song["description"] as? JsonObject)?.str("plain")?.takeIf { it != "?" }
        fun names(key: String) = (song[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("name") }
        val media = (song["media"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        return GeniusData(
            about = about,
            releaseDate = song.str("release_date"),
            writers = names("writer_artists"),
            producers = names("producer_artists"),
            genres = (song["tags"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                .filter { (it["primary"] as? JsonPrimitive)?.booleanOrNull == true }
                .mapNotNull { it.str("name") },
            pageUrl = song.str("url").orEmpty(),
            spotifyId = song.str("spotify_uuid")
                ?: media.firstOrNull { it.str("provider") == "spotify" }?.str("url")?.substringAfterLast('/'),
            appleMusicId = song.str("apple_music_id"),
        )
    }

    private fun score(result: JsonObject, title: String, artist: String): Int {
        val artistName = (result["primary_artist"] as? JsonObject)?.str("name").orEmpty()
        if (artistName.startsWith("Genius ")) return 0
        val wanted = norm(title)
        val shown = result.str("title").orEmpty()
        val names = listOf(shown, shown.substringBefore("("), shown.substringAfter("(", "").substringBeforeLast(")"))
            .map(::norm).filter { it.isNotEmpty() }
        var s = when {
            names.any { it == wanted } -> 80
            names.any { it.contains(wanted) || wanted.contains(it) } -> 40
            else -> 0
        }
        val artists = listOf(artistName, artistName.substringBefore("("), result.str("artist_names").orEmpty()).map(::norm)
        val wa = norm(artist)
        if (wa.isNotEmpty() && artists.any { it.isNotEmpty() && (it == wa || it.contains(wa)) }) s += 40
        return s
    }

    private fun getJson(url: String): JsonObject? {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).header("Accept", "application/json").build()
        return http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            runCatching { json.parseToJsonElement(res.body.string()) as? JsonObject }.getOrNull()
        }
    }

    private fun norm(text: String) = text.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}

private data class WikiData(
    val about: String?,
    val articleUrl: String?,
    val genres: List<String>,
    val releaseDate: String?,
    val writers: List<String>,
    val producers: List<String>,
    val label: String?,
)

private class WikipediaInfoSource(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val songKinds = setOf("Q7366", "Q134556", "Q2188189", "Q105543609", "Q55850593")

    fun lookup(title: String, artist: String, language: String = Locale.getDefault().language): WikiData? {
        val leadArtist = artist.substringBefore(",").substringBefore("&").trim()
        val langs = listOfNotNull(
            language.lowercase(),
            "en",
            when {
                title.any { it in '぀'..'ヿ' } -> "ja"
                title.any { it in '가'..'힯' } -> "ko"
                title.any { it in '一'..'鿿' } -> "zh"
                else -> null
            },
        ).distinct()
        val id = findItem(title, leadArtist, langs) ?: return null
        val entity = (getJson("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=$id&props=claims|sitelinks&format=json")
            ?.get("entities") as? JsonObject)?.get(id) as? JsonObject ?: return null
        val claims = entity["claims"] as? JsonObject ?: JsonObject(emptyMap())
        val genreIds = ids(claims, "P136")
        val writerIds = (ids(claims, "P86") + ids(claims, "P676")).distinct()
        val producerIds = ids(claims, "P162")
        val labelIds = ids(claims, "P264")
        val labels = labelsOf((genreIds + writerIds + producerIds + labelIds).distinct(), langs)
        val sitelinks = entity["sitelinks"] as? JsonObject
        val (article, artLang) = langs.firstNotNullOfOrNull { l ->
            (sitelinks?.get("${l}wiki") as? JsonObject)?.str("title")?.let { it to l }
        } ?: (null to null)
        val about = article?.let { extract(it, artLang!!) }
        return WikiData(
            about = about,
            articleUrl = article?.let { "https://$artLang.wikipedia.org/wiki/${URLEncoder.encode(it.replace(' ', '_'), "UTF-8")}" },
            genres = genreIds.mapNotNull(labels::get),
            releaseDate = releaseOf(claims),
            writers = writerIds.mapNotNull(labels::get),
            producers = producerIds.mapNotNull(labels::get),
            label = labelIds.firstNotNullOfOrNull(labels::get),
        )
    }

    private fun findItem(title: String, artist: String, langs: List<String>): String? {
        val wa = norm(artist)
        if (wa.isEmpty()) return null
        val candidates = langs.flatMap { l ->
            val url = "https://www.wikidata.org/w/api.php?action=wbsearchentities&type=item&limit=10&format=json&language=$l&uselang=$l&search=${URLEncoder.encode(title, "UTF-8")}"
            (getJson(url)?.get("search") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        }.distinctBy { it.str("id") }
        candidates.firstOrNull { " ${norm(it.str("description").orEmpty())} ".contains(" $wa ") }?.str("id")?.let { return it }
        val unsure = candidates.mapNotNull { it.str("id") }.take(8).ifEmpty { return null }
        val entities = getJson("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=${unsure.joinToString("|")}&props=claims&format=json")
            ?.get("entities") as? JsonObject ?: return null
        val songLike = unsure.mapNotNull { id -> (entities[id] as? JsonObject)?.get("claims")?.let { it as? JsonObject }?.let { id to it } }
            .filter { (_, c) -> ids(c, "P31").any { it in songKinds } }
        val performers = labelsOf(songLike.flatMap { ids(it.second, "P175") }.distinct(), langs + "en")
        return songLike.firstOrNull { (_, c) -> ids(c, "P175").any { " ${norm(performers[it].orEmpty())} ".contains(" $wa ") } }?.first
    }

    private fun extract(title: String, lang: String): String? {
        val url = "https://$lang.wikipedia.org/w/api.php?action=query&prop=extracts&exintro=1&explaintext=1&redirects=1&format=json&titles=${URLEncoder.encode(title, "UTF-8")}"
        val pages = (getJson(url)?.get("query") as? JsonObject)?.get("pages") as? JsonObject ?: return null
        return pages.values.firstNotNullOfOrNull { (it as? JsonObject)?.str("extract") }?.replace(Regex("\n{3,}"), "\n\n")?.trim()
    }

    private fun labelsOf(ids: List<String>, langs: List<String>): Map<String, String> {
        if (ids.isEmpty()) return emptyMap()
        return ids.chunked(50).flatMap { chunk ->
            val entities = getJson("https://www.wikidata.org/w/api.php?action=wbgetentities&props=labels&format=json&languages=${langs.joinToString("|")}&ids=${chunk.joinToString("|")}")
                ?.get("entities") as? JsonObject ?: return@flatMap emptyList()
            entities.entries.mapNotNull { (id, entity) ->
                val lbls = (entity as? JsonObject)?.get("labels") as? JsonObject ?: return@mapNotNull null
                val l = langs.firstNotNullOfOrNull { (lbls[it] as? JsonObject)?.str("value") } ?: return@mapNotNull null
                id to l
            }
        }.toMap()
    }

    private fun releaseOf(claims: JsonObject): String? {
        val value = values(claims, "P577").mapNotNull { it as? JsonObject }.firstOrNull() ?: return null
        val time = value.str("time")?.removePrefix("+") ?: return null
        val precision = (value["precision"] as? JsonPrimitive)?.intOrNull ?: 9
        return when {
            precision >= 11 -> time.take(10)
            precision == 10 -> time.take(7)
            else -> time.take(4)
        }
    }

    private fun values(claims: JsonObject, prop: String): List<JsonElement> =
        (claims[prop] as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("mainsnak") as? JsonObject)?.let { ms -> (ms["datavalue"] as? JsonObject)?.get("value") } }

    private fun ids(claims: JsonObject, prop: String) = values(claims, prop).mapNotNull { (it as? JsonObject)?.str("id") }

    private fun getJson(url: String): JsonObject? {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).header("Accept", "application/json").build()
        return http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            runCatching { json.parseToJsonElement(res.body.string()) as? JsonObject }.getOrNull()
        }
    }

    private fun norm(text: String) = text.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}

private class AppleEditorialSource(private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    @Volatile private var cachedToken: String? = null
    private val tokenMutex = Mutex()

    suspend fun albumNote(albumTitle: String, artistName: String?): String? = withContext(Dispatchers.IO) {
        val token = getToken() ?: return@withContext null
        val query = if (artistName != null && !albumTitle.contains(artistName, true)) "$artistName $albumTitle" else albumTitle
        val url = "https://amp-api.music.apple.com/v1/catalog/us/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", query)
            .addQueryParameter("types", "albums")
            .addQueryParameter("limit", "5")
            .addQueryParameter("extend", "editorialNotes")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Origin", "https://music.apple.com")
            .header("Referer", "https://music.apple.com/")
            .build()
        http.newCall(req).execute().use { res ->
            if (res.code == 401) {
                cachedToken = null
                return@withContext null
            }
            if (!res.isSuccessful) return@withContext null
            val root = runCatching { json.parseToJsonElement(res.body.string()).jsonObject }.getOrNull() ?: return@withContext null
            val data = root["results"]?.jsonObject?.get("albums")?.jsonObject?.get("data")?.jsonArray ?: return@withContext null
            val best = data.mapNotNull { item ->
                val attrs = item.jsonObject["attributes"]?.jsonObject ?: return@mapNotNull null
                val ra = attrs["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val rn = attrs["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                var score = 0
                if (artistName != null) {
                    if (ra.equals(artistName, true)) score += 10
                    else if (ra.contains(artistName, true) || artistName.contains(ra, true)) score += 5
                }
                if (rn.equals(albumTitle, true)) score += 10
                else if (rn.contains(albumTitle, true) || albumTitle.contains(rn, true)) score += 5
                score to attrs
            }.filter { it.first >= 10 }.maxByOrNull { it.first }?.second ?: return@withContext null
            val notes = best["editorialNotes"]?.jsonObject ?: return@withContext null
            val raw = notes["standard"]?.jsonPrimitive?.contentOrNull ?: notes["short"]?.jsonPrimitive?.contentOrNull ?: return@withContext null
            raw.replace(Regex("<[^>]*>"), "").trim().takeIf { it.isNotEmpty() }
        }
    }

    private suspend fun getToken(): String? = tokenMutex.withLock {
        cachedToken?.let { return it }
        val homeReq = Request.Builder().url("https://music.apple.com/us/browse").header("User-Agent", USER_AGENT).build()
        val html = http.newCall(homeReq).execute().use { if (it.isSuccessful) it.body.string() else return null }
        val jsPath = Regex("""/assets/index[^"']+\.js""").find(html)?.value ?: return null
        val jsReq = Request.Builder().url("https://music.apple.com$jsPath").header("User-Agent", USER_AGENT).build()
        val js = http.newCall(jsReq).execute().use { if (it.isSuccessful) it.body.string() else return null }
        val jwt = Regex("""eyJhbGciOiJFUzI1NiIsInR5cCI6IkpXVCIsImtpZCI6[^"']+""").find(js)?.value ?: return null
        cachedToken = jwt
        jwt
    }
}
