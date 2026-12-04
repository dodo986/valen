/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.providers.native

import app.valen.audio.AudioPlayer
import app.valen.audio.AudioState
import app.valen.audio.NativePlayback
import app.valen.audio.ResolvedStream
import app.valen.core.ProviderSignIn
import app.valen.core.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.assertThrows

private class QuietSink : AudioPlayer {
    override val state = MutableStateFlow(AudioState())
    override val canSeek = true
    override suspend fun play(stream: ResolvedStream, startMs: Long) {}
    override suspend fun pause() {}
    override suspend fun resume() {}
    override suspend fun seek(positionMs: Long) {}
    override suspend fun setVolume(volume: Float) {}
    override suspend fun stop() {}
    override suspend fun release() {}
}

/**
 * A saved YouTube Music sign-in is a copy of cookies, and Google retires a copy once the browser it
 * came from rotates its own. The playlists must not simply fail (or come back empty) then: a newer
 * copy is looked for, a session that is truly gone is said to be, and a refusal that is not about
 * the session leaves it alone. Served in memory: nothing reaches YouTube.
 */
@Timeout(20)
class YtmusicSessionRecoveryTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterEach
    fun stop() = scope.cancel()

    private fun library(loggedIn: Boolean = true): JsonObject = buildJsonObject {
        putJsonObject("responseContext") {
            putJsonArray("serviceTrackingParams") {
                add(buildJsonObject {
                    put("service", "GFEEDBACK")
                    putJsonArray("params") {
                        add(buildJsonObject { put("key", "logged_in"); put("value", if (loggedIn) "1" else "0") })
                    }
                })
            }
        }
        if (loggedIn) putJsonObject("contents") {
            putJsonArray("cards") {
                add(buildJsonObject {
                    putJsonObject("musicTwoRowItemRenderer") {
                        putJsonObject("title") { putJsonArray("runs") { add(buildJsonObject { put("text", "Road trip") }) } }
                        putJsonObject("navigationEndpoint") {
                            putJsonObject("browseEndpoint") {
                                put("browseId", "VLPLroad")
                                putJsonObject("browseEndpointContextSupportedConfigs") {
                                    putJsonObject("browseEndpointContextMusicConfig") { put("pageType", "MUSIC_PAGE_TYPE_PLAYLIST") }
                                }
                            }
                        }
                    }
                })
            }
        }
    }

    /** What YouTube does with a copy of the session it has retired. */
    private enum class Retired { Unauthorized, LoggedOutAnswer, Forbidden }

    private class Recovery(var next: (suspend () -> Boolean)) : app.valen.providers.native.SessionRecovery {
        var renewals = 0
        var expiries = 0
        override suspend fun renew(): Boolean { renewals++; return next() }
        override suspend fun expired() { expiries++ }
    }

    /** The provider, a cookie header that can be changed, and a YouTube that only accepts "new". */
    private class Rig(
        val provider: YtmusicNativeProvider,
        val cookie: () -> String,
        val setCookie: (String) -> Unit,
    )

    private fun makeRig(
        retired: Retired,
        recovery: Recovery,
        library: (Boolean) -> JsonObject,
    ): Rig {
        var cookie = "SAPISID=old"
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val signedWithOld = request.header("Cookie") == "SAPISID=old"
            val (code, body) = when {
                signedWithOld -> when (retired) {
                    Retired.Unauthorized -> 401 to "{}"
                    Retired.Forbidden -> 403 to "{}"
                    Retired.LoggedOutAnswer -> 200 to library(false).toString()
                }
                else -> 200 to library(true).toString()
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody()).build()
        }.build()
        val signIn = object : ProviderSignIn {
            override val state: StateFlow<SessionState> = MutableStateFlow(SessionState.Connected())
            override suspend fun connect() {}
            override suspend fun disconnect() {}
        }
        val provider = YtmusicNativeProvider(
            signIn = signIn,
            playback = NativePlayback(QuietSink(), scope) { id, _ -> ResolvedStream(url = id) },
            scope = scope,
            cookies = { cookie },
            recovery = recovery,
            accountHttp = http,
        )
        return Rig(provider, { cookie }, { cookie = it })
    }

    @Test
    fun `a retired copy is replaced from the browser and the lists load without a sign-in`() = runBlocking {
        for (retired in Retired.entries) {
            lateinit var rig: Rig
            val recovery = Recovery { rig.setCookie("SAPISID=new"); true }
            rig = makeRig(retired, recovery, ::library)

            val lists = rig.provider.playlists()

            assertEquals(listOf("Road trip"), lists.map { it.name }, "$retired")
            assertEquals(1, recovery.renewals, "$retired")
            assertEquals(0, recovery.expiries, "$retired: the session was renewed, not expired")
        }
    }

    @Test
    fun `a session that cannot be renewed and is refused is expired instead of an empty library`() = runBlocking {
        for (retired in listOf(Retired.Unauthorized, Retired.LoggedOutAnswer)) {
            val recovery = Recovery { false }
            val rig = makeRig(retired, recovery, ::library)

            val failure = assertThrows<IllegalStateException> { runBlocking { rig.provider.playlists() } }

            assertTrue("signed you out" in failure.message.orEmpty(), "$retired: ${failure.message}")
            assertEquals(1, recovery.expiries, "$retired")
        }
    }

    @Test
    fun `a refusal that is not about the session leaves the session alone`() = runBlocking {
        // The library answers for the new copy, but the one request is refused again after renewing:
        // that is the request, not the account.
        lateinit var rig: Rig
        val recovery = Recovery { rig.setCookie("SAPISID=new"); true }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = chain.request().body.let { b -> okio.Buffer().also { b!!.writeTo(it) }.readUtf8() }
            val forbidden = "VLPLsecret" in body
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (forbidden) 403 else 200).message("x")
                .body((if (forbidden) "{}" else library(true).toString()).toResponseBody()).build()
        }.build()
        var cookie = "SAPISID=new"
        val provider = YtmusicNativeProvider(
            signIn = object : ProviderSignIn {
                override val state: StateFlow<SessionState> = MutableStateFlow(SessionState.Connected())
                override suspend fun connect() {}
                override suspend fun disconnect() {}
            },
            playback = NativePlayback(QuietSink(), scope) { id, _ -> ResolvedStream(url = id) },
            scope = scope,
            cookies = { cookie },
            recovery = recovery,
            accountHttp = http,
        )
        rig = Rig(provider, { cookie }, { cookie = it })

        assertThrows<IllegalStateException> {
            runBlocking {
                provider.read(app.valen.core.PlaylistLink(app.valen.core.ProviderId.YOUTUBE_MUSIC, "PLsecret", "https://music.youtube.com/playlist?list=PLsecret"))
            }
        }

        assertEquals(0, recovery.expiries, "a playlist this account may not open is not a signed-out account")
    }

    @Test
    fun `a healthy session never asks for renewal`() = runBlocking {
        val recovery = Recovery { error("must not be asked") }
        val rig = makeRig(Retired.Unauthorized, recovery, ::library)
        rig.setCookie("SAPISID=new")

        assertEquals(1, rig.provider.playlists().size)
        assertFalse(recovery.renewals > 0)
    }
}
