package io.github.dryearth.Nanaya.workspace.systemui

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.PowerManager
import androidx.core.graphics.ColorUtils
import kotlin.math.pow
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog

object WorkspaceWallpaperBackdrop {
    fun canCapture(context: Context): Boolean = runCatching {
        context.getSystemService(PowerManager::class.java)?.isInteractive == true &&
            context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false
    }.getOrDefault(false)

    // This code executes inside the hooked SystemUI process, whose Context owns wallpaper access.
    @SuppressLint("MissingPermission")
    fun identity(context: Context): String? = runCatching {
        val manager = WallpaperManager.getInstance(context)
        "${manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)}:${manager.wallpaperInfo?.component}"
    }.getOrNull()

    @SuppressLint("MissingPermission")
    fun capture(context: Context, width: Int, height: Int): Bitmap? = runCatching {
        // The wallpaper surface on keyguard may be a different lock-screen image.
        // Never replace the desktop cache with it or with a screen-off frame.
        if (!canCapture(context)) return@runCatching null
        // ColorOS 17 uses a live service even for some desktop wallpaper presets.
        // WallpaperManager.drawable can then contain the previous static wallpaper.
        // Capture only the wallpaper surface, never the screen's apps or overlays.
        captureRenderedWallpaper()?.let { snapshot ->
            try {
                val software = if (snapshot.config == Bitmap.Config.HARDWARE) {
                    snapshot.copy(Bitmap.Config.ARGB_8888, false) ?: return@runCatching null
                } else snapshot
                try {
                    return@runCatching fit(software, width, height)
                } finally {
                    if (software !== snapshot) software.recycle()
                }
            } finally {
                snapshot.recycle()
            }
        }
        val manager = WallpaperManager.getInstance(context)
        // A live service may need a few frames after FLAG_SHOW_WALLPAPER is set.
        // Retain the last rendered frame while the controller retries, rather than
        // displaying WallpaperManager's unrelated previous static image.
        if (manager.wallpaperInfo != null) return@runCatching null
        manager.forgetLoadedWallpaper()
        val wallpaper = manager.drawable?.constantState?.newDrawable(context.resources)?.mutate()
            ?: return@runCatching null
        val sampleWidth = width.coerceAtLeast(1)
        val sampleHeight = height.coerceAtLeast(1)
        val sampled = Bitmap.createBitmap(sampleWidth, sampleHeight, Bitmap.Config.ARGB_8888)
        val sourceWidth = wallpaper.intrinsicWidth.takeIf { it > 0 } ?: width
        val sourceHeight = wallpaper.intrinsicHeight.takeIf { it > 0 } ?: height
        val scale = maxOf(
            sampleWidth.toFloat() / sourceWidth,
            sampleHeight.toFloat() / sourceHeight,
        )
        val drawWidth = (sourceWidth * scale).toInt()
        val drawHeight = (sourceHeight * scale).toInt()
        val left = (sampleWidth - drawWidth) / 2
        val top = (sampleHeight - drawHeight) / 2
        wallpaper.setBounds(left, top, left + drawWidth, top + drawHeight)
        wallpaper.draw(Canvas(sampled))
        sampled
    }.onFailure { error ->
        WorkspaceLog.warn("wallpaper_backdrop", "Unable to capture desktop wallpaper", error)
    }.getOrNull()

    fun fit(source: Bitmap, width: Int, height: Int): Bitmap? = runCatching {
        val fitted = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        try {
            val scale = maxOf(fitted.width.toFloat() / source.width, fitted.height.toFloat() / source.height)
            val canvas = Canvas(fitted)
            canvas.translate((fitted.width - source.width * scale) / 2f, (fitted.height - source.height * scale) / 2f)
            canvas.scale(scale, scale)
            canvas.drawBitmap(source, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
            fitted
        } catch (error: Throwable) {
            fitted.recycle()
            throw error
        }
    }.onFailure { error ->
        WorkspaceLog.warn("wallpaper_backdrop", "Unable to fit wallpaper snapshot", error)
    }.getOrNull()

    private fun captureRenderedWallpaper(): Bitmap? = runCatching {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val service = global.getDeclaredMethod("getWindowManagerService").apply {
            isAccessible = true
        }.invoke(null) ?: return@runCatching null
        Class.forName("android.view.IWindowManager")
            .getDeclaredMethod("screenshotWallpaper")
            .apply { isAccessible = true }
            .invoke(service) as? Bitmap
    }.onFailure { error ->
        WorkspaceLog.warn("wallpaper_backdrop", "Wallpaper surface capture unavailable", error)
    }.getOrNull()

    fun crop(bitmap: Bitmap?, originX: Int, originY: Int, strength: Int,
        sourceRotation: Int = 0, targetRotation: Int = 0): Drawable {
        val clamped = strength.coerceIn(0, 100)
        // Record the shared blur before the first panel draw, otherwise the first
        // frame after a background swap can show the plain tint for one frame.
        if (bitmap != null && clamped > 0) blurredWallpaper(bitmap, clamped)
        return WallpaperCropDrawable(bitmap, originX, originY, clamped,
            (targetRotation - sourceRotation + 4) % 4)
    }

    // The top bar, sidebar and exchange preview all draw the same wallpaper. A
    // RenderNode records the GPU blur once per wallpaper/strength instead of once
    // per drawable: re-recording a full-screen effect for every panel is what
    // evicts the neighbouring texture and makes the workspace look refreshed.
    private val blurLock = Any()
    private var blurSource: Bitmap? = null
    private var blurStrength = -1
    private var blurNode: android.graphics.RenderNode? = null

    internal fun blurredWallpaper(bitmap: Bitmap?, strength: Int): android.graphics.RenderNode? {
        if (bitmap == null || bitmap.isRecycled || strength <= 0) return null
        synchronized(blurLock) {
            if (blurSource === bitmap && blurStrength == strength) return blurNode
            val fraction = strength / 100f
            // A 1.5 curve keeps the low half of the slider usable while making the
            // middle and top distinctly frosted instead of nearly clear.
            val density = android.content.res.Resources.getSystem().displayMetrics.density
            // Very large blur radii can fail to allocate the offscreen layer on
            // some GPUs (the node then draws nothing). Cap the radius at the value
            // that has always rendered, and keep the stronger 1.5 curve below it.
            val radius = (40f * fraction.pow(1.5f) * density)
                .coerceAtMost(32f * density)
                .coerceAtLeast(0.01f)
            val node = android.graphics.RenderNode("NanayaWorkspace-FrostedWallpaper").apply {
                setPosition(0, 0, bitmap.width, bitmap.height)
                val recording = beginRecording(bitmap.width, bitmap.height)
                recording.drawBitmap(bitmap, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
                endRecording()
                setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                    radius.coerceAtLeast(0.01f), radius.coerceAtLeast(0.01f),
                    android.graphics.Shader.TileMode.CLAMP,
                ))
            }
            blurSource = bitmap
            blurStrength = strength
            blurNode = node
            return node
        }
    }

    // A tiny copy of the wallpaper that is always ready to draw. The GPU blur
    // RenderNode can come back empty for the first frame of a re-created panel
    // surface (for example while a swap re-synthesizes display 0), which briefly
    // shows the raw wallpaper or a white desktop through the panel. Painting this
    // cheap approximation underneath guarantees the panel never goes blank.
    private var fallbackSource: Bitmap? = null
    private var fallbackBitmap: Bitmap? = null

    internal fun frostedFallback(bitmap: Bitmap): Bitmap? {
        if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) return null
        synchronized(blurLock) {
            if (fallbackSource === bitmap) return fallbackBitmap
            val longest = maxOf(bitmap.width, bitmap.height)
            // Enough resolution to read as a soft blur, not as mosaic blocks, if the
            // GPU blur layer is unavailable and this fallback is all that is painted.
            val scale = 480f / longest.coerceAtLeast(1)
            if (scale >= 1f) return null
            val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
            val previous = fallbackBitmap
            val small = runCatching {
                Bitmap.createScaledBitmap(bitmap, width, height, true)
            }.getOrNull() ?: return null
            fallbackBitmap = small
            fallbackSource = bitmap
            if (previous !== small && previous != null && !previous.isRecycled) previous.recycle()
            return small
        }
    }

    /** Live wallpapers repaint without changing the wallpaper component/id. */
    fun isLive(context: Context): Boolean = runCatching {
        WallpaperManager.getInstance(context).wallpaperInfo != null
    }.getOrDefault(false)

    fun isLight(bitmap: Bitmap?, originX: Int, originY: Int, width: Int, height: Int): Boolean =
        runCatching {
            if (bitmap == null || bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) {
                return@runCatching false
            }
            var luminance = 0.0
            // The cached frame is software-backed; a small grid avoids copying or scanning it.
            for (y in 0 until 4) {
                for (x in 0 until 8) {
                    val sampleX = (originX + (x + 0.5f) * width / 8).toInt().coerceIn(0, bitmap.width - 1)
                    val sampleY = (originY + (y + 0.5f) * height / 4).toInt().coerceIn(0, bitmap.height - 1)
                    luminance += ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(
                        bitmap.getPixel(sampleX, sampleY), 255,
                    ))
                }
            }
            luminance / 32 > 0.3
        }.getOrDefault(false)

}

private class WallpaperCropDrawable(
    private val bitmap: Bitmap?,
    private val originX: Int,
    private val originY: Int,
    private val strength: Int,
    private val quarterTurns: Int,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = null
    }
    private val fullSize = android.graphics.RectF()
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val source = bitmap ?: run {
            // Until the first capture, let the requested system wallpaper show
            // through instead of covering the control area and empty slots in black.
            drawTint(canvas)
            return
        }
        val save = canvas.save()
        canvas.clipRect(bounds)
        canvas.translate((bounds.left - originX).toFloat(), (bounds.top - originY).toFloat())
        when (quarterTurns) {
            1 -> { canvas.translate(0f, source.width.toFloat()); canvas.rotate(-90f) }
            2 -> { canvas.translate(source.width.toFloat(), source.height.toFloat()); canvas.rotate(180f) }
            3 -> { canvas.translate(source.height.toFloat(), 0f); canvas.rotate(90f) }
        }
        val node = WorkspaceWallpaperBackdrop.blurredWallpaper(source, strength)
        if (node != null && canvas.isHardwareAccelerated) {
            // Base layer first: if the blur effect is not ready yet this frame the
            // panel still paints wallpaper instead of turning into the desktop.
            WorkspaceWallpaperBackdrop.frostedFallback(source)?.let { small ->
                fullSize.set(0f, 0f, source.width.toFloat(), source.height.toFloat())
                canvas.drawBitmap(small, null, fullSize, paint)
            }
            canvas.drawRenderNode(node)
        } else {
            canvas.drawBitmap(source, 0f, 0f, paint)
        }
        canvas.restoreToCount(save)
        drawTint(canvas)
    }

    private fun drawTint(canvas: Canvas) {
        if (strength <= 0) return
        // Neutral translucent layers soften contrast without blurring foreground content.
        canvas.drawColor(Color.argb(strength * 46 / 100, 12, 18, 28))
        canvas.drawColor(Color.argb(strength * 18 / 100, 235, 241, 248))
        // Glass reads as a specular highlight along the top edge fading into the body.
        if (bounds.height() > 0) {
            sheenPaint.shader = android.graphics.LinearGradient(
                0f, bounds.top.toFloat(), 0f, bounds.top + bounds.height() * 0.55f,
                intArrayOf(Color.argb(strength * 34 / 100, 255, 255, 255), Color.argb(0, 255, 255, 255)),
                null, android.graphics.Shader.TileMode.CLAMP,
            )
            canvas.drawRect(bounds, sheenPaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
