package io.github.dryearth.Nanaya.workspace.systemui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import io.github.dryearth.Nanaya.workspace.display.SlotTaskDrag
import io.github.dryearth.Nanaya.workspace.display.TaskSwitcherView
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.dryearth.Nanaya.workspace.workspace.WorkspaceGeometry
import io.github.dryearth.Nanaya.workspace.workspace.SelectedRecentTask

/** Keeps the original touch stream inside SystemUI. No Android global drag is
 * started, so OEM drag portals never receive or intercept this operation. */
internal class WorkspaceInternalDragController(
    private val context: Context,
    private val geometry: () -> WorkspaceGeometry,
    private val slots: () -> List<TaskSwitcherView>,
    private val secondaryShown: () -> Boolean,
    private val onHover: (Target?) -> Unit,
    private val onDrop: (Payload, Target) -> Boolean,
    private val onFinished: () -> Unit,
) {
    sealed interface Payload {
        data class App(val intent: Intent) : Payload
        data class RecentTask(val task: SelectedRecentTask) : Payload
        data class Slot(val drag: SlotTaskDrag) : Payload
        data class SecondaryTask(val taskId: Int, val displayId: Int) : Payload
    }
    sealed interface Target {
        data class Slot(val index: Int) : Target
        data object Main : Target
        data object Secondary : Target
        data object Background : Target
    }
    private data class Session(
        val source: View,
        val payload: Payload,
        val preview: Preview,
        val sourceBounds: Rect,
    )
    private val manager = context.getSystemService(WindowManager::class.java)
    private var session: Session? = null
    private var hovered: Target? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val timeout = Runnable { cancel() }
    private var previewAnimator: ValueAnimator? = null

    fun start(source: View, payload: Payload): Boolean {
        if (session != null || !source.isAttachedToWindow || source.width <= 0 || source.height <= 0) return false
        val bounds = Rect()
        if (source is TaskSwitcherView) source.getScreenVisibleRect(bounds) else {
            source.getGlobalVisibleRect(bounds)
            val origin = IntArray(2)
            source.rootView.getLocationOnScreen(origin)
            bounds.offset(origin[0], origin[1])
        }
        val bitmap = if (source is TaskSwitcherView) source.capturePreview() else captureTile(source)
        val view = Preview(bitmap, bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1))
        view.point.set(bounds.exactCenterX(), bounds.exactCenterY())
        return runCatching {
            val screen = geometry()
            val params = WindowManager.LayoutParams(screen.screenWidth, screen.screenHeight,
                WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                title = "NanayaWorkspaceInternalDragPreview"
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            manager.addView(view, params)
            session = Session(source, payload, view, Rect(bounds))
            source.parent?.requestDisallowInterceptTouchEvent(true)
            source.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            handler.postDelayed(timeout, 30_000L)
            // Pop the preview into the hand instead of blinking it to full size.
            view.pop = 0.72f
            view.alpha = 0.72f
            previewAnimator = ValueAnimator.ofFloat(0.72f, 1f).apply {
                duration = 150L
                interpolator = OvershootInterpolator(1.6f)
                addUpdateListener {
                    view.pop = it.animatedValue as Float
                    view.alpha = view.pop.coerceAtMost(1f)
                    view.invalidate()
                }
                start()
            }
            true
        }.getOrElse {
            bitmap?.recycle()
            WorkspaceLog.warn("slot_drag", "Internal drag could not start", it)
            false
        }
    }

    private fun captureTile(source: View): Bitmap? {
        var original: Bitmap? = null
        return runCatching {
            val captured = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            original = captured
            source.draw(Canvas(captured))
            if (!geometry().isLandscape) captured else {
                Bitmap.createBitmap(captured, 0, 0, captured.width, captured.height,
                    android.graphics.Matrix().apply { postRotate(90f) }, true).also { captured.recycle() }
            }
        }.getOrElse { original?.takeUnless { it.isRecycled }?.recycle(); null }
    }

    fun touch(source: View, event: MotionEvent): Boolean {
        val current = session?.takeIf { it.source === source } ?: return false
        val point = PointF(event.rawX, event.rawY)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                current.preview.point.set(point)
                current.preview.invalidate()
                val target = targetAt(point, current.payload)
                if (target != hovered) { hovered = target; onHover(target) }
            }
            MotionEvent.ACTION_UP -> {
                (current.payload as? Payload.Slot)?.drag?.dropPoint = point
                val target = targetAt(point, current.payload)
                var handled = false
                try {
                    handled = target != null && onDrop(current.payload, target)
                    WorkspaceLog.info("slot_drag", "Internal drop target=$target handled=$handled")
                } catch (error: Throwable) {
                    WorkspaceLog.warn("slot_drag", "Internal drop failed", error)
                }
                // Fly the preview into the accepted target while the real move runs.
                if (handled && target != null) {
                    // Clear the hover highlight up front: an interrupted flight
                    // must never be able to strand a highlight border.
                    hovered = null
                    onHover(null)
                    animateDrop(current, target)
                } else cancel()
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancel()
        }
        return true
    }

    fun cancel() {
        handler.removeCallbacks(timeout)
        val current = session ?: return
        session = null
        previewAnimator?.cancel()
        previewAnimator = null
        hovered = null
        // Every step is isolated: one throwing callback must never strand the
        // highlight, the preview window or the source's touch-forward state.
        runCatching { onHover(null) }
            .onFailure { WorkspaceLog.warn("slot_drag", "Hover clear failed", it) }
        runCatching { onFinished() }
            .onFailure { WorkspaceLog.warn("slot_drag", "Drag finish callback failed", it) }
        runCatching { manager.removeViewImmediate(current.preview) }
        current.preview.bitmap?.recycle()
        current.source.isPressed = false
        current.source.cancelLongPress()
        current.source.parent?.requestDisallowInterceptTouchEvent(false)
        runCatching { (current.source as? TaskSwitcherView)?.finishInternalDrag() }
            .onFailure { WorkspaceLog.warn("slot_drag", "Source drag reset failed", it) }
    }

    /** Fly the preview into the drop target while the real task move runs. */
    private fun animateDrop(current: Session, target: Target) {
        val rect = targetBounds(target)
        if (rect == null) { cancel(); return }
        // Safety net: even a broken animator must not keep the session alive.
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, 2_000L)
        val from = PointF(current.preview.point)
        val to = PointF(rect.exactCenterX(), rect.exactCenterY())
        previewAnimator?.cancel()
        runCatching {
            previewAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 200L
                interpolator = DecelerateInterpolator(1.4f)
                addUpdateListener {
                    val f = it.animatedValue as Float
                    current.preview.point.set(from.x + (to.x - from.x) * f, from.y + (to.y - from.y) * f)
                    current.preview.pop = 1f - 0.45f * f
                    current.preview.alpha = 1f - f * f
                    current.preview.invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = cancel()
                })
                start()
            }
        }.onFailure {
            WorkspaceLog.warn("slot_drag", "Drop flight unavailable", it)
            cancel()
        }
    }

    private fun targetBounds(target: Target): Rect? {
        val screen = geometry()
        return when (target) {
            is Target.Slot -> {
                val bounds = Rect()
                if (slots().getOrNull(target.index)?.getScreenVisibleRect(bounds) == true) bounds else null
            }
            Target.Main -> Rect(screen.contentLeft, screen.contentTop, screen.contentRight, screen.contentBottom)
            Target.Secondary, Target.Background -> Rect(screen.controlLeft, screen.controlTop,
                screen.controlLeft + screen.controlWidth, screen.controlTop + screen.controlHeight)
        }
    }

    private fun targetAt(point: PointF, payload: Payload): Target? {
        val bounds = Rect()
        slots().forEachIndexed { index, slot ->
            if (slot.getScreenVisibleRect(bounds) && bounds.contains(point.x.toInt(), point.y.toInt()) &&
                (payload is Payload.Slot || payload is Payload.SecondaryTask ||
                    slot.acceptsAppDrop())) return Target.Slot(index)
        }
        val screen = geometry()
        val x = point.x.toInt()
        val y = point.y.toInt()
        if (x >= screen.controlLeft && x < screen.controlLeft + screen.controlWidth &&
            y >= screen.controlTop && y < screen.controlTop + screen.controlHeight) {
            // While the secondary page is up the strip is the secondary window:
            // slots are not dismissed there and its own task never re-drops.
            if (payload is Payload.Slot) return if (secondaryShown()) null else Target.Background
            if (payload is Payload.SecondaryTask) return null
            // Apps and recent tasks land in the secondary window. The strip also
            // hosts their drag sources, so releasing over the dragged view itself
            // stays a no-op.
            val sourceBounds = session?.sourceBounds
            return if (sourceBounds?.contains(x, y) == true) null else Target.Secondary
        }
        if (point.x >= screen.contentLeft && point.x < screen.contentRight &&
            point.y >= screen.contentTop && point.y < screen.contentBottom) return Target.Main
        return null
    }

    private inner class Preview(val bitmap: Bitmap?, sourceWidth: Int, sourceHeight: Int) : View(context) {
        val point = PointF()
        var pop = 1f
        private val previewWidth = sourceWidth * 0.88f
        private val previewHeight = sourceHeight * 0.88f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val destination = RectF()
        override fun onDraw(canvas: Canvas) {
            val w = previewWidth * pop
            val h = previewHeight * pop
            destination.set(point.x - w / 2, point.y - h / 2, point.x + w / 2, point.y + h / 2)
            if (bitmap != null && !bitmap.isRecycled) canvas.drawBitmap(bitmap, null, destination, paint)
            else { paint.color = Color.argb(150, 40, 94, 114); canvas.drawRoundRect(destination, 16f, 16f, paint) }
        }
    }
}
