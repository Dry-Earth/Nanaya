package io.github.dryearth.Nanaya.workspace.systemserver

import android.graphics.Matrix
import android.graphics.Region
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.dryearth.Nanaya.workspace.workspace.SystemServerWorkspaceBridge

/**
 * The workspace's main task is scaled and positioned only on its compositor leash by
 * SystemUI (TaskSurfaceCompat). WindowManager never learns about that transform, so the
 * task's InputWindowHandle keeps an identity matrix and taps land at the wrong
 * window-local coordinates. Rewrite the handle's transform after population so the
 * InputDispatcher maps the scaled content back to the correct window coordinates.
 */
internal object WorkspaceMainTaskInputHook {
    private const val LOG_FEATURE = "workspace_main_task_input"

    fun install(module: XposedModule, loader: ClassLoader) {
        val monitorClass = loader.loadClass("com.android.server.wm.InputMonitor")
        val wrapperClass = loader.loadClass("com.android.server.wm.InputWindowHandleWrapper")
        val windowClass = loader.loadClass("com.android.server.wm.WindowState")
        val handleClass = loader.loadClass("android.view.InputWindowHandle")

        val populate = method(monitorClass, "populateInputWindowHandle", wrapperClass, windowClass)
        val wrapperHandle = field(wrapperClass, "mHandle")
        val wrapperChanged = field(wrapperClass, "mChanged")
        val handleTransform = field(handleClass, "transform")
        val handleTouchableRegion = field(handleClass, "touchableRegion")

        module.hook(populate).intercept(object : XposedInterface.Hooker {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val result = chain.proceed()
                runCatching {
                    val window = chain.args.getOrNull(1) ?: return@runCatching
                    val task = call(window, "getTask") ?: return@runCatching
                    if (!isFullscreenMainDisplayTask(task)) return@runCatching
                    val wrapper = chain.args.getOrNull(0) ?: return@runCatching
                    val handle = wrapperHandle.get(wrapper) ?: return@runCatching
                    val matrix = handleTransform.get(handle) as? Matrix ?: return@runCatching
                    val geometry = SystemServerWorkspaceBridge.observedActiveGeometry()
                    if (geometry == null) {
                        // The native populate never rewrites the transform, so a stale
                        // workspace frame must be cleared once the presentation ends.
                        // A fullscreen display-0 task is natively identity in steady state.
                        if (matrix.isIdentity) return@runCatching
                        matrix.reset()
                    } else {
                        // Forward window-local -> display transform, matching the leash
                        // setMatrix + setPosition applied by TaskSurfaceCompat. The
                        // InputDispatcher inverts it to recover window-local coordinates.
                        matrix.setValues(
                            floatArrayOf(
                                geometry.contentScale, 0f, geometry.contentTranslationX,
                                0f, geometry.contentScale, geometry.contentTranslationY,
                                0f, 0f, 1f,
                            ),
                        )
                    }
                    if (geometry != null && call(task, "getActivityType") == 2) {
                        // The desktop is hidden behind the workspace glass: make sure
                        // taps in the empty main area cannot reach its invisible icons.
                        (handleTouchableRegion.get(handle) as? Region)?.setEmpty()
                    }
                    // Guarantee the following setInputWindowInfoIfNeeded call submits it.
                    wrapperChanged.setBoolean(wrapper, true)
                }.onFailure { error ->
                    WorkspaceLog.warn(LOG_FEATURE, "Main task input transform unavailable", error)
                }
                return result
            }
        })
        WorkspaceLog.info(LOG_FEATURE, "Installed main task input transform correction")
    }

    private fun isFullscreenMainDisplayTask(task: Any): Boolean {
        if (call(task, "getWindowingMode") != 1) return false
        if (call(task, "getDisplayId") != 0) return false
        val configuration = call(task, "getConfiguration")
        if (configuration != null) {
            val extra = fieldValue(configuration, "mOplusExtraConfiguration")
            if (extra != null && call(extra, "getScenario") in setOf(1, 2)) return false
        }
        return true
    }

    private fun method(type: Class<*>, name: String, vararg parameters: Class<*>) =
        generateSequence(type as Class<*>?) { it.superclass }.mapNotNull {
            runCatching { it.getDeclaredMethod(name, *parameters) }.getOrNull()
        }.first().apply { isAccessible = true }

    private fun field(type: Class<*>, name: String) =
        generateSequence(type as Class<*>?) { it.superclass }.mapNotNull {
            runCatching { it.getDeclaredField(name) }.getOrNull()
        }.first().apply { isAccessible = true }

    private fun fieldValue(target: Any, name: String): Any? =
        generateSequence(target.javaClass as Class<*>?) { it.superclass }.mapNotNull {
            runCatching { it.getDeclaredField(name) }.getOrNull()
        }.firstOrNull()?.apply { isAccessible = true }?.get(target)

    private fun call(target: Any, name: String): Any? =
        generateSequence(target.javaClass as Class<*>?) { it.superclass }.flatMap {
            it.declaredMethods.asSequence()
        }.firstOrNull { it.name == name && it.parameterCount == 0 }
            ?.apply { isAccessible = true }?.invoke(target)
}
