package io.github.dryearth.Nanaya.workspace.launcher

import android.content.Context
import io.github.dryearth.Nanaya.workspace.trigger.TriggerBroadcastContract

object LauncherPackageResolver {
    fun isCurrentHome(context: Context): Boolean =
        TriggerBroadcastContract.resolveHomePackage(context) == context.packageName

    fun isWorkspaceSurface(context: Context): Boolean = isCurrentHome(context)

    // No ColorOS assistant screen on the target device; always a no-op.
    fun isAssistantScreen(context: Context): Boolean = false
}
