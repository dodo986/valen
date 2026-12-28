/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.host.desktop

import app.valen.host.desktop.WindowsFrame.Button
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.awt.Rectangle

/** What a point at the top of the window is to Windows; the rest needs Windows itself. */
class WindowsFrameTest {
    private val buttons = mapOf(
        Button.Minimize to Rectangle(862, 0, 46, 32),
        Button.Maximize to Rectangle(908, 0, 46, 32),
        Button.Close to Rectangle(954, 0, 46, 32),
    )

    private fun at(x: Int, y: Int, edge: Int = 8, strip: Int = 32) = WindowsFrame.hit(x, y, strip, edge, buttons)

    @Test
    fun `the strip drags the window, its top edge resizes it, the page under it is the page's`() {
        assertEquals(WindowsFrame.HTTOP, at(400, 0))
        assertEquals(WindowsFrame.HTTOP, at(400, 7))
        assertEquals(WindowsFrame.HTCAPTION, at(400, 8))
        assertEquals(WindowsFrame.HTCAPTION, at(400, 31))
        assertEquals(WindowsFrame.HTCLIENT, at(400, 32))
    }

    @Test
    fun `each button is that button up into the corner, which is what brings up the snap layouts`() {
        assertEquals(WindowsFrame.HTMINBUTTON, at(870, 16))
        assertEquals(WindowsFrame.HTMAXBUTTON, at(930, 0))
        assertEquals(WindowsFrame.HTCLOSE, at(999, 0))
        assertEquals(WindowsFrame.HTCLIENT, at(999, 32))
    }

    @Test
    fun `a maximised window has no edge to resize by and drags from the very top`() {
        assertEquals(WindowsFrame.HTCAPTION, at(400, 0, edge = 0))
        assertEquals(WindowsFrame.HTCLOSE, at(999, 0, edge = 0))
    }
}
