package io.github.dryearth.Nanaya.workspace.systemui

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import io.github.dryearth.Nanaya.workspace.R
import io.github.dryearth.Nanaya.workspace.config.AppLanguage
import io.github.dryearth.Nanaya.workspace.display.SlotGeometry
import io.github.dryearth.Nanaya.workspace.display.SlotState
import io.github.dryearth.Nanaya.workspace.display.SlotTaskCoordinator
import io.github.dryearth.Nanaya.workspace.display.SlotTaskDrag
import io.github.dryearth.Nanaya.workspace.display.VirtualDisplaySlot
import io.github.dryearth.Nanaya.workspace.display.WORKSPACE_SLOT_COUNT
import io.github.dryearth.Nanaya.workspace.framework.ActivityTaskManagerCompat
import io.github.dryearth.Nanaya.workspace.framework.TaskSurfaceCompat
import io.github.dryearth.Nanaya.workspace.framework.WindowContainerTransactionCompat
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.dryearth.Nanaya.workspace.safety.FeatureGate
import io.github.dryearth.Nanaya.workspace.task.MainTaskPresentationCoordinator
import io.github.dryearth.Nanaya.workspace.task.TaskRepository
import io.github.dryearth.Nanaya.workspace.trigger.TriggerBroadcastContract
import io.github.dryearth.Nanaya.workspace.workspace.SidebarSide
import io.github.dryearth.Nanaya.workspace.workspace.SelectedRecentTask
import io.github.dryearth.Nanaya.workspace.workspace.SystemServerWorkspaceBridge
import io.github.dryearth.Nanaya.workspace.workspace.WorkspaceGeometry
import io.github.dryearth.Nanaya.workspace.workspace.WorkspaceTransitionSpec

class WorkspaceWindowController(
    private val context: Context,
    private val mainTaskPresenter: MainTaskPresentationCoordinator,
    private val onViewportChanged: () -> Unit,
) {
    private data class WindowRecord(val view: View, val title: String)

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val taskRepository = TaskRepository(context)
    private val viewport = WorkspaceViewport(context, onViewportChanged)
    private val records = mutableListOf<WindowRecord>()
    @Volatile private var rotationPanelHosts: List<WorkspacePanelHost> = emptyList()
    private var initialized = false
    private var slotCoordinator: SlotTaskCoordinator? = null
    private var appStrip: AppStripView? = null
    private var controlAreaPager: ControlAreaPager? = null
    private var sidebarView: FrameLayout? = null
    private var contentHighlightView: View? = null
    private var slotWindows: List<VirtualDisplaySlot> = emptyList()
    private var secondarySlot: VirtualDisplaySlot? = null
    private var secondaryExitTask: TaskRepository.RetainedTask? = null
    private var slotBackgroundSwipeEnabled = true
    private var frostStrength = 50
    private val swapAnimator = WorkspaceSwapAnimator(context)
    private val internalDrag = WorkspaceInternalDragController(
        context, ::geometry, { slotWindows.map { it.view } },
        { controlAreaPager?.isSecondaryPageSelected() == true },
        ::highlightInternalDragTarget, ::dropInternalPayload,
        {
            appStrip?.finishInternalAppDrag()
            controlAreaPager?.finishInternalTaskDrag()
        },
    )
    private val backdropHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var homePreview: Bitmap? = null
    private var homePreviewBounds = Rect()
    private val homePreviewGeneration = java.util.concurrent.atomic.AtomicInteger()
    private val homePreviewWorker = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "NanayaWorkspace-HomePreview").apply { isDaemon = true }
    }
    private var homePreviewCapturePending = false
    private var resumeContentGeneration = 0
    private var pendingResumeContent: Runnable? = null
    private var resumeFrameObserver: ViewTreeObserver? = null
    private var resumeFrameCallback: Runnable? = null
    private var rotationDrawObserver: ViewTreeObserver? = null
    private var rotationDrawCallback: ViewTreeObserver.OnPreDrawListener? = null
    private var sidebarSide = SystemServerWorkspaceBridge.sidebarSide(context)
    private var suspended = false
    private var workspaceVisible = false

    init {
        mainTaskPresenter.onHomePresented = {
            backdropHandler.postDelayed({
                if (!suspended && workspaceVisible) captureHomePreview(geometry())
            }, WorkspaceTransitionSpec.DURATION_MS + HOME_PREVIEW_SETTLE_DELAY_MS)
        }
    }

    fun suspendForLock() {
        cancelPendingRotationDraw()
        cancelPendingResumeContent()
        suspended = true
        cancelDragVisuals()
        clearHomePreview()
        slotCoordinator?.setSuspended(true)
        secondarySlot?.setSuspended(true)
        controlAreaPager?.setWorkspaceState(workspaceVisible, locked = true)
        // Keep TextureViews attached: GONE/removeView would destroy their virtual displays.
        records.forEach { record ->
            record.view.animate().cancel()
            record.view.alpha = 0f
            val params = record.view.layoutParams as WindowManager.LayoutParams
            params.flags = (params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) and
                WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER.inv()
            windowManager.updateViewLayout(record.view, params)
        }
    }

    fun resumeAfterLock(): WorkspaceGeometry {
        check(records.size == EXPECTED_WINDOW_COUNT) { "Retained SystemUI windows are unavailable" }
        cancelPendingResumeContent()
        workspaceVisible = true
        suspended = false
        // Wake reuses attached windows and the recorded layout. Re-running show()
        // starts a fresh alpha=0 entry animation and repeats all display setup.
        val geometry = geometry()
        applyWindowGeometry(geometry, refreshControls = false)
        sidebarView?.let { applySlotLayout(it, geometry) }
        records.forEach { record ->
            record.view.animate().cancel()
            record.view.visibility = View.VISIBLE
            record.view.alpha = 1f
            record.view.translationX = 0f
            record.view.translationY = 0f
            // A suspend can interrupt a drop-target attention pulse mid-scale.
            record.view.scaleX = 1f
            record.view.scaleY = 1f
        }
        resumeContentAfterFrame()
        return geometry
    }

    fun updateSuspendedOutputs(screenAwake: Boolean) {
        if (workspaceVisible && suspended) {
            slotCoordinator?.updateSuspendedOutputs(screenAwake)
            secondarySlot?.updateSuspendedOutput(screenAwake)
        }
    }

    private fun resumeContentAfterFrame() {
        val token = resumeContentGeneration
        val startedAt = SystemClock.uptimeMillis()
        val resumeContent = Runnable {
            if (token != resumeContentGeneration || suspended || !workspaceVisible) return@Runnable
            cancelPendingResumeContent()
            val geometry = currentGeometry()
            // Commit the retained panel contents before reconnecting virtual
            // displays or querying media sessions through synchronous Binder calls.
            runCatching {
                controlAreaPager?.setLandscape(geometry.isLandscape, geometry.isControlOnLeft)
                controlAreaPager?.setWorkspaceState(workspaceVisible, locked = false)
                controlAreaPager?.refreshHost()
            }.onFailure {
                WorkspaceLog.warn("workspace_unlock", "Video host resume pending", it)
            }
            runCatching { slotCoordinator?.setSuspended(false) }.onFailure {
                WorkspaceLog.warn("workspace_unlock", "Slot outputs resume pending", it)
            }
            runCatching { secondarySlot?.setSuspended(false) }.onFailure {
                WorkspaceLog.warn("workspace_unlock", "Secondary window resume pending", it)
            }
        }
        pendingResumeContent = resumeContent
        val host = records.firstOrNull { it.title == "NanayaWorkspaceTopBar" }?.view
        val observer = host?.viewTreeObserver
        if (host?.isAttachedToWindow == true && host.isHardwareAccelerated && observer?.isAlive == true) {
            val onFrame = Runnable {
                backdropHandler.post {
                    if (token != resumeContentGeneration) return@post
                    WorkspaceLog.info("workspace_unlock", "Retained panel frame submitted in ${SystemClock.uptimeMillis() - startedAt}ms")
                    resumeContent.run()
                }
            }
            resumeFrameObserver = observer
            resumeFrameCallback = onFrame
            observer.registerFrameCommitCallback(onFrame)
            host.invalidate()
            // A dropped callback must not strand the retained slot outputs.
            backdropHandler.postDelayed(resumeContent, RESUME_FRAME_FALLBACK_DELAY_MS)
        } else {
            backdropHandler.post(resumeContent)
        }
    }

    private fun cancelPendingResumeContent() {
        resumeContentGeneration += 1
        pendingResumeContent?.let(backdropHandler::removeCallbacks)
        pendingResumeContent = null
        val observer = resumeFrameObserver
        resumeFrameCallback?.let { callback ->
            if (observer?.isAlive == true) observer.unregisterFrameCommitCallback(callback)
        }
        resumeFrameObserver = null
        resumeFrameCallback = null
    }

    fun show(): WorkspaceGeometry {
        initializeIfNeeded()
        check(records.size == EXPECTED_WINDOW_COUNT) { "SystemUI windows are unavailable" }
        workspaceVisible = true
        reconfigure().getOrThrow()
        records.forEach { record ->
            val view = record.view
            view.animate().cancel()
            view.visibility = View.VISIBLE
            view.translationX = 0f
            view.alpha = 0f
            view.translationY = when (record.title) {
                "NanayaWorkspaceTopBar" -> -dp(ENTER_OFFSET_DP)
                else -> dp(ENTER_OFFSET_DP)
            }
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(WORKSPACE_ENTER_DURATION_MS)
                .setInterpolator(transitionInterpolator)
                .start()
        }
        controlAreaPager?.setWorkspaceState(visible = true, locked = false)
        appStrip?.refresh()
        if (FeatureGate.VIRTUAL_DISPLAY_SLOTS.defaultEnabled) {
            slotCoordinator?.activate()
        }
        activateSecondaryWindow()
        return geometry()
    }

    fun hide() {
        cancelPendingRotationDraw()
        cancelPendingResumeContent()
        workspaceVisible = false
        cancelDragVisuals()
        clearHomePreview()
        suspended = false
        slotCoordinator?.deactivate()
        parkAndDeactivateSecondaryWindow()
        controlAreaPager?.setWorkspaceState(visible = false, locked = false)
        records.forEach { record ->
            val view = record.view
            view.animate().cancel()
            val params = view.layoutParams as WindowManager.LayoutParams
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER.inv()
            windowManager.updateViewLayout(view, params)
            view.animate()
                .alpha(0f)
                .translationY(
                    if (record.title == "NanayaWorkspaceTopBar") -dp(EXIT_OFFSET_DP)
                    else dp(EXIT_OFFSET_DP),
                )
                .setDuration(WORKSPACE_EXIT_DURATION_MS)
                .setInterpolator(transitionInterpolator)
                .withEndAction {
                    view.visibility = View.GONE
                    view.translationX = 0f
                    view.translationY = 0f
                }
                .start()
        }
    }

    fun launchInSlot(intent: Intent): Result<Unit> {
        if (!FeatureGate.VIRTUAL_DISPLAY_SLOTS.defaultEnabled) {
            return Result.failure(IllegalStateException("VirtualDisplay slot feature disabled"))
        }
        return slotCoordinator?.launchInSlot(intent)
            ?: Result.failure(IllegalStateException("VirtualDisplay slot unavailable"))
    }

    fun onTasksChanged() {
        slotCoordinator?.onTasksChanged()
        if (workspaceVisible && !suspended) controlAreaPager?.onTasksChanged()
    }

    fun openFromLauncher(intent: Intent): Result<Unit> {
        if (canRouteToSecondary() && isLandscapeLaunch(intent)) {
            return openInSecondaryWindow(intent)
        }
        return slotCoordinator?.openFromLauncher(intent)
            ?: Result.failure(IllegalStateException("Slot coordinator unavailable"))
    }

    fun currentGeometry(refreshViewport: Boolean = false): WorkspaceGeometry =
        viewport.geometry(sidebarSide, refreshViewport)

    fun projectDisplayRotation(rotation: Int) {
        viewport.projectRotation(rotation)
    }

    fun stagePanelRotation(rotation: Int) {
        rotationPanelHosts.forEach { it.stageRotation(rotation) }
    }

    fun whenRotationFrameReady(onReady: (View) -> Unit) {
        cancelPendingRotationDraw()
        val host = records.firstOrNull { it.title == "NanayaWorkspaceTopBar" }?.view as? WorkspacePanelHost ?: return
        val observer = host.viewTreeObserver
        val callback = ViewTreeObserver.OnPreDrawListener {
            if (host.isProjectionReady()) {
                cancelPendingRotationDraw()
                onReady(host)
            }
            true
        }
        rotationDrawObserver = observer
        rotationDrawCallback = callback
        observer.addOnPreDrawListener(callback)
        host.requestLayout()
        host.invalidate()
    }

    private fun cancelPendingRotationDraw() {
        rotationDrawCallback?.let { callback ->
            rotationDrawObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(callback)
        }
        rotationDrawCallback = null
        rotationDrawObserver = null
    }

    fun setNavigationButtonsEnabled(enabled: Boolean) {
        viewport.setNavigationButtonsEnabled(enabled)
    }

    fun setSlotBackgroundSwipeEnabled(enabled: Boolean) {
        if (slotBackgroundSwipeEnabled == enabled) return
        slotBackgroundSwipeEnabled = enabled
        slotWindows.forEach { it.view.setBackgroundSwipeEnabled(enabled) }
    }

    fun reconfigure(rotationOnly: Boolean = false): Result<WorkspaceGeometry> = runCatching {
        clearHomePreview()
        initializeIfNeeded()
        check(records.size == EXPECTED_WINDOW_COUNT) { "SystemUI windows are unavailable" }
        val geometry = geometry()
        applyWindowGeometry(geometry, refreshControls = !rotationOnly)
        if (rotationOnly) {
            // Only project the existing windows into the new display coordinates.
            // Their logical content and slot buffers stay intact.
            controlAreaPager?.setLandscape(geometry.isLandscape, geometry.isControlOnLeft, refreshHost = false)
        } else {
            sidebarView?.let { applySlotLayout(it, geometry) }
        }
        secondarySlot?.setCanvasOverride(secondaryCanvas(geometry))
        WorkspaceLog.info("workspace_configuration", "Reconfigured geometry=$geometry")
        geometry
    }

    fun setSidebarSide(side: SidebarSide): Result<WorkspaceGeometry> = runCatching {
        clearHomePreview()
        initializeIfNeeded()
        check(records.size == EXPECTED_WINDOW_COUNT) { "SystemUI windows are unavailable" }
        sidebarSide = side
        val geometry = geometry()
        applyWindowGeometry(geometry)
        sidebarView?.let { panel -> applySlotLayout(panel, geometry) }
        records.firstOrNull { it.title == "NanayaWorkspaceSidebar" }?.view?.let { sidebar ->
            sidebar.animate().cancel()
            sidebar.translationY = 0f
            sidebar.alpha = 0f
            sidebar.translationX = if (side == SidebarSide.LEFT) {
                -dp(SIDEBAR_ENTER_OFFSET_DP)
            } else {
                dp(SIDEBAR_ENTER_OFFSET_DP)
            }
            sidebar.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(SIDEBAR_SWITCH_DURATION_MS)
                .setInterpolator(transitionInterpolator)
                .start()
        }
        WorkspaceLog.info("sidebar_side", "Applied side=$side geometry=$geometry")
        geometry
    }

    fun slotStatesDescription(): String = slotCoordinator
        ?.slotStates()
        ?.mapIndexed { index, state -> "${index + 1}:$state" }
        ?.joinToString(" | ")
        ?: "unavailable"

    internal fun visibleSlotTaskIds(): Set<Int> = if (!workspaceVisible || suspended) emptySet() else {
        slotCoordinator?.slotStates().orEmpty().filterIsInstance<SlotState.Occupied>()
            .mapTo(mutableSetOf()) { it.taskId }
    }

    private fun initializeIfNeeded() {
        if (initialized) return
        initialized = true
        val windowType = SystemUiWindowTypeResolver.resolve() ?: run {
            initialized = false
            return
        }
        val geometry = geometry()

        addWindow(
            title = "NanayaWorkspaceTopBar",
            view = AppStripView(
                context = context,
                onAppClicked = ::openWorkspaceApp,
                onFrostStrengthChanged = { strength ->
                    if (frostStrength != strength) {
                        frostStrength = strength
                        // Live blur/scrim update; no wallpaper capture involved.
                        applyGlassPanels()
                    }
                },
                onAppDragStarting = { source, intent ->
                    workspaceVisible && !suspended && internalDrag.start(
                        source, WorkspaceInternalDragController.Payload.App(intent),
                    )
                },
                onAppDragTouch = internalDrag::touch,
            ).let { strip ->
                appStrip = strip
                val secondary = VirtualDisplaySlot(context, SECONDARY_SLOT_INDEX)
                secondary.setCanvasOverride(secondaryCanvas(geometry))
                secondary.view.touchForwarder = ::forwardSecondaryTouch
                secondary.view.autoRevealContent = true
                secondary.view.forwardLongPressDrag = { source ->
                    val displayId = secondarySlot?.displayId()
                    val task = displayId?.let { id ->
                        taskRepository.runningTasks().firstOrNull { it.displayId == id }
                    }
                    task != null && workspaceVisible && !suspended && internalDrag.start(
                        source, WorkspaceInternalDragController.Payload.SecondaryTask(task.taskId, task.displayId),
                    )
                }
                secondary.view.forwardDragTouch = internalDrag::touch
                secondary.setListener(secondarySlotListener)
                secondarySlot = secondary
                ControlAreaPager(
                    context, strip, secondary.view,
                    onTaskClicked = { task ->
                        slotCoordinator?.openRecentInMain(task,
                            autoMinimizeCurrent = SystemUiRuntime.shouldAutoMinimizeMainOnTopAppSwitch())
                            ?.onFailure { error ->
                                WorkspaceLog.warn("recent_tasks", "Unable to open task=${task.taskId}", error)
                                android.widget.Toast.makeText(context,
                                    AppLanguage.string(context, R.string.control_task_open_failed),
                                    android.widget.Toast.LENGTH_SHORT).show()
                            }
                    },
                    onTaskDragStarting = { source, task ->
                        workspaceVisible && !suspended && internalDrag.start(source,
                            WorkspaceInternalDragController.Payload.RecentTask(task))
                    },
                    onTaskDragTouch = internalDrag::touch,
                    excludedTaskIds = {
                        visibleSlotTaskIds() + listOfNotNull(taskRepository.foregroundTask()?.taskId)
                    },
                    onFloatingPipBoundsChanged = ::setFloatingPipBounds,
                ).also { controlAreaPager = it }
            },
            width = geometry.screenWidth,
            height = geometry.topHeight,
            gravity = Gravity.TOP,
            touchable = true,
            windowType = windowType,
        )
        addWindow(
            title = "NanayaWorkspaceSidebar",
            view = sidebarPanel(geometry),
            width = geometry.sidebarWidth,
            height = geometry.contentHeight,
            gravity = Gravity.TOP or if (sidebarSide == SidebarSide.LEFT) {
                Gravity.START
            } else {
                Gravity.END
            },
            y = geometry.topHeight,
            touchable = FeatureGate.TASK_SWAP.defaultEnabled,
            windowType = windowType,
        )
        addWindow(
            title = "NanayaWorkspaceContentPanel",
            view = FrameLayout(context).apply {
                setBackgroundColor(Color.TRANSPARENT)
                addView(View(context).also { contentHighlightView = it })
            },
            width = geometry.contentWidth,
            height = geometry.contentHeight,
            gravity = Gravity.TOP or if (sidebarSide == SidebarSide.LEFT) {
                Gravity.END
            } else {
                Gravity.START
            },
            y = geometry.topHeight,
            windowType = windowType,
        )
        applyGlassPanels()
        if (records.size != EXPECTED_WINDOW_COUNT) {
            records.forEach { record ->
                try {
                    windowManager.removeView(record.view)
                } catch (error: Throwable) {
                    WorkspaceLog.warn("systemui_window", "Cleanup failed for ${record.title}", error)
                }
            }
            records.clear()
            slotCoordinator = null
            appStrip = null
            controlAreaPager = null
            secondarySlot = null
            sidebarView = null
            contentHighlightView = null
            slotWindows = emptyList()
            initialized = false
        }
    }

    private fun addWindow(
        title: String,
        view: View,
        width: Int,
        height: Int,
        gravity: Int,
        y: Int = 0,
        touchable: Boolean = false,
        windowType: Int,
    ) {
        val interactionFlags = if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val params = WindowManager.LayoutParams(
            width,
            height,
            windowType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                interactionFlags or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            this.gravity = gravity
            this.y = y
            this.title = title
            // A change in display axes is not a physical panel move. WM's default
            // move animation otherwise interpolates old/new x/y across the screen.
            runCatching {
                val privateFlags = WindowManager.LayoutParams::class.java.getField("privateFlags")
                privateFlags.setInt(this, privateFlags.getInt(this) or 0x40) // PRIVATE_FLAG_NO_MOVE_ANIMATION
            }.onFailure { WorkspaceLog.warn("systemui_window", "Unable to disable panel move animation", it) }
        }
        val hostedView = if (title == "NanayaWorkspaceContentPanel") view
            else WorkspacePanelHost(context, view, managesTouchRegion = title == "NanayaWorkspaceSidebar")
        val record = WindowRecord(hostedView, title)
        configureWindow(record, params, geometry())
        hostedView.visibility = View.GONE
        try {
            windowManager.addView(hostedView, params)
            records += record
            rotationPanelHosts = records.mapNotNull { it.view as? WorkspacePanelHost }
            WorkspaceLog.info("systemui_window", "Added $title")
        } catch (error: Throwable) {
            WorkspaceLog.error("systemui_window", "Could not add $title", error)
        }
    }

    private fun setFloatingPipBounds(bounds: Rect?) {
        rotationPanelHosts.forEach { it.setFloatingPipBounds(bounds) }
    }

    private fun applyWindowGeometry(geometry: WorkspaceGeometry, refreshControls: Boolean = true) {
        cancelDragVisuals()
        records.forEach { record ->
            val params = record.view.layoutParams as? WindowManager.LayoutParams ?: return@forEach
            configureWindow(record, params, geometry)
            windowManager.updateViewLayout(record.view, params)
        }
        if (refreshControls) {
            controlAreaPager?.setLandscape(geometry.isLandscape, geometry.isControlOnLeft)
            controlAreaPager?.refreshHost()
        }
    }

    private fun configureWindow(
        record: WindowRecord,
        params: WindowManager.LayoutParams,
        geometry: WorkspaceGeometry,
    ) {
        val touchable = !suspended && (record.title == "NanayaWorkspaceTopBar" ||
            (record.title == "NanayaWorkspaceSidebar" && FeatureGate.TASK_SWAP.defaultEnabled))
        params.flags = if (touchable) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        // A foreground app normally hides live wallpaper, so screenshotWallpaper()
        // has no surface to read on entry. Keep that surface available behind the
        // workspace until exit/lock, without sending control gestures to it.
        // Kept to the top bar only: the sidebar runs its own touch region, and an
        // extra wallpaper-requesting panel can change wallpaper/window layering.
        params.flags = if (record.title == "NanayaWorkspaceTopBar" && workspaceVisible && !suspended) {
            params.flags or WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER
        } else params.flags and WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER.inv()
        params.setWallpaperTouchEventsEnabled(false)
        // Liquid glass: blur whatever is behind the panel (live wallpaper included).
        if (record.title != "NanayaWorkspaceContentPanel") {
            params.setBlurBehindRadius(glassBlurRadiusPx())
        }
        // WorkspaceGeometry explicitly reserves navigation space in display coordinates.
        // FLAG_LAYOUT_IN_SCREEN alone does not disable inset fitting: a bottom navigation
        // inset can make WindowManager shift the entire full-height sidebar upward.
        // Apply this on both creation and reconfiguration, for either sidebar and rotation.
        params.setFitInsetsTypes(0)
        params.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        params.gravity = Gravity.TOP or Gravity.LEFT
        setWindowBounds(record.title, params, geometry)
        if (record.title == "NanayaWorkspaceContentPanel") {
            contentHighlightView?.layoutParams = FrameLayout.LayoutParams(
                geometry.contentWidth, geometry.contentHeight, Gravity.TOP or Gravity.LEFT,
            ).apply {
                leftMargin = geometry.contentLeft
                topMargin = geometry.contentTop
            }
        }
        // WM chooses these bounds during its rotation layout, before the
        // configuration callback can reach SystemUI's main looper. Without them
        // a portrait-sized window can be placed in landscape for an entire frame.
        runCatching {
            val field = WindowManager.LayoutParams::class.java.getField("paramsForRotation")
            val rotations = Array(4) { rotation ->
                WindowManager.LayoutParams().apply {
                    copyFrom(params)
                    field.set(this, null)
                    setWindowBounds(record.title, this, geometry.rotatedTo(rotation))
                }
            }
            field.set(params, rotations)
            (record.view as? WorkspacePanelHost)?.setRotationFrames(rotations.mapIndexed { rotation, bounds ->
                WorkspacePanelProjection.Frame(bounds.width, bounds.height, geometry.rotatedTo(rotation).panelRotationDegrees)
            })
        }.onFailure { WorkspaceLog.warn("systemui_window", "Rotation-specific panel bounds unavailable", it) }
        (record.view as? WorkspacePanelHost)?.setProjection(
            geometry.panelRotationDegrees, params.width, params.height,
        )
    }

    private fun setWindowBounds(title: String, params: WindowManager.LayoutParams, geometry: WorkspaceGeometry) {
        when (title) {
            "NanayaWorkspaceTopBar" -> {
                params.width = geometry.controlWidth
                params.height = geometry.controlHeight
                params.x = geometry.controlLeft
                params.y = geometry.controlTop
            }
            "NanayaWorkspaceSidebar" -> {
                params.width = geometry.sidebarPhysicalWidth
                params.height = geometry.sidebarPhysicalHeight
                params.x = geometry.sidebarLeft
                params.y = geometry.sidebarTop
            }
            "NanayaWorkspaceContentPanel" -> {
                // The transparent, non-touchable root observes full-display insets.
                // Its drag highlight child and visible tasks use the safe bounds.
                params.width = geometry.screenWidth
                params.height = geometry.screenHeight
                params.x = 0
                params.y = 0
            }
        }
    }

    private fun sidebarPanel(geometry: WorkspaceGeometry): View = object : FrameLayout(context) {
        private val dividerPaint = android.graphics.Paint().apply {
            color = Color.argb(90, 255, 255, 255)
        }

        override fun dispatchDraw(canvas: android.graphics.Canvas) {
            super.dispatchDraw(canvas)
            val thickness = resources.displayMetrics.density
            val edge = if (logicalSidebarSide(this@WorkspaceWindowController.geometry()) == SidebarSide.LEFT) width - thickness else 0f
            canvas.drawRect(edge, 0f, edge + thickness, height.toFloat(), dividerPaint)
            slotWindows.drop(1).forEach { slot ->
                val y = slot.view.top.toFloat()
                canvas.drawRect(0f, y - thickness, width.toFloat(), y, dividerPaint)
            }
        }
    }.apply {
        sidebarView = this
        setBackgroundColor(Color.TRANSPARENT)
        if (FeatureGate.VIRTUAL_DISPLAY_SLOTS.defaultEnabled) {
            slotWindows = List(WORKSPACE_SLOT_COUNT) { index -> VirtualDisplaySlot(context, index) }
            slotWindows.forEach { slot ->
                slot.view.setBackgroundSwipeEnabled(slotBackgroundSwipeEnabled)
                addView(slot.view)
            }
            applySlotLayout(this, geometry)
            slotCoordinator = SlotTaskCoordinator(
                context = context,
                slots = slotWindows,
                mainTaskPresenter = mainTaskPresenter,
                geometryProvider = ::geometry,
                returnAfterSharing = SystemUiRuntime::shouldReturnAfterSharing,
                openDockedPip = { taskId -> controlAreaPager?.openDockedPip(taskId) == true },
                onSwapAnimation = ::animateDragSwap,
                onMainSlotAnimation = ::animateMainSlotSwap,
                onInternalSlotDrag = { source, drag ->
                    internalDrag.start(source, WorkspaceInternalDragController.Payload.Slot(drag))
                },
                onInternalDragTouch = internalDrag::touch,
                onCancelSwapPreview = { swapAnimator.cancel() },
            )
        }
    }

    private fun cancelDragVisuals() {
        internalDrag.cancel()
        slotWindows.forEach { it.view.cancelBackgroundSwipe() }
        slotCoordinator?.onSlotDragEnded()
        slotCoordinator?.cancelPendingExchange()
        swapAnimator.cancel()
    }

    private fun highlightInternalDragTarget(target: WorkspaceInternalDragController.Target?) {
        slotWindows.forEachIndexed { index, slot ->
            val highlighted = target == WorkspaceInternalDragController.Target.Slot(index)
            slot.view.setDropHighlighted(highlighted)
            if (highlighted) attentionPulse(slot.view, scale = true)
        }
        controlAreaPager?.setDropTargetHighlighted(
            background = target == WorkspaceInternalDragController.Target.Background,
            secondary = target == WorkspaceInternalDragController.Target.Secondary,
        )
        contentHighlightView?.background =
            if (target == WorkspaceInternalDragController.Target.Main) {
                android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.argb(25, 62, 190, 198))
                    setStroke(dp(2).toInt(), Color.rgb(80, 216, 224))
                    cornerRadius = dp(8)
                }
            } else android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        if (target == WorkspaceInternalDragController.Target.Main) {
            contentHighlightView?.let { attentionPulse(it, scale = false) }
        }
    }

    /** A fresh drop target snaps to attention: slots pop with a settle scale,
      * the full-screen main highlight just fades in. No blanket animate().cancel():
      * the window entry/suspend animations own the alpha property and
      * ViewPropertyAnimator already replaces conflicting scale runs. */
    private fun attentionPulse(view: android.view.View, scale: Boolean) {
        val animator = if (scale) {
            view.scaleX = 0.965f
            view.scaleY = 0.965f
            view.animate().scaleX(1f).scaleY(1f)
                .setInterpolator(android.view.animation.OvershootInterpolator(2.2f))
        } else {
            view.alpha = 0.35f
            view.animate().alpha(1f)
        }
        animator.setDuration(180L).start()
    }

    private fun dropInternalPayload(
        payload: WorkspaceInternalDragController.Payload,
        target: WorkspaceInternalDragController.Target,
    ): Boolean {
        val coordinator = slotCoordinator ?: return false
        return when (target) {
            is WorkspaceInternalDragController.Target.Slot -> when (payload) {
                is WorkspaceInternalDragController.Payload.Slot -> coordinator.onSlotDropped(target.index, payload.drag)
                is WorkspaceInternalDragController.Payload.App -> coordinator.onIntentDropped(target.index, payload.intent)
                is WorkspaceInternalDragController.Payload.RecentTask -> coordinator.onRecentTaskDropped(target.index, payload.task)
                is WorkspaceInternalDragController.Payload.SecondaryTask ->
                    coordinator.dropSecondaryTaskOnSlot(target.index, payload.displayId, payload.taskId)
            }
            WorkspaceInternalDragController.Target.Main -> when (payload) {
                is WorkspaceInternalDragController.Payload.Slot -> coordinator.dropSlotIntoMain(payload.drag)
                is WorkspaceInternalDragController.Payload.RecentTask -> coordinator.openRecentInMain(payload.task,
                    autoMinimizeCurrent = SystemUiRuntime.shouldAutoMinimizeMainOnTopAppSwitch()).isSuccess
                is WorkspaceInternalDragController.Payload.App -> coordinator.openInMain(payload.intent,
                    autoMinimizeCurrent = SystemUiRuntime.shouldAutoMinimizeMainOnTopAppSwitch()).isSuccess
                is WorkspaceInternalDragController.Payload.SecondaryTask ->
                    coordinator.swapMainAndSecondary(payload.displayId)
                        .also { swapped -> if (swapped) controlAreaPager?.playSecondaryEntrance() }
            }
            WorkspaceInternalDragController.Target.Secondary -> when (payload) {
                is WorkspaceInternalDragController.Payload.App -> dropAppInSecondaryWindow(payload.intent)
                is WorkspaceInternalDragController.Payload.RecentTask -> dropRecentTaskInSecondaryWindow(payload.task)
                is WorkspaceInternalDragController.Payload.Slot,
                is WorkspaceInternalDragController.Payload.SecondaryTask -> false
            }
            WorkspaceInternalDragController.Target.Background ->
                payload is WorkspaceInternalDragController.Payload.Slot && coordinator.dismissDraggedSlot(payload.drag)
        }
    }

    private fun animateMainSlotSwap(slotIndex: Int, move: () -> Boolean, onFinished: () -> Unit) {
        animateSwap(slotIndex, null, null, move, onFinished)
    }

    private fun animateDragSwap(
        drag: SlotTaskDrag,
        targetIndex: Int?,
        move: () -> Boolean,
        onFinished: () -> Unit,
    ) {
        animateSwap(drag.slotIndex, targetIndex, drag, move, onFinished)
    }

    private fun animateSwap(
        sourceIndex: Int,
        targetIndex: Int?,
        drag: SlotTaskDrag?,
        move: () -> Boolean,
        onFinished: () -> Unit,
    ) {
        fun withoutPreview() {
            try { move() } finally { onFinished() }
        }
        if (!workspaceVisible || suspended || !canCapture()) {
            withoutPreview()
            return
        }
        val geometry = geometry()
        val previewHost = contentHighlightView?.parent as? FrameLayout
        val sourceSlot = slotWindows.getOrNull(sourceIndex)
        val sourceRect = Rect()
        if (previewHost == null || sourceSlot == null || !sourceSlot.view.getScreenVisibleRect(sourceRect)) {
            withoutPreview()
            return
        }
        val states = slotCoordinator?.slotStates().orEmpty()
        val sourceState = states.getOrNull(sourceIndex)
        val parkingMain = drag == null && targetIndex == null && sourceState is SlotState.Ready
        if (!parkingMain && sourceState !is SlotState.Occupied) {
            withoutPreview()
            return
        }
        val mainRect = Rect(geometry.contentLeft, geometry.contentTop, geometry.contentRight, geometry.contentBottom)
        if (homePreviewBounds != mainRect) clearHomePreview()
        // Use only a settled HOME frame. Never wait for a display capture on the
        // UI thread or accept an in-flight capture containing this swap overlay.
        homePreviewGeneration.incrementAndGet()
        val targetSlot = targetIndex?.let { slotWindows.getOrNull(it) }
        val targetRect = Rect(mainRect)
        if (targetIndex != null) {
            if (targetSlot == null || !targetSlot.view.getScreenVisibleRect(targetRect)) {
                withoutPreview()
                return
            }
        }
        // Reuse the shared frost thumbnail: it is cached by wallpaper+strength,
        // so the preview matches the panels without redoing the downscale.
        val mainTaskId = if (targetIndex == null) mainTaskPresenter.currentTaskId() else null
        val mainPreview = mainTaskId?.let {
            TaskSurfaceCompat.capturePreview(it, Rect(geometry.availableLeft, geometry.availableTop,
                geometry.availableRight, geometry.availableBottom))
        }
        fun slotPreview(slot: VirtualDisplaySlot): android.graphics.Bitmap? {
            val source = slot.sourceBounds()
            return slot.view.capturePreview(source.width, source.height)
        }
        val sourcePreview = if (parkingMain) mainPreview else slotPreview(sourceSlot)
        val targetOccupied = targetIndex != null && states.getOrNull(targetIndex) is SlotState.Occupied
        val targetPreview = when {
            parkingMain -> null
            targetSlot != null && targetOccupied -> slotPreview(targetSlot)
            targetIndex == null -> mainPreview
            else -> null
        }
        val needsTargetPreview = !parkingMain && (targetOccupied || mainTaskId != null)
        if (sourcePreview == null || (needsTargetPreview && targetPreview == null)) {
            sourcePreview?.recycle()
            if (targetPreview !== sourcePreview) targetPreview?.recycle()
            withoutPreview()
            return
        }
        val from = RectF(if (parkingMain) mainRect else sourceRect)
        val to = RectF(if (parkingMain) sourceRect else targetRect)
        val start = if (drag != null) {
            val point = drag.dropPoint ?: android.graphics.PointF(to.centerX(), to.centerY())
            val halfWidth = sourceRect.width() * 0.45f
            val halfHeight = sourceRect.height() * 0.45f
            RectF(point.x - halfWidth, point.y - halfHeight, point.x + halfWidth, point.y + halfHeight)
        } else RectF(from)
        val incomingTaskId = (sourceState as? SlotState.Occupied)?.taskId
        val returningHomePackage = if (parkingMain) TriggerBroadcastContract.resolveHomePackage(context) else null
        val stationaryBackground = if (parkingMain) {
            homePreview?.copy(Bitmap.Config.ARGB_8888, false)
        } else null
        val previewSlots = listOfNotNull(sourceSlot, targetSlot)
        var sourceFrame = sourceSlot.contentFrameSequence
        var targetFrame = targetSlot?.contentFrameSequence ?: 0L
        val slotToSlot = !parkingMain && targetIndex != null
        var lastContentProbe = 0L
        previewSlots.forEach { it.view.beginExchangePreview() }
        try {
            swapAnimator.animate(
                sourcePreview, targetPreview, start, from, to,
                host = previewHost,
                stationaryBackground = stationaryBackground,
                durationMs = SystemUiRuntime.swapAnimationDurationMs(),
                returningHome = parkingMain,
                // The slot's task is promoted onto display 0 and re-laid out there.
                promotingToMain = !parkingMain && targetIndex == null,
                // A click exchange should read as a content change in place. Dragging
                // keeps the spatial animation so the item still follows the finger.
                fadeInPlace = drag == null && !parkingMain,
                maxHandoffDelayMs = if (slotToSlot) {
                    WorkspaceSwapAnimator.SLOT_SWAP_HANDOFF_MAX_MS
                } else WorkspaceSwapAnimator.MAX_HANDOFF_DELAY_MS,
                move = {
                    // Ignore frames produced while the old tasks were still in
                    // place. Handoff needs a buffer after the logical exchange.
                    sourceFrame = sourceSlot.contentFrameSequence
                    targetFrame = targetSlot?.contentFrameSequence ?: 0L
                    move()
                },
                isLiveReady = {
                    val currentStates = slotCoordinator?.slotStates().orEmpty()
                    fun slotReady(index: Int, slot: VirtualDisplaySlot, frame: Long): Boolean {
                        when (currentStates.getOrNull(index)) {
                            is SlotState.Ready -> return true
                            is SlotState.Occupied -> Unit
                            else -> return false
                        }
                        if (!slot.view.textureView.isAvailable) return false
                        // Require at least two new frames: the first frame of a
                        // WebView-backed task after a display exchange is often a
                        // blank surface. Waiting past it avoids the "flash then
                        // repaint" of the slot content.
                        if (slot.contentFrameSequence >= frame + 2) return true
                        // Slot-to-slot only: a static app never paints the second
                        // frame, so idle swaps waited out the full ceiling. Accept
                        // its first fresh frame once the pixels prove real content;
                        // a uniform frame is a WebView still repainting - keep waiting.
                        if (slotToSlot && slot.contentFrameSequence > frame) {
                            val now = SystemClock.uptimeMillis()
                            if (now - lastContentProbe >= CONTENT_PROBE_INTERVAL_MS) {
                                lastContentProbe = now
                                if (slotHasRenderedContent(slot)) return true
                            }
                        }
                        return false
                    }
                    val sourceReady = slotReady(sourceIndex, sourceSlot, sourceFrame)
                    val targetReady = if (targetIndex != null && targetSlot != null) {
                        slotReady(targetIndex, targetSlot, targetFrame)
                    } else if (parkingMain) {
                        returningHomePackage != null &&
                            taskRepository.foregroundTask()?.component?.packageName == returningHomePackage
                    } else mainTaskPresenter.currentTaskId() == incomingTaskId
                    sourceReady && targetReady
                },
                onFinished = {
                    previewSlots.forEach { it.view.endExchangePreview() }
                    onFinished()
                    if (parkingMain) backdropHandler.postDelayed({
                        if (!suspended && workspaceVisible) captureHomePreview(currentGeometry())
                    }, HOME_PREVIEW_SETTLE_DELAY_MS)
                },
            )
        } catch (error: Throwable) {
            swapAnimator.cancel()
            previewSlots.forEach { it.view.endExchangePreview() }
            if (!sourcePreview.isRecycled) sourcePreview.recycle()
            if (targetPreview != null && !targetPreview.isRecycled) targetPreview.recycle()
            if (stationaryBackground != null && !stationaryBackground.isRecycled) stationaryBackground.recycle()
            throw error
        }
    }

    /** One small capture decides whether the first fresh frame already shows the
      * app's real content (final for a static app) or a uniform blank surface
      * (a WebView mid-repaint, which must keep waiting for its second frame). */
    private fun slotHasRenderedContent(slot: VirtualDisplaySlot): Boolean = runCatching {
        val bitmap = slot.view.capturePreview(CONTENT_PROBE_WIDTH, CONTENT_PROBE_HEIGHT)
            ?: return@runCatching false
        // capturePreview follows the rail rotation, so trust the returned size.
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.recycle()
        var min = Int.MAX_VALUE
        var max = Int.MIN_VALUE
        for (pixel in pixels) {
            val luma = (pixel shr 16 and 0xFF) + (pixel shr 8 and 0xFF) + (pixel and 0xFF)
            if (luma < min) min = luma
            if (luma > max) max = luma
        }
        max - min > CONTENT_PROBE_SPREAD
    }.getOrDefault(false)

    private fun captureHomePreview(geometry: WorkspaceGeometry) {
        if (homePreviewCapturePending || suspended || !workspaceVisible || swapAnimator.isRunning) return
        val bounds = Rect(geometry.contentLeft, geometry.contentTop, geometry.contentRight, geometry.contentBottom)
        val token = homePreviewGeneration.incrementAndGet()
        homePreviewCapturePending = true
        homePreviewWorker.execute {
            val result = runCatching {
                if (token != homePreviewGeneration.get() || !canCapture()) {
                    return@runCatching null
                }
                val foreground = taskRepository.foregroundTask() ?: return@runCatching null
                if (foreground.component.packageName != TriggerBroadcastContract.resolveHomePackage(context)) {
                    return@runCatching null
                }
                // The synchronous platform listener may wait seconds while the
                // display wakes. Its buffer wait must never block SystemUI drawing.
                val snapshot = TaskSurfaceCompat.captureDisplayPreview(bounds) ?: return@runCatching null
                val stillHome = runCatching { taskRepository.foregroundTask()?.taskId == foreground.taskId }
                    .getOrDefault(false)
                if (snapshot.width != bounds.width() || snapshot.height != bounds.height() || !stillHome) {
                    snapshot.recycle()
                    null
                } else snapshot
            }
            backdropHandler.post {
                homePreviewCapturePending = false
                val snapshot = result.getOrNull()
                val current = currentGeometry()
                val currentBounds = Rect(current.contentLeft, current.contentTop, current.contentRight, current.contentBottom)
                if (token != homePreviewGeneration.get() || suspended || !workspaceVisible ||
                    swapAnimator.isRunning || bounds != currentBounds || !canCapture()
                ) {
                    snapshot?.recycle()
                    // A lock/configuration change can supersede a slow capture.
                    // Warm the new lifecycle once that old request has drained.
                    if (!suspended && workspaceVisible && !swapAnimator.isRunning) {
                        backdropHandler.postDelayed({
                            if (!suspended && workspaceVisible) captureHomePreview(currentGeometry())
                        }, HOME_PREVIEW_SETTLE_DELAY_MS)
                    }
                    return@post
                }
                result.exceptionOrNull()?.let {
                    WorkspaceLog.warn("workspace_swap", "HOME preview unavailable", it)
                }
                clearHomePreview()
                homePreview = snapshot
                if (snapshot != null) homePreviewBounds.set(bounds)
            }
        }
    }

    private fun clearHomePreview() {
        homePreviewGeneration.incrementAndGet()
        homePreview?.recycle()
        homePreview = null
        homePreviewBounds.setEmpty()
    }

    private fun applySlotLayout(panel: FrameLayout, geometry: WorkspaceGeometry) {
        panel.invalidate()
        val profile = viewport.layout()
        val bounds = profile.slots
        slotWindows.forEachIndexed { index, slot ->
            slot.setLayoutProfile(profile)
            slot.view.setBackgroundSwipeSide(logicalSidebarSide(geometry))
            slot.view.layoutParams = FrameLayout.LayoutParams(
                bounds[index].width,
                bounds[index].height,
                Gravity.TOP,
            ).apply {
                marginStart = if (logicalSidebarSide(geometry) == SidebarSide.RIGHT) profile.gapPixels else 0
                marginEnd = if (logicalSidebarSide(geometry) == SidebarSide.LEFT) profile.gapPixels else 0
                topMargin = bounds[index].top
            }
        }
    }

    /** Liquid glass: a soft dark scrim on the panel; blur is applied via window params. */
    private fun applyGlassPanels() {
        listOf("NanayaWorkspaceTopBar", "NanayaWorkspaceSidebar").forEach { title ->
            val record = records.firstOrNull { it.title == title } ?: return@forEach
            (record.view as? WorkspacePanelHost)?.setPanelBackground(
                android.graphics.drawable.ColorDrawable(glassScrimColor()),
            )
            val params = record.view.layoutParams as? WindowManager.LayoutParams ?: return@forEach
            configureWindow(record, params, geometry())
            windowManager.updateViewLayout(record.view, params)
        }
    }

    private fun glassScrimColor(): Int {
        val fraction = frostStrength.coerceIn(0, 100) / 100f
        return Color.argb((GLASS_SCRIM_MIN_ALPHA + GLASS_SCRIM_ALPHA_RANGE * fraction).toInt(), 12, 18, 28)
    }

    private fun glassBlurRadiusPx(): Int {
        val fraction = frostStrength.coerceIn(0, 100) / 100f
        if (fraction <= 0f || !windowManager.isCrossWindowBlurEnabled) return 0
        return (GLASS_MAX_BLUR_DP * context.resources.displayMetrics.density *
            Math.pow(fraction.toDouble(), 1.5)).toInt()
    }

    private fun canCapture(): Boolean = runCatching {
        context.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true &&
            context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == false
    }.getOrDefault(false)

    /** Landscape 16:9 canvas spanning the control strip; the portrait geometry
      * reserves at least this thickness, so the canvas fills it edge to edge. */
    private fun secondaryCanvas(geometry: WorkspaceGeometry): SlotGeometry {
        val width = minOf(geometry.screenWidth, geometry.screenHeight)
        val height = width * 9 / 16
        return SlotGeometry(width, height, height * 160 / SECONDARY_CANVAS_HEIGHT_DP)
    }

    private fun activateSecondaryWindow() {
        val slot = secondarySlot ?: return
        slot.setCanvasOverride(secondaryCanvas(geometry()))
        slot.activate()
    }

    private val secondarySlotListener = object : VirtualDisplaySlot.Listener {
        override fun onDisplayReady(slotIndex: Int, displayId: Int) = restoreSecondaryExitTask(displayId)
        override fun onDisplayReleased(slotIndex: Int, displayId: Int?, reason: String) = Unit
        override fun onDisplayFailed(slotIndex: Int, message: String) = Unit
    }

    /** Same retention as the sidebar slots: bring the parked task back unless it
      * changed, moved elsewhere or was used on the phone since exit. */
    private fun restoreSecondaryExitTask(displayId: Int) {
        val saved = secondaryExitTask ?: return
        secondaryExitTask = null
        runCatching {
            val current = taskRepository.recentTasks(saved.userId).getOrNull()
                ?.firstOrNull { it.taskId == saved.taskId && it.userId == saved.userId }
            val live = taskRepository.findTask(saved.taskId)
            if (current == null || current.baseComponent != saved.baseComponent ||
                !current.baseIntent.filterEquals(saved.baseIntent) ||
                current.lastActiveTime > saved.lastActiveTime ||
                taskRepository.foregroundTask()?.taskId == saved.taskId ||
                (live != null && (live.displayId != Display.DEFAULT_DISPLAY || live.vendorWindowed))
            ) {
                WorkspaceLog.info("secondary_window", "Discarded changed/removed task=${saved.taskId}")
                return@runCatching
            }
            if (live == null) taskRepository.restoreRecentTask(saved.taskId, displayId).getOrThrow()
            else ActivityTaskManagerCompat.moveTaskToDisplay(saved.taskId, displayId).getOrThrow()
            WorkspaceLog.info("secondary_window", "Restored task=${saved.taskId} display=$displayId")
        }.onFailure {
            WorkspaceLog.warn("secondary_window", "Could not restore task=${saved.taskId}", it)
        }
    }

    /** Return the secondary display's tasks to the phone's default display. */
    private fun parkSecondaryTasks(displayId: Int, exceptTaskId: Int? = null): List<TaskRepository.TaskSnapshot> {
        val densityDpi = context.resources.displayMetrics.densityDpi
        val windowingMode = ActivityTaskManagerCompat.resolveWindowingMode("WINDOWING_MODE_FULLSCREEN")
            ?: WINDOWING_MODE_FULLSCREEN_FALLBACK
        val tasks = taskRepository.runningTasks()
            .filter { it.displayId == displayId && it.token != null && it.taskId != exceptTaskId }
        tasks.forEach { task ->
            WindowContainerTransactionCompat.parkInDefaultDisplay(
                checkNotNull(task.token), Rect(), densityDpi, windowingMode,
            ).getOrThrow()
            WorkspaceLog.info("secondary_window", "Parked task=${task.taskId}")
        }
        return tasks
    }

    /** Drop target for app tiles: the new app replaces the secondary window's content. */
    private fun dropAppInSecondaryWindow(intent: Intent): Boolean {
        val slot = secondarySlot ?: return false
        if (!workspaceVisible || suspended) return false
        runCatching { slot.displayId()?.let(::parkSecondaryTasks) }.onFailure {
            WorkspaceLog.warn("secondary_window", "Could not park the previous secondary task", it)
        }
        controlAreaPager?.showSecondaryPage()
        val launched = slot.launch(intent).isSuccess
        if (launched) controlAreaPager?.playSecondaryEntrance()
        return launched
    }

    /** Drop target for recent-task cards: move or restore the task onto the secondary display. */
    private fun dropRecentTaskInSecondaryWindow(selected: SelectedRecentTask): Boolean {
        val slot = secondarySlot ?: return false
        val displayId = slot.displayId() ?: return false
        if (!workspaceVisible || suspended) return false
        val dropped = runCatching {
            parkSecondaryTasks(displayId, exceptTaskId = selected.taskId)
            val live = taskRepository.findTask(selected.taskId)
            if (live == null) taskRepository.restoreRecentTask(selected.taskId, displayId).getOrThrow()
            else if (live.displayId != displayId) {
                ActivityTaskManagerCompat.setTaskResizeable(selected.taskId, TASK_RESIZE_MODE_RESIZEABLE).getOrThrow()
                ActivityTaskManagerCompat.moveTaskToDisplay(selected.taskId, displayId).getOrThrow()
            }
            // Release a main-window leash transform if the task was presented.
            mainTaskPresenter.restoreForMove(selected.taskId)
            controlAreaPager?.showSecondaryPage()
            WorkspaceLog.info("secondary_window", "Dropped recent task=${selected.taskId} display=$displayId")
        }.onFailure {
            WorkspaceLog.warn("secondary_window", "Could not drop task=${selected.taskId} into the secondary window", it)
        }.isSuccess
        if (dropped) controlAreaPager?.playSecondaryEntrance()
        return dropped
    }

    /** Park the secondary display's tasks onto the default display before releasing it. */
    private fun parkAndDeactivateSecondaryWindow() {
        val slot = secondarySlot ?: return
        val displayId = slot.displayId()
        if (displayId != null) {
            runCatching {
                val tasks = parkSecondaryTasks(displayId)
                // The top task owns the restore reservation for the next entry.
                val top = tasks.firstOrNull()
                secondaryExitTask = top?.userId?.let { userId ->
                    taskRepository.recentTasks(userId).getOrNull()
                        ?.firstOrNull { it.taskId == top.taskId }
                }
            }.onFailure {
                WorkspaceLog.warn("secondary_window", "Could not park secondary tasks", it)
            }
        }
        slot.deactivate()
    }

    private fun canRouteToSecondary(): Boolean =
        workspaceVisible && !suspended && secondarySlot != null

    private fun isLandscapeLaunch(intent: Intent): Boolean = runCatching {
        val info = intent.resolveActivityInfo(context.packageManager, 0) ?: return@runCatching false
        info.screenOrientation in LANDSCAPE_ORIENTATIONS
    }.getOrDefault(false)

    private fun openWorkspaceApp(intent: Intent) {
        if (canRouteToSecondary() && isLandscapeLaunch(intent)) {
            openInSecondaryWindow(intent)
            return
        }
        slotCoordinator?.openInMain(
            intent,
            autoMinimizeCurrent = SystemUiRuntime.shouldAutoMinimizeMainOnTopAppSwitch(),
        )?.onFailure { error ->
            WorkspaceLog.warn("top_apps", "Unable to open ${intent.component} in main", error)
        }
    }

    private fun openInSecondaryWindow(intent: Intent): Result<Unit> {
        val slot = secondarySlot
            ?: return Result.failure(IllegalStateException("Secondary window unavailable"))
        controlAreaPager?.showSecondaryPage()
        return slot.launch(intent).onFailure { error ->
            WorkspaceLog.warn("secondary_window", "Unable to open ${intent.component}", error)
        }
    }

    /** Re-target panel-local touches into the letterboxed secondary display. */
    private fun forwardSecondaryTouch(event: MotionEvent): Boolean {
        val slot = secondarySlot ?: return false
        if (!workspaceVisible || suspended) return false
        val displayId = slot.displayId() ?: return false
        val canvas = slot.geometry() ?: return false
        val view = slot.view
        if (view.width <= 0 || view.height <= 0) return false
        val scale = minOf(view.width / canvas.width.toFloat(), view.height / canvas.height.toFloat())
        if (scale <= 0f) return false
        val offsetX = (view.width - canvas.width * scale) / 2f
        val offsetY = (view.height - canvas.height * scale) / 2f
        SecondaryWindowInput.inject(context, event, displayId, scale, offsetX, offsetY)
        return true
    }

    private fun logicalSidebarSide(geometry: WorkspaceGeometry): SidebarSide =
        geometry.panelSidebarSide

    private fun dp(value: Int): Float = value * context.resources.displayMetrics.density

    private fun geometry(): WorkspaceGeometry = currentGeometry()


    private val transitionInterpolator = WorkspaceTransitionSpec.interpolator

    private companion object {
        const val EXPECTED_WINDOW_COUNT = 3
        const val SECONDARY_SLOT_INDEX = WORKSPACE_SLOT_COUNT
        const val SECONDARY_CANVAS_HEIGHT_DP = 400
        const val GLASS_MAX_BLUR_DP = 100
        const val GLASS_SCRIM_MIN_ALPHA = 18
        const val GLASS_SCRIM_ALPHA_RANGE = 74
        const val WINDOWING_MODE_FULLSCREEN_FALLBACK = 1
        const val TASK_RESIZE_MODE_RESIZEABLE = 2
        val LANDSCAPE_ORIENTATIONS = setOf(
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
        )
        const val HOME_PREVIEW_SETTLE_DELAY_MS = 100L
        const val CONTENT_PROBE_WIDTH = 48
        const val CONTENT_PROBE_HEIGHT = 96
        const val CONTENT_PROBE_INTERVAL_MS = 120L
        const val CONTENT_PROBE_SPREAD = 24
        const val RESUME_FRAME_FALLBACK_DELAY_MS = 250L
        const val WORKSPACE_ENTER_DURATION_MS = WorkspaceTransitionSpec.DURATION_MS
        const val WORKSPACE_EXIT_DURATION_MS = WorkspaceTransitionSpec.DURATION_MS
        const val SIDEBAR_SWITCH_DURATION_MS = 220L
        const val ENTER_OFFSET_DP = 12
        const val EXIT_OFFSET_DP = 8
        const val SIDEBAR_ENTER_OFFSET_DP = 28
    }
}
