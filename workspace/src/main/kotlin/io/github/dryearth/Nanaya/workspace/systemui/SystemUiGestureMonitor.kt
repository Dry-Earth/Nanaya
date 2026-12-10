package io.github.dryearth.Nanaya.workspace.systemui

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityManager
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.dryearth.Nanaya.workspace.workspace.SidebarSide
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean

internal data class GestureConfirmation(val side: SidebarSide?, val activate: Boolean?)

/**
 * System-level gesture monitor ported from Panes: it subscribes to the default
 * display's non-exclusive gesture input via `InputManagerGlobal.monitorGestureInput`
 * (instead of hooking `PointerEventDispatcher`) and feeds events to the status-bar
 * swipe and two-finger pinch recognizers. On confirmation it pilfers the contact
 * stream and hands the decision back through [onConfirmed].
 */
internal object SystemUiGestureMonitor {
    private val installed = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var onConfirmed: ((GestureConfirmation) -> Unit)? = null

    private var statusBarDetector: StatusBarSwipeGestureDetector? = null
    private var pinchDetector: TwoFingerPinchDetector? = null
    private var monitorObj: Any? = null
    private var receiverObj: Any? = null
    private var pilferPointers: Method? = null
    private var accessibilityManager: AccessibilityManager? = null
    private val screenSize = Point()

    fun install(context: Context, onConfirmed: (GestureConfirmation) -> Unit) {
        this.onConfirmed = onConfirmed
        if (!installed.compareAndSet(false, true)) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { installOnMain(context) }
        } else {
            installOnMain(context)
        }
    }

    private fun installOnMain(context: Context) {
        runCatching {
            val density = context.resources.displayMetrics.density
            val manager = context.getSystemService(DisplayManager::class.java)
                ?: error("DisplayManager unavailable")
            val display = manager.getDisplay(Display.DEFAULT_DISPLAY)
                ?: error("Default display unavailable")
            display.getRealSize(screenSize)
            accessibilityManager = context.getSystemService(AccessibilityManager::class.java)

            statusBarDetector = StatusBarSwipeGestureDetector(density, resolveStatusBarHeight(context))
            val minimumSpan = maxOf(
                24f * density,
                ViewConfiguration.get(context).scaledTouchSlop * 2f,
            )
            pinchDetector = TwoFingerPinchDetector(minimumSpan)

            manager.registerDisplayListener(
                object : DisplayManager.DisplayListener {
                    override fun onDisplayAdded(displayId: Int) = Unit
                    override fun onDisplayRemoved(displayId: Int) = Unit
                    override fun onDisplayChanged(displayId: Int) {
                        if (displayId == Display.DEFAULT_DISPLAY) {
                            runCatching { display.getRealSize(screenSize) }
                        }
                    }
                },
                mainHandler,
            )

            val inputManagerGlobalClass = Class.forName("android.hardware.input.InputManagerGlobal")
            val inputManager = inputManagerGlobalClass.getMethod("getInstance").invoke(null)
            val monitorMethod = inputManagerGlobalClass.getMethod(
                "monitorGestureInput",
                String::class.java,
                Int::class.javaPrimitiveType,
            )
            val monitor = checkNotNull(
                monitorMethod.invoke(inputManager, MONITOR_NAME, Display.DEFAULT_DISPLAY),
            )
            monitorObj = monitor
            pilferPointers = monitor.javaClass.getMethod("pilferPointers")
            val inputChannel = monitor.javaClass.getMethod("getInputChannel").invoke(monitor)

            val receiverClass = Class.forName(
                "android.view.BatchedInputEventReceiver\$SimpleBatchedInputEventReceiver",
            )
            val listenerClass = Class.forName(
                "android.view.BatchedInputEventReceiver\$SimpleBatchedInputEventReceiver\$InputEventListener",
            )
            val inputChannelClass = Class.forName("android.view.InputChannel")

            val handler = InvocationHandler { proxy, method, args ->
                when (method.name) {
                    "onInputEvent" -> {
                        val event = args?.firstOrNull() as? InputEvent
                        event is MotionEvent && dispatch(event)
                    }
                    "toString" -> MONITOR_LISTENER_NAME
                    "equals" -> proxy === args?.firstOrNull()
                    "hashCode" -> System.identityHashCode(proxy)
                    else -> null
                }
            }
            val listener = Proxy.newProxyInstance(
                listenerClass.classLoader,
                arrayOf(listenerClass),
                handler,
            )
            val receiver = receiverClass.getConstructor(
                inputChannelClass,
                Looper::class.java,
                Choreographer::class.java,
                listenerClass,
            ).newInstance(
                inputChannel,
                Looper.getMainLooper(),
                Choreographer.getInstance(),
                listener,
            )
            receiverClass.getMethod("setBatchingEnabled", Boolean::class.javaPrimitiveType)
                .invoke(receiver, false)
            // Keep a strong reference: InputEventReceiver's native peer holds only a
            // WeakReference to the Java object, so the receiver would be GC'd here.
            receiverObj = receiver

            WorkspaceLog.info(
                "gesture_monitor",
                "Installed default-display gesture monitor ${screenSize.x}x${screenSize.y}",
            )
        }.onFailure { error ->
            installed.set(false)
            WorkspaceLog.warn("gesture_monitor", "Unable to install gesture monitor", error)
        }
    }

    private fun dispatch(event: MotionEvent): Boolean {
        val statusBar = statusBarDetector ?: return false
        val pinch = pinchDetector ?: return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            WorkspaceLog.debug(
                "gesture_monitor",
                "down source=${event.source} raw=${event.rawX.toInt()},${event.rawY.toInt()} " +
                    "screen=${screenSize.x}x${screenSize.y}",
            )
        }
        if (!event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return false

        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            statusBar.reset()
            pinch.reset()
        }

        if (!SystemUiRuntime.isGestureInputAllowed()) {
            statusBar.reset()
            pinch.reset()
            return false
        }

        val statusBarEnabled = SystemUiRuntime.isStatusBarGestureEnabled()
        val pinchEnabled = SystemUiRuntime.isTwoFingerGestureEnabled()
        val touchExploration = accessibilityManager?.isTouchExplorationEnabled == true

        val detectors = buildList {
            if (statusBarEnabled) add(statusBar)
            if (pinchEnabled) add(pinch)
        }

        for (detector in detectors) {
            if (detector === pinch && touchExploration) continue
            if (action != MotionEvent.ACTION_DOWN && !detector.observing) continue
            val result = detector.observe(event, screenSize.x, screenSize.y)
            if (result is GestureResult.Abandoned || result is GestureResult.Confirmed) {
                WorkspaceLog.debug(
                    "gesture_monitor",
                    "${detector.describe()} result=$result raw=${event.rawX.toInt()},${event.rawY.toInt()}",
                )
            }
            if (result is GestureResult.Confirmed) {
                WorkspaceLog.info(
                    "gesture_monitor",
                    "Confirmed ${detector.describe()} side=${result.side} activate=${result.activate}",
                )
                detectors.filter { it !== detector }.forEach { it.reset() }
                runCatching { pilferPointers?.invoke(monitorObj) }
                val confirmation = GestureConfirmation(result.side, result.activate)
                mainHandler.post { onConfirmed?.invoke(confirmation) }
                return true
            }
        }
        return false
    }

    private fun resolveStatusBarHeight(context: Context): Float {
        val resources = context.resources
        val resourceId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resourceId != 0) {
            resources.getDimension(resourceId)
        } else {
            40f * resources.displayMetrics.density
        }
    }

    private const val MONITOR_NAME = "NanayaWorkspace-gesture-monitor"
    private const val MONITOR_LISTENER_NAME = "NanayaWorkspaceGestureInputListener"
}
