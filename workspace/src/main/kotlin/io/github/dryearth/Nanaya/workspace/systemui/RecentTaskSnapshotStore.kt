package io.github.dryearth.Nanaya.workspace.systemui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Parcelable
import android.util.LruCache
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import java.lang.reflect.Method

/** Copies a parceled `android.window.TaskSnapshot` hardware buffer into a software bitmap.
 *  Must be called before the binder transaction that delivered the snapshot returns, so the copy
 *  runs on the binder thread while the buffer is still alive. */
@SuppressLint("BlockedPrivateApi")
internal fun snapshotToBitmap(snapshot: Any): Bitmap? {
    val type = snapshot.javaClass
    // Android 17's TaskSnapshot.getHardwareBuffer() is deprecated and always returns null. The
    // private mSnapshot HardwareBuffer still holds the pixels, and wrapToBitmap() wraps exactly
    // that buffer into a hardware bitmap (Bitmap.wrapHardwareBuffer(mSnapshot, mColorSpace)).
    val wrapped = runCatching {
        type.getMethod("wrapToBitmap").apply { isAccessible = true }.invoke(snapshot) as? Bitmap
    }.getOrNull()
    if (wrapped == null) {
        val valid = runCatching {
            type.getMethod("isBufferValid").apply { isAccessible = true }.invoke(snapshot) as? Boolean
        }.getOrNull()
        WorkspaceLog.info(
            "recent_tasks",
            "snapshotToBitmap: wrapToBitmap=null isBufferValid=$valid class=$type",
        )
        return null
    }
    WorkspaceLog.info(
        "recent_tasks",
        "snapshotToBitmap: wrapped=${wrapped.width}x${wrapped.height} config=${wrapped.config}",
    )
    return try {
        // The wrapped bitmap shares the snapshot's hardware buffer, which is released once the
        // binder transaction returns. Copy into software pixels so the cache can outlive it.
        val copy = wrapped.copy(Bitmap.Config.ARGB_8888, false)
        if (copy == null) WorkspaceLog.info("recent_tasks", "snapshotToBitmap: copy=null")
        copy
    } finally {
        wrapped.recycle()
    }
}

/**
 * Process-wide cache of snapshots pushed by `ITaskSnapshotListener`. A snapshot is captured the
 * moment an app leaves the foreground — before the workspace task page is shown — so it is stored
 * here, independent of any view, until that page consumes it.
 */
internal object RecentTaskSnapshotStore {
    private val snapshots = object : LruCache<Int, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: Bitmap) = value.allocationByteCount
    }
    private val revisions = mutableMapOf<Int, Long>()

    fun offer(taskId: Int, bitmap: Bitmap?) {
        synchronized(snapshots) {
            if (bitmap != null) {
                snapshots.put(taskId, bitmap)?.let { if (it !== bitmap) it.recycle() }
                WorkspaceLog.info("recent_tasks", "pushed snapshot task=$taskId")
            }
            revisions[taskId] = (revisions[taskId] ?: 0L) + 1L
        }
    }

    fun invalidate(taskId: Int) {
        synchronized(snapshots) {
            snapshots.remove(taskId)?.recycle()
            revisions[taskId] = (revisions[taskId] ?: 0L) + 1L
        }
    }

    fun take(taskId: Int): Bitmap? = synchronized(snapshots) { snapshots.remove(taskId) }

    fun revision(taskId: Int): Long = synchronized(snapshots) { revisions[taskId] ?: 0L }
}

/**
 * Registers an `ITaskSnapshotListener` for the lifetime of SystemUI so pushed snapshots are cached
 * even while the workspace is closed (the moment an app is backgrounded). Registration is idempotent
 * and never undone: a released snapshot is only dropped via `onTaskSnapshotReleased`.
 */
@SuppressLint("BlockedPrivateApi")
internal object ResidentTaskSnapshotListener {
    @Volatile private var registered = false
    private var manager: Any? = null
    private var getSnapshot: Method? = null
    private var highResolution = 0
    private var anyResolution = 0

    fun start() {
        if (registered) return
        registered = true
        runCatching {
            val service = Class.forName("android.app.ActivityTaskManager")
                .getDeclaredMethod("getService").invoke(null)
            val m = service.javaClass.getMethod("getTaskSnapshotManager")
                .apply { isAccessible = true }.invoke(service)
            manager = m
            val intType = Int::class.javaPrimitiveType!!
            val longType = Long::class.javaPrimitiveType!!
            getSnapshot = m.javaClass.getMethod("getTaskSnapshot", intType, longType, intType)
                .apply { isAccessible = true }
            val tm = Class.forName("android.window.TaskSnapshotManager")
            highResolution = tm.getField("RESOLUTION_HIGH").getInt(null)
            anyResolution = tm.getField("RESOLUTION_ANY").getInt(null)

            val type = Class.forName("android.window.ITaskSnapshotListener")
            val endpoint = ListenerEndpoint(type, ::fetchSnapshot)
            val register = m.javaClass.getMethod("registerTaskSnapshotListener", type)
                .apply { isAccessible = true }
            register.invoke(m, endpoint.listener)
            WorkspaceLog.info(
                "recent_tasks",
                "Resident task-snapshot listener registered high=$highResolution any=$anyResolution",
            )
        }.onFailure {
            registered = false
            WorkspaceLog.warn("recent_tasks", "Resident task-snapshot listener unavailable", it)
        }
    }

    /** The broadcast only carries snapshot metadata; [getSnapshot] adds REFERENCE_WRITE_TO_PARCEL so
     *  the returned buffer survives binder serialization. */
    private fun fetchSnapshot(taskId: Int, captureTime: Long): Any? {
        val m = manager ?: return null
        val method = getSnapshot ?: return null
        for (resolution in listOf(highResolution, anyResolution)) {
            runCatching {
                val snapshot = method.invoke(m, taskId, captureTime, resolution)
                if (snapshot != null) return snapshot
            }.onFailure {
                WorkspaceLog.warn("recent_tasks", "getTaskSnapshot failed task=$taskId resolution=$resolution", it)
            }
        }
        return null
    }

    private class ListenerEndpoint(type: Class<*>, private val fetch: (Int, Long) -> Any?) : Binder() {
        private val descriptor = type.name
        private val transactions = Class.forName("${type.name}\$Stub").declaredFields
            .filter { it.name.startsWith("TRANSACTION_") && it.type == Int::class.javaPrimitiveType }
            .associate { field ->
                field.isAccessible = true
                field.getInt(null) to field.name.removePrefix("TRANSACTION_")
            }
        // The framework's Stub.asInterface(binder) returns a proxy whose callback methods issue a
        // real binder transaction back to this endpoint, so onTransact receives the events. A
        // java.lang.reflect.Proxy would swallow the in-process callback and never reach onTransact.
        val listener: Any = Class.forName("${type.name}\$Stub")
            .getMethod("asInterface", IBinder::class.java).apply { isAccessible = true }
            .invoke(null, this)

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == IBinder.INTERFACE_TRANSACTION) {
                reply?.writeString(descriptor)
                return true
            }
            val event = transactions[code] ?: return super.onTransact(code, data, reply, flags)
            data.enforceInterface(descriptor)
            when (event) {
                "onTaskSnapshotChanged" -> {
                    val taskId = data.readInt()
                    val snapshot = readSnapshot(data)
                    WorkspaceLog.info("recent_tasks", "received onTaskSnapshotChanged task=$taskId hasSnapshot=${snapshot != null}")
                    // getTaskSnapshotInner only returns a snapshot whose captureTime is strictly
                    // newer than the requested time, so -1 fetches the latest cached snapshot.
                    val full = fetch(taskId, -1L)
                    val bitmap = full?.let {
                        runCatching { snapshotToBitmap(it) }
                            .onFailure { WorkspaceLog.warn("recent_tasks", "Decode pushed snapshot failed task=$taskId", it) }
                            .getOrNull()
                    }
                    RecentTaskSnapshotStore.offer(taskId, bitmap)
                }
                "onTaskSnapshotReleased" -> {
                    val taskId = data.readInt()
                    WorkspaceLog.info("recent_tasks", "received onTaskSnapshotReleased task=$taskId")
                    RecentTaskSnapshotStore.invalidate(taskId)
                }
            }
            if (reply != null && (flags and IBinder.FLAG_ONEWAY) == 0) reply.writeNoException()
            return true
        }

        @Suppress("UNCHECKED_CAST")
        private fun readSnapshot(data: Parcel): Any? {
            val type = Class.forName("android.window.TaskSnapshot")
            val creator = type.getField("CREATOR").get(null) as Parcelable.Creator<Any>
            return data.readTypedObject(creator)
        }
    }
}
