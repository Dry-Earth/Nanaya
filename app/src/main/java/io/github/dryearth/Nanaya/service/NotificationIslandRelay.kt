package io.github.dryearth.Nanaya.service

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.notification.StatusBarNotification
import io.github.dryearth.Nanaya.workspace.config.SettingsRepository
import io.github.dryearth.Nanaya.workspace.island.IslandNotificationContract
import io.github.dryearth.Nanaya.workspace.trigger.TriggerBroadcastContract

/**
 * Applies the user's island rules to posted notifications and forwards the
 * matching ones to SystemUI. Media notifications are skipped because the
 * island already renders MediaSession directly.
 */
internal object NotificationIslandRelay {
    private const val THROTTLE_MS = 700L
    // Notification.FLAG_PROMOTED_ONGOING (API 36); inlined to stay safe on older runtimes.
    private const val PROMOTED_FLAG = 0x40000
    private val lastSent = HashMap<String, Pair<Long, String>>()

    fun onPosted(context: Context, sbn: StatusBarNotification) {
        val payload = runCatching { build(context, sbn) }.getOrNull()
        if (payload == null) {
            if (lastSent.remove(sbn.key) != null) {
                send(context, IslandNotificationContract.ACTION_CLEAR, sbn.key)
            }
            return
        }
        val now = System.currentTimeMillis()
        val signature = payload.getString(IslandNotificationContract.EXTRA_TITLE) + "|" +
            payload.getString(IslandNotificationContract.EXTRA_TEXT) + "|" +
            payload.getInt(IslandNotificationContract.EXTRA_PROGRESS, -1) + "|" +
            payload.getInt(IslandNotificationContract.EXTRA_PROGRESS_MAX, 0)
        val previous = lastSent[sbn.key]
        if (previous != null && previous.second == signature && now - previous.first < THROTTLE_MS) return
        if (lastSent.size > 128) lastSent.clear()
        lastSent[sbn.key] = now to signature

        val intent = Intent(IslandNotificationContract.ACTION_SYNC)
            .setPackage(TriggerBroadcastContract.SYSTEM_UI_PACKAGE)
            .putExtras(payload)
            .putExtra(IslandNotificationContract.EXTRA_KEY, sbn.key)
        context.sendBroadcast(intent, TriggerBroadcastContract.CONTROL_PERMISSION)
    }

    fun onRemoved(context: Context, sbn: StatusBarNotification) {
        lastSent.remove(sbn.key)
        send(context, IslandNotificationContract.ACTION_CLEAR, sbn.key)
    }

    fun onDisconnected(context: Context) {
        lastSent.clear()
        val intent = Intent(IslandNotificationContract.ACTION_CLEAR_ALL)
            .setPackage(TriggerBroadcastContract.SYSTEM_UI_PACKAGE)
        context.sendBroadcast(intent, TriggerBroadcastContract.CONTROL_PERMISSION)
    }

    private fun send(context: Context, action: String, key: String) {
        val intent = Intent(action)
            .setPackage(TriggerBroadcastContract.SYSTEM_UI_PACKAGE)
            .putExtra(IslandNotificationContract.EXTRA_KEY, key)
        context.sendBroadcast(intent, TriggerBroadcastContract.CONTROL_PERMISSION)
    }

    private fun keywords(raw: String): List<String> =
        raw.split(',', '，', ' ', '\n')
            .map { it.trim().lowercase() }
            .filter(String::isNotEmpty)

    private fun build(context: Context, sbn: StatusBarNotification): android.os.Bundle? {
        val settings = SettingsRepository(context).topBarSettings()
        if (!settings.islandNotifyEnabled) return null
        val packageName = sbn.packageName
        if (packageName == context.packageName || packageName == "com.android.systemui" ||
            packageName == "android"
        ) return null
        val notification = sbn.notification
        val extras = notification.extras ?: return null
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return null
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (
            extras.getCharSequence(Notification.EXTRA_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            )?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return null

        val category = notification.category
        val progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progress = extras.getInt(Notification.EXTRA_PROGRESS, -1)
        val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val chronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        val countDown = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
        val ongoing = notification.flags and Notification.FLAG_ONGOING_EVENT != 0
        val promoted = (notification.flags and PROMOTED_FLAG) != 0

        if (packageName in settings.islandNotifyBlock) return null
        if (!promoted && settings.islandNotifyAllow.isNotEmpty() &&
            packageName !in settings.islandNotifyAllow
        ) return null
        val haystack = "$title $text".lowercase()
        val excludes = keywords(settings.islandNotifyExclude)
        if (excludes.any { haystack.contains(it) }) return null
        val includes = keywords(settings.islandNotifyInclude)

        val rank = when {
            promoted -> IslandNotificationContract.RANK_PROMOTED
            category == Notification.CATEGORY_NAVIGATION && settings.islandNotifyNavigation ->
                IslandNotificationContract.RANK_NAVIGATION
            (progressMax > 0 || indeterminate ||
                category == Notification.CATEGORY_PROGRESS) && settings.islandNotifyProgress ->
                IslandNotificationContract.RANK_PROGRESS
            chronometer && settings.islandNotifyTimer ->
                IslandNotificationContract.RANK_TIMER
            ongoing && settings.islandNotifyOngoing &&
                (includes.isEmpty() || includes.any { haystack.contains(it) }) ->
                IslandNotificationContract.RANK_ONGOING
            else -> return null
        }

        return android.os.Bundle().apply {
            putString(IslandNotificationContract.EXTRA_PACKAGE, packageName)
            putString(IslandNotificationContract.EXTRA_TITLE, title)
            putString(IslandNotificationContract.EXTRA_TEXT, text)
            putInt(IslandNotificationContract.EXTRA_PROGRESS, progress)
            putInt(IslandNotificationContract.EXTRA_PROGRESS_MAX, progressMax)
            putBoolean(IslandNotificationContract.EXTRA_ONGOING, ongoing)
            putInt(IslandNotificationContract.EXTRA_RANK, rank)
            putLong(IslandNotificationContract.EXTRA_WHEN, notification.`when`)
            putBoolean(IslandNotificationContract.EXTRA_CHRONOMETER, chronometer)
            putBoolean(IslandNotificationContract.EXTRA_COUNT_DOWN, countDown)
            putBoolean(IslandNotificationContract.EXTRA_PROMOTED, promoted)
            notification.contentIntent?.let {
                putParcelable(IslandNotificationContract.EXTRA_CONTENT_INTENT, it)
            }
        }
    }
}
