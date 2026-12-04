/* SPDX-License-Identifier: GPL-3.0-only
 *
 * The request shape (the WEB_REMIX client, the X-Origin and auth headers) follows InnerTune
 * (https://github.com/z-huang/InnerTune, GPL-3.0, innertube/.../InnerTube.kt). No API key is sent.
 */
package app.myspoti.ytmusic

import app.myspoti.api.account.SignedOut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * The web app's own API (`music.youtube.com/youtubei/v1/…`) on the user's session: the cookies of
 * their sign-in ([cookies], read from the host's browser when asked) and the auth header made from
 * them; without a session cookie the same reads are made signed out (no auth header at all).
 * Reads browse/search/watch-next data and sends explicitly requested playlist additions; it
 * does not resolve streams. [clientVersion] is the web app's own, read from the page when it is up.
 */
class InnerTube(
    private val http: OkHttpClient,
    private val cookies: suspend () -> String?,
    private val clientVersion: () -> String = { DEFAULT_CLIENT_VERSION },
    private val language: () -> String = { "en" },
    private val country: () -> String = { "US" },
    private val userAgent: String = DESKTOP_USER_AGENT,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private fun context() = buildJsonObject {
        putJsonObject("context") {
            putJsonObject("client") {
                put("clientName", "WEB_REMIX")
                put("clientVersion", clientVersion())
                put("hl", language())
                put("gl", country())
            }
        }
    }

    suspend fun browse(browseId: String, params: String? = null): JsonObject = post("browse", body {
        put("browseId", browseId)
        if (!params.isNullOrBlank()) put("params", params)
    })

    /** The next page of a list, by the token its previous page gave. */
    suspend fun browseMore(token: String): JsonObject = post("browse", body { put("continuation", token) }, mapOf("ctoken" to token, "continuation" to token, "type" to "next"))

    suspend fun search(query: String): JsonObject = post("search", body { put("query", query) })

    /** The watch-next list of a song: its own row first (title, artists, album, length). */
    suspend fun next(videoId: String): JsonObject = post("next", body { put("videoId", videoId); put("isAudioOnly", true) })

    /** The web app's append operation; a missing/failed status must never look like success. */
    suspend fun addPlaylistTrack(playlistId: String, videoId: String) {
        require(playlistId.isNotBlank() && Ytm.isVideoId(videoId))
        editPlaylist(
            playlistId = playlistId,
            action = buildJsonObject {
                put("action", "ACTION_ADD_VIDEO")
                put("addedVideoId", videoId)
            },
            failureMessage = "YouTube Music did not confirm the addition; check playlist edit permission",
        )
    }

    /** Removes one playlist item identified by both [videoId] and its playlist entry [setVideoId]. */
    suspend fun removePlaylistTrack(playlistId: String, videoId: String, setVideoId: String) {
        require(playlistId.isNotBlank() && Ytm.isVideoId(videoId) && setVideoId.isNotBlank())
        editPlaylist(
            playlistId = playlistId,
            action = buildJsonObject {
                put("action", "ACTION_REMOVE_VIDEO")
                put("removedVideoId", videoId)
                put("setVideoId", setVideoId)
            },
            failureMessage = "YouTube Music did not confirm the removal; check playlist edit permission",
        )
    }

    /** Renames a playlist in the signed-in account. */
    suspend fun renamePlaylist(playlistId: String, name: String) {
        require(playlistId.isNotBlank() && name.isNotBlank())
        editPlaylist(
            playlistId = playlistId,
            action = buildJsonObject {
                put("action", "ACTION_SET_PLAYLIST_NAME")
                put("playlistName", name)
            },
            failureMessage = "YouTube Music did not confirm the rename; check playlist edit permission",
        )
    }

    /** Creates a private playlist in the signed-in account and returns its playlist id. */
    suspend fun createPlaylist(name: String): String {
        require(name.isNotBlank())
        val answer = post("playlist/create", body {
            put("title", name)
            put("privacyStatus", "PRIVATE")
        }, authenticatedWrite = true)
        return answer["playlistId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("YouTube Music did not return a playlist id")
    }

    private suspend fun editPlaylist(playlistId: String, action: JsonObject, failureMessage: String) {
        val answer = post("browse/edit_playlist", body {
            put("playlistId", playlistId.removePrefix("VL"))
            put("actions", JsonArray(listOf(action)))
        }, authenticatedWrite = true)
        check(answer["status"]?.jsonPrimitive?.contentOrNull == "STATUS_SUCCEEDED") { failureMessage }
    }

    private inline fun body(fill: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject {
        val base = context()
        return buildJsonObject { base.forEach { (k, v) -> put(k, v) }; fill() }
    }

    private suspend fun post(endpoint: String, body: JsonObject, query: Map<String, String> = emptyMap(), authenticatedWrite: Boolean = false): JsonObject {
        val cookie = cookies()
        val sapisid = Ytm.sapisid(cookie)
        if (authenticatedWrite && sapisid == null) throw SignedOut(Ytm.PROVIDER)
        // Valen searches and plays signed out: without an account cookie the web app's own API still
        // answers its read requests (same client, no Cookie and no auth header). With one, nothing
        // changes from the account provider's requests.
        val request = Request.Builder()
            .url("${Ytm.ORIGIN}/youtubei/v1/$endpoint".toHttpUrl().newBuilder().addQueryParameter("prettyPrint", "false")
                .apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build())
            .post(body.toString().toRequestBody(JSON))
            .header("User-Agent", userAgent)
            .header("Origin", Ytm.ORIGIN)
            .header("X-Origin", Ytm.ORIGIN)
            .header("Referer", Ytm.HOME_URL)
            .header("X-Goog-AuthUser", "0")
            .header("X-YouTube-Client-Name", CLIENT_NAME_NUMBER)
            .header("X-YouTube-Client-Version", clientVersion())
            .apply {
                if (sapisid != null && !cookie.isNullOrBlank()) {
                    header("Cookie", cookie)
                    header("Authorization", Ytm.authorization(sapisid, nowSeconds()))
                }
            }
            .build()
        return withContext(Dispatchers.IO) {
            // Never replay a mutation after a connection failure with an unknown outcome.
            val client = if (authenticatedWrite) http.newBuilder().retryOnConnectionFailure(false).followRedirects(false).build() else http
            client.newCall(request).execute().use { r ->
                if (r.code == 401 || r.code == 403) throw SignedOut(Ytm.PROVIDER)
                if (!r.isSuccessful) throw IOException("${Ytm.PROVIDER}: $endpoint answered ${r.code}")
                val text = r.body.string()
                val answer = runCatching { json.parseToJsonElement(text).jsonObject }.getOrElse { throw IOException("${Ytm.PROVIDER}: $endpoint answer is not JSON") }
                // A session YouTube no longer honours is not always a 401: the same request is
                // answered 200 as a signed-out visitor, whose library is simply empty. Sent an
                // account and answered "logged out" is a refusal, not an empty list.
                if (sapisid != null && loggedOut(answer)) throw SignedOut(Ytm.PROVIDER)
                answer
            }
        }
    }

    companion object {
        /**
         * Whether an answer says the request was made signed out (`logged_in` = 0 in its tracking
         * params). An answer that does not say is not taken to be signed out.
         */
        internal fun loggedOut(answer: JsonObject): Boolean {
            val services = (answer["responseContext"] as? JsonObject)?.get("serviceTrackingParams") as? JsonArray ?: return false
            for (service in services) {
                val params = ((service as? JsonObject)?.get("params") as? JsonArray) ?: continue
                for (param in params) {
                    val p = param as? JsonObject ?: continue
                    if (p["key"]?.jsonPrimitive?.contentOrNull == "logged_in") return p["value"]?.jsonPrimitive?.contentOrNull == "0"
                }
            }
            return false
        }

        /** The web app's version when the page has not said its own yet (it answers older ones too). */
        const val DEFAULT_CLIENT_VERSION = "1.20251103.01.00"
        /** WEB_REMIX's number in the client-name header. */
        private const val CLIENT_NAME_NUMBER = "67"
        const val DESKTOP_USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"
        private val JSON = "application/json".toMediaType()
        private val json = Json { ignoreUnknownKeys = true }
    }
}
