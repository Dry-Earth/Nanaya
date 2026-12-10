package io.github.dryearth.Nanaya.workspace.safety

import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import java.io.File

object EmergencyDisable {
    private val disableFile = File("/data/adb/nanaya_workspace/disable")

    fun isRequested(): Boolean = try {
        disableFile.exists().also { disabled ->
            if (disabled) WorkspaceLog.warn("safety", "Emergency disable file is present")
        }
    } catch (error: SecurityException) {
        WorkspaceLog.warn("safety", "Emergency disable file could not be inspected", error)
        false
    }
}
