package io.github.dryearth.Nanaya.workspace.xposed

import android.os.Build
import android.util.Log
import io.github.dryearth.Nanaya.workspace.WorkspaceModule
import io.github.dryearth.Nanaya.workspace.framework.TaskSurfaceCompat
import io.github.dryearth.Nanaya.workspace.launcher.AospLauncherHook
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.dryearth.Nanaya.workspace.safety.EmergencyDisable
import io.github.dryearth.Nanaya.workspace.safety.FeatureGate
import io.github.dryearth.Nanaya.workspace.systemserver.SystemServerHook
import io.github.dryearth.Nanaya.workspace.systemui.SystemUiHook
import io.github.dryearth.Nanaya.workspace.trigger.TriggerBroadcastContract
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam

/**
 * LSPosed entry point for Nanaya's workspace engine.
 *
 * The workspace relies on hidden WindowManager/SystemUI hooks introduced in
 * Android 15, so everything stays inert on older releases.
 */
class WorkspaceHookEntry : XposedModule() {
    override fun onModuleLoaded(param: ModuleLoadedParam) {
        super.onModuleLoaded(param)
        runCatching {
            WorkspaceModule.initialize(moduleApplicationInfo.packageName)
        }.onFailure {
            WorkspaceLog.warn("module", "Unable to resolve module package", it)
        }
        WorkspaceLog.info(
            "module",
            "WorkspaceHookEntry loaded; package=${WorkspaceModule.packageName} " +
                "systemServer=${param.isSystemServer} sdk=${Build.VERSION.SDK_INT}",
        )
        if (param.isSystemServer) {
            log(Log.INFO, LOG_TAG, "system_server module generation loaded")
        }
    }

    override fun onSystemServerStarting(param: SystemServerStartingParam) {
        if (!isSupported()) return
        log(Log.INFO, LOG_TAG, "system_server starting callback received")
        if (EmergencyDisable.isRequested() || !FeatureGate.SYSTEM_SERVER_PATCHES.defaultEnabled) {
            log(Log.WARN, LOG_TAG, "system_server hooks disabled by safety gate")
            return
        }
        SystemServerHook.install(this, param.classLoader)
    }

    override fun onPackageLoaded(param: PackageLoadedParam) {
        if (!isSupported() || !param.isFirstPackage) return
        val packageName = param.packageName
        WorkspaceLog.info("dispatcher", "Observed package=$packageName")

        when {
            packageName == "com.android.systemui" -> {
                val process = currentProcessName()
                if (process != TriggerBroadcastContract.SYSTEM_UI_PACKAGE) {
                    // Android 16 splits SystemUI into helper processes such as
                    // com.android.systemui:screenshot. They never host workspace
                    // windows, and running the full bootstrap there delays task
                    // snapshots until the frozen process misses its binder deadline.
                    WorkspaceLog.info("dispatcher", "Skipping SystemUI hooks in auxiliary process=$process")
                } else if (!EmergencyDisable.isRequested() && FeatureGate.SYSTEM_UI.defaultEnabled) {
                    TaskSurfaceCompat.initialize(param.defaultClassLoader)
                    SystemUiHook.install(this, param.defaultClassLoader)
                }
            }
            packageName == WorkspaceModule.packageName -> Unit
            packageName == "com.android.launcher3" || packageName == "com.android.launcher" -> {
                if (!EmergencyDisable.isRequested() && FeatureGate.LAUNCHER_TRANSFORM.defaultEnabled) {
                    AospLauncherHook.install(this, packageName, param.defaultClassLoader)
                }
            }
        }
    }

    private fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM

    /** 当前进程名；`:screenshot` 等辅助进程不会命中主进程名。 */
    private fun currentProcessName(): String = runCatching {
        java.io.File("/proc/self/cmdline").readText().substringBefore('\u0000')
    }.getOrDefault("")

    private companion object {
        const val LOG_TAG = "NanayaWorkspace"
    }
}
