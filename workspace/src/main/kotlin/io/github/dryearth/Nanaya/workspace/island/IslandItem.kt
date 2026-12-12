package io.github.dryearth.Nanaya.workspace.island

import android.app.PendingIntent
import android.graphics.Bitmap
import android.os.SystemClock

internal enum class IslandKind { MEDIA, ACTIVITY, CHARGING, ALARM, NOTIFICATION }

internal data class IslandMedia(
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
)

internal data class IslandItem(
    val kind: IslandKind,
    val key: String,
    val title: String,
    val subtitle: String = "",
    val progress: Int = -1,
    val art: Bitmap? = null,
    val iconRes: Int = 0,
    val accent: Int = 0,
    val contentIntent: PendingIntent? = null,
    val media: IslandMedia? = null,
    /** 1-based position in the media session list, 0 when the source is not media. */
    val sessionIndex: Int = 0,
    val sessionCount: Int = 0,
    val sourceLabel: String = "",
    /** Lower wins; only notification items use this. */
    val priority: Int = Int.MAX_VALUE,
    val chronometerBase: Long = 0L,
    val chronometerCountDown: Boolean = false,
    /** elapsedRealtime deadline, 0 means it stays until the source changes. */
    val expiresAt: Long = 0L,
    val startsAt: Long = SystemClock.elapsedRealtime(),
)
