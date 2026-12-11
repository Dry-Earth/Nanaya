package io.github.dryearth.Nanaya.workspace.task

import android.content.Context
import android.graphics.Rect
import android.view.Display
import io.github.dryearth.Nanaya.workspace.framework.ActivityTaskManagerCompat
import io.github.dryearth.Nanaya.workspace.framework.TaskSurfaceCompat
import io.github.dryearth.Nanaya.workspace.framework.WindowContainerTransactionCompat
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.dryearth.Nanaya.workspace.trigger.TriggerBroadcastContract
import io.github.dryearth.Nanaya.workspace.workspace.WorkspaceGeometry

class MainTaskPresentationCoordinator(context: Context) {
    private val applicationContext = context.applicationContext ?: context
    private val taskRepository = TaskRepository(applicationContext)
    private val surfacePresenter = SurfaceTaskPresenter()
    private var presentedTaskId: Int? = null
    private var activePresenter: MainTaskPresenter? = null
    var onHomePresented: (() -> Unit)? = null
    private var homePresented = false

    fun presentForeground(geometry: WorkspaceGeometry, animateFromFullscreen: Boolean = false): Result<Unit> {
        val task = taskRepository.foregroundTask()
            ?: return Result.failure(IllegalStateException("No foreground Display 0 task"))
        return presentTask(task, geometry, animateFromFullscreen)
    }

    fun presentTask(taskId: Int, geometry: WorkspaceGeometry): Result<Unit> {
        val task = taskRepository.findTask(taskId)
            ?: return Result.failure(IllegalStateException("Task $taskId is unavailable"))
        return presentTask(task, geometry)
    }

    private fun presentTask(
        task: TaskRepository.TaskSnapshot,
        geometry: WorkspaceGeometry,
        animateFromFullscreen: Boolean = false,
    ): Result<Unit> {
        if (!isMainFullscreen(task)) {
            // Native freeform/PiP/split-screen surfaces belong to WM Shell, not our
            // fullscreen presentation. Do not replace their position or rotation matrix.
            return restoreForMove(task.taskId)
        }
        return presentTask(task, geometry, TriggerBroadcastContract.resolveHomePackage(applicationContext), animateFromFullscreen)
    }

    private fun presentTask(
        task: TaskRepository.TaskSnapshot,
        geometry: WorkspaceGeometry,
        homePackage: String?,
        animateFromFullscreen: Boolean = false,
    ): Result<Unit> {
        if (task.component.packageName == homePackage) {
            // The workspace never presents the desktop in the main window. HOME stays
            // on display 0 but hidden, so the wallpaper (not a scaled/cropped desktop)
            // is what the glass panels and the empty content area show.
            WorkspaceLog.info("main_task_presenter", "Foreground task is HOME; keeping the desktop hidden")
            notifyHomePresented()
            // Release any app the main window was showing before HOME took over.
            restoreForeground()
            TaskSurfaceCompat.hideTask(task.taskId)
            return Result.success(Unit)
        }
        if (task.component.packageName == TriggerBroadcastContract.SYSTEM_UI_PACKAGE) {
            return Result.failure(
                IllegalStateException("Unsafe foreground task ${task.component.packageName}"),
            )
        }

        if (presentedTaskId == task.taskId && activePresenter === surfacePresenter) {
            return surfacePresenter.reapply(task.taskId, geometry)
        }

        // Fullscreen tasks inherit display bounds. Explicit screen-sized bounds survive
        // rotation and can leave a portrait Activity confined to the old landscape area.
        homePresented = false
        val surfaceResult = clearFullscreenBounds(task).mapCatching {
            if (animateFromFullscreen) surfacePresenter.presentFromFullscreen(task.taskId, geometry).getOrThrow()
            else surfacePresenter.present(task.taskId, geometry).getOrThrow()
        }
        if (surfaceResult.isSuccess) {
            val previousTaskId = presentedTaskId
            val previousPresenter = activePresenter
            presentedTaskId = task.taskId
            activePresenter = surfacePresenter
            if (previousTaskId != null && previousTaskId != task.taskId) {
                previousPresenter?.restore(previousTaskId)?.onFailure {
                    WorkspaceLog.warn("main_task_presenter", "Previous task release failed taskId=$previousTaskId", it)
                }
            }
        }
        return surfaceResult
    }

    fun reconcileForeground(geometry: WorkspaceGeometry): Result<Unit> =
        reconcileForeground(geometry, taskRepository.runningTasks())

    fun reconcileForeground(
        geometry: WorkspaceGeometry,
        tasks: List<TaskRepository.TaskSnapshot>,
    ): Result<Unit> = runCatching {
        val foreground = tasks.firstOrNull { it.displayId == Display.DEFAULT_DISPLAY }
            ?: error("No foreground Display 0 task")
        val homePackage = TriggerBroadcastContract.resolveHomePackage(applicationContext)
        val home = tasks.firstOrNull {
            it.displayId == Display.DEFAULT_DISPLAY && it.component.packageName == homePackage
        }
        if (foreground.component.packageName == homePackage) {
            // Never fit the desktop into the main window; keep it hidden behind the
            // workspace instead of scaling it like an ordinary app.
            notifyHomePresented()
            restoreForeground()
            if (!TaskSurfaceCompat.isTaskHidden(foreground.taskId)) {
                TaskSurfaceCompat.hideTask(foreground.taskId)
            }
            return@runCatching
        }
        // The desktop is hidden for the whole workspace session, not just while it is
        // the foreground task, so the glass panels always blur the wallpaper.
        if (home != null && !TaskSurfaceCompat.isTaskHidden(home.taskId)) {
            TaskSurfaceCompat.hideTask(home.taskId)
        }
        if (foreground.component.packageName == TriggerBroadcastContract.SYSTEM_UI_PACKAGE) {
            return@runCatching
        }
        if (!isMainFullscreen(foreground)) {
            // Keep a different fullscreen task fitted behind the native floating window.
            // If the presented task itself became freeform, release our ownership.
            presentedTaskId?.let { taskId ->
                if (tasks.firstOrNull { it.taskId == taskId }?.let(::isMainFullscreen) != true) {
                    restoreForeground().getOrThrow()
                }
            }
            return@runCatching
        }
        val current = presentedTaskId
        if (current != null && current != foreground.taskId) {
            restoreForeground().getOrThrow()
        }
        if (presentedTaskId == foreground.taskId) {
            activePresenter?.reapply(foreground.taskId, geometry)
                ?.getOrThrow()
                ?: error("Main presenter state is incomplete")
        } else {
            presentTask(foreground, geometry, homePackage).getOrThrow()
        }
    }

    fun restoreForMove(taskId: Int): Result<Unit> {
        if (presentedTaskId != taskId) return Result.success(Unit)
        return restoreForeground()
    }

    fun currentTaskId(): Int? = presentedTaskId

    /** Hide HOME right away, before a display move can reveal the desktop. */
    fun hideHome(): Result<Unit> {
        val homePackage = TriggerBroadcastContract.resolveHomePackage(applicationContext)
            ?: return Result.success(Unit)
        val home = taskRepository.runningTasks().firstOrNull {
            it.displayId == Display.DEFAULT_DISPLAY && it.component.packageName == homePackage
        } ?: return Result.success(Unit)
        return TaskSurfaceCompat.hideTask(home.taskId)
    }

    fun restoreForeground(
        animateToFullscreen: Boolean = false,
        showHidden: Boolean = false,
    ): Result<Unit> {
        // Only a workspace exit/abort reveals the desktop again; ordinary reconciles
        // keep it hidden so the glass never shows an unscaled HOME behind an app.
        if (showHidden) TaskSurfaceCompat.showHiddenTasks()
        val taskId = presentedTaskId ?: return Result.success(Unit)
        val presenter = activePresenter ?: return Result.success(Unit)
        val restored = if (animateToFullscreen && presenter === surfacePresenter) {
            surfacePresenter.restoreToFullscreen(taskId)
        } else presenter.restore(taskId)
        return restored.mapCatching {
            // The entry cleared bounds already; release must not start another layout change.
            if (presentedTaskId == taskId && activePresenter === presenter) {
                presentedTaskId = null
                activePresenter = null
            }
        }
    }

    private fun notifyHomePresented() {
        if (homePresented) return
        homePresented = true
        onHomePresented?.invoke()
    }

    private fun clearFullscreenBounds(
        task: TaskRepository.TaskSnapshot,
    ): Result<Unit> {
        // The display-move owner already cleared the fullscreen override during
        // layout restoration. Do not request a second layout after the move.
        if (TaskSurfaceCompat.hasPreparedPromotion(task.taskId)) return Result.success(Unit)
        val fullscreenMode = ActivityTaskManagerCompat
            .resolveWindowingMode("WINDOWING_MODE_FULLSCREEN")
            ?: WINDOWING_MODE_FULLSCREEN
        if (task.vendorWindowed || task.displayId != Display.DEFAULT_DISPLAY || task.windowingMode != fullscreenMode) {
            return Result.success(Unit)
        }

        WorkspaceLog.info(
            "main_task_bounds",
            "Clearing fullscreen bounds override taskId=${task.taskId}",
        )
        // Empty bounds remove the override, including when the resolved bounds already
        // equal the display. Comparing resolved bounds cannot detect a stale override.
        return task.token?.let { token ->
            WindowContainerTransactionCompat.applyTaskBounds(token, Rect())
        } ?: ActivityTaskManagerCompat.resizeTask(task.taskId, Rect())
    }

    private companion object {
        const val WINDOWING_MODE_FULLSCREEN = 1
    }

    private fun isMainFullscreen(task: TaskRepository.TaskSnapshot): Boolean =
        !task.vendorWindowed && task.displayId == Display.DEFAULT_DISPLAY &&
            task.windowingMode == WINDOWING_MODE_FULLSCREEN

}
