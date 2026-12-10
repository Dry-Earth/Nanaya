package io.github.dryearth.Nanaya.workspace.launcher

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Process
import android.os.UserHandle
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.dryearth.Nanaya.workspace.systemui.SystemDialogLayoutController
import io.github.dryearth.Nanaya.workspace.xposed.HookGuard
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method

/**
 * AOSP launcher (com.android.launcher3 / com.android.launcher, quickstep) hook.
 * Replaces the ColorOS-specific launcher hook with only the generic parts that
 * apply to the AOSP launcher on LineageOS 24.
 */
object AospLauncherHook {
    fun install(module: XposedModule, packageName: String, classLoader: ClassLoader) {
        HookGuard.run("launcher_menu_geometry") { LauncherMenuGeometryController.install(module, classLoader) }
        HookGuard.run("launcher_shortcut_menu") { LauncherShortcutMenuController.install(module) }
        HookGuard.run("launcher_dialog_layout") {
            Class.forName("android.view.WindowManagerGlobal").declaredMethods
                .filter { method ->
                    method.name in setOf("addView", "updateViewLayout") &&
                        method.parameterTypes.firstOrNull() == View::class.java
                }
                .forEach { method ->
                    method.isAccessible = true
                    module.hook(method).intercept(object : XposedInterface.Hooker {
                        override fun intercept(chain: XposedInterface.Chain): Any? {
                            val view = chain.getArg(0) as? View
                            val params = chain.args.getOrNull(1) as? WindowManager.LayoutParams
                            if (view != null && params != null &&
                                LauncherPackageResolver.isCurrentHome(view.context)
                            ) {
                                HookGuard.run("launcher_dialog_layout_apply") {
                                    LauncherShortcutMenuController.beforeLayout(params)
                                    SystemDialogLayoutController.beforeLayout(
                                        view, params, includeApplicationDialogs = true,
                                    )
                                }
                            }
                            return chain.proceed()
                        }
                    })
                }
        }
        HookGuard.run("launcher_recent_task_selection") {
            val recents = classLoader.loadClass("com.android.quickstep.views.RecentsView")
            listOf(
                recents.getDeclaredMethod("onAttachedToWindow"),
                recents.getDeclaredMethod("setOverviewStateEnabled", Boolean::class.javaPrimitiveType),
            ).forEach { method ->
                method.isAccessible = true
                module.hook(method).intercept(object : XposedInterface.Hooker {
                    override fun intercept(chain: XposedInterface.Chain): Any? {
                        val result = chain.proceed()
                        (chain.thisObject as? View)?.let(LauncherRecentTaskSelection::observe)
                        return result
                    }
                })
            }
        }
        HookGuard.run("launcher_hooks") {
            val onPostResume = Activity::class.java.getDeclaredMethod("onPostResume")
            val dispatchTouchEvent = Activity::class.java.getDeclaredMethod(
                "dispatchTouchEvent",
                MotionEvent::class.java,
            )
            onPostResume.isAccessible = true
            dispatchTouchEvent.isAccessible = true
            module.hook(onPostResume).intercept(LauncherLifecycleHooker(module))
            module.hook(dispatchTouchEvent).intercept(LauncherTouchHooker())
            Instrumentation::class.java.declaredMethods
                .filter { method ->
                    method.name == "execStartActivity" &&
                        method.parameterTypes.any { it == Intent::class.java }
                }
                .forEach { method ->
                    method.isAccessible = true
                    module.hook(method).intercept(LauncherStartActivityHooker())
                }
            WorkspaceLog.info("launcher_hooks", "Public Activity hooks installed for $packageName")
        }
    }
}

class LauncherStartActivityHooker : XposedInterface.Hooker {
    override fun intercept(chain: XposedInterface.Chain): Any? {
        val intent = chain.args.firstOrNull { it is Intent } as? Intent
        val context = chain.args.firstOrNull { it is Context } as? Context
        val targetUser = chain.args.firstOrNull { it is UserHandle } as? UserHandle
            ?: Process.myUserHandle()
        if (intent != null && context != null &&
            LauncherRuntime.redirectActivityLaunch(context, intent, targetUser)
        ) {
            return null
        }
        return chain.proceed()
    }
}

class LauncherLifecycleHooker(private val module: XposedModule) : XposedInterface.Hooker {
    private val configurationMethods = mutableSetOf<Method>()

    override fun intercept(chain: XposedInterface.Chain): Any? {
        val activity = chain.thisObject as? Activity
        val result = chain.proceed()
        if (activity != null) {
            HookGuard.run("launcher_configuration_install") {
                installConfigurationHook(activity)
            }
            HookGuard.run("launcher_lifecycle") {
                LauncherRuntime.onHomeResumed(activity)
            }
        }
        return result
    }

    private fun installConfigurationHook(activity: Activity) {
        if (!LauncherPackageResolver.isWorkspaceSurface(activity)) return
        val method = activity.javaClass.getMethod("onConfigurationChanged", Configuration::class.java)
        if (method in configurationMethods) return
        method.isAccessible = true
        module.hook(method).intercept(object : XposedInterface.Hooker {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                (chain.thisObject as? Activity)?.let { target ->
                    HookGuard.run("launcher_configuration") {
                        LauncherTransformController.prepareForConfigurationChange(target)
                    }
                }
                return chain.proceed()
            }
        })
        configurationMethods += method
    }
}

class LauncherTouchHooker : XposedInterface.Hooker {
    override fun intercept(chain: XposedInterface.Chain): Any? {
        val activity = chain.thisObject as? Activity
        if (activity != null && LauncherPackageResolver.isAssistantScreen(activity)) {
            return chain.proceed()
        }
        val event = chain.getArg(0) as? MotionEvent
        val transform = LauncherTransformController.mapToContent(event)
        return try {
            chain.proceed()
        } finally {
            LauncherTransformController.mapToScreen(event, transform)
        }
    }
}
