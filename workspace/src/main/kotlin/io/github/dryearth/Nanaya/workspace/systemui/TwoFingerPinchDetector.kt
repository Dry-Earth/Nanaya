package io.github.dryearth.Nanaya.workspace.systemui

import android.view.InputDevice
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Two-finger pinch recognizer: pinch inward enters the workspace, spread outward exits.
 *
 * Derived from the original four-finger detector but reduced to two fingers. Two fingers
 * must land within [ASSEMBLE_TIMEOUT_MS]; a pan whose center drifts is abandoned, and only
 * a span change of at least [REQUIRED_SCALE_CHANGE] (or [minimumSpanChangePx]) confirms.
 */
internal class TwoFingerPinchDetector(
    private val minimumSpanChangePx: Float,
) : GestureDetector {
    private var isObserving = false
    private var tracking = false
    private var downTime = 0L
    private var trackingTime = 0L
    private var startX0 = 0f
    private var startY0 = 0f
    private var startX1 = 0f
    private var startY1 = 0f
    private var initialSpan = 0f

    override val observing get() = isObserving

    override fun reset() {
        isObserving = false
        tracking = false
    }

    override fun observe(event: MotionEvent, screenWidth: Int, screenHeight: Int): GestureResult {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                reset()
                isObserving = true
                downTime = event.eventTime
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                reset()
                return GestureResult.Ignored
            }
        }
        if (!isObserving) return GestureResult.Ignored
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) ||
            event.pointerCount > FINGER_COUNT ||
            event.actionMasked == MotionEvent.ACTION_POINTER_UP ||
            (0 until event.pointerCount).any { event.getToolType(it) != MotionEvent.TOOL_TYPE_FINGER }
        ) {
            abandon()
            return GestureResult.Ignored
        }
        if (!tracking) {
            if (event.actionMasked != MotionEvent.ACTION_POINTER_DOWN || event.pointerCount != FINGER_COUNT) {
                return GestureResult.Observing
            }
            if (event.eventTime - downTime > ASSEMBLE_TIMEOUT_MS) {
                abandon()
                return GestureResult.Ignored
            }
            startX0 = event.getX(0)
            startY0 = event.getY(0)
            startX1 = event.getX(1)
            startY1 = event.getY(1)
            initialSpan = hypot(startX1 - startX0, startY1 - startY0)
            if (initialSpan < minimumSpanChangePx * 1.5f) {
                abandon()
                return GestureResult.Ignored
            }
            tracking = true
            trackingTime = event.eventTime
            return GestureResult.Observing
        }
        if (event.actionMasked != MotionEvent.ACTION_MOVE || event.pointerCount != FINGER_COUNT) {
            return GestureResult.Observing
        }
        if (event.eventTime - trackingTime > GESTURE_TIMEOUT_MS) {
            abandon()
            return GestureResult.Ignored
        }
        val x0 = event.getX(0)
        val y0 = event.getY(0)
        val x1 = event.getX(1)
        val y1 = event.getY(1)
        val initialCenterX = (startX0 + startX1) / 2f
        val initialCenterY = (startY0 + startY1) / 2f
        val centerX = (x0 + x1) / 2f
        val centerY = (y0 + y1) / 2f
        // A two-finger pan must not be mistaken for a pinch because the pair drifted.
        if (hypot(centerX - initialCenterX, centerY - initialCenterY) >
            maxOf(minimumSpanChangePx * 2f, initialSpan * 0.4f)
        ) {
            abandon()
            return GestureResult.Ignored
        }
        val span = hypot(x1 - x0, y1 - y0)
        val spanChange = span - initialSpan
        val threshold = maxOf(minimumSpanChangePx, initialSpan * REQUIRED_SCALE_CHANGE)
        if (!spanChange.isFinite()) {
            abandon()
            return GestureResult.Ignored
        }
        if (abs(spanChange) < threshold) return GestureResult.Observing
        val activate = spanChange < 0f
        abandon()
        return GestureResult.Confirmed(side = null, activate = activate)
    }

    private fun abandon() {
        isObserving = false
        tracking = false
    }

    override fun describe(): String = "two_finger_pinch"

    private companion object {
        const val FINGER_COUNT = 2
        const val ASSEMBLE_TIMEOUT_MS = 400L
        const val GESTURE_TIMEOUT_MS = 1_200L
        const val REQUIRED_SCALE_CHANGE = 0.22f
    }
}
