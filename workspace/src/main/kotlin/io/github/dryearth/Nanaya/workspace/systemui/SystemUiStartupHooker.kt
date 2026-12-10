package io.github.dryearth.Nanaya.workspace.systemui

import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.libxposed.api.XposedInterface

class SystemUiStartupHooker : XposedInterface.Hooker {
    override fun intercept(chain: XposedInterface.Chain): Any? {
        val target = chain.thisObject
        val result = chain.proceed()
        try {
            val context = SystemUiContextResolver.fromHookTarget(target)
            if (context == null) {
                WorkspaceLog.warn("systemui_startup", "Startup target did not expose a Context")
            } else {
                SystemUiRuntime.initialize(context)
            }
        } catch (error: Throwable) {
            WorkspaceLog.error("systemui_startup", "Initialization failed open", error)
        }
        return result
    }
}
