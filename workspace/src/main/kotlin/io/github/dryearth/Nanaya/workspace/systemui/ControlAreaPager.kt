package io.github.dryearth.Nanaya.workspace.systemui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Region
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.dryearth.Nanaya.workspace.R
import io.github.dryearth.Nanaya.workspace.config.AppLanguage
import io.github.dryearth.Nanaya.workspace.display.TaskSwitcherView
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.dryearth.Nanaya.workspace.workspace.ControlAreaVideoState
import io.github.dryearth.Nanaya.workspace.workspace.SelectedRecentTask
import io.github.dryearth.Nanaya.workspace.workspace.WorkspaceControlMetrics
import kotlin.math.abs
import kotlin.math.roundToInt

/** Retained task, secondary-window and video pages, measured and dragged in panel-local axes. */
internal class ControlAreaPager(
    context: Context,
    private val appStrip: AppStripView,
    private val secondaryContent: View,
    onTaskClicked: (SelectedRecentTask) -> Unit,
    onTaskDragStarting: (View, SelectedRecentTask) -> Boolean,
    onTaskDragTouch: (View, MotionEvent) -> Boolean,
    excludedTaskIds: () -> Set<Int>,
    private val onFloatingPipBoundsChanged: (Rect?) -> Unit,
) : FrameLayout(context), WorkspacePanelRotationContent {
    private val tasks = RecentTasksView(context, onTaskClicked, onTaskDragStarting,
        onTaskDragTouch, excludedTaskIds)
    private val tasksPage = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(tasks, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(appStrip, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(STRIP_HEIGHT_DP.toFloat()).toInt()))
    }
    private val secondaryPage = FrameLayout(context).apply {
        addView(secondaryContent, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }
    private val video = ControlAreaVideoView(
        context,
        ::onVideoStateChanged,
        onReleaseRequested = { showPage(0) },
        canAutomaticallyCapture = {
            activePointerId == MotionEvent.INVALID_POINTER_ID && !consumesTaskGesture && !isInternalDragActive() &&
                settleAnimator?.isRunning != true
        },
    )
    private val dismissHint = TextView(context).apply {
        text = AppLanguage.string(context, R.string.window_drop_background)
        textSize = 18f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.argb(230, 28, 77, 90))
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minimumVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity * 2
    private val maximumVelocity = ViewConfiguration.get(context).scaledMaximumFlingVelocity
    private val tabLabels = listOf(R.string.control_page_tasks, R.string.control_page_secondary, R.string.control_page_video)
    private val boundaryDivider = View(context).apply {
        setBackgroundColor(Color.argb(90, 255, 255, 255))
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var embedded = false
    private var selectedPage = 0
    private var pageOffset = 0f
    private var settleAnimator: ValueAnimator? = null
    private var dragging = false
    private var verticalGesture = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var gestureOffset = 0f
    private var velocity: VelocityTracker? = null
    private var taskGesture: TaskPageGesture? = null
    private var consumesTaskGesture = false
    private var landscape = false
    private var controlOnLeft = false
    private val touchRegion = WorkspaceTouchRegion(this, ::fillTouchRegion)

    init {
        clipChildren = true
        clipToPadding = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        fun pageParams() = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        addView(video, pageParams())
        // Keep ordinary controls after the SurfaceView hole during transparent-region gathering.
        addView(secondaryPage, pageParams())
        addView(tasksPage, pageParams())
        addView(dismissHint, pageParams())
        // Keep the workspace boundary fixed as the pages slide.
        addView(boundaryDivider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1f).toInt().coerceAtLeast(1), Gravity.BOTTOM))
        updatePagePositions()
    }

    fun setLandscape(value: Boolean, isControlOnLeft: Boolean, refreshHost: Boolean = true) {
        if (landscape == value && controlOnLeft == isControlOnLeft) return
        landscape = value
        controlOnLeft = isControlOnLeft
        if (refreshHost) video.refreshHost()
        requestLayout()
    }

    override fun onPanelRotationChanged(rotationDegrees: Float) {
        video.setPanelRotation(rotationDegrees)
    }

    fun setWorkspaceState(visible: Boolean, locked: Boolean) {
        tasks.setWorkspaceVisible(visible && !locked)
        appStrip.setWorkspaceVisible(visible && !locked)
        if (!visible || locked) {
            cancelGesture()
            showPage(0, animate = false)
        }
        video.setWorkspaceState(visible, locked)
    }

    fun refreshHost() = video.refreshHost()

    fun openDockedPip(taskId: Int) = video.openDockedPip(taskId)

    fun onTasksChanged() = tasks.onTasksChanged()

    fun finishInternalTaskDrag() = tasks.finishInternalDrag()

    fun showSecondaryPage() = showPage(0)

    /** Drop affordance for the control strip: the dismiss hint for slot drags, or
      * the secondary-window hint/canvas highlight for app and recent-task drags. */
    fun setDropTargetHighlighted(background: Boolean, secondary: Boolean) {
        (secondaryContent as? TaskSwitcherView)?.setDropHighlighted(secondary && selectedPage == 0)
        val label = when {
            background -> R.string.window_drop_background
            secondary && selectedPage != 0 -> R.string.window_drop_secondary
            else -> null
        }
        if (label == null) {
            dismissHint.visibility = GONE
            return
        }
        dismissHint.text = AppLanguage.string(context, label)
        dismissHint.visibility = VISIBLE
    }

    fun isSecondaryPageSelected() = selectedPage == 0

    /** Soft pop for freshly landed secondary-window content. Scale only: an
      * alpha dip would expose the window background and read as a flash. */
    fun playSecondaryEntrance() {
        secondaryContent.animate().cancel()
        secondaryContent.scaleX = 0.97f
        secondaryContent.scaleY = 0.97f
        secondaryContent.animate().scaleX(1f).scaleY(1f)
            .setDuration(180L).setInterpolator(DecelerateInterpolator(1.4f)).start()
    }

    private fun isInternalDragActive() = appStrip.isInternalAppDragActive() || tasks.isInternalDragActive() ||
        (secondaryContent as? TaskSwitcherView)?.isForwardDragActive() == true

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        video.setNativeInputAvailable(touchRegion.install())
        post { SystemUiStatusBarGestureInstaller.install(this) }
    }

    override fun onDetachedFromWindow() {
        cancelGesture()
        video.setNativeInputAvailable(false)
        touchRegion.remove()
        WorkspacePipMotionHook.layer = null
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cancelGesture()
        pageOffset = selectedPage * w.toFloat()
        updatePagePositions()
        video.refreshHost()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (dispatchTaskGesture(event)) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            velocity?.recycle()
            velocity = VelocityTracker.obtain()
            activePointerId = event.getPointerId(0)
            downX = event.x
            downY = event.y
            gestureOffset = pageOffset
            verticalGesture = false
            dragging = settleAnimator?.isRunning == true
            settleAnimator?.cancel()
            settleAnimator = null
        } else if (event.actionMasked == MotionEvent.ACTION_POINTER_UP &&
            event.getPointerId(event.actionIndex) == activePointerId) {
            val replacement = if (event.actionIndex == 0) 1 else 0
            activePointerId = event.getPointerId(replacement)
            downX = event.getX(replacement)
            downY = event.getY(replacement)
            gestureOffset = pageOffset
            velocity?.clear()
        }
        velocity?.addMovement(event)
        val handled = super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            velocity?.recycle()
            velocity = null
            activePointerId = MotionEvent.INVALID_POINTER_ID
            dragging = false
        }
        return handled
    }

    private fun dispatchTaskGesture(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                taskGesture = null
                consumesTaskGesture = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (consumesTaskGesture) {
                    taskGesture = null
                } else if (event.pointerCount == 2 && selectedPage == -1 && tasks.canStartPageGesture()) {
                    val cancel = MotionEvent.obtain(event)
                    try {
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                    } finally {
                        cancel.recycle()
                    }
                    cancelGesture()
                    consumesTaskGesture = true
                    taskGesture = TaskPageGesture(GestureFinger(event, 0), GestureFinger(event, 1))
                } else if (event.pointerCount == 2 && selectedPage == 0) {
                    // The app inside may need both fingers (pinch zoom): track the
                    // pair but leave the stream alone until a sweep matches.
                    taskGesture = TaskPageGesture(GestureFinger(event, 0), GestureFinger(event, 1))
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val gesture = taskGesture
                if (gesture != null && !consumesTaskGesture && selectedPage == 0) {
                    val distance = maxOf(dp(40f), touchSlop * 2f)
                    val delta = gesture.horizontalPageDelta(event, distance)
                    if (delta != null) {
                        val cancel = MotionEvent.obtain(event)
                        try {
                            cancel.action = MotionEvent.ACTION_CANCEL
                            super.dispatchTouchEvent(cancel)
                        } finally {
                            cancel.recycle()
                        }
                        consumesTaskGesture = true
                        taskGesture = null
                        showPage(selectedPage + delta)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val gesture = taskGesture
                taskGesture = null
                if (gesture != null && selectedPage == -1 && tasks.canStartPageGesture()) {
                    val distance = maxOf(dp(40f), touchSlop * 2f)
                    when {
                        gesture.matches(event, distance, horizontal = true) -> showPage(0)
                        gesture.matches(event, distance, horizontal = false) -> tasks.clearBackgroundTasks()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                taskGesture = null
                val consumed = consumesTaskGesture
                consumesTaskGesture = false
                return consumed
            }
        }
        return consumesTaskGesture
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (isInternalDragActive()) return false
        if (dragging) return true
        return tryStartPageDrag(event)
    }

    private fun tryStartPageDrag(event: MotionEvent): Boolean {
        if (isInternalDragActive()) return false
        // The secondary window forwards single-finger swipes to its own app;
        // only two-finger sweeps page away from it.
        if (selectedPage == 0) return false
        if (event.actionMasked != MotionEvent.ACTION_MOVE || verticalGesture) return false
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return false
        val dx = event.getX(index) - downX
        val dy = event.getY(index) - downY
        if (abs(dy) > touchSlop && abs(dy) > abs(dx)) {
            verticalGesture = true
            return false
        }
        if (abs(dx) <= touchSlop || abs(dx) <= abs(dy) * 1.2f) return false
        val direction = if (dx < 0f) 1 else -1
        if (selectedPage == -1) {
            val localX = downX - tasksPage.translationX
            if (tasks.canScrollHorizontallyAt(localX, downY, direction)) return false
            if (appStrip.canScrollHorizontallyAt(localX - appStrip.left, downY - appStrip.top, direction)) return false
        }
        if ((pageOffset <= -width && dx > 0f) || (pageOffset >= width && dx < 0f)) return false
        dragging = true
        // Start at the handoff point, excluding distance already consumed by app scrolling.
        downX = event.getX(index)
        downY = event.getY(index)
        gestureOffset = pageOffset
        velocity?.clear()
        velocity?.addMovement(event)
        // A scrolling/dragging child may disallow interception. ViewGroup honors that
        // before reaching here; the app strip only releases it at its own scroll edge.
        parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val index = event.findPointerIndex(activePointerId)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_MOVE -> {
                // Empty video/background areas have no child touch target; in that case
                // ViewGroup routes moves directly here without onInterceptTouchEvent().
                if (!dragging) tryStartPageDrag(event)
                if (dragging && index >= 0) {
                    pageOffset = (gestureOffset - (event.getX(index) - downX))
                        .coerceIn(-width.toFloat(), width.toFloat())
                    updatePagePositions()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (index < 0) return true
                velocity?.computeCurrentVelocity(1000, maximumVelocity.toFloat())
                val vx = velocity?.getXVelocity(activePointerId) ?: 0f
                val target = if (dragging && abs(vx) > minimumVelocity) {
                    selectedPage + if (vx < 0f) 1 else -1
                } else if (width > 0) (pageOffset / width).roundToInt() else selectedPage
                showPage(target)
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                showPage(selectedPage)
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun gatherTransparentRegion(region: Region?): Boolean {
        super.gatherTransparentRegion(region)
        // Translation-only paging does not trigger a new window transparency hint.
        // Keep alpha compositing for this small window instead of letting a stale
        // SurfaceView hole cull the pages or indicator after a layout.
        region?.setEmpty()
        return false
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isScrollable = true
        if (selectedPage < 1) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (selectedPage > -1) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (!isInternalDragActive() && action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD && selectedPage < 1) {
            showPage(selectedPage + 1)
            return true
        }
        if (!isInternalDragActive() && action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD && selectedPage > -1) {
            showPage(selectedPage - 1)
            return true
        }
        return super.performAccessibilityAction(action, arguments)
    }

    private fun onVideoStateChanged(state: ControlAreaVideoState) {
        onFloatingPipBoundsChanged(state.floatingPipBounds)
        WorkspacePipMotionHook.layer = state.floatingPipLayer
        val wasEmbedded = embedded
        embedded = state.embedded
        if (embedded && !wasEmbedded && selectedPage != 1) {
            showPage(1)
        } else if (!embedded && wasEmbedded && selectedPage == 1) {
            cancelGesture()
            showPage(0)
        }
        updatePagePositions()
    }

    private fun showPage(page: Int, animate: Boolean = true) {
        selectedPage = page.coerceIn(-1, 1)
        settleAnimator?.cancel()
        settleAnimator = null
        val target = selectedPage * width.toFloat()
        if (!animate || width == 0 || abs(target - pageOffset) < 1f) {
            pageOffset = target
            updatePagePositions()
            return
        }
        settleAnimator = ValueAnimator.ofFloat(pageOffset, target).apply {
            duration = 220L
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                pageOffset = it.animatedValue as Float
                updatePagePositions()
            }
            start()
        }
    }

    private fun updatePagePositions() {
        tasksPage.translationX = -width - pageOffset
        secondaryPage.translationX = -pageOffset
        // Never use GONE/INVISIBLE here: SurfaceView must retain the remote source.
        video.translationX = width - pageOffset
        // The capsule floats over the picture, so the video can use the full panel height.
        video.setPageViewport(video.translationX, width, height)
        val videoSelected = selectedPage == 1
        val tasksSelected = selectedPage == -1
        val secondarySelected = selectedPage == 0
        tasks.setPageActive(tasksSelected && abs(pageOffset + width.toFloat()) < 1f)
        video.setPageActive(videoSelected && abs(pageOffset - width.toFloat()) < 1f)
        tasksPage.importantForAccessibility = if (tasksSelected) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        secondaryPage.importantForAccessibility = if (secondarySelected) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        video.importantForAccessibility = if (videoSelected) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        updatePageLabels()
        invalidate()
    }

    private fun updatePageLabels() {
        contentDescription = AppLanguage.string(context, tabLabels[selectedPage + 1])
    }

    private fun cancelGesture() {
        taskGesture = null
        settleAnimator?.cancel()
        settleAnimator = null
        velocity?.recycle()
        velocity = null
        dragging = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun fillTouchRegion(region: Region) {
        // The panel window already starts below the status bar; rotated subtrees swap axes.
        if (landscape) region.set(0, 0, height, width) else region.set(0, 0, width, height)
        (rootView as? WorkspacePanelHost)?.subtractFloatingPip(region)
        runCatching { video.subtractNativeInputRegion(region) }.onFailure {
            video.setNativeInputAvailable(false)
            WorkspaceLog.warn("control_video", "Native player touch region unavailable", it)
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private companion object {
        // Tile height plus the strip's internal top/bottom padding.
        const val STRIP_HEIGHT_DP = WorkspaceControlMetrics.APP_ICON_SIZE_DP + 16
    }

    private data class TaskPageGesture(val first: GestureFinger, val second: GestureFinger) {
        fun matches(event: MotionEvent, distance: Float, horizontal: Boolean) =
            first.matches(event, distance, horizontal) && second.matches(event, distance, horizontal)

        /** Page delta of a same-direction horizontal sweep: left advances. */
        fun horizontalPageDelta(event: MotionEvent, distance: Float): Int? {
            val a = first.horizontalTravel(event) ?: return null
            val b = second.horizontalTravel(event) ?: return null
            if ((a < 0f) != (b < 0f)) return null
            if (abs(a) < distance || abs(b) < distance) return null
            return if (a < 0f) 1 else -1
        }
    }

    private class GestureFinger(event: MotionEvent, index: Int) {
        private val id = event.getPointerId(index)
        private val x = event.getX(index)
        private val y = event.getY(index)

        fun matches(event: MotionEvent, distance: Float, horizontal: Boolean): Boolean {
            val index = event.findPointerIndex(id)
            if (index < 0) return false
            val dx = event.getX(index) - x
            val dy = event.getY(index) - y
            val travel = if (horizontal) -dx else -dy
            val crossAxis = if (horizontal) dy else dx
            return travel >= distance && travel > abs(crossAxis) * 1.2f
        }

        /** Signed horizontal travel while the finger clearly travels sideways. */
        fun horizontalTravel(event: MotionEvent): Float? {
            val index = event.findPointerIndex(id)
            if (index < 0) return null
            val dx = event.getX(index) - x
            val dy = event.getY(index) - y
            return if (abs(dx) > abs(dy) * 1.2f) dx else null
        }
    }

}
