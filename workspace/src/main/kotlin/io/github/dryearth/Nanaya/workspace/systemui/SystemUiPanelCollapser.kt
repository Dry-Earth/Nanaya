package io.github.dryearth.Nanaya.workspace.systemui

import android.content.Context
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog

object SystemUiPanelCollapser {
    fun collapse(context: Context) {
        runCatching {
            val manager = context.getSystemService("statusbar")
                ?: error("StatusBarManager unavailable")
            manager.javaClass.getMethod("collapsePanels").invoke(manager)
        }.onFailure { error ->
            WorkspaceLog.warn("systemui_panel", "Unable to collapse SystemUI panels", error)
        }
    }
}
