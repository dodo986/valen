/* SPDX-License-Identifier: GPL-3.0-only
 *
 * Adapted from Orpheon (https://github.com/kota-zo/Orpheon) and Revera (https://github.com/caruno-git/Revera),
 * base/host-android, `ControlRelay.kt` (wrapped fetch, page identity, route retries, device registration
 * cleanup, refusal notifications). See NOTICE.
 */
package app.valen.host.android

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.myspoti.spotify.bridge.AdBlock
import app.myspoti.spotify.bridge.DeviceRegistration
import app.myspoti.spotify.bridge.IpFamily
import app.myspoti.spotify.bridge.MediaManifests
import app.myspoti.spotify.bridge.PageAuth
import app.myspoti.spotify.bridge.PageDevice
import app.myspoti.spotify.bridge.RelayRoute
import app.myspoti.spotify.bridge.RelayRoutes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Connection
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Sends the Web Player's playback-control requests (Spotify Connect commands and transfers, its
 * device and track-playback state, and post-registration play reports) from the app instead of the WebView.
 *
 * Every request a WebView makes carries `X-Requested-With: <package>`, and current WebViews no
 * longer let an app turn that off. Spotify answers a Connect command that carries it with 200 and
 * then never delivers it to the player: the play is "accepted" and nothing happens, the page keeps
 * showing the account's last song.
 *
 * The page's `fetch` is wrapped at document start. A matching request goes to the app over the
 * `ValenNet` channel, is repeated with OkHttp (or the platform Chromium stack on 402/403 retries)
 * using the page's own headers and identity, and the answer is handed back to the page as the
 * `Response` it awaited.
 */
internal class SpotifyRelay(
    private val view: WebView,
    private val browserIdentity: BrowserIdentity,
) {
    private val main = Handler(Looper.getMainLooper())

    /** The page's player registered its playback device (it started, and takes commands). */
    @Volatile var onDeviceRegistered: (() -> Unit)? = null

    /** The page's player reported a track-playback state PUT. */
    @Volatile var onPlaybackReport: (() -> Unit)? = null

    /** The guarded fallback channel of a WebView without web message listeners. */
    internal var channel: PlayerChannel? = null

    private val v4Client by lazy { http.newBuilder().dns(FamilyDns(IpFamily.V4)).build() }
    private val v6Client by lazy { http.newBuilder().dns(FamilyDns(IpFamily.V6)).build() }

    /** What the page presents (user agent, client hints, languages), read by the page itself. */
    @Volatile private var identity: PageIdentity? = null

    private val fallbackLanguage: String by lazy {
        acceptLanguage(LocaleList.getDefault().toLanguageTags().split(','))
    }

    private val deviceName: String by lazy { phoneDeviceName(view.context) }

    private val devices = PlayerDeviceRecord(File(view.context.filesDir, "spotify/player-device"))

    @Volatile private var self: String? = null

    /** False when this WebView lacks a usable channel (still falls back via [PlayerChannel] when supported). */
    var installed = false
        private set

    fun install() {
        channel = view.exposeChannel(CHANNEL, ORIGIN, ::onMessage)
        val documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (documentStart) {
            WebViewCompat.addDocumentStartJavaScript(view, SCRIPT, setOf(ORIGIN))
        } else {
            Log.w(TAG, "relay: document-start script unsupported, injecting on page start")
        }
        installed = true
        Log.i(TAG, "relay installed (document start: $documentStart)")
    }

    /** Fallback for WebViews without document-start scripts; harmless when already installed. */
    fun injectNow() {
        runCatching { view.evaluateJavascript(SCRIPT, null) }
    }

    private fun onMessage(json: String) {
        val m = runCatching { JSONObject(json) }.getOrNull() ?: return
        val type = m.optString("type")
        if (type == "identity") {
            m.optJSONObject("value")?.let { v ->
                identity = PageIdentity(
                    userAgent = v.optString("userAgent"),
                    brands = v.optString("brands"),
                    mobile = v.optString("mobile"),
                    platform = v.optString("platform"),
                    acceptLanguage = v.optString("acceptLanguage"),
                )
            }
            return
        }
        if (type == "stale") {
            Log.d(TAG, "relay reply #${m.optInt("id")} for a previous page ignored")
            return
        }
        if (type == "direct") {
            if (m.has("kept")) {
                Log.i(TAG, "commands from the page: ${if (m.optBoolean("kept")) "kept, audio playing" else "dropped, nothing played in 10 s"}")
            } else {
                Log.i(TAG, "refused command sent again from the page -> ${m.optInt("status")}")
            }
            return
        }
        val id = m.optInt("id", -1).takeIf { it >= 0 } ?: return
        val doc = m.optString("doc")
        val url = m.optString("url")
        val method = m.optString("method", "GET").uppercase()
        val body = if (m.isNull("body")) null else m.optString("body")
        val givenObj = m.optJSONObject("headers")
        val givenMap = buildMap {
            if (givenObj != null) {
                val keys = givenObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    put(k, givenObj.optString(k))
                }
            }
        }
        send(id, doc, url, method, givenMap, body)
    }

    private fun send(id: Int, doc: String, url: String, method: String, given: Map<String, String>, body: String?) {
        if (!isRelayed(url)) {
            reply(id, doc, 0, "{}", "")
            return
        }
        if (method == "PUT" && PLAYBACK_REPORT.containsMatchIn(url)) onPlaybackReport?.invoke()
        val built = relayHeaders(given, identity, browserIdentity, fallbackLanguage)
        val registration = body != null && DeviceRegistration.isDeviceRegistration(method, url)
        if (registration) {
            runCatching {
                Json.parseToJsonElement(body).jsonObject["device"]?.jsonObject?.get("device_id")
                    ?.let { (it as? JsonPrimitive)?.contentOrNull }
            }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { mine ->
                self = mine
                devices.registering(mine)?.let { (old, seq) -> sayGoodbye(url, built, old, seq) }
            }
        } else if (method != "DELETE") {
            devices.sent(url, body)
        }
        val sent = if (registration) DeviceRegistration.withDeviceName(body, deviceName) else body
        val asked = SystemClock.uptimeMillis()
        val retriable = COMMAND.containsMatchIn(url) || registration
        val tried = ArrayList<RelayRoute>()
        var refusal: Answer? = null

        fun attempt(route: RelayRoute) {
            tried += route
            fetch(route, url, method, built, sent) { answer, error ->
                val via = if (route == RelayRoute.DEFAULT) "" else " via $route"
                if (answer == null) {
                    Log.w(TAG, "relay $method ${pathOf(url)} failed$via: $error")
                    val first = refusal
                    when {
                        first != null -> ROUTES.next(tried, null)?.let { attempt(it) } ?: handle(id, doc, url, method, registration, asked, first)
                        route != RelayRoute.DEFAULT && RelayRoute.DEFAULT !in tried -> attempt(RelayRoute.DEFAULT)
                        else -> reply(id, doc, 0, "{}", "")
                    }
                    return@fetch
                }
                val refused = answer.code == 402 || (registration && answer.code == 403)
                if (refused && retriable) {
                    if (refusal == null) refusal = answer
                    val next = ROUTES.next(tried, answer.family)
                    if (next != null) {
                        Log.i(TAG, "relay $method ${pathOf(url)} -> ${answer.code}$via: retrying via $next")
                        attempt(next)
                        return@fetch
                    }
                }
                if (refusal != null) {
                    if (answer.code in 200..299) {
                        ROUTES.won(route)
                        Log.i(TAG, "relay: $route answered ${answer.code} after ${tried.first()} refusal: kept for session")
                    } else {
                        Log.w(TAG, "relay: refused on every route (${tried.joinToString()})")
                    }
                }
                handle(id, doc, url, method, registration, asked, answer)
            }
        }
        attempt(ROUTES.kept)
    }

    private fun clientFor(route: RelayRoute): OkHttpClient = when (route) {
        RelayRoute.IPV4 -> v4Client
        RelayRoute.IPV6 -> v6Client
        else -> http
    }

    private fun fetch(
        route: RelayRoute,
        url: String,
        method: String,
        headers: Headers,
        sent: String?,
        done: (Answer?, String?) -> Unit,
    ) {
        if (route == RelayRoute.HTTP_ENGINE && Build.VERSION.SDK_INT >= 34) {
            PlatformStack.fetch(view.context.applicationContext, url, method, headers, sent) { code, heads, text, protocol, error ->
                done(if (error == null) Answer(code, heads, text, protocol, null) else null, error)
            }
            return
        }
        // Bytes, not a String body: OkHttp would append "; charset=utf-8" to the content type.
        val payload = if (method == "GET" || method == "HEAD") null else (sent ?: "").toByteArray().toRequestBody(null)
        val tag = RelayTag()
        val request = runCatching {
            Request.Builder().url(url).headers(headers).method(method, payload).tag(RelayTag::class.java, tag).build()
        }.getOrNull()
        if (request == null) {
            done(null, "invalid request")
            return
        }
        clientFor(route).newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = done(null, e.message ?: "failed")

            override fun onResponse(call: Call, response: Response) {
                val answer = runCatching {
                    response.use { r ->
                        Answer(
                            code = r.code,
                            headers = r.headers.map { h -> h.first to h.second },
                            text = r.body.string(),
                            protocol = r.protocol.toString(),
                            family = tag.family,
                        )
                    }
                }
                done(answer.getOrNull(), answer.exceptionOrNull()?.message)
            }
        })
    }

    private fun handle(
        id: Int,
        doc: String,
        url: String,
        method: String,
        registration: Boolean,
        asked: Long,
        it: Answer,
    ) {
        val text = it.text
        val net = SystemClock.uptimeMillis() - asked
        val path = pathOf(url)
        if (it.code >= 400) {
            Log.w(TAG, "relay $method $path -> ${it.code} in $net ms")
        } else if (registration || COMMAND.containsMatchIn(url) || (method == "PUT" && url.contains("/connect-state/v1/devices/"))) {
            Log.i(TAG, "relay $method $path -> ${it.code} in $net ms")
        }
        if (it.code == 401) PageAuth.unauthorized("relay $method $path")
        if (it.code == 404 && COMMAND.containsMatchIn(url) && "DEVICE_NOT_FOUND" in text) PageDevice.commandLost()
        if (it.code in 200..299 && registration) {
            onDeviceRegistered?.invoke()
            runCatching {
                (Json.parseToJsonElement(text).jsonObject["initial_seq_num"] as? JsonPrimitive)?.longOrNull
            }.getOrNull()?.let(devices::answered)
        }
        if (method == "PUT" && url.contains("/connect-state/v1/devices/") && it.code in 200..299) {
            PageDevice.joined()
        }
        if (method == "DELETE" && it.code in 200..299 && url.contains("/track-playback/v1/devices/")) {
            devices.deregistered(url)
        }
        val replyText = processRelayBody(it.code, url, text)
        if (replyText !== text) Log.i(TAG, "adblock: rewrote track-playback state machine to skip ad transition")
        reply(id, doc, it.code, responseHeaders(it.headers), replyText)
    }

    private fun sayGoodbye(registrationUrl: String, headers: Headers, old: String, seq: Long) {
        val request = runCatching {
            Request.Builder()
                .url(PlayerDeviceRecord.deviceUrl(registrationUrl, old))
                .headers(headers)
                .delete(PlayerDeviceRecord.goodbye(seq).toByteArray().toRequestBody(null))
                .build()
        }.getOrNull() ?: return
        http.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.d(TAG, "previous player device: goodbye failed: ${e.message}")
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    Log.d(TAG, "previous player device #${shortHash(old)} taken off -> ${r.code}")
                }
            }
        })
    }

    private fun reply(id: Int, doc: String, status: Int, headersJson: String, body: String) {
        val script = "window.__valenNetDone && window.__valenNetDone($id, $status, " +
            "${quoteJsString(headersJson)}, ${quoteJsString(body)}, ${quoteJsString(doc)})"
        main.post { runCatching { view.evaluateJavascript(script, null) } }
    }

    private fun shortHash(id: String): String = MessageDigest.getInstance("SHA-256")
        .digest(id.toByteArray()).take(3).joinToString("") { "%02x".format(it) }

    private fun pathOf(url: String): String =
        url.substringBefore('?').substringAfter(".com").replace(Regex("[0-9a-f]{16,}"), "…")

    private class Answer(
        val code: Int,
        val headers: List<Pair<String, String>>,
        val text: String,
        val protocol: String,
        val family: IpFamily?,
    )

    private class RelayTag {
        @Volatile var family: IpFamily? = null
    }

    private object RelayEvents : EventListener() {
        override fun connectionAcquired(call: Call, connection: Connection) {
            val socket = runCatching { connection.socket() }.getOrNull() ?: return
            call.request().tag(RelayTag::class.java)?.family = IpFamily.of(socket.inetAddress)
        }
    }

    private class FamilyDns(private val family: IpFamily) : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            RelayRoutes.only(family, hostname, Dns.SYSTEM.lookup(hostname))
    }

    /** What the page's own JavaScript environment reports as its browser identity. */
    internal data class PageIdentity(
        val userAgent: String = "",
        val brands: String = "",
        val mobile: String = "",
        val platform: String = "",
        val acceptLanguage: String = "",
    )

    companion object {
        private const val TAG = "ValenSpotify"
        private const val CHANNEL = "ValenNet"
        private const val ORIGIN = "https://open.spotify.com"

        private val http: OkHttpClient by lazy {
            (AndroidPlayback.http?.newBuilder() ?: OkHttpClient.Builder())
                // Dedicated dispatcher prevents Spotify Connect control relays from queueing behind artwork/streams.
                .dispatcher(okhttp3.Dispatcher().apply { maxRequests = 24; maxRequestsPerHost = 12 })
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .pingInterval(15, TimeUnit.SECONDS)
                .eventListener(RelayEvents)
                .build()
        }

        /** Evicts idle pooled connections after a network switch. Safe off the main thread. */
        fun resetConnections() = http.connectionPool.evictAll()

        private val ROUTES = RelayRoutes {
            if (Build.VERSION.SDK_INT >= 34) RelayRoute.HTTP_ENGINE else null
        }

        private val RELAYED = Regex("^https://[a-z0-9-]+(\\.[a-z0-9-]+)*\\.spotify\\.com/(connect-state|track-playback)/v1/")
        private val REPORTS = Regex("^https://[a-z0-9-]+(\\.[a-z0-9-]+)*\\.spotify\\.com/melody/v1/msg/")
        private val NOT_RELAYED = Regex("^https://(accounts|challenge|www)\\.spotify\\.com/")
        private val COMMAND = Regex("/connect-state/v1/(player/command|connect/transfer)/")
        private val PLAYBACK_REPORT = Regex("/track-playback/v1/devices/[^/]+/state")

        /** Never sent on: the WebView's mark, cookies, and what OkHttp sets itself from the request. */
        private val DROPPED = setOf("x-requested-with", "accept-encoding", "content-length", "host", "connection", "cookie", "user-agent")

        /** Never handed back: spent by OkHttp (it decoded the body) or forbidden in a page's Response. */
        private val SPENT = setOf("content-encoding", "content-length", "transfer-encoding", "set-cookie", "set-cookie2", "connection")

        internal fun isRelayed(url: String): Boolean =
            (RELAYED.containsMatchIn(url) || REPORTS.containsMatchIn(url)) && !NOT_RELAYED.containsMatchIn(url)

        /**
         * Inspects a relayed response and, for successful `track-playback` replies, records its
         * media manifests and applies [AdBlock.processTrackPlayback] (state-machine ad rewriting
         * and [app.myspoti.spotify.bridge.AdSchedule] tracking).
         */
        internal fun processRelayBody(status: Int, url: String, text: String): String {
            if (status !in 200..299 || !url.contains("/track-playback/")) return text
            MediaManifests.record(text)
            return AdBlock.processTrackPlayback(text)
        }

        internal fun acceptLanguage(tags: List<String>): String = tags.filter { it.isNotBlank() }
            .mapIndexed { i, tag -> if (i == 0) tag else "$tag;q=0.${maxOf(1, 10 - i)}" }
            .joinToString(",")

        /** Builds the relayed request's headers, matching Chrome's own and stripping the WebView mark. */
        internal fun relayHeaders(
            given: Map<String, String>,
            page: PageIdentity?,
            fallback: BrowserIdentity,
            fallbackLanguage: String,
        ): Headers {
            val b = Headers.Builder()
            given.forEach { (name, value) ->
                if (name.lowercase() !in DROPPED) {
                    runCatching { b.add(name, value) }
                }
            }
            fun fromPage(pick: (PageIdentity) -> String, default: String): String =
                page?.let(pick)?.takeIf { it.isNotEmpty() } ?: default

            b["User-Agent"] = fromPage({ it.userAgent }, fallback.userAgent)
            b["Origin"] = ORIGIN
            b["Referer"] = "$ORIGIN/"
            if (b["Accept"] == null) b["Accept"] = "*/*"
            if (b["Priority"] == null) b["Priority"] = "u=1, i"
            b["Sec-Fetch-Site"] = "same-site"
            b["Sec-Fetch-Mode"] = "cors"
            b["Sec-Fetch-Dest"] = "empty"
            b["Accept-Language"] = fromPage({ it.acceptLanguage }, fallbackLanguage)
            b["sec-ch-ua"] = fromPage({ it.brands }, fallback.secChUa)
            b["sec-ch-ua-mobile"] = fromPage({ it.mobile }, "?0")
            b["sec-ch-ua-platform"] = "\"${fromPage({ it.platform }, "Linux")}\""
            return b.build()
        }

        /** The answer's headers as the page's `Response` can take them (no encoding or cookies: those are spent). */
        internal fun responseHeaders(headers: List<Pair<String, String>>): String {
            val merged = LinkedHashMap<String, String>()
            for ((name, value) in headers) {
                val lower = name.lowercase()
                if (lower in SPENT) continue
                merged[lower] = merged[lower]?.let { "$it, $value" } ?: value
            }
            return buildJsonObject {
                merged.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
            }.toString()
        }

        /** Escapes [value] as a JavaScript string literal. */
        internal fun quoteJsString(value: String): String = Json.encodeToString(JsonPrimitive(value))

        private fun phoneDeviceName(context: Context): String {
            val resolver = context.applicationContext.contentResolver
            fun setting(key: String): String? = runCatching {
                Settings.Global.getString(resolver, key) ?: Settings.Secure.getString(resolver, key)
            }.getOrNull()?.takeIf { it.isNotBlank() }
            return setting(Settings.Global.DEVICE_NAME)
                ?: setting("bluetooth_name")
                ?: Build.MODEL.ifBlank { "Android" }
        }

        /** Wraps the page's fetch for the relayed requests; installed before the page's own scripts. */
        private val SCRIPT = """
            (() => {
              if (window.__valenNetInstalled || !window.$CHANNEL) return;
              window.__valenNetInstalled = true;
              try {
                const d = navigator.userAgentData || {};
                const langs = (navigator.languages && navigator.languages.length) ? navigator.languages : [navigator.language];
                window.$CHANNEL.postMessage(JSON.stringify({ type: 'identity', value: {
                  userAgent: navigator.userAgent,
                  brands: (d.brands || []).map(b => '"' + b.brand + '";v="' + b.version + '"').join(', '),
                  mobile: d.mobile === true ? '?1' : '?0',
                  platform: d.platform || 'Linux',
                  acceptLanguage: langs.map((l, i) => i === 0 ? l : l + ';q=0.' + Math.max(1, 10 - i)).join(','),
                }}));
              } catch (e) { /* the app keeps its fallback identity */ }
              const media = new Set();
              window.__mspMedia = media;
              const silence = el => {
                if (el.__mspGuard) return;
                el.__mspGuard = () => { if (window.__mspQuiet && !el.muted && el.volume > 0.001) el.volume = 0.001; };
                el.addEventListener('volumechange', el.__mspGuard);
                el.addEventListener('playing', el.__mspGuard);
              };
              window.__mspSilence = silence;
              const play = HTMLMediaElement.prototype.play;
              HTMLMediaElement.prototype.play = function () {
                media.add(this);
                silence(this);
                if (window.__mspQuiet) { this.muted = false; this.volume = 0.001; }
                return play.apply(this, arguments);
              };
              const relayed = /^https:\/\/([a-z0-9-]+\.)*spotify\.com\/(connect-state|track-playback)\/v1\//;
              const notRelayed = /^https:\/\/(accounts|challenge|www)\.spotify\.com\//;
              const reports = /^https:\/\/([a-z0-9-]+\.)*spotify\.com\/melody\/v1\/msg\//;
              const registration = /^https:\/\/([a-z0-9-]+\.)*spotify\.com\/track-playback\/v1\/devices(\?|$)/;
              let registered = false;
              const pending = new Map();
              let seq = 0;
              const doc = Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 10);
              const original = window.fetch;
              const command = /player\/command|connect\/transfer/;
              const kindOf = (url, body) => {
                if (/connect\/transfer/.test(url)) return 'transfer';
                try { const c = JSON.parse(body).command; return (c && c.endpoint) || 'command'; } catch (e) { return 'command'; }
              };
              const tell = (status, url, late, body) => {
                if ((status === 402 || status === 403) && command.test(url) && window.MyspotiHost) {
                  try { window.MyspotiHost.postMessage(JSON.stringify({ type: 'refused', status, late: !!late, kind: kindOf(url, body), path: url.split('?')[0].replace(/^.*\/v1\//, '').replace(/\/from\/.*$/, '') })); } catch (e) {}
                }
              };
              const note = (value) => { try { window.$CHANNEL.postMessage(JSON.stringify(Object.assign({ type: 'direct' }, value))); } catch (e) {} };
              const plays = () => [...media].some(m => !m.paused && !m.ended && m.readyState > 2);
              const trust = (url, body) => {
                if (window.__valenDirect) return;
                window.__valenDirect = true;
                setTimeout(() => {
                  const kept = plays();
                  if (!kept) window.__valenDirect = false;
                  note({ kept });
                  if (!kept) tell(402, url, true, body);
                }, 10000);
              };
              const direct = (url, init) => original.call(window, url, init).then(r => { tell(r.status, url, false, init && init.body); return r; });
              window.__valenNetDone = (id, status, headers, body, from) => {
                if (from !== doc) {
                  try { window.$CHANNEL.postMessage(JSON.stringify({ type: 'stale', id })); } catch (e) {}
                  return;
                }
                const p = pending.get(id);
                if (!p) return;
                pending.delete(id);
                if (!status) return p.reject(new TypeError('Failed to fetch'));
                if (status >= 200 && status < 300 && p.method === 'POST' && registration.test(p.url)) registered = true;
                const relayedAnswer = () => {
                  const noBody = status === 204 || status === 205 || status === 304;
                  try { return new Response(noBody ? null : body, { status, headers: JSON.parse(headers) }); }
                  catch (e) { return new Response(noBody ? null : body, { status }); }
                };
                if (status === 402 && command.test(p.url) && !window.__valenDirect) {
                  original.call(window, p.url, p.init).then(r => {
                    note({ status: r.status });
                    const sentBody = p.init && p.init.body;
                    if (r.ok) trust(p.url, sentBody); else tell(r.status, p.url, false, sentBody);
                    p.resolve(r);
                  }, () => { tell(status, p.url, false, p.init && p.init.body); p.resolve(relayedAnswer()); });
                  return;
                }
                tell(status, p.url, false, p.init && p.init.body);
                p.resolve(relayedAnswer());
              };
              window.fetch = function (input, init) {
                const isReq = typeof Request !== 'undefined' && input instanceof Request;
                const url = typeof input === 'string' ? input : (input instanceof URL ? input.href : (isReq ? input.url : null));
                let rawBody = init && init.body !== undefined ? init.body : null;
                let body = null;
                let binaryBody = false;
                if (typeof rawBody === 'string') {
                  body = rawBody;
                } else if (rawBody != null) {
                  if (rawBody instanceof ArrayBuffer || ArrayBuffer.isView(rawBody)) {
                    try { body = new TextDecoder('utf-8', { fatal: true }).decode(rawBody); }
                    catch (e) { binaryBody = true; }
                  } else {
                    binaryBody = true;
                  }
                }
                const method = (((init && init.method) || (isReq && input.method) || 'GET') + '').toUpperCase();
                const report = registered && !!url && reports.test(url) && typeof body === 'string' && method === 'POST';
                if (!url || !(relayed.test(url) || report) || notRelayed.test(url) || binaryBody || (isReq && rawBody == null && input.body != null)) {
                  return original.apply(this, arguments);
                }
                if (window.__valenDirect && command.test(url)) return direct(url, init);
                const merged = new Headers(isReq ? input.headers : undefined);
                if (init && init.headers) new Headers(init.headers).forEach((v, k) => merged.set(k, v));
                const headers = {};
                merged.forEach((v, k) => { headers[k] = v; });
                return new Promise((resolve, reject) => {
                  const id = ++seq;
                  pending.set(id, { resolve, reject, url, init, method });
                  window.$CHANNEL.postMessage(JSON.stringify({ id, doc, url, method, headers, body }));
                });
              };
            })();
        """.trimIndent()
    }
}
