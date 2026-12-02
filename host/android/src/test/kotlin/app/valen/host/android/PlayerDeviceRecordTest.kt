/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class PlayerDeviceRecordTest {

    @Test fun `tracks registering, persistence, sequence numbers, and deregister`() {
        val dir = createTempDirectory("valen-device-record").toFile()
        try {
            val file = File(dir, "spotify/player-device")
            val first = PlayerDeviceRecord(file)
            assertNull(first.registering("dev-1"))
            first.answered(3L)
            first.sent("https://sp.spotify.com/track-playback/v1/devices/dev-1/state", """{"seq_num":7}""")
            first.sent("https://sp.spotify.com/track-playback/v1/devices/dev-1/state", """{"seq_nums":[8,12,9]}""")

            val reloaded = PlayerDeviceRecord(file)
            val stale = reloaded.registering("dev-2")
            assertEquals("dev-1" to 13L, stale)

            reloaded.deregistered("https://sp.spotify.com/track-playback/v1/devices/dev-2")
            assertNull(PlayerDeviceRecord(file).registering("dev-3"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `formats goodbye payload and device URL`() {
        val bye = PlayerDeviceRecord.goodbye(9L)
        assertTrue(bye.contains("\"seq_num\":9"))
        assertTrue(bye.contains("\"state_ref\":null"))
        assertTrue(bye.contains("\"debug_source\":\"deregister\""))
        assertEquals(
            "https://gew4-spclient.spotify.com/track-playback/v1/devices/abc",
            PlayerDeviceRecord.deviceUrl("https://gew4-spclient.spotify.com/track-playback/v1/devices?x=1", "abc"),
        )
    }
}
