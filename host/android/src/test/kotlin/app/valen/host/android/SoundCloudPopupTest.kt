/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundCloudPopupTest {
    @Test fun onlyUserInitiatedSoundCloudWindowsOpen() {
        assertTrue(allowsLoginPopup("https://soundcloud.com/signin", true))
        assertTrue(allowsLoginPopup("https://secure.soundcloud.com/connect", true))
        assertFalse(allowsLoginPopup("https://soundcloud.com/signin", false))
        assertFalse(allowsLoginPopup("https://soundcloud.com.example.org/", true))
        assertFalse(allowsLoginPopup("https://soundcloud.com@other.example/", true))
        assertFalse(allowsLoginPopup("http://soundcloud.com/", true))
        assertFalse(allowsLoginPopup("about:blank", true))
    }
}
