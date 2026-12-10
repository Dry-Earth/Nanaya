package io.github.dryearth.Nanaya.workspace.systemui

import android.app.ActivityManager
import android.graphics.Rect
import android.os.Bundle
import android.os.IBinder
import android.util.ArrayMap
import android.view.Display
import android.view.SurfaceControl
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.dryearth.Nanaya.workspace.framework.TaskInfoCompat
import io.github.dryearth.Nanaya.workspace.framework.TaskSurfaceCompat
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.dryearth.Nanaya.workspace.workspace.WorkspaceGeometry
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Proxy

internal object WorkspaceRecentsTransitionHook {
    private const val TRANSIT_OPEN = 1
    private const val TRANSIT_TO_FRONT = 3
    private const val MODE_OPEN = 1
    private const val MODE_CLOSE = 2
    private const val MODE_TO_FRONT = 3
    private const val MODE_TO_BACK = 4

    private class Card(
        val id: Int, val surface: SurfaceControl, val info: Any?,
        val finish: SurfaceControl.Transaction, val opening: Boolean,
    )

    /**
     * ColorOS exposes the task a recents transition started from through
     * OplusTransitionExtendedInfo. AOSP has neither the shell animation manager
     * nor that class, so this block is resolved optionally and the hook falls back
     * to the task surfaces the workspace already owns.
     */
    private class OemRecentsExt(
        val extField: Field,
        val extendedInfo: Method,
        val taskIdStartFromRecents: Method,
    ) {
        fun openingTaskId(info: Any): Int? = runCatching {
            val data = extendedInfo.invoke(extField.get(info)) ?: return null
            (taskIdStartFromRecents.invoke(data) as? Int)?.takeIf { it > 0 }
        }.getOrNull()
    }

    fun install(module: XposedModule, loader: ClassLoader) {
        val shell = loader.loadClass("com.android.wm.shell.transition.Transitions")
        val observerType = loader.loadClass("com.android.wm.shell.transition.Transitions\$TransitionObserver")
        val infoType = loader.loadClass("android.window.TransitionInfo")
        val changeType = loader.loadClass("android.window.TransitionInfo\$Change")
        val transaction = SurfaceControl.Transaction::class.java
        val tokenType = IBinder::class.java
        // ColorOS renamed the entrypoint; AOSP keeps onTransitionReady. Prefer the
        // AOSP method and only fall back to the OEM name when it is absent.
        val ready = listOf("onTransitionReady", "onTransitionReadyInner").firstNotNullOfOrNull { name ->
            runCatching {
                shell.getDeclaredMethod(name, tokenType, infoType, transaction, transaction)
                    .apply { isAccessible = true }
            }.getOrNull()
        } ?: run {
            WorkspaceLog.warn("workspace_recents_handoff", "Shell transition entrypoint unavailable")
            return
        }
        val register = shell.getDeclaredMethod("registerObserver", observerType)
        val recentsType = runCatching {
            shell.getField("TRANSIT_START_RECENTS_TRANSITION").getInt(null)
        }.getOrDefault(Int.MIN_VALUE)
        val getType = infoType.getMethod("getType")
        val getChanges = infoType.getMethod("getChanges")
        val taskInfo = changeType.getMethod("getTaskInfo")
        val mode = changeType.getMethod("getMode")
        val surface = changeType.getMethod("getLeash")
        val startRotation = changeType.getMethod("getStartRotation")
        val endRotation = changeType.getMethod("getEndRotation")
        val sameSurface = SurfaceControl::class.java.getMethod("isSameSurface", SurfaceControl::class.java)
        val oem = runCatching {
            val ext = infoType.getField("mExt")
            val extendedInfo = ext.type.getMethod("getExtendedInfo")
            val fromRecents = loader.loadClass("android.window.OplusTransitionExtendedInfo")
                .getMethod("getTaskIdStartFromRecents")
            OemRecentsExt(ext, extendedInfo, fromRecents)
        }.getOrNull()
        val recentStart = runCatching {
            loader.loadClass("com.android.wm.shell.transition.AdaptiveSmoothShellAnimManager")
                .getDeclaredMethod("hookRecentStart", Bundle::class.java, infoType,
                    ArrayMap::class.java, transaction, transaction)
                .apply { isAccessible = true }
        }.getOrNull()

        // These callbacks run on Shell's transition executor. Merged transitions finish with their owner.
        val cards = mutableMapOf<IBinder, MutableList<Card>>()
        fun observeReady(token: IBinder, info: Any, start: SurfaceControl.Transaction, finish: SurfaceControl.Transaction) {
            val type = getType.invoke(info)
            val opening = type == TRANSIT_TO_FRONT || type == TRANSIT_OPEN
            if (!opening && type != recentsType) return
            val geometry = SystemUiRuntime.cardAnimationGeometry() ?: return
            val changes = getChanges.invoke(info) as List<*>
            if (opening) {
                val openingId = oem?.openingTaskId(info)
                for (change in changes.filterNotNull()) {
                    val task = taskInfo.invoke(change) as? ActivityManager.RunningTaskInfo ?: continue
                    // Without OEM metadata only a task the workspace already presents
                    // can be identified as coming back into the main area.
                    val eligible = if (openingId != null) {
                        task.taskId == openingId && mode.invoke(change) in setOf(MODE_OPEN, MODE_TO_FRONT)
                    } else {
                        TaskSurfaceCompat.ownsMainTask(task.taskId) &&
                            mode.invoke(change) in setOf(MODE_OPEN, MODE_TO_FRONT)
                    }
                    if (!eligible || !isFullscreenMainTask(task, change, startRotation, endRotation, geometry)) continue
                    val leash = surface.invoke(change) as SurfaceControl
                    if (!leash.isValid) continue
                    val card = Card(task.taskId, leash, info, finish, true)
                    cards.getOrPut(token) { mutableListOf() }.add(card)
                    if (openingId != null) {
                        // ColorOS starts the leash at identity and fits it into the
                        // workspace on finish.
                        TaskSurfaceCompat.startCardAnimation(card.id, card, start, leash, null, geometry)
                    } else {
                        // AOSP: leave the start frame to Shell's own recents animation;
                        // only take ownership so the finish frame lands in the content area.
                        TaskSurfaceCompat.trackCardAnimation(card.id, card)
                    }
                }
                return
            }
            for (change in changes.filterNotNull()) {
                val task = taskInfo.invoke(change) as? ActivityManager.RunningTaskInfo ?: continue
                if (!TaskSurfaceCompat.ownsMainTask(task.taskId) ||
                    mode.invoke(change) !in setOf(MODE_CLOSE, MODE_TO_BACK)) continue
                if (!isFullscreenMainTask(task, change, startRotation, endRotation, geometry)) continue
                val leash = surface.invoke(change) as SurfaceControl
                if (!leash.isValid) continue
                if (oem != null) {
                    // ColorOS re-parents the task under an animation surface reported
                    // by hookRecentStart; store the card for that callback.
                    cards.getOrPut(token) { mutableListOf() }.add(Card(task.taskId, leash, info, finish, false))
                } else {
                    // AOSP has no animation-surface map. Keep the already fitted frame
                    // on the task leash so the recents animation starts from the
                    // workspace content rect instead of fullscreen identity.
                    TaskSurfaceCompat.holdCardFrame(start, leash, geometry)
                }
            }
        }
        val observer = Proxy.newProxyInstance(loader, arrayOf(observerType)) { proxy, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                "toString" -> "NanayaWorkspace Recents observer"
                else -> {
                    runCatching {
                        val token = args?.firstOrNull() as? IBinder ?: return@runCatching
                        when (method.name) {
                            "onTransitionReady" -> observeReady(token, args[1], args[2] as SurfaceControl.Transaction,
                                args[3] as SurfaceControl.Transaction)
                            "onTransitionMerged" -> cards.remove(token)?.let {
                                cards.getOrPut(args[1] as IBinder) { mutableListOf() }.addAll(it)
                            }
                            "onTransitionFinished" -> cards.remove(token)?.let { finished ->
                                val geometry = runCatching { SystemUiRuntime.cardAnimationGeometry() }.getOrNull()
                                finished.forEach { card ->
                                    runCatching {
                                        TaskSurfaceCompat.finishCardAnimation(card.id, card, card.finish, card.surface,
                                            geometry, card.opening && args[1] != true)
                                    }.onFailure { WorkspaceLog.warn("workspace_recents_handoff", "Unable to settle task ${card.id}", it) }
                                }
                                SystemUiRuntime.onTasksChanged()
                            }
                        }
                    }.onFailure { WorkspaceLog.warn("workspace_recents_handoff", "Card transition callback failed", it) }
                    null
                }
            }
        }
        if (recentStart != null) {
            module.hook(recentStart).intercept(object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    runCatching {
                        val info = chain.getArg(1)
                        val map = chain.getArg(2) as? Map<*, *> ?: return@runCatching
                        val start = chain.getArg(3) as SurfaceControl.Transaction
                        val geometry = SystemUiRuntime.cardAnimationGeometry() ?: return@runCatching
                        for (group in cards.values) for (card in group) {
                            if (card.opening || card.info !== info) continue
                            val parent = map[card.surface] as? SurfaceControl ?: continue
                            if (!parent.isValid) continue
                            val animationSurface = if (sameSurface.invoke(parent, card.surface) == true) card.surface else parent
                            TaskSurfaceCompat.startCardAnimation(card.id, card, start, card.surface, animationSurface, geometry)
                        }
                    }.onFailure { WorkspaceLog.warn("workspace_recents_handoff", "Unable to fit first card frame", it) }
                    return result
                }
            })
        }
        var registered: Any? = null
        module.hook(ready).intercept(object : XposedInterface.Hooker {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (registered !== chain.thisObject) {
                    // Register before proceed so this very transition reaches the
                    // observer loop inside the original method.
                    runCatching {
                        register.invoke(chain.thisObject, observer)
                        registered = chain.thisObject
                        WorkspaceLog.info(
                            "workspace_recents_handoff",
                            "Installed recents handoff mode=${if (oem != null && recentStart != null) "oem" else "aosp"}",
                        )
                    }.onFailure { WorkspaceLog.warn("workspace_recents_handoff", "Unable to observe transitions", it) }
                }
                return chain.proceed()
            }
        })
    }

    private fun isFullscreenMainTask(
        task: ActivityManager.RunningTaskInfo,
        change: Any,
        startRotation: Method,
        endRotation: Method,
        geometry: WorkspaceGeometry,
    ): Boolean {
        if (startRotation.invoke(change) != endRotation.invoke(change)) return false
        val state = TaskInfoCompat.readWindowState(task) ?: return false
        return state.displayId == Display.DEFAULT_DISPLAY && state.windowingMode == 1 &&
            !state.vendorWindowed &&
            state.bounds == Rect(0, 0, geometry.screenWidth, geometry.screenHeight)
    }
}
