package io.github.dryearth.Nanaya.workspace.island

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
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
    private var scale = 1f
    private var bottomMarginTenths = 20
    private val hole = Rect()

    init {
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

    fun updateProgress(progress: Int, positionMs: Long, durationMs: Long) {
        view.updateProgress(progress, positionMs, durationMs)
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

    fun setScale(percent: Int) {
        val next = percent.coerceIn(
            io.github.dryearth.Nanaya.workspace.config.WorkspaceConfigContract.MIN_ISLAND_SCALE,
            io.github.dryearth.Nanaya.workspace.config.WorkspaceConfigContract.MAX_ISLAND_SCALE,
        ) / 100f
        if (next == scale) return
        scale = next
        if (attached) applyExpansion(if (expanded) 1f else 0f)
    }

    fun setBottomMargin(tenths: Int) {
        val next = tenths.coerceIn(
            io.github.dryearth.Nanaya.workspace.config.WorkspaceConfigContract.MIN_ISLAND_BOTTOM_MARGIN_TENTHS,
            io.github.dryearth.Nanaya.workspace.config.WorkspaceConfigContract.MAX_ISLAND_BOTTOM_MARGIN_TENTHS,
        )
        if (next == bottomMarginTenths) return
        bottomMarginTenths = next
        if (attached) applyExpansion(if (expanded) 1f else 0f)
    }

    fun refreshGeometry() {
        refreshHole()
        if (attached) applyExpansion(if (expanded) 1f else 0f)
        if (attached) view.setHole(holeInView())
    }

    fun capsuleLeft(): Int = hole.centerX() - collapsedWidth() / 2

    fun capsuleTop(): Int = topOffset()

    fun capsuleSize(): Int = collapsedHeight()

    fun expansion(): Float = lastApplied

    fun dragTo(value: Float) {
        animator?.cancel()
        animator = null
        applyExpansion(value.coerceIn(0f, 1f))
    }

    fun dragTranslate(offsetPx: Int) {
        val p = params ?: return
        val manager = wm ?: return
        val y = topOffset() + offsetPx
        if (p.y == y) return
        p.y = y
        runCatching { manager.updateViewLayout(view, p) }.onFailure {
            WorkspaceLog.warn("island", "Unable to translate island window", it)
        }
    }

    fun settle(expand: Boolean) {
        expanded = expand
        animateTo(if (expand) 1f else 0f)
    }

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
                view.post {
                    WorkspaceLog.info(
                        "island",
                        "window type=$type frame=${view.width}x${view.height} " +
                            "hole=${hole.width()}x${hole.height()}@${hole.top} " +
                            "screen=${manager.currentWindowMetrics.bounds.width()}x" +
                            manager.currentWindowMetrics.bounds.height(),
                    )
                }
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
            duration = if (target > from) 280L else 220L
            interpolator = PathInterpolator(0.22f, 0f, 0.16f, 1f)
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
        val top = topOffset()
        if (p.width == width && p.height == height && p.y == top) return
        p.width = width
        p.height = height
        p.y = top
        runCatching { manager.updateViewLayout(view, p) }.onFailure {
            WorkspaceLog.warn("island", "Unable to resize island window", it)
        }
        view.setHole(holeInView())
    }

    private fun viewHeightFraction(): Float {
        val collapsed = collapsedHeight().toFloat()
        val expanded = expandedHeight().toFloat()
        if (expanded <= collapsed) return lastApplied
        return ((params?.height ?: collapsed.toInt()) - collapsed) / (expanded - collapsed)
    }

    private fun refreshHole() {
        val metrics = runCatching { wm?.currentWindowMetrics }.getOrNull()
        val screenWidth = metrics?.bounds?.width() ?: context.resources.displayMetrics.widthPixels
        val screenHeight = metrics?.bounds?.height() ?: context.resources.displayMetrics.heightPixels
        val displayHole = runCatching { metrics?.windowInsets?.displayCutout }.getOrNull()
        // The cutout path is the real aperture; the bounding rect is often padded
        // up to the status bar height, which makes round holes look like pills.
        val pathBounds = runCatching {
            val path = displayHole?.cutoutPath ?: return@runCatching null
            val bounds = RectF()
            path.computeBounds(bounds, true)
            bounds
        }.getOrNull()
        if (pathBounds != null && pathBounds.width() > dp(8f) && pathBounds.height() > dp(8f) &&
            pathBounds.width() <= screenWidth / 2f && pathBounds.height() <= dp(80f) &&
            pathBounds.top in 0f..dp(60f).toFloat() && pathBounds.bottom <= screenHeight / 4f
        ) {
            hole.set(
                pathBounds.left.toInt(),
                pathBounds.top.toInt(),
                pathBounds.right.toInt(),
                pathBounds.bottom.toInt(),
            )
            return
        }
        // Some panels report edge/waterfall cutouts as tall thin rects. Only a
        // small rect hugging the top edge can be the camera hole.
        val candidate = displayHole?.boundingRects.orEmpty()
            .filter { rect ->
                rect.width() > 0 && rect.height() > 0 &&
                    rect.width() <= screenWidth / 3 &&
                    rect.height() <= dp(64f) &&
                    rect.top >= 0 && rect.top <= dp(40f)
            }
            .maxByOrNull { it.width() }
        if (candidate != null) {
            // The reported rect can be as tall as the status bar even for a round
            // camera hole; keep its width and center a square on the same row.
            val side = min(candidate.width(), candidate.height())
            val centerY = candidate.centerY()
            hole.set(candidate.left, centerY - side / 2, candidate.right, centerY + side / 2)
        } else {
            val width = dp(56f)
            val height = dp(26f)
            val center = screenWidth / 2
            hole.set(center - width / 2, dp(8f), center + width / 2, dp(8f) + height)
        }
        // Keep the capsule sane even if the cutout data is unexpected.
        if (hole.height() > dp(56f)) hole.bottom = hole.top + dp(56f)
    }

    private fun holeInView(): Rect {
        val width = params?.width ?: collapsedWidth()
        val top = topOffset()
        val left = (width - hole.width()) / 2
        return Rect(left, hole.top - top, left + hole.width(), hole.bottom - top)
    }

    private fun topOffset(): Int =
        max(0, hole.bottom + dp(bottomMarginTenths / 10f) - collapsedHeight())

    private fun collapsedWidth(): Int =
        (((hole.width().coerceAtMost(dp(72f)) + dp(88f))) * scale).toInt()

    private fun collapsedHeight(): Int =
        ((max(hole.width(), hole.height()).coerceIn(dp(16f), dp(56f)) + dp(6f)) * scale).toInt()

    private fun expandedWidth(): Int {
        val screenWidth = runCatching { wm?.currentWindowMetrics?.bounds?.width() }.getOrNull()
            ?: context.resources.displayMetrics.widthPixels
        return min(screenWidth - dp(32f), max(dp(300f), (dp(400f) * scale).toInt()))
    }

    private fun expandedHeight(): Int = collapsedHeight() + dp(170f)

    private fun dp(value: Float): Int = (value * density).toInt().coerceAtLeast(1)
}
