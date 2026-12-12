package io.github.dryearth.Nanaya.workspace.island

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * The capsule itself. Drawn as a black rounded shape with a faint top
 * highlight; when the window supports cross-window blur the fill is translucent
 * so the blur shows through.
 */
@SuppressLint("ViewConstructor")
internal class IslandCapsuleView(
    context: Context,
    private val callbacks: IslandCallbacks,
) : FrameLayout(context) {

    internal enum class Action { PREV, TOGGLE, NEXT, OPEN, CLOSE }

    internal interface IslandCallbacks {
        fun onTap()
        fun onAction(action: Action)
    }

    private val density = resources.displayMetrics.density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f).toFloat()
    }
    private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }

    private var expansion = 0f
    private var current: IslandItem? = null
    private var blurActive = false
    private var hole: Rect = Rect()

    private val collapsedRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10f), 0, dp(10f), 0)
    }
    private val collapsedIcon = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
    }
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
    private val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(Color.WHITE)
        progressBackgroundTintList = ColorStateList.valueOf(0x33FFFFFF)
    }
    private val controls = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val previousButton = mediaButton(android.R.drawable.ic_media_previous) {
        callbacks.onAction(Action.PREV)
    }
    private val playButton = mediaButton(android.R.drawable.ic_media_play) {
        callbacks.onAction(Action.TOGGLE)
    }
    private val nextButton = mediaButton(android.R.drawable.ic_media_next) {
        callbacks.onAction(Action.NEXT)
    }
    private val openButton = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(0xFFAFC6FF.toInt())
        setPadding(dp(10f), dp(6f), 0, dp(6f))
        text = "打开"
        setOnClickListener { callbacks.onAction(Action.OPEN) }
    }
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

    init {
        setWillNotDraw(false)
        addView(
            collapsedRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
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
                addView(openButton, LinearLayout.LayoutParams(0, dp(36f), 1f).apply {
                    gravity = Gravity.CENTER_VERTICAL
                })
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
        setOnClickListener { callbacks.onTap() }
        setOnLongClickListener {
            callbacks.onAction(Action.OPEN)
            true
        }
    }

    fun setBlurActive(active: Boolean) {
        blurActive = active
        invalidate()
    }

    /** Top edge of the camera hole inside this view; expanded content starts below it. */
    fun setHole(bounds: Rect) {
        hole = bounds
        expandedPanel.setPadding(dp(14f), bounds.bottom + dp(6f), dp(14f), dp(12f))
    }

    fun setExpansion(value: Float) {
        expansion = value.coerceIn(0f, 1f)
        collapsedRow.alpha = 1f - expansion
        collapsedRow.visibility = if (expansion < 0.98f) View.VISIBLE else View.GONE
        expandedPanel.alpha = ((expansion - 0.35f) / 0.65f).coerceIn(0f, 1f)
        expandedPanel.visibility = if (expansion > 0.02f) View.VISIBLE else View.GONE
        invalidate()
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
        fillPaint.shader = if (blurActive) {
            LinearGradient(
                0f, 0f, w, h,
                intArrayOf(0xB3050709.toInt(), 0x99090C11.toInt(), 0xB3050709.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        } else {
            LinearGradient(
                0f, 0f, w, h,
                intArrayOf(0xFF06080B.toInt(), 0xFF0C1016.toInt(), 0xFF06080B.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, fillPaint)
        // Punch the camera area back to pure black so the hole never looks lifted.
        if (expansion < 0.35f && hole.width() > 0) {
            canvas.drawRoundRect(
                hole.left.toFloat(), hole.top.toFloat(),
                hole.right.toFloat(), hole.bottom.toFloat(),
                hole.height() / 2f, hole.height() / 2f, holePaint,
            )
        }
        highlightPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0x38FFFFFF, 0x0AFFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.35f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(
            dp(0.5f).toFloat(), dp(0.5f).toFloat(), w - dp(0.5f), h - dp(0.5f),
            radius, radius, highlightPaint,
        )
    }

    fun bind(item: IslandItem) {
        current = item
        val bitmap = item.art ?: item.iconRes.takeIf { it != 0 }?.let { drawable(it) }
        if (bitmap is Bitmap) {
            collapsedIcon.setImageBitmap(bitmap)
            artView.setImageBitmap(bitmap)
        } else {
            collapsedIcon.setImageDrawable(bitmap as? Drawable)
            artView.setImageDrawable(bitmap as? Drawable)
        }
        collapsedIcon.visibility = if (bitmap == null) View.INVISIBLE else View.VISIBLE
        collapsedLabel.text = collapsedLabel(item)
        titleView.text = item.title
        subtitleView.text = item.subtitle
        subtitleView.visibility = if (item.subtitle.isBlank()) View.GONE else View.VISIBLE
        diagnosticsView.text = "来源 · " + when (item.kind) {
            IslandKind.MEDIA -> "媒体"
            IslandKind.CHARGING -> "充电"
            IslandKind.ALARM -> "闹钟"
            IslandKind.ACTIVITY -> "第三方活动"
        }
        progressBar.visibility = if (item.progress in 0..100) View.VISIBLE else View.GONE
        progressBar.progress = item.progress.coerceIn(0, 100)
        val media = item.media
        previousButton.visibility = if (media != null) View.VISIBLE else View.GONE
        nextButton.visibility = if (media != null) View.VISIBLE else View.GONE
        playButton.visibility = if (media != null) View.VISIBLE else View.GONE
        playButton.setImageResource(
            if (media?.playing == true) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play,
        )
        openButton.visibility = if (media != null || item.contentIntent != null) {
            View.VISIBLE
        } else {
            View.GONE
        }
        controls.visibility = if (media != null || item.contentIntent != null) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    fun updateProgress(progress: Int) {
        if (progressBar.visibility == View.VISIBLE) progressBar.progress = progress.coerceIn(0, 100)
    }

    private fun collapsedLabel(item: IslandItem): String = when (item.kind) {
        IslandKind.MEDIA -> if (item.media?.playing == true) "播放中" else "暂停"
        IslandKind.CHARGING -> item.title
        IslandKind.ALARM -> item.title
        IslandKind.ACTIVITY -> if (item.progress in 0..100) "${item.progress}%" else "动态"
    }

    private fun mediaButton(icon: Int, onClick: () -> Unit): ImageButton =
        ImageButton(context).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            background = null
            scaleType = ImageView.ScaleType.CENTER
            setOnClickListener { onClick() }
        }

    private fun drawable(res: Int): Drawable? = runCatching {
        context.getDrawable(res)?.mutate()?.apply {
            setTint(Color.WHITE)
        }
    }.getOrNull()

    private fun dp(value: Float): Int = (value * density).toInt().coerceAtLeast(1)
}
