/* SPDX-License-Identifier: GPL-3.0-only */
// Adapted from Orpheon (https://github.com/kota-zo/Orpheon), base/host-android, `NativeTokens.kt`.
// See NOTICE.
package app.valen.host.android.engine

import android.os.LocaleList
import app.myspoti.engine.AccessToken
import app.myspoti.engine.ClientToken
import app.myspoti.engine.EngineConfig
import app.myspoti.engine.TokenSource
import app.myspoti.spotify.gql.SpotifyHttp
import app.valen.host.android.BrowserIdentity
import app.valen.host.android.SpotifyRelay

/**
 * [TokenSource] backed by [SpotifyHttp.credentials] (the Web Player's web token and client token).
 */
internal class NativeTokens(private val http: SpotifyHttp) : TokenSource {
    override suspend fun accessToken(forceRefresh: Boolean): AccessToken {
        val c = http.credentials(forceRefresh)
        return AccessToken(c.accessToken, c.accessExpiresAtMs, c.clientId)
    }

    override suspend fun clientToken(): ClientToken {
        val c = http.credentials()
        return ClientToken(c.clientToken, c.clientDeviceId)
    }

    companion object {
        suspend fun config(http: SpotifyHttp, identity: BrowserIdentity): EngineConfig {
            val language = SpotifyRelay.acceptLanguage(LocaleList.getDefault().toLanguageTags().split(','))
                .ifBlank { "en-US,en;q=0.9" }
            return EngineConfig(
                appVersion = http.credentials().appVersion,
                browserName = "Chrome",
                browserVersion = "${identity.major}.0.0.0",
                os = "linux",
                userAgent = identity.userAgent,
                acceptLanguage = language,
                clientHints = linkedMapOf(
                    "sec-ch-ua" to identity.secChUa,
                    "sec-ch-ua-mobile" to "?0",
                    "sec-ch-ua-platform" to "\"Linux\"",
                ),
            )
        }
    }
}
