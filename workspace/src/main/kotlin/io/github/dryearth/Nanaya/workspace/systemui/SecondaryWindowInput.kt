package io.github.dryearth.Nanaya.workspace.systemui

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputEvent
import android.view.MotionEvent
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import java.lang.reflect.Method

/**
 * Forwards panel touches into the secondary virtual display.
 *
 * The panel window lives on display 0, so the interactive secondary window
 * receives its input by re-targeting scaled copies of the touch stream. This
 * runs inside SystemUI, which holds INJECT_EVENTS.
 */
internal object SecondaryWindowInput {
    private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0

    private var resolved = false
    private var inputManager: InputManager? = null
    private var injectMethod: Method? = null
    private var setDisplayMethod: Method? = null

    private fun resolve(context: Context) {
        if (resolved) return
        resolved = true
        runCatching {
            val manager = context.getSystemService(InputManager::class.java) ?: return@runCatching
            inputManager = manager
            injectMethod = manager.javaClass.getMethod(
                "injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType,
            )
            setDisplayMethod = InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
        }.onFailure {
            inputManager = null
            injectMethod = null
            setDisplayMethod = null
            WorkspaceLog.warn("secondary_window", "Touch injection unavailable", it)
        }
    }

    fun inject(
        context: Context,
        event: MotionEvent,
        displayId: Int,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
    ): Boolean {
        resolve(context)
        val manager = inputManager ?: return false
        val inject = injectMethod ?: return false
        val setDisplay = setDisplayMethod ?: return false
        return runCatching {
            val pointerCount = event.pointerCount
            val properties = Array(pointerCount) { index ->
                MotionEvent.PointerProperties().apply { event.getPointerProperties(index, this) }
            }
            val coords = Array(pointerCount) { index ->
                MotionEvent.PointerCoords().apply {
                    event.getPointerCoords(index, this)
                    x = (x - offsetX) / scale
                    y = (y - offsetY) / scale
                }
            }
            val injected = MotionEvent.obtain(
                event.downTime, event.eventTime, event.action, pointerCount, properties, coords,
                event.metaState, event.buttonState,
                event.xPrecision, event.yPrecision, event.deviceId, event.edgeFlags,
                event.source, event.flags,
            )
            try {
                setDisplay.invoke(injected, displayId)
                inject.invoke(manager, injected, INJECT_INPUT_EVENT_MODE_ASYNC) == true
            } finally {
                injected.recycle()
            }
        }.onFailure {
            WorkspaceLog.warn("secondary_window", "Touch injection failed display=$displayId", it)
        }.getOrDefault(false)
    }
}
