/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio.scrobble

import app.valen.core.ScrobbleAccount
import app.valen.core.ScrobbleService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.MessageDigest
import java.util.TreeMap

/**
 * Multi-service scrobbler client for Audioscrobbler 2.0 (Last.fm, Libre.fm), ListenBrainz, and
 * self-hosted Maloja on Valen's shared [OkHttpClient].
 * All API keys, tokens, and server URLs are supplied by the user at runtime; none are bundled.
 */
class Audioscrobbler(
    private val http: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun getMobileSession(
        service: ScrobbleService,
        username: String,
        password: String,
        apiKey: String,
        apiSecret: String,
    ): Result<ScrobbleAccount> = withContext(Dispatchers.IO) {
        runCatching {
            val params = mapOf(
                "method" to "auth.getMobileSession",
                "username" to username.trim(),
                "password" to password,
                "api_key" to apiKey.trim(),
            )
            val body = postSigned(service.endpoint, params, apiSecret.trim())
            val session = json.parseToJsonElement(body).jsonObject["session"]?.jsonObject
                ?: throw IOException(parseError(body) ?: "Missing session in response")
            val key = session["key"]?.jsonPrimitive?.content ?: throw IOException("Missing session key")
            val name = session["name"]?.jsonPrimitive?.content ?: username.trim()
            ScrobbleAccount(service, name, key, apiKey.trim(), apiSecret.trim())
        }
    }

    suspend fun getToken(
        service: ScrobbleService,
        apiKey: String,
        apiSecret: String,
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val params = mapOf(
                "method" to "auth.getToken",
                "api_key" to apiKey.trim(),
            )
            val body = getSigned(service.endpoint, params, apiSecret.trim())
            val token = json.parseToJsonElement(body).jsonObject["token"]?.jsonPrimitive?.content
                ?: throw IOException(parseError(body) ?: "Missing auth token")
            val authBase = if (service == ScrobbleService.LIBREFM) {
                "https://libre.fm/api/auth/"
            } else {
                "https://www.last.fm/api/auth/"
            }
            val authUrl = "$authBase?api_key=${apiKey.trim()}&token=$token"
            token to authUrl
        }
    }

    suspend fun getSession(
        service: ScrobbleService,
        token: String,
        apiKey: String,
        apiSecret: String,
    ): Result<ScrobbleAccount> = withContext(Dispatchers.IO) {
        runCatching {
            val params = mapOf(
                "method" to "auth.getSession",
                "token" to token.trim(),
                "api_key" to apiKey.trim(),
            )
            val body = getSigned(service.endpoint, params, apiSecret.trim())
            val session = json.parseToJsonElement(body).jsonObject["session"]?.jsonObject
                ?: throw IOException(parseError(body) ?: "Authorization not completed yet")
            val key = session["key"]?.jsonPrimitive?.content ?: throw IOException("Missing session key")
            val name = session["name"]?.jsonPrimitive?.content ?: "User"
            ScrobbleAccount(service, name, key, apiKey.trim(), apiSecret.trim())
        }
    }

    /** Direct user-token sign-in for ListenBrainz (optional custom server) and self-hosted Maloja. */
    suspend fun signInWithToken(
        service: ScrobbleService,
        token: String,
        serverUrl: String? = null,
    ): Result<ScrobbleAccount> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanToken = token.trim()
            require(cleanToken.isNotEmpty()) { "Token is required" }
            when (service) {
                ScrobbleService.LISTENBRAINZ -> {
                    val base = listenBrainzBase(serverUrl)
                    val url = base.toHttpUrlOrNull()?.newBuilder()
                        ?.addPathSegments("1/validate-token")
                        ?.build() ?: throw IllegalArgumentException("Invalid ListenBrainz server URL")
                    val req = Request.Builder()
                        .url(url)
                        .header("Authorization", "Token $cleanToken")
                        .header("Accept", "application/json")
                        .get()
                        .build()
                    http.newCall(req).execute().use { res ->
                        val body = res.body?.string().orEmpty()
                        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                        if (!res.isSuccessful) {
                            val msg = obj?.get("error")?.jsonPrimitive?.contentOrNull
                                ?: obj?.get("message")?.jsonPrimitive?.contentOrNull
                                ?: "ListenBrainz HTTP ${res.code}"
                            throw IOException(msg)
                        }
                        val valid = obj?.get("valid")?.jsonPrimitive?.booleanOrNull == true
                        if (!valid) {
                            val msg = obj?.get("message")?.jsonPrimitive?.contentOrNull ?: "Invalid ListenBrainz token"
                            throw IOException(msg)
                        }
                        val user = obj?.get("user_name")?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
                            ?: "ListenBrainz"
                        ScrobbleAccount(
                            service = ScrobbleService.LISTENBRAINZ,
                            username = user,
                            sessionKey = cleanToken,
                            serverUrl = base,
                        )
                    }
                }
                ScrobbleService.MALOJA -> {
                    val base = normalizeServerUrl(serverUrl)
                        ?: throw IllegalArgumentException("Maloja server URL is required")
                    val parsedBase = base.toHttpUrlOrNull()
                        ?: throw IllegalArgumentException("Invalid Maloja server URL")
                    val url = parsedBase.newBuilder()
                        .addPathSegments("apis/mlj_1/test")
                        .addQueryParameter("key", cleanToken)
                        .build()
                    val req = Request.Builder()
                        .url(url)
                        .header("Accept", "application/json")
                        .get()
                        .build()
                    http.newCall(req).execute().use { res ->
                        val body = res.body?.string().orEmpty()
                        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                        val err = obj?.get("error")?.let { el ->
                            runCatching { el.jsonObject["desc"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                                ?: runCatching { el.jsonPrimitive.contentOrNull }.getOrNull()
                                ?: "Maloja authentication failed"
                        }
                        val status = obj?.get("status")?.jsonPrimitive?.contentOrNull
                        if (!res.isSuccessful || err != null || (status != null && !status.equals("ok", ignoreCase = true))) {
                            throw IOException(err ?: "Maloja test failed (HTTP ${res.code})")
                        }
                        ScrobbleAccount(
                            service = ScrobbleService.MALOJA,
                            username = parsedBase.host,
                            sessionKey = cleanToken,
                            serverUrl = base,
                        )
                    }
                }
                else -> throw UnsupportedOperationException("${service.label} does not support direct token sign-in")
            }
        }
    }

    suspend fun updateNowPlaying(
        account: ScrobbleAccount,
        title: String,
        artist: String,
        album: String?,
        durationSec: Int,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            when (account.service) {
                ScrobbleService.LISTENBRAINZ -> {
                    val base = listenBrainzBase(account.serverUrl)
                    val url = base.toHttpUrlOrNull()?.newBuilder()
                        ?.addPathSegments("1/submit-listens")
                        ?.build() ?: throw IOException("Invalid ListenBrainz server URL")
                    val payload = buildJsonObject {
                        put("listen_type", "playing_now")
                        put(
                            "payload",
                            buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("track_metadata", listenBrainzMetadata(title, artist, album, durationSec))
                                    },
                                )
                            },
                        )
                    }
                    postListenBrainz(url.toString(), account.sessionKey, payload.toString())
                }
                ScrobbleService.MALOJA -> {
                    // Maloja only supports completed scrobbles (/apis/mlj_1/newscrobble).
                    Unit
                }
                ScrobbleService.LASTFM, ScrobbleService.LIBREFM -> {
                    val params = linkedMapOf(
                        "method" to "track.updateNowPlaying",
                        "track" to title,
                        "artist" to artist,
                        "api_key" to account.apiKey,
                        "sk" to account.sessionKey,
                    )
                    if (!album.isNullOrBlank()) params["album"] = album
                    if (durationSec > 0) params["duration"] = durationSec.toString()
                    val body = postSigned(account.service.endpoint, params, account.apiSecret)
                    parseError(body)?.let { throw IOException(it) }
                    Unit
                }
            }
        }
    }

    suspend fun scrobbleBatch(
        account: ScrobbleAccount,
        entries: List<QueuedScrobble>,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val batch = entries.take(50)
            if (batch.isEmpty()) return@runCatching
            when (account.service) {
                ScrobbleService.LISTENBRAINZ -> {
                    val base = listenBrainzBase(account.serverUrl)
                    val url = base.toHttpUrlOrNull()?.newBuilder()
                        ?.addPathSegments("1/submit-listens")
                        ?.build() ?: throw IOException("Invalid ListenBrainz server URL")
                    val listenType = if (batch.size == 1) "single" else "import"
                    val payload = buildJsonObject {
                        put("listen_type", listenType)
                        put(
                            "payload",
                            buildJsonArray {
                                batch.forEach { entry ->
                                    add(
                                        buildJsonObject {
                                            put("listened_at", entry.timestampSec)
                                            put(
                                                "track_metadata",
                                                listenBrainzMetadata(
                                                    title = entry.title,
                                                    artist = entry.artist,
                                                    album = entry.album,
                                                    durationSec = entry.durationSec,
                                                ),
                                            )
                                        },
                                    )
                                }
                            },
                        )
                    }
                    postListenBrainz(url.toString(), account.sessionKey, payload.toString())
                }
                ScrobbleService.MALOJA -> {
                    val base = normalizeServerUrl(account.serverUrl)
                        ?: throw IOException("Missing Maloja server URL")
                    val url = base.toHttpUrlOrNull()?.newBuilder()
                        ?.addPathSegments("apis/mlj_1/newscrobble")
                        ?.build() ?: throw IOException("Invalid Maloja server URL")
                    for (entry in batch) {
                        val payload = buildJsonObject {
                            put("artist", entry.artist)
                            put("title", entry.title)
                            entry.album?.takeIf { it.isNotBlank() }?.let { put("album", it) }
                            put("time", entry.timestampSec)
                            if (entry.durationSec > 0) put("duration", entry.durationSec)
                            put("key", account.sessionKey)
                        }
                        val req = Request.Builder()
                            .url(url)
                            .header("Accept", "application/json")
                            .post(payload.toString().toRequestBody(JSON_MEDIA))
                            .build()
                        http.newCall(req).execute().use { res ->
                            val body = res.body?.string().orEmpty()
                            val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                            val err = obj?.get("error")?.let { el ->
                                runCatching { el.jsonObject["desc"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                                    ?: runCatching { el.jsonPrimitive.contentOrNull }.getOrNull()
                                    ?: "Maloja scrobble error"
                            }
                            if (!res.isSuccessful || err != null) {
                                throw IOException(err ?: "Maloja HTTP ${res.code}")
                            }
                        }
                    }
                }
                ScrobbleService.LASTFM, ScrobbleService.LIBREFM -> {
                    val params = linkedMapOf(
                        "method" to "track.scrobble",
                        "api_key" to account.apiKey,
                        "sk" to account.sessionKey,
                    )
                    batch.forEachIndexed { idx, entry ->
                        params["track[$idx]"] = entry.title
                        params["artist[$idx]"] = entry.artist
                        params["timestamp[$idx]"] = entry.timestampSec.toString()
                        if (!entry.album.isNullOrBlank()) params["album[$idx]"] = entry.album
                        if (entry.durationSec > 0) params["duration[$idx]"] = entry.durationSec.toString()
                    }
                    val body = postSigned(account.service.endpoint, params, account.apiSecret)
                    parseError(body)?.let { throw IOException(it) }
                    Unit
                }
            }
        }
    }

    private fun listenBrainzBase(serverUrl: String?): String =
        normalizeServerUrl(serverUrl) ?: ScrobbleService.LISTENBRAINZ.endpoint.trimEnd('/')

    private fun normalizeServerUrl(serverUrl: String?): String? =
        serverUrl?.trim()?.trimEnd('/')?.ifEmpty { null }

    private fun listenBrainzMetadata(
        title: String,
        artist: String,
        album: String?,
        durationSec: Int,
    ) = buildJsonObject {
        put("artist_name", artist)
        put("track_name", title)
        album?.takeIf { it.isNotBlank() }?.let { put("release_name", it) }
        if (durationSec > 0) {
            put(
                "additional_info",
                buildJsonObject {
                    put("duration_ms", durationSec.toLong() * 1000L)
                },
            )
        }
    }

    private fun postListenBrainz(url: String, token: String, jsonBody: String) {
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Token $token")
            .header("Accept", "application/json")
            .post(jsonBody.toRequestBody(JSON_MEDIA))
            .build()
        http.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                val msg = obj?.get("error")?.jsonPrimitive?.contentOrNull
                    ?: obj?.get("message")?.jsonPrimitive?.contentOrNull
                    ?: "ListenBrainz HTTP ${res.code}"
                throw IOException(msg)
            }
        }
    }

    private fun getSigned(endpoint: String, params: Map<String, String>, secret: String): String {
        val sig = signParams(params, secret)
        val url = endpoint.toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
            addQueryParameter("api_sig", sig)
            addQueryParameter("format", "json")
        }.build()
        val req = Request.Builder().url(url).get().build()
        http.newCall(req).execute().use { res ->
            return res.body?.string().orEmpty()
        }
    }

    private fun postSigned(endpoint: String, params: Map<String, String>, secret: String): String {
        val sig = signParams(params, secret)
        val form = FormBody.Builder().apply {
            params.forEach { (k, v) -> add(k, v) }
            add("api_sig", sig)
            add("format", "json")
        }.build()
        val req = Request.Builder().url(endpoint).post(form).build()
        http.newCall(req).execute().use { res ->
            return res.body?.string().orEmpty()
        }
    }

    private fun parseError(body: String): String? {
        if (body.isBlank()) return "Empty response"
        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val msg = obj["message"]?.jsonPrimitive?.content
        return if (obj.containsKey("error")) msg ?: "Audioscrobbler error" else null
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun signParams(params: Map<String, String>, secret: String): String {
            val sorted = TreeMap<String, String>()
            params.forEach { (k, v) ->
                if (k != "format" && k != "callback") sorted[k] = v
            }
            val raw = buildString {
                sorted.forEach { (k, v) ->
                    append(k)
                    append(v)
                }
                append(secret)
            }
            val digest = MessageDigest.getInstance("MD5").digest(raw.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
