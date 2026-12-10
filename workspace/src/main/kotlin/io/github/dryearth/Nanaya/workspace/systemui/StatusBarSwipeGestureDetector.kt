package io.github.dryearth.Nanaya.workspace.systemui

import android.os.SystemClock
import android.view.MotionEvent
import io.github.dryearth.Nanaya.workspace.workspace.SidebarSide
import kotlin.math.abs

/**
 * Bidirectional status-bar swipe, ported from Panes' status-bar recognizer.
 *
 * Start zone is the full-width top strip `y <= max(statusBarHeight, 24dp)`.
 * Confirms on a horizontal travel of at least 36dp that dominates the vertical
 * travel by more than 1.15x; a swipe to the right opens the LEFT sidebar and a
 * swipe to the left opens the RIGHT sidebar (matching Panes' direction mapping).
 */
internal class StatusBarSwipeGestureDetector(
    density: Float,
    statusBarHeightPx: Float,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) : GestureDetector {
    private val startHeight = maxOf(statusBarHeightPx, 24f * density)
    private val minimumHorizontalDistance = 36f * density
    private val maximumVerticalDistance = 56f * density

    private var isObserving = false
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L

    override val observing get() = isObserving

    override fun reset() {
        isObserving = false
    }

    override fun observe(event: MotionEvent, screenWidth: Int, screenHeight: Int): GestureResult =
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onDown(event.rawX, event.rawY, event.eventTime, screenWidth)
            MotionEvent.ACTION_MOVE -> onMove(event.rawX, event.rawY, event.eventTime)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> finish(GestureResult.Abandoned)
            else -> if (isObserving) GestureResult.Observing else GestureResult.Ignored
        }

    private fun onDown(x: Float, y: Float, time: Long, width: Int): GestureResult {
        isObserving = y in 0f..startHeight && x in 0f..width.toFloat()
        if (!isObserving) return GestureResult.Ignored
        downX = x
        downY = y
        downTime = time
        return GestureResult.Observing
    }

    private fun onMove(x: Float, y: Float, time: Long): GestureResult {
        if (!isObserving) return GestureResult.Ignored
        val elapsed = time - downTime
        if (elapsed < 0 || elapsed >= MAXIMUM_DURATION_MILLIS) return finish(GestureResult.Abandoned)
        val horizontal = abs(x - downX)
        val vertical = abs(y - downY)
        if (vertical > maximumVerticalDistance && vertical > horizontal) {
            return finish(GestureResult.Abandoned)
        }
        if (horizontal >= minimumHorizontalDistance && horizontal > vertical * 1.15f) {
            val side = if (x > downX) SidebarSide.LEFT else SidebarSide.RIGHT
            return finish(GestureResult.Confirmed(side))
        }
        return GestureResult.Observing
    }

    private fun finish(result: GestureResult): GestureResult {
        isObserving = false
        return result
    }

    override fun describe(): String = "status_bar_swipe"

    private companion object {
        const val MAXIMUM_DURATION_MILLIS = 1_200L
    }
}
