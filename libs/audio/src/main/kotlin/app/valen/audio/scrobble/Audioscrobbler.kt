/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio.scrobble

import app.valen.core.ScrobbleAccount
import app.valen.core.ScrobbleService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import java.util.TreeMap

/**
 * Audioscrobbler 2.0 client for Last.fm and Libre.fm on Valen's shared [OkHttpClient].
 * All API keys and user credentials are supplied by the user at runtime; none are bundled.
 */
class Audioscrobbler(
    private val http: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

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

    suspend fun updateNowPlaying(
        account: ScrobbleAccount,
        title: String,
        artist: String,
        album: String?,
        durationSec: Int,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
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

    suspend fun scrobbleBatch(
        account: ScrobbleAccount,
        entries: List<QueuedScrobble>,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val batch = entries.take(50)
            if (batch.isEmpty()) return@runCatching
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
