package io.github.dryearth.Nanaya.workspace

import android.content.ComponentName
import android.content.Intent

/** Opens Nanaya directly on the workspace settings page. */
object WorkspaceEntryContract {
    const val SETTINGS_ACTIVITY = "io.github.dryearth.Nanaya.AppActivity"
    const val EXTRA_OPEN_WORKSPACE = "open_workspace"

    fun settingsIntent(): Intent = Intent().apply {
        component = ComponentName(WorkspaceModule.packageName, SETTINGS_ACTIVITY)
        addCategory(Intent.CATEGORY_LAUNCHER)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(EXTRA_OPEN_WORKSPACE, true)
    }
}
