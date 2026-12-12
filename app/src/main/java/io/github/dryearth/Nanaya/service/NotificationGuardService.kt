package io.github.dryearth.Nanaya.service

import android.app.NotificationChannel
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.github.dryearth.Nanaya.core.AdbPairingBus
import io.github.dryearth.Nanaya.core.Prefs

/**
 * Channel-level notification filter.
 *
 * Android does not let a normal app change another app's channels, so the
 * listener cancels notifications from channels the user has muted. This is
 * honest suppression, not a fake "channel off" switch.
 */
class NotificationGuardService : NotificationListenerService() {

    override fun onListenerConnected() {
        instance = this
        runCatching {
            active().forEach { NotificationIslandRelay.onPosted(this, it) }
        }
    }

    override fun onListenerDisconnected() {
        instance = null
        runCatching { NotificationIslandRelay.onDisconnected(this) }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        runCatching {
            AdbPairingBus.publish(AdbPairingBus.textOf(sbn.notification))
        }
        runCatching { NotificationIslandRelay.onPosted(this, sbn) }
        val channel = sbn.notification.channelId ?: return
        if (Prefs(this).blockedChannels().contains("${sbn.packageName}|$channel")) {
            runCatching { cancelNotification(sbn.key) }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        runCatching { NotificationIslandRelay.onRemoved(this, sbn) }
    }

    fun channelsFor(pkg: String): List<NotificationChannel> = runCatching {
        getNotificationChannels(pkg, Process.myUserHandle())
    }.getOrDefault(emptyList())

    fun active(): List<StatusBarNotification> = runCatching {
        activeNotifications?.toList() ?: emptyList()
    }.getOrDefault(emptyList())

    fun cancelKey(key: String) {
        runCatching { cancelNotification(key) }
    }

    companion object {
        @Volatile
        var instance: NotificationGuardService? = null
            private set
    }
}
