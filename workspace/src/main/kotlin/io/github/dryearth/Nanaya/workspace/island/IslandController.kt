package io.github.dryearth.Nanaya.workspace.island

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateFormat
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import io.github.dryearth.Nanaya.workspace.trigger.TriggerBroadcastContract
import java.util.Date

/**
 * Aggregates what should be on the island and keeps the window in sync.
 *
 * All work runs on the main looper because SystemUI callbacks and window
 * updates are main-thread bound. Sources are event driven; the only ticker is
 * one second while something is visible.
 */
internal class IslandController(private val context: Context) {

    private val handler = Handler(Looper.getMainLooper())

    private val window = IslandWindowController(
        context,
        object : IslandCapsuleView.IslandCallbacks {
            override fun onTap() = onUserTap()
            override fun onAction(action: IslandCapsuleView.Action) = onUserAction(action)
            override fun onSwipe(forward: Boolean) = onHorizontalSwipe(forward)
            override fun onDrag(fraction: Float, fromExpanded: Boolean) =
                onUserDrag(fraction, fromExpanded)
            override fun onDragEnd(fraction: Float, fromExpanded: Boolean) =
                onUserDragEnd(fraction, fromExpanded)
        },
    )

    private var started = false
    private var enabled = false
    private var screenOn = true
    private var landscape = false

    private val bubbleWindow = IslandBubbleWindow(
        context,
        object : IslandBubbleView.Callbacks {
            override fun onBubbleTap() = onBubbleTapInternal()
            override fun onBubbleSwap() = swapPrimary()
        },
    )
    private var bubbleItem: IslandItem? = null
    private var bubbleKey: String? = null
    private var swapKey: String? = null
    private var notificationKey: String? = null

    private val mediaControllers = mutableListOf<MediaController>()
    private val mediaCallbacks = mutableMapOf<MediaController, MediaController.Callback>()
    /** Sessions the user closed with ×; hidden until they stop and play again. */
    private val dismissedMedia = mutableSetOf<MediaSession.Token>()
    private val dismissedStopped = mutableSetOf<MediaSession.Token>()
    private var mediaIndex = 0
    private val currentMedia: MediaController?
        get() = mediaControllers.getOrNull(mediaIndex)
    private var mediaItem: IslandItem? = null
    private val notifications = LinkedHashMap<String, IslandItem>()
    private var activity: IslandItem? = null
    private var charging: IslandItem? = null
    private var alarm: IslandItem? = null
    private var shownKey: String? = null
    private var renderedItem: IslandItem? = null
    private var batteryPercent = -1

    private val ticker = object : Runnable {
        override fun run() {
            if (!enabled || !screenOn) return
            expire()
            refreshMediaProgress()
            tickChronometer()
            render()
            handler.postDelayed(this, 1_000L)
        }
    }

    fun start() {
        if (started) return
        started = true
        registerSources()
        refreshAlarm()
    }

    fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (!value) {
            handler.removeCallbacks(ticker)
            window.hide()
            bubbleWindow.hide()
            bubbleKey = null
            bubbleItem = null
            shownKey = null
            renderedItem = null
        } else {
            handler.post(ticker)
            render()
        }
    }

    fun setScale(percent: Int) {
        window.setScale(percent)
        render()
        syncBubble(orderedItems())
    }

    fun setBottomMargin(tenths: Int) {
        window.setBottomMargin(tenths)
        render()
        syncBubble(orderedItems())
    }

    private fun registerSources() {
        runCatching {
            val manager = context.getSystemService(MediaSessionManager::class.java)
            manager?.addOnActiveSessionsChangedListener(sessionsListener, null)
            onSessions(manager?.getActiveSessions(null).orEmpty())
        }.onFailure {
            WorkspaceLog.warn("island", "Media sessions unavailable", it)
        }

        val powerFilter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
        }
        runCatching {
            val sticky = context.registerReceiver(powerReceiver, powerFilter, Context.RECEIVER_EXPORTED)
            if (sticky != null) powerReceiver.onReceive(context, sticky)
        }.onFailure { WorkspaceLog.warn("island", "Power receiver unavailable", it) }

        val alarmFilter = IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
        runCatching {
            context.registerReceiver(alarmReceiver, alarmFilter, Context.RECEIVER_EXPORTED)
        }.onFailure { WorkspaceLog.warn("island", "Alarm receiver unavailable", it) }

        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
        }
        runCatching {
            context.registerReceiver(screenReceiver, screenFilter, Context.RECEIVER_NOT_EXPORTED)
        }.onFailure { WorkspaceLog.warn("island", "Screen receiver unavailable", it) }

        val activityFilter = IntentFilter().apply {
            addAction(IslandActivityContract.ACTION_SYNC)
            addAction(IslandActivityContract.ACTION_CLEAR)
        }
        runCatching {
            context.registerReceiver(
                activityReceiver,
                activityFilter,
                TriggerBroadcastContract.CONTROL_PERMISSION,
                null,
                Context.RECEIVER_EXPORTED,
            )
        }.onFailure { WorkspaceLog.warn("island", "Activity receiver unavailable", it) }

        val notificationFilter = IntentFilter().apply {
            addAction(IslandNotificationContract.ACTION_SYNC)
            addAction(IslandNotificationContract.ACTION_CLEAR)
        }
        runCatching {
            context.registerReceiver(
                notificationReceiver,
                notificationFilter,
                TriggerBroadcastContract.CONTROL_PERMISSION,
                null,
                Context.RECEIVER_EXPORTED,
            )
        }.onFailure { WorkspaceLog.warn("island", "Notification receiver unavailable", it) }
    }

    // ---------------- media ----------------

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            handler.post { onSessions(controllers.orEmpty()) }
        }

    private fun attachMedia(controller: MediaController) {
        if (mediaCallbacks.containsKey(controller)) return
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                handler.post { onMediaStateChanged(controller) }
            }

            override fun onMetadataChanged(metadata: MediaMetadata?) {
                handler.post { refreshMedia() }
            }

            override fun onSessionDestroyed() {
                handler.post { removeMedia(controller) }
            }
        }
        runCatching { controller.registerCallback(callback, handler) }
        mediaCallbacks[controller] = callback
    }

    private fun removeMedia(controller: MediaController) {
        mediaCallbacks.remove(controller)?.let { callback ->
            runCatching { controller.unregisterCallback(callback) }
        }
        dismissedMedia.remove(controller.sessionToken)
        dismissedStopped.remove(controller.sessionToken)
        val index = mediaControllers.indexOf(controller)
        if (index < 0) return
        mediaControllers.removeAt(index)
        if (mediaControllers.isEmpty()) {
            mediaIndex = 0
        } else {
            if (index < mediaIndex) mediaIndex--
            mediaIndex = mediaIndex.coerceIn(0, mediaControllers.lastIndex)
        }
        mediaItem = null
        refreshMedia()
    }

    private fun detachAllMedia() {
        mediaCallbacks.forEach { (controller, callback) ->
            runCatching { controller.unregisterCallback(callback) }
        }
        mediaCallbacks.clear()
    }

    private fun isPlaying(controller: MediaController): Boolean =
        controller.playbackState?.state == PlaybackState.STATE_PLAYING ||
            controller.playbackState?.state == PlaybackState.STATE_BUFFERING

    private fun onSessions(controllers: List<MediaController>) {
        if (controllers.isEmpty() && mediaControllers.isNotEmpty()) {
            // Paused sessions can drop out of the active list. Keep them until
            // the session is actually destroyed so the island does not blink out.
            refreshMedia()
            return
        }
        val tokens = controllers.map { it.sessionToken }.toSet()
        dismissedMedia.retainAll(tokens)
        dismissedStopped.retainAll(tokens)
        // Keep every active session, even before it has metadata: playback
        // metadata often lands after the session appears, and only an attached
        // callback can tell us about it. These sort after playable sessions.
        val viable = controllers.sortedWith(
            compareByDescending<MediaController> { isPlaying(it) }
                .thenByDescending { it.metadata != null },
        )
        val token = currentMedia?.sessionToken
        detachAllMedia()
        val previous = mediaControllers.toList()
        mediaControllers.clear()
        mediaControllers.addAll(viable)
        val previousIndex = previous.indexOfFirst { it.sessionToken == token }
        val playingIndex = viable.indexOfFirst { isPlaying(it) }
        mediaIndex = when {
            previousIndex < 0 -> playingIndex.coerceAtLeast(0)
            isPlaying(previous[previousIndex]) -> previousIndex.coerceAtMost(viable.lastIndex)
            playingIndex >= 0 -> playingIndex
            else -> previousIndex.coerceAtMost(viable.lastIndex)
        }
        viable.forEach(::attachMedia)
        mediaItem = null
        refreshMedia()
    }

    private fun switchMedia(forward: Boolean) {
        if (mediaControllers.size < 2) return
        mediaIndex = (mediaIndex + if (forward) 1 else mediaControllers.size - 1) %
            mediaControllers.size
        mediaItem = null
        refreshMedia()
    }

    /** A session changed state: follow it if it started playing while the
      * current one is idle, so a second player is not hidden behind a paused one. */
    private fun onMediaStateChanged(controller: MediaController) {
        if (isPlaying(controller)) {
            val index = mediaControllers.indexOfFirst { it.sessionToken == controller.sessionToken }
            val currentPlaying = currentMedia?.let { isShowable(it) && isPlaying(it) } == true
            if (index >= 0 && !currentPlaying) {
                mediaIndex = index
                mediaItem = null
            }
        }
        refreshMedia()
    }

    /** A session earns the island while it plays, has metadata, or was not
      * dismissed with ×. Dismissed ones return after they stop and play again. */
    private fun isShowable(controller: MediaController): Boolean {
        val token = controller.sessionToken
        val playing = isPlaying(controller)
        return if (token in dismissedMedia) {
            playing && token in dismissedStopped
        } else {
            playing || controller.metadata != null
        }
    }

    private fun refreshMedia() {
        val controller = currentMedia
        if (controller == null) {
            mediaItem = null
            render()
            return
        }
        val state = controller.playbackState
        val playing = isPlaying(controller)
        val token = controller.sessionToken
        if (token in dismissedMedia) {
            if (!playing) dismissedStopped.add(token)
            if (!isShowable(controller)) {
                // Move to another session if the closed one was the current one.
                val alternate = mediaControllers.indices.firstOrNull {
                    it != mediaIndex && isShowable(mediaControllers[it])
                }
                if (alternate != null) {
                    mediaIndex = alternate
                    mediaItem = null
                    refreshMedia()
                    return
                }
                mediaItem = null
                render()
                return
            }
            dismissedMedia.remove(token)
            dismissedStopped.remove(token)
        }
        val metadata = controller.metadata
        if (metadata == null && !playing) {
            val alternate = mediaControllers.indices.firstOrNull {
                it != mediaIndex && isShowable(mediaControllers[it])
            }
            if (alternate != null) {
                mediaIndex = alternate
                mediaItem = null
                refreshMedia()
                return
            }
            mediaItem = null
            render()
            return
        }
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: labelOf(controller.packageName)
        val subtitle = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?.takeIf { it.isNotBlank() }
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val position = positionOf(state)
        val art = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: appIcon(controller.packageName)
        val progress = if (duration > 0L) ((position * 100) / duration).toInt() else -1
        mediaItem = IslandItem(
            kind = IslandKind.MEDIA,
            key = "media:${controller.packageName}:$mediaIndex",
            title = title,
            subtitle = subtitle,
            progress = progress.coerceIn(-1, 100),
            art = art,
            iconRes = 0,
            contentIntent = controller.sessionActivity,
            media = IslandMedia(playing, position, duration),
            sessionIndex = mediaIndex,
            sessionCount = mediaControllers.size,
            sourceLabel = labelOf(controller.packageName),
        )
        render()
    }

    private fun refreshMediaProgress() {
        val item = mediaItem ?: return
        val controller = currentMedia ?: return
        val state = controller.playbackState ?: return
        if (state.state != PlaybackState.STATE_PLAYING) return
        val position = positionOf(state)
        val duration = item.media?.durationMs ?: 0L
        if (duration <= 0L) return
        val progress = ((position * 100) / duration).toInt().coerceIn(0, 100)
        if (progress != item.progress) {
            mediaItem = item.copy(progress = progress, media = item.media?.copy(positionMs = position))
            window.updateProgress(progress, position, duration)
        }
    }

    private fun positionOf(state: PlaybackState?): Long {
        if (state == null) return 0L
        val base = state.position
        if (state.state != PlaybackState.STATE_PLAYING) return base
        val elapsed = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
        return (base + elapsed).coerceAtLeast(0L)
    }

    // ---------------- power ----------------

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    if (level >= 0 && scale > 0) {
                        batteryPercent = (level * 100 / scale).coerceIn(0, 100)
                        charging = charging?.copy(
                            title = "$batteryPercent%",
                            progress = batteryPercent,
                        )
                    }
                }
                Intent.ACTION_POWER_CONNECTED -> showCharging()
            }
        }
    }

    private fun showCharging() {
        val percent = batteryPercent.takeIf { it >= 0 } ?: return
        charging = IslandItem(
            kind = IslandKind.CHARGING,
            key = "charging",
            title = "$percent%",
            subtitle = "正在充电",
            progress = percent,
            iconRes = android.R.drawable.ic_lock_idle_charging,
            expiresAt = SystemClock.elapsedRealtime() + 4_000L,
        )
        render()
    }

    // ---------------- alarm ----------------

    private val alarmReceiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context, intent: Intent) {
            refreshAlarm()
        }
    }

    private fun refreshAlarm() {
        val manager = context.getSystemService(AlarmManager::class.java)
        val clock = runCatching { manager?.nextAlarmClock }.getOrNull()
        val triggerAt = clock?.triggerTime ?: 0L
        val remain = triggerAt - System.currentTimeMillis()
        alarm = if (remain in 1..MAX_ALARM_LEAD_MS) {
            IslandItem(
                kind = IslandKind.ALARM,
                key = "alarm",
                title = DateFormat.getTimeFormat(context).format(Date(triggerAt)),
                subtitle = "闹钟",
                iconRes = android.R.drawable.ic_lock_idle_alarm,
                expiresAt = SystemClock.elapsedRealtime() + remain,
            )
        } else {
            null
        }
        render()
    }

    // ---------------- third party ----------------

    private val activityReceiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context, intent: Intent) {
            when (intent.action) {
                IslandActivityContract.ACTION_SYNC -> {
                    val item = parseActivity(intent) ?: return
                    if (activity?.key != item.key) swapKey = null
                    activity = item
                    render()
                }
                IslandActivityContract.ACTION_CLEAR -> {
                    val id = intent.getStringExtra(IslandActivityContract.EXTRA_ID)
                    if (id == null || activity?.key == "activity:$id") {
                        activity = null
                        render()
                    }
                }
            }
        }
    }

    private fun parseActivity(intent: Intent): IslandItem? {
        val id = intent.getStringExtra(IslandActivityContract.EXTRA_ID)
            ?.take(64)?.takeIf { it.isNotBlank() } ?: return null
        val title = intent.getStringExtra(IslandActivityContract.EXTRA_TITLE)
            ?.take(IslandActivityContract.MAX_TITLE_LENGTH)?.takeIf { it.isNotBlank() } ?: return null
        val subtitle = intent.getStringExtra(IslandActivityContract.EXTRA_SUBTITLE)
            ?.take(IslandActivityContract.MAX_SUBTITLE_LENGTH).orEmpty()
        val pkg = intent.getStringExtra(IslandActivityContract.EXTRA_PACKAGE).orEmpty()
        val ttl = IslandActivityContract.clampTtl(
            intent.getLongExtra(IslandActivityContract.EXTRA_TTL_MS, IslandActivityContract.DEFAULT_TTL_MS),
        )
        val art = decodeIcon(intent) ?: appIcon(pkg)
        val contentIntent = runCatching {
            intent.getParcelableExtra(
                IslandActivityContract.EXTRA_CONTENT_INTENT,
                PendingIntent::class.java,
            )
        }.getOrNull()
        return IslandItem(
            kind = IslandKind.ACTIVITY,
            key = "activity:$id",
            title = title,
            subtitle = subtitle,
            progress = intent.getIntExtra(IslandActivityContract.EXTRA_PROGRESS, -1).coerceIn(-1, 100),
            art = art,
            accent = intent.getIntExtra(IslandActivityContract.EXTRA_ACCENT, 0),
            contentIntent = contentIntent,
            sourceLabel = labelOf(pkg),
            expiresAt = SystemClock.elapsedRealtime() + ttl,
        )
    }

    private fun decodeIcon(intent: Intent): Bitmap? = runCatching {
        val bytes = intent.getByteArrayExtra(IslandActivityContract.EXTRA_ICON) ?: return null
        if (bytes.isEmpty() || bytes.size > IslandActivityContract.MAX_ICON_BYTES) return null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()

    private val icons = HashMap<String, Bitmap?>()
    private val labels = HashMap<String, String>()

    /** Icons and labels are resolved once: progress notifications re-sync every
      * 700 ms, and both lookups run on the main thread. */
    private fun appIcon(pkg: String): Bitmap? {
        if (pkg.isBlank()) return null
        if (icons.containsKey(pkg)) return icons[pkg]
        if (icons.size >= 32) icons.clear()
        val icon = runCatching {
            val drawable = context.packageManager.getApplicationIcon(pkg)
            drawableToBitmap(drawable)
        }.getOrNull()
        icons[pkg] = icon
        return icon
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) return drawable.bitmap
        val size = dp(96f)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bitmap
    }

    // ---------------- notifications ----------------

    private val notificationReceiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context, intent: Intent) {
            if (intent.action == IslandNotificationContract.ACTION_CLEAR_ALL) {
                if (notifications.isNotEmpty()) {
                    notifications.clear()
                    render()
                }
                return
            }
            val key = intent.getStringExtra(IslandNotificationContract.EXTRA_KEY) ?: return
            if (intent.action == IslandNotificationContract.ACTION_CLEAR) {
                if (notifications.remove(key) != null) render()
                return
            }
            val item = parseNotification(intent, key) ?: return
            // A brand-new notification wins over a user's previous swap;
            // updates to an existing one leave it alone.
            if (!notifications.containsKey(key)) swapKey = null
            notifications[key] = item
            while (notifications.size > MAX_NOTIFICATIONS) {
                val oldest = notifications.entries.minByOrNull { it.value.startsAt } ?: break
                notifications.remove(oldest.key)
            }
            render()
        }
    }

    private fun parseNotification(intent: Intent, rawKey: String): IslandItem? {
        val title = intent.getStringExtra(IslandNotificationContract.EXTRA_TITLE)
            ?.take(64)?.trim().orEmpty()
        val text = intent.getStringExtra(IslandNotificationContract.EXTRA_TEXT)
            ?.take(120)?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return null
        val pkg = intent.getStringExtra(IslandNotificationContract.EXTRA_PACKAGE).orEmpty()
        val max = intent.getIntExtra(IslandNotificationContract.EXTRA_PROGRESS_MAX, 0)
        val progress = intent.getIntExtra(IslandNotificationContract.EXTRA_PROGRESS, -1)
        val value = if (max > 0 && progress >= 0) ((progress.toLong() * 100) / max).toInt() else -1
        val ongoing = intent.getBooleanExtra(IslandNotificationContract.EXTRA_ONGOING, false)
        val rank = intent.getIntExtra(
            IslandNotificationContract.EXTRA_RANK,
            IslandNotificationContract.RANK_ONGOING,
        )
        val whenValue = intent.getLongExtra(IslandNotificationContract.EXTRA_WHEN, 0L)
        val chronometer = intent.getBooleanExtra(IslandNotificationContract.EXTRA_CHRONOMETER, false)
        val countDown = intent.getBooleanExtra(IslandNotificationContract.EXTRA_COUNT_DOWN, false)
        val contentIntent = runCatching {
            intent.getParcelableExtra(
                IslandNotificationContract.EXTRA_CONTENT_INTENT,
                PendingIntent::class.java,
            )
        }.getOrNull()
        val base = if (chronometer && whenValue > 0L) whenValue else 0L
        return IslandItem(
            kind = IslandKind.NOTIFICATION,
            key = "notification:$rawKey",
            title = title.ifEmpty { labelOf(pkg) },
            subtitle = if (base > 0L) clockText(base, countDown) else text,
            progress = value.coerceIn(-1, 100),
            art = appIcon(pkg),
            contentIntent = contentIntent,
            priority = rank,
            chronometerBase = base,
            chronometerCountDown = countDown,
            sourceLabel = labelOf(pkg),
            expiresAt = if (ongoing) 0L else SystemClock.elapsedRealtime() + 10_000L,
        )
    }

    private fun clockText(base: Long, countDown: Boolean): String {
        val delta = if (countDown) base - System.currentTimeMillis() else System.currentTimeMillis() - base
        val seconds = (delta / 1000L).coerceAtLeast(0L)
        val h = seconds / 3600L
        val m = (seconds % 3600L) / 60L
        val s = seconds % 60L
        return if (h > 0L) {
            String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(java.util.Locale.US, "%02d:%02d", m, s)
        }
    }

    private fun tickChronometer() {
        if (notifications.isEmpty()) return
        notifications.entries.toList().forEach { (rawKey, item) ->
            if (item.chronometerBase <= 0L) return@forEach
            val text = clockText(item.chronometerBase, item.chronometerCountDown)
            if (text == item.subtitle) return@forEach
            val updated = item.copy(subtitle = text)
            notifications[rawKey] = updated
            if (shownKey == updated.key) window.update(updated)
        }
    }

    // ---------------- presentation ----------------

    private fun orderedItems(): List<IslandItem> {
        val now = SystemClock.elapsedRealtime()
        fun live(item: IslandItem?): Boolean =
            item != null && (item.expiresAt == 0L || item.expiresAt > now)
        val sortedNotes = notifications.values.filter { live(it) }
            .sortedWith(compareBy<IslandItem> { it.priority }.thenByDescending { it.startsAt })
        val pinned = notificationKey
        val orderedNotes = if (pinned != null) {
            val index = sortedNotes.indexOfFirst { it.key == pinned }
            if (index < 0) {
                notificationKey = null
                sortedNotes
            } else {
                listOf(sortedNotes[index]) + sortedNotes.filterIndexed { i, _ -> i != index }
            }
        } else {
            sortedNotes
        }
        val highSorted = sortedNotes.filter {
            it.priority <= IslandNotificationContract.RANK_NAVIGATION
        }
        val lowSorted = sortedNotes.filter {
            it.priority > IslandNotificationContract.RANK_NAVIGATION
        }
        val highItem = orderedNotes.firstOrNull {
            it.priority <= IslandNotificationContract.RANK_NAVIGATION
        }
        val lowItem = orderedNotes.firstOrNull {
            it.priority > IslandNotificationContract.RANK_NAVIGATION
        }
        val high = highItem?.let { item ->
            item.copy(
                sessionIndex = highSorted.indexOfFirst { it.key == item.key }.coerceAtLeast(0),
                sessionCount = highSorted.size,
            )
        }
        val low = lowItem?.let { item ->
            item.copy(
                sessionIndex = lowSorted.indexOfFirst { it.key == item.key }.coerceAtLeast(0),
                sessionCount = lowSorted.size,
            )
        }
        val base = listOfNotNull(activity, high, mediaItem, low, charging, alarm).filter { live(it) }
        val swapPinned = swapKey
        if (swapPinned == null) return base
        val index = base.indexOfFirst { it.key == swapPinned }
        if (index < 0) {
            swapKey = null
            return base
        }
        return listOf(base[index]) + base.filterIndexed { i, _ -> i != index }
    }

    private fun onHorizontalSwipe(forward: Boolean) {
        val items = orderedItems()
        val primary = items.firstOrNull()
        if (primary?.kind == IslandKind.NOTIFICATION) {
            val now = SystemClock.elapsedRealtime()
            val pool = notifications.values
                .filter { it.expiresAt == 0L || it.expiresAt > now }
                .filter {
                    if (primary.priority <= IslandNotificationContract.RANK_NAVIGATION) {
                        it.priority <= IslandNotificationContract.RANK_NAVIGATION
                    } else {
                        it.priority > IslandNotificationContract.RANK_NAVIGATION
                    }
                }
                .sortedWith(compareBy<IslandItem> { it.priority }.thenByDescending { it.startsAt })
            if (pool.size > 1) {
                val index = pool.indexOfFirst { it.key == primary.key }.coerceAtLeast(0)
                val step = if (forward) 1 else pool.size - 1
                notificationKey = pool[(index + step) % pool.size].key
                render()
            }
            return
        }
        switchMedia(forward)
    }

    private fun pick(): IslandItem? = orderedItems().firstOrNull()

    private fun expire() {
        val now = SystemClock.elapsedRealtime()
        if (activity?.expiresAt?.let { it > 0L && now > it } == true) activity = null
        if (charging?.expiresAt?.let { it > 0L && now > it } == true) charging = null
        if (alarm?.expiresAt?.let { it > 0L && now > it } == true) alarm = null
        notifications.entries.removeAll { it.value.expiresAt in 1L..now }
    }

    private fun render() {
        if (!enabled || !screenOn || landscape) return
        val items = orderedItems()
        val item = items.firstOrNull()
        if (item == null) {
            if (shownKey != null) {
                window.hide()
                shownKey = null
                renderedItem = null
            }
            syncBubble(items)
            return
        }
        val isNew = shownKey != item.key || !window.isAttached()
        val wasExpanded = window.isExpanded()
        if (isNew) {
            window.show(item)
            shownKey = item.key
            renderedItem = item
            if (wasExpanded && !window.isExpanded()) window.toggle()
            scheduleAutoCollapse()
        } else if (item != renderedItem) {
            window.update(item)
            renderedItem = item
        }
        syncBubble(items)
    }

    private fun syncBubble(items: List<IslandItem>) {
        val secondary = items.drop(1).firstOrNull {
            it.kind == IslandKind.MEDIA || it.kind == IslandKind.NOTIFICATION ||
            it.kind == IslandKind.ACTIVITY
        }
        if (!enabled || !screenOn || secondary == null || window.isExpanded() ||
            window.expansion() > 0.05f
        ) {
            if (bubbleKey != null) {
                bubbleWindow.hide()
                bubbleKey = null
                bubbleItem = null
            }
            return
        }
        bubbleItem = secondary
        bubbleKey = secondary.key
        val size = window.capsuleSize()
        val gap = dp(6f)
        val x = window.capsuleLeft() - gap - size
        bubbleWindow.show(secondary, x, window.capsuleTop(), size)
    }

    private fun swapPrimary() {
        val items = orderedItems()
        val target = items.drop(1).firstOrNull {
            it.kind == IslandKind.MEDIA || it.kind == IslandKind.NOTIFICATION ||
            it.kind == IslandKind.ACTIVITY
        } ?: return
        swapKey = target.key
        render()
    }

    private fun onBubbleTapInternal() {
        val item = bubbleItem ?: return
        when (item.kind) {
            IslandKind.MEDIA -> {
                val state = currentMedia?.playbackState?.state
                if (state == PlaybackState.STATE_PLAYING) {
                    runCatching { currentMedia?.transportControls?.pause() }
                } else {
                    runCatching { currentMedia?.transportControls?.play() }
                }
            }
            else -> runCatching { item.contentIntent?.send() }
        }
    }

    private fun onUserTap() {
        if (!enabled) return
        window.toggle()
        syncBubble(orderedItems())
        scheduleAutoCollapse()
    }

    private fun onUserDrag(fraction: Float, fromExpanded: Boolean) {
        if (!enabled) return
        if (fraction > 0.1f && bubbleKey != null) {
            bubbleWindow.hide()
            bubbleKey = null
            bubbleItem = null
        }
        if (fromExpanded && fraction >= 1f) return
        window.dragTo(fraction)
    }

    private fun onUserDragEnd(fraction: Float, fromExpanded: Boolean) {
        if (!enabled) return
        if (fromExpanded) {
            when {
                fraction > 1.5f -> {
                    val target = pick()?.contentIntent ?: currentMedia?.sessionActivity
                    runCatching { target?.send() }
                    window.collapse()
                }
                fraction < 0.65f -> window.settle(expand = false)
                else -> window.settle(expand = true)
            }
        } else {
            window.settle(expand = fraction > 0.45f)
        }
        syncBubble(orderedItems())
        scheduleAutoCollapse()
    }

    private fun scheduleAutoCollapse() {
        handler.removeCallbacks(autoCollapse)
        if (window.isExpanded()) handler.postDelayed(autoCollapse, 8_000L)
    }

    private val autoCollapse = Runnable { window.collapse() }

    private fun onUserAction(action: IslandCapsuleView.Action) {
        when (action) {
            IslandCapsuleView.Action.PREV ->
                runCatching { currentMedia?.transportControls?.skipToPrevious() }
            IslandCapsuleView.Action.NEXT ->
                runCatching { currentMedia?.transportControls?.skipToNext() }
            IslandCapsuleView.Action.TOGGLE -> {
                val state = currentMedia?.playbackState?.state
                if (state == PlaybackState.STATE_PLAYING) {
                    runCatching { currentMedia?.transportControls?.pause() }
                } else {
                    runCatching { currentMedia?.transportControls?.play() }
                }
            }
            IslandCapsuleView.Action.OPEN -> {
                val target = pick()?.contentIntent ?: currentMedia?.sessionActivity
                runCatching { target?.send() }
                window.collapse()
            }
            IslandCapsuleView.Action.CLOSE -> {
                val item = pick()
                when {
                    item?.kind == IslandKind.MEDIA -> {
                        currentMedia?.let { controller ->
                            runCatching { controller.transportControls?.stop() }
                            // Keep the callback attached and hide by token: the
                            // session usually stays active, and playing again
                            // must bring the island back.
                            dismissedMedia.add(controller.sessionToken)
                            if (!isPlaying(controller)) {
                                dismissedStopped.add(controller.sessionToken)
                            }
                            mediaItem = null
                            refreshMedia()
                        }
                    }
                    item?.kind == IslandKind.NOTIFICATION -> {
                        notifications.remove(item.key.removePrefix("notification:"))
                        render()
                    }
                    else -> {
                        window.collapse()
                        when (item?.kind) {
                            IslandKind.ACTIVITY -> activity = null
                            IslandKind.CHARGING -> charging = null
                            IslandKind.ALARM -> alarm = null
                            else -> Unit
                        }
                        render()
                    }
                }
            }
        }
        scheduleAutoCollapse()
    }

    private fun labelOf(pkg: String): String {
        labels[pkg]?.let { return it }
        val label = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        if (labels.size >= 64) labels.clear()
        labels[pkg] = label
        return label
    }

    private fun applyOrientation() {
        val next = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (next == landscape) return
        landscape = next
        if (next) {
            window.hide()
            bubbleWindow.hide()
            bubbleKey = null
            bubbleItem = null
            shownKey = null
            renderedItem = null
        } else {
            window.refreshGeometry()
            render()
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(receiverContext: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_CONFIGURATION_CHANGED) {
                applyOrientation()
                return
            }
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                screenOn = false
                handler.removeCallbacks(ticker)
                window.removeForScreenOff()
                bubbleWindow.hide()
                bubbleKey = null
                bubbleItem = null
            } else if (intent.action == Intent.ACTION_SCREEN_ON) {
                screenOn = true
                refreshAlarm()
                window.restoreForScreenOn()
                handler.removeCallbacks(ticker)
                handler.post(ticker)
            }
        }
    }

    private fun dp(value: Float): Int = (value * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)

    private companion object {
        const val MAX_ALARM_LEAD_MS = 60L * 60_000L
        const val MAX_NOTIFICATIONS = 8
    }
}
