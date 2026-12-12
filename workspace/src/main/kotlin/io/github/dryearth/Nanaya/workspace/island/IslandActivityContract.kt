package io.github.dryearth.Nanaya.workspace.island

/**
 * Public contract for third-party apps that want to show an activity on the
 * Nanaya island.
 *
 * Flow:
 * 1. The app broadcasts [ACTION_PUBLISH] to the Nanaya package with the extras
 *    below. It must hold [PERMISSION] (a normal permission).
 * 2. The Nanaya app validates the payload and relays it to SystemUI, where the
 *    island renders it for up to [MAX_TTL_MS].
 *
 * Only plain data is accepted: strings, a progress value, optional PNG bytes
 * and an optional [android.app.PendingIntent]. Remote views are never used.
 */
object IslandActivityContract {
    /** Third-party -> Nanaya app. */
    const val ACTION_PUBLISH = "io.github.dryearth.Nanaya.action.ISLAND_ACTIVITY"

    /** Nanaya app -> SystemUI module. Protected by the workspace control permission. */
    const val ACTION_SYNC = "io.github.dryearth.Nanaya.workspace.action.ISLAND_SYNC"

    /** Nanaya app -> SystemUI module, removes a previously published activity. */
    const val ACTION_CLEAR = "io.github.dryearth.Nanaya.workspace.action.ISLAND_CLEAR"

    const val EXTRA_ID = "io.github.dryearth.Nanaya.workspace.extra.ISLAND_ID"
    const val EXTRA_PACKAGE = "io.github.dryearth.Nanaya.workspace.extra.ISLAND_PACKAGE"
    const val EXTRA_TITLE = "io.github.dryearth.Nanaya.workspace.extra.ISLAND_TITLE"
    const val EXTRA_SUBTITLE = "io.github.dryearth.Nanaya.workspace.extra.ISLAND_SUBTITLE"

    /** 0..100, or -1 for no progress bar. */
    const val EXTRA_PROGRESS = "io.github.dryearth.Nanaya.workspace.extra.ISLAND_PROGRESS"

    /** Optional PNG bytes, at most [MAX_ICON_BYTES]. */
    const val EXTRA_ICON = "io.github.dryearth.Nanaya.workspace.extra.ISLAND_ICON"
    const val EXTRA_ACCENT = "io.github.dryearth.Nanaya.workspace.extra.ISLAND_ACCENT"
    const val EXTRA_TTL_MS = "io.github.dryearth.Nanaya.workspace.extra.ISLAND_TTL_MS"

    /** Optional action fired when the expanded card is tapped. */
    const val EXTRA_CONTENT_INTENT =
        "io.github.dryearth.Nanaya.workspace.extra.ISLAND_CONTENT_INTENT"

    const val PERMISSION = "io.github.dryearth.Nanaya.permission.PUBLISH_ISLAND"

    const val DEFAULT_TTL_MS = 30_000L
    const val MAX_TTL_MS = 10 * 60_000L
    const val MIN_TTL_MS = 5_000L
    const val MAX_TITLE_LENGTH = 48
    const val MAX_SUBTITLE_LENGTH = 96
    const val MAX_ICON_BYTES = 96 * 1024

    fun clampTtl(ttlMs: Long): Long = ttlMs.coerceIn(MIN_TTL_MS, MAX_TTL_MS)
}
