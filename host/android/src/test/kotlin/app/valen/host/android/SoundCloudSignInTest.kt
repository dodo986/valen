/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A phone is signed in on m.soundcloud.com, whose session cookie soundcloud.com never shows. */
class SoundCloudSignInTest {
    private fun session(vararg jars: Pair<String, String>): String? =
        AndroidSignIn.soundcloudCookies { mapOf(*jars)[it] }

    @Test fun aSessionOnTheMobileSiteIsFound() {
        val mobile = "sc_anonymous_id=1; oauth_token=phone; oauth_refresh_token=renew"
        val found = session("https://soundcloud.com" to "sc_anonymous_id=1", "https://m.soundcloud.com" to mobile)
        assertEquals("phone", AndroidSignIn.oauthToken(found))
        assertEquals("renew", AndroidSignIn.oauthRefreshToken(found))
    }

    @Test fun aRenewedSessionWinsOverTheOneSignedInWith() {
        val found = session(
            "https://soundcloud.com" to "oauth_token=renewed",
            "https://m.soundcloud.com" to "oauth_token=phone",
        )
        assertEquals("renewed", AndroidSignIn.oauthToken(found))
    }

    @Test fun noTokenIsNoSession() {
        assertNull(session())
        assertNull(session("https://m.soundcloud.com" to "sc_anonymous_id=1; oauth_token="))
    }

    @Test fun theSignInIsLeftOnEitherSite() {
        assertTrue(AndroidSignIn.soundcloudSignInLeft("https://m.soundcloud.com/discover"))
        assertTrue(AndroidSignIn.soundcloudSignInLeft("https://soundcloud.com/discover"))
        assertFalse(AndroidSignIn.soundcloudSignInLeft("https://m.soundcloud.com/signin/callback?code=1"))
        assertFalse(AndroidSignIn.soundcloudSignInLeft("https://secure.soundcloud.com/web-auth"))
        assertFalse(AndroidSignIn.soundcloudSignInLeft("https://m.soundcloud.com.example.org/"))
    }

    @Test fun signingOutCoversTheMobileSite() {
        assertTrue("https://m.soundcloud.com" in AndroidSignIn.SC_SESSION_URLS)
    }
}
