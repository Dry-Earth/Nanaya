package io.github.dryearth.Nanaya.workspace.island

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/** Small round satellite left of the capsule. */
@SuppressLint("ViewConstructor")
internal class IslandBubbleView(
    context: Context,
    private val callbacks: Callbacks,
) : View(context) {

    internal interface Callbacks {
        fun onBubbleTap()
        fun onBubbleSwap()
    }

    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f).toFloat()
        color = 0x33FFFFFF
    }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    private val clip = Path()
    private var art: Bitmap? = null
    private var downX = 0f

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            callbacks.onBubbleTap()
            return true
        }
    })

    init {
        setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> downX = event.rawX
                MotionEvent.ACTION_UP -> {
                    if (event.rawX - downX > dp(26f)) {
                        callbacks.onBubbleSwap()
                        return@setOnTouchListener true
                    }
                }
            }
            gestures.onTouchEvent(event)
        }
    }

    fun setArt(value: Bitmap?) {
        art = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val radius = size / 2f
        canvas.drawCircle(cx, cy, radius, fill)
        val bitmap = art
        if (bitmap != null && !bitmap.isRecycled) {
            clip.reset()
            clip.addCircle(cx, cy, radius - dp(2f), Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clip)
            val inset = dp(2f)
            val side = size - inset * 2f
            val left = (width - side) / 2f
            val top = (height - side) / 2f
            canvas.drawBitmap(
                bitmap,
                android.graphics.Rect(0, 0, bitmap.width, bitmap.height),
                android.graphics.RectF(left, top, left + side, top + side),
                bitmapPaint,
            )
            canvas.restore()
        }
        canvas.drawCircle(cx, cy, radius - dp(0.5f), ring)
    }

    private fun dp(value: Float): Int = (value * density).toInt().coerceAtLeast(1)
}
