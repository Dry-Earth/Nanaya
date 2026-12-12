package io.github.dryearth.Nanaya.workspace.island

/**
 * App -> SystemUI relay for notification-driven island activities.
 *
 * The app's NotificationListenerService filters notifications with the user's
 * rules and forwards a compact payload; SystemUI only renders it.
 */
object IslandNotificationContract {
    const val ACTION_SYNC = "io.github.dryearth.Nanaya.workspace.action.ISLAND_NOTIFICATION_SYNC"
    const val ACTION_CLEAR = "io.github.dryearth.Nanaya.workspace.action.ISLAND_NOTIFICATION_CLEAR"

    const val ACTION_CLEAR_ALL = "io.github.dryearth.Nanaya.workspace.action.ISLAND_NOTIFICATION_CLEAR_ALL"

    const val EXTRA_PROMOTED = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_PROMOTED"
    const val EXTRA_KEY = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_KEY"
    const val EXTRA_PACKAGE = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_PACKAGE"
    const val EXTRA_TITLE = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_TITLE"
    const val EXTRA_TEXT = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_TEXT"
    const val EXTRA_PROGRESS = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_PROGRESS"
    const val EXTRA_PROGRESS_MAX = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_PROGRESS_MAX"
    const val EXTRA_ONGOING = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_ONGOING"
    const val EXTRA_RANK = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_RANK"
    const val EXTRA_WHEN = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_WHEN"
    const val EXTRA_CHRONOMETER = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_CHRONOMETER"
    const val EXTRA_COUNT_DOWN = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_COUNT_DOWN"
    const val EXTRA_CONTENT_INTENT = "io.github.dryearth.Nanaya.workspace.extra.NOTIFICATION_CONTENT_INTENT"

    const val RANK_PROMOTED = -1
    const val RANK_NAVIGATION = 0
    const val RANK_PROGRESS = 1
    const val RANK_TIMER = 2
    const val RANK_ONGOING = 3
}
