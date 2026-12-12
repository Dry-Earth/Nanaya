package io.github.dryearth.Nanaya.workspace.island

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import kotlin.math.max
import kotlin.math.min

/**
 * Owns the island window. Added lazily, removed when there is nothing to show
 * so an idle island never intercepts touches.
 */
internal class IslandWindowController(
    private val context: Context,
    callbacks: IslandCapsuleView.IslandCallbacks,
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private val view = IslandCapsuleView(context, callbacks)
    private var params: WindowManager.LayoutParams? = null
    private var attached = false
    private var current: IslandItem? = null
    private var expanded = false
    private var animator: ValueAnimator? = null
    private var blurActive = false
    private val hole = Rect()

    init {
        view.setBlurActive(false)
        refreshHole()
    }

    fun show(item: IslandItem) {
        val changed = current?.key != item.key
        current = item
        if (changed) expanded = false
        if (!attached) attach()
        view.bind(item)
        if (!changed) applyExpansion(if (expanded) 1f else 0f)
        render()
    }

    fun update(item: IslandItem) {
        current = item
        view.bind(item)
    }

    fun updateProgress(progress: Int) {
        view.updateProgress(progress)
    }

    fun toggle() {
        expanded = !expanded
        animateTo(if (expanded) 1f else 0f)
    }

    fun collapse() {
        if (!expanded) return
        expanded = false
        animateTo(0f)
    }

    fun isExpanded(): Boolean = expanded

    fun isAttached(): Boolean = attached

    fun hide() {
        animator?.cancel()
        animator = null
        detach()
        current = null
        expanded = false
    }

    fun removeForScreenOff() {
        animator?.cancel()
        animator = null
        detach()
    }

    fun restoreForScreenOn() {
        if (current != null && !attached) {
            attach()
            view.bind(current!!)
            applyExpansion(if (expanded) 1f else 0f)
            render()
        }
    }

    private fun render() {
        val item = current ?: return
        if (!attached) return
        applyExpansion(if (expanded) 1f else 0f)
        view.visibility = View.VISIBLE
    }

    private fun attach() {
        refreshHole()
        val manager = wm ?: run {
            WorkspaceLog.warn("island", "WindowManager unavailable")
            return
        }
        view.visibility = View.VISIBLE
        view.setBlurActive(false)
        blurActive = runCatching {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && manager.isCrossWindowBlurEnabled
        }.getOrDefault(false)
        view.setBlurActive(blurActive)
        val layout = WindowManager.LayoutParams().apply {
            width = collapsedWidth()
            height = collapsedHeight()
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = topOffset()
            format = PixelFormat.TRANSLUCENT
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            if (blurActive) {
                flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                setBlurBehindRadius(dp(26f))
            }
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                title = "NanayaIsland"
            }
        }
        params = layout
        val types = intArrayOf(
            WindowManager.LayoutParams.TYPE_STATUS_BAR,
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        )
        for (type in types) {
            layout.type = type
            val added = runCatching { manager.addView(view, layout) }.onFailure {
                WorkspaceLog.warn("island", "Unable to add island window type=$type", it)
            }.isSuccess
            if (added) {
                attached = true
                view.setHole(holeInView())
                return
            }
            runCatching { manager.removeViewImmediate(view) }
        }
        view.visibility = View.GONE
        WorkspaceLog.warn("island", "No usable window type for the island")
    }

    private fun detach() {
        if (!attached) return
        attached = false
        runCatching { wm?.removeViewImmediate(view) }.onFailure {
            WorkspaceLog.warn("island", "Unable to remove island window", it)
        }
    }

    private fun animateTo(target: Float) {
        animator?.cancel()
        val from = if (attached) viewHeightFraction() else 0f
        animator = ValueAnimator.ofFloat(from, target).apply {
            duration = if (target > from) 240L else 180L
            interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener { applyExpansion(it.animatedValue as Float) }
            start()
        }
    }

    private var lastApplied = 0f

    private fun applyExpansion(value: Float) {
        lastApplied = value
        val p = params ?: return
        val manager = wm ?: return
        val width = (collapsedWidth() + (expandedWidth() - collapsedWidth()) * value).toInt()
        val height = (collapsedHeight() + (expandedHeight() - collapsedHeight()) * value).toInt()
        view.setExpansion(value)
        if (!attached) return
        if (p.width == width && p.height == height) return
        p.width = width
        p.height = height
        runCatching { manager.updateViewLayout(view, p) }.onFailure {
            WorkspaceLog.warn("island", "Unable to resize island window", it)
        }
    }

    private fun viewHeightFraction(): Float {
        val collapsed = collapsedHeight().toFloat()
        val expanded = expandedHeight().toFloat()
        if (expanded <= collapsed) return lastApplied
        return ((params?.height ?: collapsed.toInt()) - collapsed) / (expanded - collapsed)
    }

    private fun refreshHole() {
        val displayHole = runCatching {
            wm?.currentWindowMetrics?.windowInsets?.displayCutout
        }.getOrNull()
        val widest = displayHole?.boundingRects?.maxByOrNull { it.width() }
        if (widest != null && widest.width() > 0) {
            hole.set(widest)
        } else {
            val screenWidth = runCatching {
                wm?.currentWindowMetrics?.bounds?.width()
            }.getOrNull() ?: context.resources.displayMetrics.widthPixels
            val width = dp(56f)
            val height = dp(26f)
            val center = screenWidth / 2
            hole.set(center - width / 2, dp(8f), center + width / 2, dp(8f) + height)
        }
    }

    private fun holeInView(): Rect {
        val width = params?.width ?: collapsedWidth()
        val top = topOffset()
        val left = (width - hole.width()) / 2
        return Rect(left, hole.top - top, left + hole.width(), hole.bottom - top)
    }

    private fun topOffset(): Int = max(0, hole.top - dp(4f))

    private fun collapsedWidth(): Int = hole.width() + dp(112f)

    private fun collapsedHeight(): Int = hole.height() + dp(12f)

    private fun expandedWidth(): Int {
        val screenWidth = runCatching { wm?.currentWindowMetrics?.bounds?.width() }.getOrNull()
            ?: context.resources.displayMetrics.widthPixels
        return min(screenWidth - dp(32f), dp(400f))
    }

    private fun expandedHeight(): Int = hole.height() + dp(124f)

    private fun dp(value: Float): Int = (value * density).toInt().coerceAtLeast(1)
}
