/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.desktop

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.awt.Insets
import java.awt.Rectangle

class X11WindowSizingTest {

    @Test
    fun `umbriel and other wayland compositors enable non-reparenting`() {
        val wayland = mapOf("WAYLAND_DISPLAY" to "wayland-0")
        assertTrue(shouldEnableNonReparenting(wayland, XWM_OTHER_WM, "wlroots wm"))
        assertTrue(shouldEnableNonReparenting(wayland, XWM_OTHER_WM, "umbriel"))
        assertTrue(shouldEnableNonReparenting(wayland, XWM_OTHER_WM, null))
        assertTrue(shouldEnableNonReparenting(wayland, XWM_OTHER_WM, "future-wm"))
        assertTrue(shouldEnableNonReparenting(mapOf("XDG_SESSION_TYPE" to "wayland"), XWM_OTHER_WM, null))

        for (name in listOf("niri", "sway", "hyprland", "river", "labwc", "wayfire", "cosmic", "cosmic-comp")) {
            assertTrue(
                shouldEnableNonReparenting(wayland, XWM_OTHER_WM, name),
                "Expected non-reparenting for Wayland compositor $name",
            )
            assertTrue(
                shouldEnableNonReparenting(emptyMap(), XWM_OTHER_WM, name),
                "Expected non-reparenting for $name even without WAYLAND_DISPLAY",
            )
        }
    }

    @Test
    fun `reparenting wayland and x11 window managers are left alone`() {
        val wayland = mapOf("WAYLAND_DISPLAY" to "wayland-0")
        // OpenJDK already has dedicated IDs for Mutter (15), KWin/KDE2 (8), Enlightenment (7)
        assertFalse(shouldEnableNonReparenting(wayland, 15, "GNOME Shell"))
        assertFalse(shouldEnableNonReparenting(wayland, 8, "KWin"))
        assertFalse(shouldEnableNonReparenting(wayland, 7, "Enlightenment"))
        // Weston and reparenting X11 WMs share OTHER_WM (3)
        assertFalse(shouldEnableNonReparenting(wayland, XWM_OTHER_WM, "Weston WM"))

        for (name in listOf("Xfwm4", "Openbox", "Metacity (Marco)", "Mutter (Muffin)", "i3", "Fluxbox", "FVWM3")) {
            assertFalse(
                shouldEnableNonReparenting(emptyMap(), XWM_OTHER_WM, name),
                "Expected reparenting for $name",
            )
        }
    }

    @Test
    fun `i3 token matching does not misclassify unrelated names containing i3`() {
        val wayland = mapOf("WAYLAND_DISPLAY" to "wayland-0")
        assertTrue(shouldEnableNonReparenting(wayland, XWM_OTHER_WM, "mini3d-wm"))
        assertFalse(shouldEnableNonReparenting(emptyMap(), XWM_OTHER_WM, "i3"))
        assertFalse(shouldEnableNonReparenting(emptyMap(), XWM_OTHER_WM, "i3-gaps"))
    }

    @Test
    fun `non-reparenting x11 window managers enable even without wayland`() {
        for (name in listOf("dwm", "bspwm", "xmonad", "awesome", "qtile")) {
            assertTrue(
                shouldEnableNonReparenting(emptyMap(), XWM_OTHER_WM, name),
                "Expected non-reparenting for X11 WM $name",
            )
        }
    }

    @Test
    fun `unknown x11 wm without wayland waits for runtime detection`() {
        assertFalse(shouldEnableNonReparenting(emptyMap(), XWM_OTHER_WM, null))
        assertFalse(shouldEnableNonReparenting(emptyMap(), XWM_OTHER_WM, "unknown-wm"))
    }

    @Test
    fun `explicit user override and openjdk native non-reparenting ids are never overridden`() {
        val explicit = mapOf(
            "WAYLAND_DISPLAY" to "wayland-0",
            "_JAVA_AWT_WM_NONREPARENTING" to "0",
        )
        assertFalse(shouldEnableNonReparenting(explicit, XWM_OTHER_WM, "umbriel"))
        assertFalse(shouldEnableNonReparenting(mapOf("WAYLAND_DISPLAY" to "wayland-0"), XWM_NO_WM, null))
        assertFalse(shouldEnableNonReparenting(mapOf("WAYLAND_DISPLAY" to "wayland-0"), XWM_COMPIZ_WM, "Compiz"))
        assertFalse(shouldEnableNonReparenting(mapOf("WAYLAND_DISPLAY" to "wayland-0"), XWM_LG3D_WM, "LG3D"))
        assertFalse(shouldEnableNonReparenting(mapOf("WAYLAND_DISPLAY" to "wayland-0"), XWM_CWM_WM, "cwm"))
    }

    @Test
    fun `issue 16 exact reproduction flips non-reparenting zeroes insets and resyncs`() {
        val plan = planWindowSync(
            WindowSyncSnapshot(
                shellWidth = 1920,
                shellHeight = 1080,
                peerClientWidth = 1430,
                peerClientHeight = 870,
                currentInsets = Insets(25, 5, 5, 5),
                insetsCorrected = false,
                contentBounds = Rectangle(-5, -25, 1440, 900),
                windowWidth = 1440,
                windowHeight = 900,
                contentPaneWidth = 1430,
                contentPaneHeight = 870,
                parentIsRoot = true,
                isReparented = false,
                isNonReparentingWm = false,
                wmid = XWM_OTHER_WM,
                hasExplicitEnvOverride = false,
            ),
            allowLateNonReparentingFlip = false,
        )

        assertTrue(plan.flipNonReparenting)
        assertTrue(plan.zeroInsets)
        assertTrue(plan.resyncGeometry)
        assertFalse(plan.forceHandleResize)
        assertEquals(Insets(0, 0, 0, 0), plan.targetInsets)
    }

    @Test
    fun `startup race on already non-reparenting wm clears guessed insets and resyncs`() {
        val plan = planWindowSync(
            WindowSyncSnapshot(
                shellWidth = 1920,
                shellHeight = 1080,
                peerClientWidth = 1430,
                peerClientHeight = 870,
                currentInsets = Insets(25, 5, 5, 5),
                insetsCorrected = false,
                contentBounds = Rectangle(-5, -25, 1440, 900),
                windowWidth = 1440,
                windowHeight = 900,
                contentPaneWidth = 1430,
                contentPaneHeight = 870,
                parentIsRoot = true,
                isReparented = false,
                isNonReparentingWm = true,
                wmid = XWM_OTHER_WM,
                hasExplicitEnvOverride = false,
            ),
            allowLateNonReparentingFlip = false,
        )

        assertFalse(plan.flipNonReparenting)
        assertTrue(plan.zeroInsets)
        assertTrue(plan.resyncGeometry)
        assertEquals(Insets(0, 0, 0, 0), plan.targetInsets)
    }

    @Test
    fun `reparenting wm with dropped ConfigureNotify preserves real insets and resyncs`() {
        val plan = planWindowSync(
            WindowSyncSnapshot(
                shellWidth = 1920,
                shellHeight = 1043,
                peerClientWidth = 1430,
                peerClientHeight = 870,
                currentInsets = Insets(37, 0, 0, 0),
                insetsCorrected = true,
                contentBounds = Rectangle(0, -37, 1430, 907),
                windowWidth = 1430,
                windowHeight = 907,
                contentPaneWidth = 1430,
                contentPaneHeight = 870,
                parentIsRoot = false,
                isReparented = true,
                isNonReparentingWm = false,
                wmid = 15,
                hasExplicitEnvOverride = false,
            ),
            allowLateNonReparentingFlip = true,
        )

        assertFalse(plan.flipNonReparenting)
        assertFalse(plan.zeroInsets)
        assertTrue(plan.resyncGeometry)
        assertEquals(Insets(37, 0, 0, 0), plan.targetInsets)
    }

    @Test
    fun `reparenting wm before reparent finishes does not prematurely flip`() {
        val plan = planWindowSync(
            WindowSyncSnapshot(
                shellWidth = 1440,
                shellHeight = 900,
                peerClientWidth = 1440,
                peerClientHeight = 900,
                currentInsets = Insets(0, 0, 0, 0),
                insetsCorrected = true,
                contentBounds = Rectangle(0, 0, 1440, 900),
                windowWidth = 1440,
                windowHeight = 900,
                contentPaneWidth = 1440,
                contentPaneHeight = 900,
                parentIsRoot = true,
                isReparented = false,
                isNonReparentingWm = false,
                wmid = XWM_OTHER_WM,
                hasExplicitEnvOverride = false,
            ),
            allowLateNonReparentingFlip = false,
        )

        assertFalse(plan.flipNonReparenting)
        assertFalse(plan.zeroInsets)
        assertFalse(plan.resyncGeometry)
    }

    @Test
    fun `unlisted non-reparenting x11 wm flips after grace period`() {
        val plan = planWindowSync(
            WindowSyncSnapshot(
                shellWidth = 1440,
                shellHeight = 900,
                peerClientWidth = 1440,
                peerClientHeight = 900,
                currentInsets = Insets(25, 5, 5, 5),
                insetsCorrected = false,
                contentBounds = Rectangle(-5, -25, 1450, 930),
                windowWidth = 1450,
                windowHeight = 930,
                contentPaneWidth = 1440,
                contentPaneHeight = 900,
                parentIsRoot = true,
                isReparented = false,
                isNonReparentingWm = false,
                wmid = XWM_OTHER_WM,
                hasExplicitEnvOverride = false,
            ),
            allowLateNonReparentingFlip = true,
        )

        assertTrue(plan.flipNonReparenting)
        assertTrue(plan.zeroInsets)
        assertTrue(plan.resyncGeometry)
        assertEquals(Insets(0, 0, 0, 0), plan.targetInsets)
    }

    @Test
    fun `lagging swing contentPane forces handleResize when XContentWindow already matches`() {
        val plan = planWindowSync(
            WindowSyncSnapshot(
                shellWidth = 1920,
                shellHeight = 1080,
                peerClientWidth = 1920,
                peerClientHeight = 1080,
                currentInsets = Insets(0, 0, 0, 0),
                insetsCorrected = true,
                contentBounds = Rectangle(0, 0, 1920, 1080),
                windowWidth = 1440,
                windowHeight = 900,
                contentPaneWidth = 1440,
                contentPaneHeight = 900,
                parentIsRoot = true,
                isReparented = false,
                isNonReparentingWm = true,
                wmid = XWM_OTHER_WM,
                hasExplicitEnvOverride = false,
            ),
            allowLateNonReparentingFlip = true,
        )

        assertFalse(plan.flipNonReparenting)
        assertFalse(plan.zeroInsets)
        assertTrue(plan.resyncGeometry)
        assertTrue(plan.forceHandleResize)
    }

    @Test
    fun `already synced window is a no-op`() {
        val plan = planWindowSync(
            WindowSyncSnapshot(
                shellWidth = 1920,
                shellHeight = 1080,
                peerClientWidth = 1920,
                peerClientHeight = 1080,
                currentInsets = Insets(0, 0, 0, 0),
                insetsCorrected = true,
                contentBounds = Rectangle(0, 0, 1920, 1080),
                windowWidth = 1920,
                windowHeight = 1080,
                contentPaneWidth = 1920,
                contentPaneHeight = 1080,
                parentIsRoot = true,
                isReparented = false,
                isNonReparentingWm = true,
                wmid = XWM_OTHER_WM,
                hasExplicitEnvOverride = false,
            ),
            allowLateNonReparentingFlip = true,
        )

        assertFalse(plan.flipNonReparenting)
        assertFalse(plan.zeroInsets)
        assertFalse(plan.resyncGeometry)
        assertFalse(plan.forceHandleResize)
    }

    @Test
    fun `explicit env override blocks flipping non-reparenting while still resyncing geometry`() {
        val plan = planWindowSync(
            WindowSyncSnapshot(
                shellWidth = 1920,
                shellHeight = 1080,
                peerClientWidth = 1430,
                peerClientHeight = 870,
                currentInsets = Insets(25, 5, 5, 5),
                insetsCorrected = false,
                contentBounds = Rectangle(-5, -25, 1440, 900),
                windowWidth = 1440,
                windowHeight = 900,
                contentPaneWidth = 1430,
                contentPaneHeight = 870,
                parentIsRoot = true,
                isReparented = false,
                isNonReparentingWm = false,
                wmid = XWM_OTHER_WM,
                hasExplicitEnvOverride = true,
            ),
            allowLateNonReparentingFlip = true,
        )

        assertFalse(plan.flipNonReparenting)
        assertFalse(plan.zeroInsets)
        assertTrue(plan.resyncGeometry)
        assertEquals(Insets(25, 5, 5, 5), plan.targetInsets)
    }

    @Test
    fun `openjdk x11 reflection bindings resolve on linux`() {
        assumeTrue(System.getProperty("os.name").orEmpty().lowercase().contains("linux"))
        val result = X11Reflect.verifyBindings()
        assertTrue(result.isSuccess) { "X11 reflection bindings failed: ${result.exceptionOrNull()}" }
    }

    @Test
    fun `the X11 window class names Valen`() {
        assumeTrue(!java.awt.GraphicsEnvironment.isHeadless())
        assumeTrue(java.awt.Toolkit.getDefaultToolkit().javaClass.name == "sun.awt.X11.XToolkit")
        val bindings = X11Reflect.bindings()
        val previous = bindings.awtAppClassName.get(null)
        try {
            X11WindowSizing.nameApplication()
            assertEquals("valen", bindings.awtAppClassName.get(null))
        } finally {
            bindings.awtAppClassName.set(null, previous)
        }
    }
}
