package io.github.dryearth.Nanaya.workspace.systemui

import android.annotation.SuppressLint
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import io.github.dryearth.Nanaya.workspace.logging.WorkspaceLog
import java.lang.reflect.Method

/** Workspace-scoped task-stack subscription. Snapshot delivery is handled by the resident
 *  [ResidentTaskSnapshotListener] instead, so this observer only refreshes the task list. */
internal class RecentTasksObserver(
    private val onTasksChanged: () -> Unit,
) {
    private data class Registration(val service: Any, val unregister: Method, val listener: Any)
    private val registrations = mutableListOf<Registration>()
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var epoch = 0
    @Volatile private var active = false
    private var failureLogged = false

    @SuppressLint("BlockedPrivateApi")
    fun start() {
        if (active) return
        active = true
        val request = ++epoch
        runCatching {
            val service = Class.forName("android.app.ActivityTaskManager")
                .getDeclaredMethod("getService").invoke(null)
            subscribe(service, "android.app.ITaskStackListener", "TaskStack", request)
        }.onFailure {
            // Existing ShellTaskOrganizer callbacks still update the task list on unsupported ROMs.
            if (!failureLogged) {
                failureLogged = true
                WorkspaceLog.warn("recent_tasks", "Some system task subscriptions are unavailable", it)
            }
        }
    }

    fun stop() {
        active = false
        epoch++
        registrations.asReversed().forEach { registration ->
            runCatching { registration.unregister.invoke(registration.service, registration.listener) }
                .onFailure { WorkspaceLog.warn("recent_tasks", "Unable to unregister system task listener", it) }
        }
        registrations.clear()
    }

    private fun subscribe(service: Any, interfaceName: String, kind: String, request: Int) {
        val type = Class.forName(interfaceName)
        val endpoint = ListenerEndpoint(type) {
            ui.post {
                if (active && request == epoch) onTasksChanged()
            }
        }
        val register = service.javaClass.getMethod("register${kind}Listener", type).apply { isAccessible = true }
        val unregister = service.javaClass.getMethod("unregister${kind}Listener", type).apply { isAccessible = true }
        register.invoke(service, endpoint.listener)
        registrations += Registration(service, unregister, endpoint.listener)
    }

    /**
     * Resolve AIDL transaction IDs from the running framework rather than hard-coding OEM numbers.
     * The interface proxy supplies asBinder(); this endpoint handles the remote, one-way callbacks.
     */
    private class ListenerEndpoint(type: Class<*>, private val changed: () -> Unit) : Binder() {
        private val descriptor = type.name
        private val transactions = Class.forName("${type.name}\$Stub").declaredFields
            .filter { it.name.startsWith("TRANSACTION_") && it.type == Int::class.javaPrimitiveType }
            .associate { field ->
                field.isAccessible = true
                field.getInt(null) to field.name.removePrefix("TRANSACTION_")
            }
        // Stub.asInterface(binder) issues real binder transactions back to this endpoint, so
        // onTransact receives the callbacks. A java.lang.reflect.Proxy would swallow them.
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
                "onTaskStackChanged", "onRecentTaskListUpdated", "onTaskCreated", "onTaskRemoved",
                "onTaskMovedToFront", "onTaskMovedToBack", "onTaskDisplayChanged", "onTaskFocusChanged" -> changed()
                // Other task-stack callbacks are intentionally ignored without decoding their payloads.
            }
            if (reply != null && (flags and IBinder.FLAG_ONEWAY) == 0) reply.writeNoException()
            return true
        }
    }
}
