package io.github.dryearth.Nanaya.workspace.xposed

import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog

object HookGuard {
    inline fun run(feature: String, block: () -> Unit): Boolean = try {
        block()
        true
    } catch (error: Throwable) {
        WorkspaceLog.error(feature, "Hook initialization failed open", error)
        false
    }
}
