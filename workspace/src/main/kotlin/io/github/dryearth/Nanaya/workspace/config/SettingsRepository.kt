package io.github.dryearth.Nanaya.workspace.config

import android.content.Context

class SettingsRepository(private val context: Context) {
    private val preferences = context.getSharedPreferences("nanaya_workspace_settings", Context.MODE_PRIVATE)

    data class TopBarSettings(
        val frostStrength: Int,
        val manualAppOrder: Boolean,
        val appComponents: List<String>,
        val statusBarGestureEnabled: Boolean,
        val slotBackgroundSwipeEnabled: Boolean,
        val autoMinimizeMainOnTopAppSwitch: Boolean,
        val navigationButtonsEnabled: Boolean,
        val swapAnimationDurationMs: Int,
        val fourFingerGestureEnabled: Boolean = true,
        val fourFingerGestureBlockGames: Boolean = true,
        val fourFingerGestureBlacklist: Set<String> = emptySet(),
        val blockSystemDragShareEnabled: Boolean = WorkspaceConfigContract.DEFAULT_BLOCK_SYSTEM_DRAG_SHARE_ENABLED,
        val returnAfterSharingEnabled: Boolean = WorkspaceConfigContract.DEFAULT_RETURN_AFTER_SHARING_ENABLED,
        val islandEnabled: Boolean = true,
        val islandScale: Int = 100,
        val islandBottomMarginTenths: Int = 20,
        val islandNotifyEnabled: Boolean = true,
        val islandNotifyNavigation: Boolean = true,
        val islandNotifyProgress: Boolean = true,
        val islandNotifyTimer: Boolean = true,
        val islandNotifyOngoing: Boolean = true,
        val islandNotifyAllow: Set<String> = emptySet(),
        val islandNotifyBlock: Set<String> = emptySet(),
        val islandNotifyInclude: String = "",
        val islandNotifyExclude: String = "",
    )

    fun topBarSettings(): TopBarSettings = TopBarSettings(
        frostStrength = preferences.getInt("frost_strength", 50).coerceIn(0, 100),
        manualAppOrder = preferences.getBoolean(KEY_MANUAL_APP_ORDER, false),
        appComponents = preferences.getString(KEY_TOP_APPS, null)
            ?.split(COMPONENT_SEPARATOR)
            ?.filter(String::isNotBlank)
            .orEmpty(),
        statusBarGestureEnabled = preferences.getBoolean("status_bar_gesture_enabled", true),
        slotBackgroundSwipeEnabled = preferences.getBoolean("slot_background_swipe_enabled", true),
        autoMinimizeMainOnTopAppSwitch = preferences.getBoolean("auto_minimize_main_on_top_app_switch", false),
        navigationButtonsEnabled = preferences.getBoolean("navigation_buttons_enabled", false),
        swapAnimationDurationMs = WorkspaceConfigContract.normalizeSwapAnimationDurationMs(
            preferences.getInt(KEY_SWAP_ANIMATION_DURATION_MS, WorkspaceConfigContract.DEFAULT_SWAP_ANIMATION_DURATION_MS),
        ),
        fourFingerGestureEnabled = preferences.getBoolean(KEY_FOUR_FINGER_GESTURE_ENABLED, true),
        fourFingerGestureBlockGames = preferences.getBoolean(KEY_FOUR_FINGER_GESTURE_BLOCK_GAMES, true),
        fourFingerGestureBlacklist = preferences.getStringSet(KEY_FOUR_FINGER_GESTURE_BLACKLIST, emptySet())
            .orEmpty().toSet(),
        blockSystemDragShareEnabled = preferences.getBoolean(KEY_BLOCK_SYSTEM_DRAG_SHARE_ENABLED,
            WorkspaceConfigContract.DEFAULT_BLOCK_SYSTEM_DRAG_SHARE_ENABLED),
        returnAfterSharingEnabled = preferences.getBoolean(KEY_RETURN_AFTER_SHARING_ENABLED,
            WorkspaceConfigContract.DEFAULT_RETURN_AFTER_SHARING_ENABLED),
        islandEnabled = preferences.getBoolean(KEY_ISLAND_ENABLED, true),
        islandScale = preferences.getInt(KEY_ISLAND_SCALE, 100)
            .coerceIn(WorkspaceConfigContract.MIN_ISLAND_SCALE, WorkspaceConfigContract.MAX_ISLAND_SCALE),
        islandBottomMarginTenths = preferences.getInt(KEY_ISLAND_BOTTOM_MARGIN, 20).coerceIn(
            WorkspaceConfigContract.MIN_ISLAND_BOTTOM_MARGIN_TENTHS,
            WorkspaceConfigContract.MAX_ISLAND_BOTTOM_MARGIN_TENTHS,
        ),
        islandNotifyEnabled = preferences.getBoolean(KEY_ISLAND_NOTIFY_ENABLED, true),
        islandNotifyNavigation = preferences.getBoolean(KEY_ISLAND_NOTIFY_NAVIGATION, true),
        islandNotifyProgress = preferences.getBoolean(KEY_ISLAND_NOTIFY_PROGRESS, true),
        islandNotifyTimer = preferences.getBoolean(KEY_ISLAND_NOTIFY_TIMER, true),
        islandNotifyOngoing = preferences.getBoolean(KEY_ISLAND_NOTIFY_ONGOING, true),
        islandNotifyAllow = preferences.getStringSet(KEY_ISLAND_NOTIFY_ALLOW, emptySet()).orEmpty().toSet(),
        islandNotifyBlock = preferences.getStringSet(KEY_ISLAND_NOTIFY_BLOCK, emptySet()).orEmpty().toSet(),
        islandNotifyInclude = preferences.getString(KEY_ISLAND_NOTIFY_INCLUDE, "").orEmpty(),
        islandNotifyExclude = preferences.getString(KEY_ISLAND_NOTIFY_EXCLUDE, "").orEmpty(),
    )

    fun setFourFingerGestureEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_FOUR_FINGER_GESTURE_ENABLED, enabled).apply()
        notifyTopContentChanged()
    }

    fun setFourFingerGestureBlockGames(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_FOUR_FINGER_GESTURE_BLOCK_GAMES, enabled).apply()
        notifyTopContentChanged()
    }

    fun setFourFingerGestureBlacklist(packages: Set<String>) {
        preferences.edit().putStringSet(KEY_FOUR_FINGER_GESTURE_BLACKLIST,
            packages.map(String::trim).filter(String::isNotEmpty).toSet()).apply()
        notifyTopContentChanged()
    }

    fun setSwapAnimationDurationMs(durationMs: Int) {
        preferences.edit().putInt(KEY_SWAP_ANIMATION_DURATION_MS,
            WorkspaceConfigContract.normalizeSwapAnimationDurationMs(durationMs)).apply()
        notifyTopContentChanged()
    }

    fun setNavigationButtonsEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("navigation_buttons_enabled", enabled).apply()
        notifyTopContentChanged()
    }

    fun setStatusBarGestureEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("status_bar_gesture_enabled", enabled).apply()
        notifyTopContentChanged()
    }

    fun setAutoMinimizeMainOnTopAppSwitch(enabled: Boolean) {
        preferences.edit().putBoolean("auto_minimize_main_on_top_app_switch", enabled).apply()
        notifyTopContentChanged()
    }

    fun setSlotBackgroundSwipeEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("slot_background_swipe_enabled", enabled).apply()
        notifyTopContentChanged()
    }

    fun setBlockSystemDragShareEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_BLOCK_SYSTEM_DRAG_SHARE_ENABLED, enabled).apply()
        notifyTopContentChanged()
    }

    fun setReturnAfterSharingEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_RETURN_AFTER_SHARING_ENABLED, enabled).apply()
        notifyTopContentChanged()
    }

    fun setIslandEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_ISLAND_ENABLED, enabled).apply()
        notifyTopContentChanged()
    }

    fun setIslandNotifyEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_ISLAND_NOTIFY_ENABLED, enabled).apply()
    }

    fun setIslandScale(percent: Int) {
        preferences.edit().putInt(KEY_ISLAND_SCALE,
            percent.coerceIn(WorkspaceConfigContract.MIN_ISLAND_SCALE, WorkspaceConfigContract.MAX_ISLAND_SCALE))
            .apply()
        notifyTopContentChanged()
    }

    fun setIslandBottomMargin(tenths: Int) {
        preferences.edit().putInt(KEY_ISLAND_BOTTOM_MARGIN, tenths.coerceIn(
            WorkspaceConfigContract.MIN_ISLAND_BOTTOM_MARGIN_TENTHS,
            WorkspaceConfigContract.MAX_ISLAND_BOTTOM_MARGIN_TENTHS,
        )).apply()
        notifyTopContentChanged()
    }

    fun setIslandNotifyNavigation(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_ISLAND_NOTIFY_NAVIGATION, enabled).apply()
    }

    fun setIslandNotifyProgress(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_ISLAND_NOTIFY_PROGRESS, enabled).apply()
    }

    fun setIslandNotifyTimer(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_ISLAND_NOTIFY_TIMER, enabled).apply()
    }

    fun setIslandNotifyOngoing(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_ISLAND_NOTIFY_ONGOING, enabled).apply()
    }

    fun setIslandNotifyAllow(packages: Set<String>) {
        preferences.edit().putStringSet(KEY_ISLAND_NOTIFY_ALLOW,
            packages.map(String::trim).filter(String::isNotEmpty).toSet()).apply()
    }

    fun setIslandNotifyBlock(packages: Set<String>) {
        preferences.edit().putStringSet(KEY_ISLAND_NOTIFY_BLOCK,
            packages.map(String::trim).filter(String::isNotEmpty).toSet()).apply()
    }

    fun setIslandNotifyKeywords(include: String, exclude: String) {
        preferences.edit()
            .putString(KEY_ISLAND_NOTIFY_INCLUDE, include)
            .putString(KEY_ISLAND_NOTIFY_EXCLUDE, exclude)
            .apply()
    }

    private fun notifyTopContentChanged() {
        context.sendBroadcast(android.content.Intent(WorkspaceConfigContract.ACTION_CHANGED)
            .addFlags(android.content.Intent.FLAG_RECEIVER_FOREGROUND)
            .setPackage("com.android.systemui"))
    }

    fun setFrostStrength(value: Int) {
        preferences.edit().putInt("frost_strength", value.coerceIn(0, 100)).apply()
        notifyTopContentChanged()
    }

    fun setTopApps(components: List<String>) {
        preferences.edit()
            .putString(
                KEY_TOP_APPS,
                components.distinct().take(MAX_TOP_APPS).joinToString(COMPONENT_SEPARATOR),
            )
            .apply()
        notifyTopContentChanged()
    }

    fun setManualAppOrder(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_MANUAL_APP_ORDER, enabled).apply()
        notifyTopContentChanged()
    }

    private companion object {
        const val KEY_TOP_APPS = "top_apps"
        const val KEY_MANUAL_APP_ORDER = "manual_app_order"
        const val KEY_SWAP_ANIMATION_DURATION_MS = "window_swap_animation_duration_ms"
        const val KEY_FOUR_FINGER_GESTURE_ENABLED = "four_finger_gesture_enabled"
        const val KEY_FOUR_FINGER_GESTURE_BLOCK_GAMES = "four_finger_gesture_block_games"
        const val KEY_FOUR_FINGER_GESTURE_BLACKLIST = "four_finger_gesture_blacklist"
        const val KEY_BLOCK_SYSTEM_DRAG_SHARE_ENABLED = "block_system_drag_share_enabled"
        const val KEY_RETURN_AFTER_SHARING_ENABLED = "return_after_sharing_enabled"
        const val KEY_ISLAND_ENABLED = "island_enabled"
        const val KEY_ISLAND_SCALE = "island_scale"
        const val KEY_ISLAND_BOTTOM_MARGIN = "island_bottom_margin_tenths"
        const val KEY_ISLAND_NOTIFY_ENABLED = "island_notify_enabled"
        const val KEY_ISLAND_NOTIFY_NAVIGATION = "island_notify_navigation"
        const val KEY_ISLAND_NOTIFY_PROGRESS = "island_notify_progress"
        const val KEY_ISLAND_NOTIFY_TIMER = "island_notify_timer"
        const val KEY_ISLAND_NOTIFY_ONGOING = "island_notify_ongoing"
        const val KEY_ISLAND_NOTIFY_ALLOW = "island_notify_allow"
        const val KEY_ISLAND_NOTIFY_BLOCK = "island_notify_block"
        const val KEY_ISLAND_NOTIFY_INCLUDE = "island_notify_include"
        const val KEY_ISLAND_NOTIFY_EXCLUDE = "island_notify_exclude"
        const val COMPONENT_SEPARATOR = "\n"
        const val MAX_TOP_APPS = 36
    }
}
