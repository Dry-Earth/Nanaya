package io.github.dryearth.Nanaya.workspace.systemui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import io.github.dryearth.Nanaya.workspace.config.WorkspaceConfigContract
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.dryearth.Nanaya.workspace.workspace.WorkspaceTransitionSpec
import kotlin.math.roundToInt

/** Own previews only for the exchange: animate both frames, cover the display
 * move, then hand off to the live buffers. Cancellation releases every frame. */
internal class WorkspaceSwapAnimator(private val context: Context) {
    private var overlay: SwapPreviewView? = null
    private var animator: ValueAnimator? = null
    private var completion: (() -> Unit)? = null
    private var generation = 0

    val isRunning: Boolean get() = overlay != null

    fun animate(
        source: Bitmap?, target: Bitmap?,
        start: RectF, sourceBounds: RectF, targetBounds: RectF,
        host: FrameLayout,
        stationaryBackground: Bitmap?,
        durationMs: Int,
        returningHome: Boolean,
        promotingToMain: Boolean,
        fadeInPlace: Boolean,
        maxHandoffDelayMs: Long = MAX_HANDOFF_DELAY_MS,
        move: () -> Boolean,
        isLiveReady: () -> Boolean,
        onFinished: () -> Unit,
    ) {
        cancel()
        if (!host.isAttachedToWindow || !host.isHardwareAccelerated || source == null || start.isEmpty ||
            sourceBounds.isEmpty || targetBounds.isEmpty
        ) {
            source?.recycle()
            if (target !== source) target?.recycle()
            stationaryBackground?.recycle()
            try { move() } finally { onFinished() }
            return
        }
        val token = ++generation
        val preview = SwapPreviewView(context, source, target, start, sourceBounds, targetBounds,
            stationaryBackground, fadeInPlace)
        // Reuse the non-touchable full-display content panel. Creating and
        // removing another system window can disturb HOME visibility on exchange.
        val added = runCatching {
            host.addView(preview, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
            ))
        }.onFailure {
            WorkspaceLog.warn("workspace_swap", "Preview host unavailable", it)
        }.isSuccess
        if (!added) {
            preview.release()
            try { move() } finally { onFinished() }
            return
        }
        overlay = preview
        completion = onFinished
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = WorkspaceConfigContract.normalizeSwapAnimationDurationMs(durationMs).toLong()
            interpolator = PathInterpolator(0.22f, 0f, 0.12f, 1f)
            addUpdateListener {
                preview.progress = it.animatedValue as Float
                preview.invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (generation != token) return
                    animator = null
                    preview.progress = 1f
                    // Wait for the final preview to reach the render swap chain
                    // before a synchronous Binder move can block task relayout.
                    preview.viewTreeObserver.registerFrameCommitCallback {
                        preview.post {
                            if (generation != token) return@post
                            val moved = runCatching(move).onFailure {
                                WorkspaceLog.warn("workspace_swap", "Exchange callback failed", it)
                            }.getOrDefault(false)
                            if (generation != token) return@post
                            if (!moved) {
                                cancel()
                                return@post
                            }
                            val handoffDelay = when {
                                returningHome -> HOME_HANDOFF_DELAY_MS
                                // A task promoted to the main area is resized on
                                // display 0 and paints its window background (usually
                                // white) before its content. Give it a little longer
                                // and fade the preview out instead of cutting to it.
                                promotingToMain -> MAIN_HANDOFF_DELAY_MS
                                else -> MIN_HANDOFF_DELAY_MS
                            }
                            awaitLiveFrame(preview, token, SystemClock.uptimeMillis(), handoffDelay,
                                maxHandoffDelayMs, isLiveReady)
                        }
                    }
                    preview.invalidate()
                }
            })
            start()
        }
    }

    private fun awaitLiveFrame(
        preview: SwapPreviewView,
        token: Int,
        movedAt: Long,
        minimumDelayMs: Long,
        maxDelayMs: Long,
        isLiveReady: () -> Boolean,
    ) {
        if (generation != token) return
        val elapsed = SystemClock.uptimeMillis() - movedAt
        val ready = elapsed >= minimumDelayMs && runCatching(isLiveReady).getOrDefault(false)
        if (ready || elapsed >= maxDelayMs) {
            if (!ready) WorkspaceLog.warn("workspace_swap", "Live frame handoff timed out")
            // The live buffers are already drawing underneath the preview. Fade the
            // preview out instead of cutting, so a task that is still painting its
            // window background (a white first frame) blends in instead of flashing.
            preview.postOnAnimation { fadeOut(preview, token) }
        } else {
            preview.postOnAnimation { awaitLiveFrame(preview, token, movedAt, minimumDelayMs, maxDelayMs, isLiveReady) }
        }
    }

    private fun fadeOut(preview: SwapPreviewView, token: Int) {
        if (generation != token) return
        preview.animate().cancel()
        preview.animate()
            .alpha(0f)
            .setDuration(HANDOFF_FADE_OUT_MS)
            .withEndAction { if (generation == token) cancel() }
            .start()
    }

    fun cancel() {
        generation += 1
        animator?.cancel()
        animator = null
        val previous = overlay
        val finished = completion
        overlay = null
        completion = null
        if (previous != null) {
            runCatching { (previous.parent as? FrameLayout)?.removeView(previous) }
            previous.release()
        }
        finished?.invoke()
    }

    internal companion object {
        const val MIN_HANDOFF_DELAY_MS = 80L
        // Display-0 promotion resizes the task window; it briefly paints its window
        // background before the first content frame arrives.
        const val MAIN_HANDOFF_DELAY_MS = 180L
        const val HANDOFF_FADE_OUT_MS = 160L
        // HOME's wallpaper zoom can continue after the task has resumed.
        const val HOME_HANDOFF_DELAY_MS = WorkspaceTransitionSpec.DURATION_MS + MIN_HANDOFF_DELAY_MS
        // WebView-backed tasks can take ~1s to re-render on a virtual display after
        // a display exchange. A short ceiling cuts the preview early and shows the
        // still-blank live buffer, causing the "slot flashes then repaints" symptom.
        const val MAX_HANDOFF_DELAY_MS = 1_500L
        // Slot-to-slot exchanges never touch display 0 and both virtual displays
        // share one geometry, so idle swaps match the secondary strip's snappy
        // feel: a short ceiling instead of the full WebView repaint wait.
        const val SLOT_SWAP_HANDOFF_MAX_MS = 600L
    }
}

private val SCRIM = Color.argb(160, 0, 0, 0)

private class SwapPreviewView(
    context: Context,
    private val source: Bitmap,
    private val target: Bitmap?,
    private val start: RectF,
    private val sourceBounds: RectF,
    private val targetBounds: RectF,
    private val stationaryBackground: Bitmap?,
    private val fadeInPlace: Boolean,
) : View(context) {
    var progress = 0f
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SCRIM }
    // The crossfade needs an opaque base; a translucent scrim would let the live
    // surface show through when the bitmap does not cover the whole rectangle.
    private val fadeBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val destination = RectF()
    private val fitted = RectF()
    private val sourceRect = Rect()
    private val backdropClip = Path().apply {
        addRect(sourceBounds, Path.Direction.CW)
        if (target != null) addRect(targetBounds, Path.Direction.CW)
    }
    private var released = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    override fun onDraw(canvas: Canvas) {
        if (released) return
        if (fadeInPlace && target != null) {
            // Keep each window at its final location and crossfade the contents.
            // The old frame is an opaque base, so the live surface never shows
            // through while the destination frame fades in at the same bounds.
            drawStaticFrame(canvas, target, targetBounds, 255)
            drawStaticFrame(canvas, source, sourceBounds, 255)
            val alpha = (progress.coerceIn(0f, 1f) * 255f).roundToInt()
            if (alpha > 0) {
                drawStaticFrame(canvas, target, sourceBounds, alpha)
                drawStaticFrame(canvas, source, targetBounds, alpha)
            }
            return
        }
        // Erase the stationary originals only inside the participating windows.
        // Other slots and the control area remain visible throughout the exchange.
        val save = canvas.save()
        canvas.clipPath(backdropClip)
        canvas.drawColor(SCRIM)
        canvas.restoreToCount(save)

        stationaryBackground?.let { canvas.drawBitmap(it, null, sourceBounds, bitmapPaint) }
        if (target != null) drawFrame(canvas, target, targetBounds, sourceBounds)
        drawFrame(canvas, source, start, targetBounds)
    }

    private fun drawFrame(canvas: Canvas, bitmap: Bitmap, from: RectF, to: RectF) {
        fun interpolate(a: Float, b: Float) = a + (b - a) * progress
        destination.set(interpolate(from.left, to.left), interpolate(from.top, to.top),
            interpolate(from.right, to.right), interpolate(from.bottom, to.bottom))
        val save = canvas.save()
        // Match the live task and TextureView edges at both ends of the handoff.
        canvas.clipRect(destination)
        canvas.drawRect(destination, backgroundPaint)
        // Preserve the app's proportions when navigation insets or rotated
        // panel bounds introduce small differences between the two rectangles.
        val scale = minOf(destination.width() / bitmap.width, destination.height() / bitmap.height)
        val halfWidth = bitmap.width * scale / 2f
        val halfHeight = bitmap.height * scale / 2f
        fitted.set(destination.centerX() - halfWidth, destination.centerY() - halfHeight,
            destination.centerX() + halfWidth, destination.centerY() + halfHeight)
        sourceRect.set(0, 0, bitmap.width, bitmap.height)
        canvas.drawBitmap(bitmap, sourceRect, fitted, bitmapPaint)
        canvas.restoreToCount(save)
    }

    private fun drawStaticFrame(canvas: Canvas, bitmap: Bitmap, destination: RectF, alpha: Int) {
        val save = canvas.save()
        canvas.clipRect(destination)
        fadeBackgroundPaint.alpha = alpha
        canvas.drawRect(destination, fadeBackgroundPaint)
        val scale = minOf(destination.width() / bitmap.width, destination.height() / bitmap.height)
        val halfWidth = bitmap.width * scale / 2f
        val halfHeight = bitmap.height * scale / 2f
        fitted.set(destination.centerX() - halfWidth, destination.centerY() - halfHeight,
            destination.centerX() + halfWidth, destination.centerY() + halfHeight)
        sourceRect.set(0, 0, bitmap.width, bitmap.height)
        bitmapPaint.alpha = alpha
        canvas.drawBitmap(bitmap, sourceRect, fitted, bitmapPaint)
        bitmapPaint.alpha = 255
        fadeBackgroundPaint.alpha = 255
        canvas.restoreToCount(save)
    }

    fun release() {
        if (released) return
        released = true
        source.recycle()
        if (target !== source) target?.recycle()
        stationaryBackground?.recycle()
    }
}
