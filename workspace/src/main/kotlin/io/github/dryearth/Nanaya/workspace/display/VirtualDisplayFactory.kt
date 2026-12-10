package io.github.dryearth.Nanaya.workspace.display

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.view.Surface
import io.github.dryearth.Nanaya.workspace.framework.VirtualDisplayFlagsCompat
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog

class VirtualDisplayFactory(context: Context) {
    private val displayManager = context.getSystemService(DisplayManager::class.java)

    fun create(index: Int, geometry: SlotGeometry, surface: Surface): Result<VirtualDisplay> =
        runCatching {
            val manager = checkNotNull(displayManager) { "DisplayManager unavailable" }
            var lastFailure: Throwable? = null
            VirtualDisplayFlagsCompat.resolveCandidates().forEach { flags ->
                try {
                    // Preview displays need no 120/144 Hz mode simply because
                    // the physical display is fast. The main display stays native.
                    val config = VirtualDisplayConfig.Builder("NanayaWorkspace-slot-$index",
                        geometry.width, geometry.height, geometry.densityDpi)
                        .setSurface(surface)
                        .setFlags(flags.value)
                        .setRequestedRefreshRate(60f)
                        .build()
                    val display = manager.createVirtualDisplay(config)
                    if (display != null) return@runCatching display
                    lastFailure = IllegalStateException("DisplayManager returned null flags=${flags.names}")
                } catch (error: Throwable) {
                    lastFailure = error
                    WorkspaceLog.warn(
                        "virtual_display",
                        "Candidate rejected slot=$index flags=${flags.names}",
                        error,
                    )
                }
            }
            throw lastFailure ?: IllegalStateException("No VirtualDisplay flag candidate")
        }.onSuccess { display ->
            WorkspaceLog.info(
                "virtual_display",
                "Created slot=$index displayId=${display.display.displayId} geometry=$geometry",
            )
        }.onFailure { error ->
            WorkspaceLog.error("virtual_display", "Creation failed slot=$index geometry=$geometry", error)
        }
}
