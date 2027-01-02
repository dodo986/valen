/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import app.valen.core.Track

/** Shared host state connecting the stage's 3D spray can and the unrolled Signal Path paper strip. */
@Stable
class SignalPathHostState {
    var open by mutableStateOf(false)
        private set

    /** Window-space center of the spray can when pressed, so the label flies from and back to it. */
    var anchorCenter by mutableStateOf<Offset?>(null)
        private set

    /** Incremented when the unrolled label rolls back onto the can so the can gives a catch bounce. */
    var catchCount by mutableIntStateOf(0)
        private set

    fun openFrom(anchor: Offset? = null) {
        if (anchor != null) anchorCenter = anchor
        open = true
    }

    fun close() {
        open = false
    }

    fun notifyLabelReturned() {
        catchCount++
    }
}

/** Shared host state for the floating non-modal A–B Loop Tape card. */
@Stable
class LoopTapeHostState {
    var open by mutableStateOf(false)
        private set

    fun open() {
        open = true
    }

    fun close() {
        open = false
    }

    fun toggle() {
        open = !open
    }
}

val LocalLoopTapeHost = staticCompositionLocalOf { LoopTapeHostState() }

val LocalSignalPathHost = staticCompositionLocalOf { SignalPathHostState() }

/** Opens the Signal Path unrolled paper strip from anywhere in the UI (Song Menu, shortcuts, etc.). */
val LocalSignalPathOpener = staticCompositionLocalOf<() -> Unit> { {} }

/** Opens the In-App Tag Editor & Auto-Tagger sheet for a local or downloaded track. */
val LocalTagEditorOpener = staticCompositionLocalOf<(Track) -> Unit> { {} }
