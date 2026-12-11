package io.github.dryearth.Nanaya.workspace.systemserver

import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.SurfaceControl
import android.view.WindowManager
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.dryearth.Nanaya.workspace.workspace.FloatingPipLayer
import io.github.dryearth.Nanaya.workspace.workspace.SystemServerWorkspaceBridge
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer

/** Keep panels in their stable system layer and place native floating tasks above them. */
class NativeFloatingWindowLayerHooker : XposedInterface.Hooker {
    private data class TaskLayer(
        val surface: SurfaceControl,
        val originalLayer: Int,
        val originalRelativeTo: SurfaceControl?,
        var anchor: SurfaceControl,
        var layer: Int,
    )

    private val taskLayers = WeakHashMap<Any, TaskLayer>()
    private val methods = ConcurrentHashMap<String, Method>()
    private val fields = ConcurrentHashMap<String, Field>()
    private val setRelativeLayer by lazy {
        SurfaceControl.Transaction::class.java.getDeclaredMethod("setRelativeLayer",
            SurfaceControl::class.java, SurfaceControl::class.java, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
    }
    private var reportedFailure = false
    private val observationRequested = AtomicBoolean(false)
    private val observationHandler by lazy { Handler(Looper.getMainLooper()) }
    private var workspaceObserver: ContentObserver? = null
    @Volatile private var workspaceActive: Boolean? = null
    private var backdrop: SurfaceControl? = null

    override fun intercept(chain: XposedInterface.Chain): Any? {
        val result = chain.proceed()
        // prepareSurfaces runs for unrelated apps too. This is an in-memory read;
        // settings IPC and subscription work run outside the WM traversal/lock.
        runCatching {
            val display = chain.thisObject ?: return@runCatching
            if (call(display, "getDisplayId") != 0) return@runCatching
            val transaction = call(display, "getPendingTransaction") as? SurfaceControl.Transaction ?: return@runCatching
            try {
                if (workspaceActive != false || taskLayers.isNotEmpty()) {
                    adjustDisplayLayers(display, transaction)
                }
            } finally {
                // The host bridge must initialize and restore even with the workspace closed.
                ControlAreaVideoController.prepare(display, transaction, this)
            }
            updateBackdrop(display, transaction)
        }.onFailure {
            if (!reportedFailure) {
                reportedFailure = true
                WorkspaceLog.warn("native_floating_layer", "Native layer adjustment unavailable", it)
            }
        }
        return result
    }

    internal fun adjustDisplayLayers(
        display: Any,
        transaction: SurfaceControl.Transaction,
        workspaceConfirmedActive: Boolean = false,
    ) {
        startWorkspaceObservation(display)
        if (workspaceActive == false && !workspaceConfirmedActive) {
            restoreTaskLayers(transaction)
            return
        }
        val anchor = findPanelAnchor(display)
        if (anchor == null) {
            restoreTaskLayers(transaction)
            return
        }
        val displayBounds = call(display, "getBounds") as? android.graphics.Rect
        val roots = mutableListOf<Any>()
        call(display, "forAllTasks", Consumer<Any> { task ->
            if (!isFloating(task, displayBounds)) return@Consumer
            // A cold notification launch has a requested-visible task before
            // its first application/splash buffer is ready. Keep a pinned task's
            // order even while Shell temporarily replaces its visible surface.
            if (!isPinned(task) && call(task, "isVisible") != true &&
                call(task, "isVisibleRequested") != true) return@Consumer
            val candidate = call(task, "getRootTask") ?: task
            // Notification animations can temporarily put the floating task
            // under HOME. Never lift the whole fullscreen background with it.
            val root = if (isPinned(task)) candidate.takeIf(::isPinned) ?: task
                else candidate.takeIf { isFloating(it, displayBounds) } ?: task
            if (ControlAreaVideoController.ownsTask(root)) return@Consumer
            if (roots.none { it === root }) roots.add(root)
        }, false)
        restoreTaskLayers(transaction) { task -> roots.none { it === task } }
        roots.forEachIndexed { index, task ->
            val surface = call(task, "getSurfaceControl") as? SurfaceControl ?: return@forEachIndexed
            if (!surface.isValid) return@forEachIndexed
            val existing = taskLayers[task]?.takeIf { ownsTaskLayer(task, it) }
            val layer = index + 1
            val saved = existing ?: TaskLayer(surface,
                field(task, "mLastLayer") as? Int ?: return@forEachIndexed,
                field(task, "mLastRelativeToLayer") as? SurfaceControl, anchor, layer)
            saved.anchor = anchor
            saved.layer = layer
            taskLayers[task] = saved
            call(task, "assignRelativeLayer", transaction, anchor, layer, true)
        }
    }

    internal fun pinnedMotionLayer(task: Any): FloatingPipLayer? {
        val saved = taskLayers[task] ?: return null
        if (!saved.surface.isValid || !saved.anchor.isValid || !ownsTaskLayer(task, saved)) return null
        return FloatingPipLayer(saved.surface, saved.anchor, saved.layer)
    }

    internal fun raisePinnedAnimation(
        display: Any,
        task: Any,
        transaction: SurfaceControl.Transaction,
        leash: SurfaceControl,
    ) {
        val root = call(task, "getRootTask")?.takeIf(::isPinned) ?: task
        if (!leash.isValid || ControlAreaVideoController.ownsTask(root)) return
        val saved = taskLayers[root]
        val anchor = saved?.anchor?.takeIf { it.isValid } ?: findPanelAnchor(display) ?: return
        setRelativeLayer.invoke(transaction, leash, anchor, saved?.layer ?: 1)
    }

    internal fun finishPinnedAnimation(task: Any, transaction: SurfaceControl.Transaction) {
        val saved = taskLayers[task] ?: return
        if (workspaceActive == false || ControlAreaVideoController.ownsTask(task) || !isPinned(task) ||
            !saved.anchor.isValid || !saved.surface.isValid) return
        // WM finishes by assigning the display's normal layers. Restore the
        // workspace-relative order after those assignments, in the same commit.
        if (call(task, "getSurfaceControl") === saved.surface) {
            setRelativeLayer.invoke(transaction, saved.surface, saved.anchor, saved.layer)
        }
    }

    private fun findPanelAnchor(display: Any): SurfaceControl? {
        var anchor: SurfaceControl? = null
        // Workspace panels keep their own system order. Use the highest visible
        // panel with a valid token surface as the common relative-layer anchor.
        call(display, "forAllWindows", Consumer<Any> { window ->
            if (anchor != null) return@Consumer
            val attrs = field(window, "mAttrs") as? WindowManager.LayoutParams
            if (attrs?.packageName != "com.android.systemui" ||
                attrs.title?.toString() !in PANEL_TITLES || call(window, "isVisible") != true) return@Consumer
            anchor = field(window, "mToken")?.let { call(it, "getSurfaceControl") as? SurfaceControl }
                ?.takeIf { it.isValid }
        }, true)
        return anchor
    }

    private fun ownsTaskLayer(task: Any, saved: TaskLayer): Boolean =
        call(task, "getSurfaceControl") === saved.surface &&
            field(task, "mLastRelativeToLayer") === saved.anchor &&
            field(task, "mLastLayer") == saved.layer

    private fun restoreTaskLayers(
        transaction: SurfaceControl.Transaction,
        shouldRestore: (Any) -> Boolean = { true },
    ) {
        taskLayers.entries.toList().forEach { (task, saved) ->
            if (!shouldRestore(task)) return@forEach
            if (!saved.surface.isValid || !ownsTaskLayer(task, saved)) {
                // WM may already have assigned a newer native layer or replaced the surface.
                taskLayers.remove(task)
                return@forEach
            }
            val relativeTo = saved.originalRelativeTo?.takeIf { it.isValid }
            if (relativeTo != null) {
                call(task, "assignRelativeLayer", transaction, relativeTo, saved.originalLayer, true)
            } else {
                call(task, "assignLayer", transaction, saved.originalLayer)
            }
            // assignLayer can be deferred by TransitionController. Keep ownership
            // until a later native prepareSurfaces pass actually restores the layer.
            if (!ownsTaskLayer(task, saved)) taskLayers.remove(task)
        }
    }

    /** One opaque dark layer just below the task area: a stable background for the
      * glass panels that also hides the wallpaper/starting-window surfaces WMS
      * lights up in the gap of every cross-display exchange. */
    private fun updateBackdrop(display: Any, transaction: SurfaceControl.Transaction) {
        if (workspaceActive != true) {
            val existing = backdrop ?: return
            // Keep the layer while the exit animation still shows workspace panels.
            if (findPanelAnchor(display) != null) return
            runCatching { call(transaction, "remove", existing) }
            existing.release()
            backdrop = null
            WorkspaceLog.info("native_floating_layer", "Removed dark workspace backdrop")
            return
        }
        val taskArea = call(display, "getDefaultTaskDisplayArea") ?: return
        val taskSurface = call(taskArea, "getSurfaceControl") as? SurfaceControl ?: return
        if (!taskSurface.isValid) return
        var layer = backdrop?.takeIf { it.isValid }
        if (layer == null) {
            val parent = call(display, "getSurfaceControl") as? SurfaceControl ?: return
            if (!parent.isValid) return
            val bounds = call(display, "getBounds") as? Rect ?: return
            // A square crop covers both rotations; the panel clips the rest.
            val side = maxOf(bounds.width(), bounds.height())
            val created = runCatching {
                SurfaceControl.Builder().setName("NanayaWorkspaceBackdrop").setParent(parent)
                    .also { call(it, "setColorLayer") }
                    .build()
            }.getOrNull() ?: return
            runCatching {
                call(transaction, "show", created)
                call(transaction, "setColor", created, BACKDROP_COLOR)
                cropBackdrop(transaction, created, Rect(0, 0, side, side))
            }.onFailure {
                created.release()
                WorkspaceLog.warn("native_floating_layer", "Dark backdrop unavailable", it)
                return
            }
            backdrop = created
            layer = created
            WorkspaceLog.info("native_floating_layer", "Installed dark workspace backdrop")
        }
        // Rebind every pass: WM reassigns display-area layers on rotation/config changes.
        runCatching { setRelativeLayer.invoke(transaction, layer, taskSurface, -1) }
    }

    private fun cropBackdrop(transaction: SurfaceControl.Transaction, layer: SurfaceControl, crop: Rect) {
        runCatching { call(transaction, "setCrop", layer, crop) }
            .recoverCatching { call(transaction, "setWindowCrop", layer, crop) }
            .getOrThrow()
    }

    private fun startWorkspaceObservation(display: Any) {
        if (observationRequested.get()) return
        val service = field(display, "mWmService") ?: field(display, "mAtmService") ?: return
        val context = field(service, "mContext") as? Context ?: return
        if (!observationRequested.compareAndSet(false, true)) return
        observationHandler.post {
            runCatching {
                workspaceObserver = SystemServerWorkspaceBridge.observeWorkspaceActive(
                    context, observationHandler,
                ) { workspaceActive = it }
            }.onFailure {
                // Unknown state keeps the path gated by visible workspace panels.
                workspaceActive = null
                WorkspaceLog.warn("native_floating_layer", "Activity observer unavailable; keeping fallback", it)
            }
        }
    }

    private fun isFloating(task: Any, displayBounds: Rect? = null): Boolean {
        val mode = call(task, "getWindowingMode") as? Int
        if (mode == 5 || mode == 2) return true // Freeform and picture-in-picture.
        // Split-screen panes must keep their native order; the workspace panels
        // stay above them just like a fullscreen task.
        if (mode == 3 || mode == 4) return false
        val config = call(task, "getConfiguration") as? Configuration
        val extra = config?.let { field(it, "mOplusExtraConfiguration") }
        if (extra != null) return call(extra, "getScenario") in setOf(1, 2)
        // AOSP has no Oplus scenario marker. A floating window normally reports
        // WINDOWING_MODE_FREEFORM, but a few ROMs keep FULLSCREEN and only shrink
        // the bounds. Require a standard activity covering at most half the
        // display, so a fullscreen task (including status/nav bar insets) is
        // never lifted above the workspace panels.
        if (mode != 1 && mode != 0) return false
        val bounds = call(task, "getBounds") as? Rect ?: return false
        if (displayBounds == null || displayBounds.isEmpty || bounds.isEmpty) return false
        if (call(task, "getActivityType") != 1) return false
        val displayArea = displayBounds.width().toLong() * displayBounds.height()
        val taskArea = bounds.width().toLong() * bounds.height()
        return bounds.width() < displayBounds.width() &&
            bounds.height() < displayBounds.height() &&
            taskArea * 2 <= displayArea
    }

    private fun isPinned(task: Any): Boolean = call(task, "getWindowingMode") == 2

    private fun field(target: Any, name: String): Any? {
        val key = "${target.javaClass.name}#$name"
        val member = fields[key] ?: generateSequence(target.javaClass as Class<*>?) { it.superclass }
            .mapNotNull { runCatching { it.getDeclaredField(name) }.getOrNull() }
            .firstOrNull()?.apply { isAccessible = true; fields[key] = this } ?: return null
        return member.get(target)
    }

    private fun call(target: Any, name: String, vararg args: Any): Any? {
        val key = "${target.javaClass.name}#$name/${args.joinToString { it.javaClass.name }}"
        val method = methods[key] ?: generateSequence(target.javaClass as Class<*>?) { it.superclass }
            .flatMap { it.declaredMethods.asSequence() }.first { method ->
                method.name == name && method.parameterTypes.size == args.size &&
                    method.parameterTypes.indices.all { i ->
                        val type = method.parameterTypes[i]
                        type.isInstance(args[i]) ||
                            (type == Int::class.javaPrimitiveType && args[i] is Int) ||
                            (type == Boolean::class.javaPrimitiveType && args[i] is Boolean)
                    }
            }.apply { isAccessible = true; methods[key] = this }
        return method.invoke(target, *args)
    }

    private companion object {
        val PANEL_TITLES = setOf("NanayaWorkspaceTopBar", "NanayaWorkspaceSidebar", "NanayaWorkspaceContentPanel")
        // Near-black with a cool lift so glass edge highlights stay visible.
        val BACKDROP_COLOR = floatArrayOf(0.05f, 0.05f, 0.058f)
    }
}
