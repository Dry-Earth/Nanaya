package io.github.dryearth.Nanaya.workspace.systemui

import android.view.MotionEvent
import io.github.dryearth.Nanaya.workspace.workspace.SidebarSide

/**
 * Shared outcome of a single-touchstream gesture recognizer, aligned with Panes'
 * IGNORED / OBSERVING / ABANDONED / CONFIRMED state machine.
 */
internal sealed interface GestureResult {
    data object Ignored : GestureResult
    data object Observing : GestureResult
    data object Abandoned : GestureResult

    /**
     * [side] is set by the status-bar swipe (which sidebar to open); [activate] is set
     * by the two-finger pinch (true = pinch in / enter, false = spread out / exit).
     */
    data class Confirmed(val side: SidebarSide? = null, val activate: Boolean? = null) : GestureResult
}

internal interface GestureDetector {
    val observing: Boolean
    fun reset()
    fun observe(event: MotionEvent, screenWidth: Int, screenHeight: Int): GestureResult
    fun describe(): String
}
