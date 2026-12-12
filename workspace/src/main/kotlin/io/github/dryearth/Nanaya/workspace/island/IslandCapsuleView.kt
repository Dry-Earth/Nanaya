package io.github.dryearth.Nanaya.workspace.island

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.min

/**
 * The capsule itself: a pure black pill with a hairline highlight so the
 * camera hole becomes invisible. Tap expands, horizontal swipe switches the
 * media session, long press opens the source app.
 */
@SuppressLint("ViewConstructor")
internal class IslandCapsuleView(
    context: Context,
    private val callbacks: IslandCallbacks,
) : FrameLayout(context) {

    internal enum class Action { PREV, TOGGLE, NEXT, OPEN, CLOSE, COLLAPSE }

    internal interface IslandCallbacks {
        fun onTap()
        fun onAction(action: Action)
        fun onSwipe(forward: Boolean)
        fun onDrag(fraction: Float, fromExpanded: Boolean)
        fun onDragEnd(fraction: Float, fromExpanded: Boolean)
    }

    private val density = resources.displayMetrics.density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private var expansion = 0f
    private var lastExpansion = 0f
    private var glintPhase = -1f
    private var glintAnimator: ValueAnimator? = null
    private var dragDy = 0f
    private var dragFromExpanded = false
    private var dragging = false
    private var collapseTap = false

    private val collapsedRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10f), 0, dp(10f), 0)
    }
    private val collapsedIcon = IconView(context)
    private val collapsedLabel = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        setTextColor(0xB3FFFFFF.toInt())
        maxLines = 1
        gravity = Gravity.END
    }

    private val expandedPanel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setPadding(dp(14f), dp(8f), dp(14f), dp(12f))
    }

    private val artView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(10f).toFloat())
            }
        }
    }
    private val titleView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(Color.WHITE)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val subtitleView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(0x99FFFFFF.toInt())
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val timeView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        setTextColor(0x66FFFFFF)
        gravity = Gravity.END
    }
    private val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(Color.WHITE)
        progressBackgroundTintList = ColorStateList.valueOf(0x33FFFFFF)
    }
    private val controls = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }
    private val previousButton = iconButton(IconView.Kind.PREV) { callbacks.onAction(Action.PREV) }
    private val playButton = iconButton(IconView.Kind.PLAY) { callbacks.onAction(Action.TOGGLE) }
    private val nextButton = iconButton(IconView.Kind.NEXT) { callbacks.onAction(Action.NEXT) }
    private val closeButton = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        setTextColor(0x99FFFFFF.toInt())
        gravity = Gravity.CENTER
        setPadding(dp(8f), 0, 0, 0)
        text = "×"
        setOnClickListener { callbacks.onAction(Action.CLOSE) }
    }
    private val diagnosticsView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        setTextColor(0x66FFFFFF)
        gravity = Gravity.CENTER
        setPadding(0, dp(3f), 0, 0)
    }
    private val dragHandleBar = View(context).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(2f).toFloat()
            setColor(0x33FFFFFF)
        }
    }
    private val dragHandleRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        addView(dragHandleBar, LinearLayout.LayoutParams(dp(36f), dp(4f)))
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            when {
                collapseTap -> callbacks.onAction(Action.COLLAPSE)
                expansion > 0.5f -> callbacks.onAction(Action.OPEN)
                else -> callbacks.onTap()
            }
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            callbacks.onAction(Action.OPEN)
        }

        override fun onFling(
            first: MotionEvent?,
            second: MotionEvent,
            velocityX: Float,
            velocityY: Float,
        ): Boolean {
            if (first == null) return false
            val dx = second.x - first.x
            val dy = second.y - first.y
            if (abs(dx) > dp(28f) && abs(dx) > abs(dy) * 1.4f) {
                callbacks.onSwipe(dx < 0f)
                return true
            }
            return false
        }

        override fun onScroll(
            first: MotionEvent?,
            current: MotionEvent,
            distanceX: Float,
            distanceY: Float,
        ): Boolean {
            if (first == null) return false
            if (abs(current.rawX - first.rawX) > abs(current.rawY - first.rawY)) return false
            dragDy = current.rawY - first.rawY
            dragging = true
            callbacks.onDrag(dragFraction(), dragFromExpanded)
            return true
        }
    })

    init {
        setWillNotDraw(false)
        addView(collapsedRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        collapsedRow.addView(collapsedIcon, LinearLayout.LayoutParams(dp(20f), dp(20f)))
        collapsedRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        collapsedRow.addView(collapsedLabel, LinearLayout.LayoutParams(dp(34f), dp(16f)))
        addView(
            expandedPanel,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM
            },
        )
        expandedPanel.addView(
            dragHandleRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(16f)),
        )
        expandedPanel.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(artView, LinearLayout.LayoutParams(dp(44f), dp(44f)))
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(10f), 0, dp(6f), 0)
                        addView(titleView)
                        addView(subtitleView)
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(closeButton, LinearLayout.LayoutParams(dp(28f), dp(28f)))
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        expandedPanel.addView(
            timeView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4f) },
        )
        expandedPanel.addView(
            progressBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3f)).apply {
                topMargin = dp(8f)
            },
        )
        expandedPanel.addView(
            controls.apply {
                addView(previousButton, LinearLayout.LayoutParams(dp(36f), dp(36f)))
                addView(playButton, LinearLayout.LayoutParams(dp(36f), dp(36f)))
                addView(nextButton, LinearLayout.LayoutParams(dp(36f), dp(36f)))
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40f)).apply {
                topMargin = dp(2f)
            },
        )
        expandedPanel.addView(
            diagnosticsView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        setOnTouchListener { _, event -> handleTouch(event, false) }
        expandedPanel.setOnTouchListener { _, event -> handleTouch(event, false) }
        dragHandleRow.setOnTouchListener { _, event -> handleTouch(event, true) }
    }

    private fun handleTouch(event: MotionEvent, collapseOnTap: Boolean): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                collapseTap = collapseOnTap
                dragDy = 0f
                dragging = false
                dragFromExpanded = expansion > 0.5f
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    callbacks.onDragEnd(dragFraction(), dragFromExpanded)
                }
            }
        }
        return gestures.onTouchEvent(event)
    }

    private fun dragFraction(): Float {
        val gap = dp(if (dragFromExpanded) 60f else 80f).toFloat()
        return (if (dragFromExpanded) 1f else 0f) + dragDy / gap
    }

    /** Top edge of the camera hole inside this view; expanded content starts below it. */
    fun setHole(bounds: Rect) {
        expandedPanel.setPadding(dp(14f), bounds.bottom + dp(6f), dp(14f), dp(12f))
    }

    fun setExpansion(value: Float) {
        val next = value.coerceIn(0f, 1f)
        if (next >= 0.92f && lastExpansion < 0.92f) startGlint()
        lastExpansion = next
        expansion = next
        collapsedRow.alpha = 1f - expansion
        collapsedRow.visibility = if (expansion < 0.98f) View.VISIBLE else View.GONE
        expandedPanel.alpha = ((expansion - 0.35f) / 0.65f).coerceIn(0f, 1f)
        expandedPanel.visibility = if (expansion > 0.02f) View.VISIBLE else View.GONE
        invalidate()
    }

    private fun startGlint() {
        glintAnimator?.cancel()
        glintAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 650L
            interpolator = PathInterpolator(0.2f, 0f, 0.2f, 1f)
            addUpdateListener {
                glintPhase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        glintAnimator?.cancel()
        glintAnimator = null
        super.onDetachedFromWindow()
    }

    fun cornerRadius(): Float = if (expansion <= 0f) {
        height / 2f
    } else {
        dp(24f) * expansion + (height / 2f) * (1f - expansion)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = cornerRadius()
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, fillPaint)
        val rimInset = dp(0.8f).toFloat()
        rimPaint.strokeWidth = dp(1.2f).toFloat()
        rimPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0x66FFFFFF, 0x2EFFFFFF, 0x12FFFFFF),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(
            rimInset, rimInset, w - rimInset, h - rimInset, radius, radius, rimPaint,
        )
        val innerInset = rimInset + dp(1.4f)
        innerRimPaint.strokeWidth = dp(1f).toFloat()
        innerRimPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0x00FFFFFF, 0x5A000000, 0x99000000.toInt()),
            floatArrayOf(0f, 0.25f, 1f),
            Shader.TileMode.CLAMP,
        )
        val innerRadius = (radius - dp(1f)).coerceAtLeast(dp(2f).toFloat())
        canvas.drawRoundRect(
            innerInset, innerInset, w - innerInset, h - innerInset,
            innerRadius, innerRadius, innerRimPaint,
        )
        if (glintPhase in 0f..1f) {
            val band = w * 0.55f
            val center = -band + (w + band * 2f) * glintPhase
            glintPaint.strokeWidth = dp(1.6f).toFloat()
            glintPaint.shader = LinearGradient(
                center - band / 2f, 0f, center + band / 2f, 0f,
                intArrayOf(0x00FFFFFF, 0x80FFFFFF.toInt(), 0x00FFFFFF),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(
                rimInset, rimInset, w - rimInset, h - rimInset, radius, radius, glintPaint,
            )
        }
    }

    fun bind(item: IslandItem) {
        val art = item.art
        if (art != null) {
            collapsedIcon.showBitmap(art)
            artView.setImageBitmap(art)
            artView.visibility = View.VISIBLE
        } else {
            collapsedIcon.showBitmap(null)
            collapsedIcon.kind = if (item.kind == IslandKind.MEDIA) IconView.Kind.MUSIC else null
            artView.visibility = View.GONE
        }
        collapsedIcon.visibility = if (art != null || item.kind == IslandKind.MEDIA) {
            View.VISIBLE
        } else {
            View.GONE
        }
        collapsedLabel.text = collapsedLabel(item)
        titleView.text = item.title
        subtitleView.text = item.subtitle
        subtitleView.visibility = if (item.subtitle.isBlank()) View.GONE else View.VISIBLE
        diagnosticsView.text = buildString {
            append("来源 · ")
            append(
                item.sourceLabel.ifBlank {
                    when (item.kind) {
                        IslandKind.MEDIA -> "媒体"
                        IslandKind.CHARGING -> "充电"
                        IslandKind.ALARM -> "闹钟"
                        IslandKind.ACTIVITY -> "第三方活动"
                        IslandKind.NOTIFICATION -> "通知"
                    }
                },
            )
            if ((item.kind == IslandKind.MEDIA || item.kind == IslandKind.NOTIFICATION) &&
                item.sessionCount > 1
            ) {
                append(" ")
                append(item.sessionIndex + 1)
                append("/")
                append(item.sessionCount)
            }
        }
        progressBar.visibility = if (item.progress in 0..100) View.VISIBLE else View.GONE
        progressBar.progress = item.progress.coerceIn(0, 100)
        val media = item.media
        timeView.visibility = if (media != null && media.durationMs > 0L) View.VISIBLE else View.GONE
        if (media != null && media.durationMs > 0L) {
            timeView.text = clockText(media.positionMs) + " / " + clockText(media.durationMs)
        }
        previousButton.visibility = if (media != null) View.VISIBLE else View.GONE
        nextButton.visibility = if (media != null) View.VISIBLE else View.GONE
        playButton.visibility = if (media != null) View.VISIBLE else View.GONE
        playButton.kind = if (media?.playing == true) IconView.Kind.PAUSE else IconView.Kind.PLAY
        controls.visibility = if (media != null) View.VISIBLE else View.GONE
    }

    fun updateProgress(progress: Int, positionMs: Long, durationMs: Long) {
        if (progressBar.visibility == View.VISIBLE) progressBar.progress = progress.coerceIn(0, 100)
        if (durationMs > 0L) {
            timeView.visibility = View.VISIBLE
            timeView.text = clockText(positionMs) + " / " + clockText(durationMs)
        }
    }

    private fun clockText(ms: Long): String {
        val seconds = (ms / 1000L).coerceAtLeast(0L)
        val h = seconds / 3600L
        val m = (seconds % 3600L) / 60L
        val s = seconds % 60L
        return if (h > 0L) {
            String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(java.util.Locale.US, "%02d:%02d", m, s)
        }
    }

    private fun collapsedLabel(item: IslandItem): String = when (item.kind) {
        IslandKind.MEDIA -> if (item.media?.playing == true) "播放中" else "暂停"
        IslandKind.CHARGING -> item.title
        IslandKind.ALARM -> item.title
        IslandKind.ACTIVITY -> if (item.progress in 0..100) "${item.progress}%" else "动态"
        IslandKind.NOTIFICATION -> if (item.progress in 0..100) "${item.progress}%" else "通知"
    }

    private fun iconButton(kind: IconView.Kind, onClick: () -> Unit): IconView =
        IconView(context).apply {
            this.kind = kind
            setOnClickListener { onClick() }
        }

    private fun dp(value: Float): Int = (value * density).toInt().coerceAtLeast(1)

    /** Crisp vector-style glyphs drawn with a Path; also displays album art. */
    private class IconView(context: Context) : View(context) {
        enum class Kind { PREV, PLAY, PAUSE, NEXT, MUSIC }

        var kind: Kind? = null
            set(value) {
                field = value
                invalidate()
            }

        private var bitmap: Bitmap? = null
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            isFilterBitmap = true
        }
        private val path = Path()
        private val source = Rect()
        private val target = RectF()

        fun showBitmap(value: Bitmap?) {
            bitmap = value
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val art = bitmap
            if (art != null && !art.isRecycled) {
                source.set(0, 0, art.width, art.height)
                val side = min(w, h)
                target.set((w - side) / 2f, (h - side) / 2f, (w + side) / 2f, (h + side) / 2f)
                canvas.drawBitmap(art, source, target, paint)
                return
            }
            val glyph = kind ?: return
            val s = min(w, h)
            val cx = w / 2f
            val cy = h / 2f
            path.reset()
            when (glyph) {
                Kind.PLAY -> {
                    path.moveTo(cx - s * 0.18f, cy - s * 0.27f)
                    path.lineTo(cx + s * 0.27f, cy)
                    path.lineTo(cx - s * 0.18f, cy + s * 0.27f)
                    path.close()
                }
                Kind.PAUSE -> {
                    val bar = s * 0.10f
                    path.addRoundRect(cx - s * 0.18f, cy - s * 0.24f, cx - s * 0.18f + bar,
                        cy + s * 0.24f, bar / 2f, bar / 2f, Path.Direction.CW)
                    path.addRoundRect(cx + s * 0.08f, cy - s * 0.24f, cx + s * 0.08f + bar,
                        cy + s * 0.24f, bar / 2f, bar / 2f, Path.Direction.CW)
                }
                Kind.PREV -> {
                    val bar = s * 0.09f
                    path.addRect(cx - s * 0.28f, cy - s * 0.24f, cx - s * 0.28f + bar,
                        cy + s * 0.24f, Path.Direction.CW)
                    path.moveTo(cx + s * 0.26f, cy - s * 0.24f)
                    path.lineTo(cx + s * 0.26f, cy + s * 0.24f)
                    path.lineTo(cx - s * 0.15f, cy)
                    path.close()
                }
                Kind.NEXT -> {
                    val bar = s * 0.09f
                    path.addRect(cx + s * 0.19f, cy - s * 0.24f, cx + s * 0.19f + bar,
                        cy + s * 0.24f, Path.Direction.CW)
                    path.moveTo(cx - s * 0.26f, cy - s * 0.24f)
                    path.lineTo(cx - s * 0.26f, cy + s * 0.24f)
                    path.lineTo(cx + s * 0.15f, cy)
                    path.close()
                }
                Kind.MUSIC -> {
                    path.addCircle(cx - s * 0.09f, cy + s * 0.15f, s * 0.12f, Path.Direction.CW)
                    path.addRect(cx + s * 0.02f, cy - s * 0.28f, cx + s * 0.08f, cy + s * 0.15f,
                        Path.Direction.CW)
                    path.moveTo(cx + s * 0.08f, cy - s * 0.28f)
                    path.lineTo(cx + s * 0.26f, cy - s * 0.18f)
                    path.lineTo(cx + s * 0.26f, cy - s * 0.05f)
                    path.lineTo(cx + s * 0.08f, cy - s * 0.15f)
                    path.close()
                }
            }
            canvas.drawPath(path, paint)
        }
    }
}
