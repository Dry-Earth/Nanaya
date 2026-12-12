package io.github.dryearth.Nanaya.workspace.island

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog

/** Owns the small round window left of the capsule. */
internal class IslandBubbleWindow(
    context: Context,
    callbacks: IslandBubbleView.Callbacks,
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val view = IslandBubbleView(context, callbacks)
    private var params: WindowManager.LayoutParams? = null
    private var attached = false
    private var lastArt: android.graphics.Bitmap? = null

    fun show(item: IslandItem, x: Int, y: Int, size: Int) {
        if (item.art !== lastArt) {
            lastArt = item.art
            view.setArt(item.art)
        }
        val manager = wm ?: return
        if (!attached) {
            val layout = WindowManager.LayoutParams().apply {
                width = size
                height = size
                gravity = Gravity.TOP or Gravity.LEFT
                this.x = x
                this.y = y
                format = PixelFormat.TRANSLUCENT
                flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                type = WindowManager.LayoutParams.TYPE_SYSTEM_ERROR
                title = "NanayaIslandBubble"
            }
            val added = runCatching { manager.addView(view, layout) }.onFailure {
                WorkspaceLog.warn("island", "Unable to add island bubble", it)
            }.isSuccess
            if (!added) return
            attached = true
            params = layout
        } else {
            val layout = params ?: return
            val changed = layout.width != size || layout.height != size ||
                layout.x != x || layout.y != y
            if (!changed) return
            layout.width = size
            layout.height = size
            layout.x = x
            layout.y = y
            runCatching { manager.updateViewLayout(view, layout) }
        }
    }

    fun hide() {
        if (!attached) return
        attached = false
        params = null
        lastArt = null
        runCatching { wm?.removeViewImmediate(view) }.onFailure {
            WorkspaceLog.warn("island", "Unable to remove island bubble", it)
        }
    }
}
