package io.github.dryearth.Nanaya.service

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.dryearth.Nanaya.workspace.island.IslandActivityContract
import io.github.dryearth.Nanaya.workspace.trigger.TriggerBroadcastContract

/**
 * Receives island activities published by third-party apps and relays the
 * validated payload to the workspace module running inside SystemUI.
 *
 * The receiver is protected by [IslandActivityContract.PERMISSION], so only
 * apps that request that normal permission can reach it.
 */
class IslandPublishReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != IslandActivityContract.ACTION_PUBLISH) return
        val id = intent.getStringExtra(IslandActivityContract.EXTRA_ID)
            ?.take(MAX_ID_LENGTH)?.takeIf { it.isNotBlank() } ?: return
        val title = intent.getStringExtra(IslandActivityContract.EXTRA_TITLE)
            ?.take(IslandActivityContract.MAX_TITLE_LENGTH)?.takeIf { it.isNotBlank() }

        val relay = Intent(
            if (title == null) IslandActivityContract.ACTION_CLEAR
            else IslandActivityContract.ACTION_SYNC,
        ).setPackage(TriggerBroadcastContract.SYSTEM_UI_PACKAGE)
            .putExtra(IslandActivityContract.EXTRA_ID, id)
        if (title == null) {
            context.sendBroadcast(relay, TriggerBroadcastContract.CONTROL_PERMISSION)
            return
        }

        relay.putExtra(IslandActivityContract.EXTRA_TITLE, title)
        relay.putExtra(
            IslandActivityContract.EXTRA_SUBTITLE,
            intent.getStringExtra(IslandActivityContract.EXTRA_SUBTITLE)
                ?.take(IslandActivityContract.MAX_SUBTITLE_LENGTH),
        )
        relay.putExtra(
            IslandActivityContract.EXTRA_PROGRESS,
            intent.getIntExtra(IslandActivityContract.EXTRA_PROGRESS, -1).coerceIn(-1, 100),
        )
        relay.putExtra(IslandActivityContract.EXTRA_TTL_MS, IslandActivityContract.clampTtl(
            intent.getLongExtra(
                IslandActivityContract.EXTRA_TTL_MS,
                IslandActivityContract.DEFAULT_TTL_MS,
            ),
        ))
        relay.putExtra(
            IslandActivityContract.EXTRA_PACKAGE,
            intent.getStringExtra(IslandActivityContract.EXTRA_PACKAGE),
        )
        relay.putExtra(
            IslandActivityContract.EXTRA_ACCENT,
            intent.getIntExtra(IslandActivityContract.EXTRA_ACCENT, 0),
        )
        intent.getByteArrayExtra(IslandActivityContract.EXTRA_ICON)
            ?.takeIf { it.size in 1..IslandActivityContract.MAX_ICON_BYTES }
            ?.let { relay.putExtra(IslandActivityContract.EXTRA_ICON, it) }
        runCatching {
            intent.getParcelableExtra(
                IslandActivityContract.EXTRA_CONTENT_INTENT,
                PendingIntent::class.java,
            )
        }.getOrNull()?.let { relay.putExtra(IslandActivityContract.EXTRA_CONTENT_INTENT, it) }
        context.sendBroadcast(relay, TriggerBroadcastContract.CONTROL_PERMISSION)
    }

    private companion object {
        const val MAX_ID_LENGTH = 64
    }
}
