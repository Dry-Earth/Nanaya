package io.github.dryearth.Nanaya.data

import android.content.Context
import io.github.dryearth.Nanaya.core.Shell

/**
 * 敏感操作类别。顺序即仪表盘展示顺序。
 */
enum class PrivacyKind(val label: String) {
    CAMERA("相机"),
    MICROPHONE("麦克风"),
    LOCATION("位置"),
    CLIPBOARD("剪贴板"),
}

/** 此刻正在被使用的敏感操作。 */
data class PrivacyLive(
    val kind: PrivacyKind,
    val pkg: String,
    val label: String,
    /** 开始使用的时间，epoch 毫秒。 */
    val startedAt: Long,
)

/** 某个应用在某个敏感操作上的状态与最近一次使用。 */
data class PrivacyUsage(
    val kind: PrivacyKind,
    val pkg: String,
    val label: String,
    /** 可直接交给 cmd appops set 的操作名，例如 CAMERA。 */
    val op: String,
    val mode: String,
    val lastUsedAt: Long,
)

data class PrivacySnapshot(
    val live: List<PrivacyLive> = emptyList(),
    val usages: List<PrivacyUsage> = emptyList(),
    val privileged: Boolean = false,
    val scannedLines: Int = 0,
    val scannedAt: Long = 0L,
    val error: String? = null,
)

/**
 * 读取 `dumpsys appops`（Android 16 / lineage-24.0 的实际格式）：
 *
 * ```
 * Uid u0a234:
 *     Package com.example:
 *       CAMERA (allow):
 *         Access: android:camera,uid=10234,state=fg 2026-12-12 01:02:03.456 (-5s)
 *         Running start at: 12s
 * ```
 *
 * - `Running start at:` 表示正在运行，后面的时长是已持续多久；
 * - `Access:` 行末括号里是相对于当前的偏移（带负号），拼出上次使用时间；
 * - 模式直接出现在操作名后的括号中。
 *
 * 不依赖固定操作名大小写：既接受 `CAMERA` 也接受 `android:camera`。
 */
class PrivacyRepository(private val context: Context) {

    fun scan(): PrivacySnapshot {
        if (!Shell.isPrivileged() && !Shell.detectRoot()) {
            return PrivacySnapshot(privileged = false, scannedAt = System.currentTimeMillis())
        }
        val result = Shell.run("dumpsys appops", 25_000)
        if (!result.ok || result.out.isBlank()) {
            val message = result.text.lineSequence().firstOrNull { it.isNotBlank() }?.take(160)
            return PrivacySnapshot(
                privileged = true,
                scannedAt = System.currentTimeMillis(),
                error = message ?: "无法读取 appops",
            )
        }
        return parse(result.out)
    }

    fun setMode(pkg: String, op: String, mode: String): Pair<Boolean, String> {
        if (!Shell.isPrivileged() && !Shell.detectRoot()) return false to "需要 Root 或无线 ADB"
        if (!Shell.isValidPackage(pkg)) return false to "包名无效"
        if (!op.matches(OP_PATTERN) || mode !in MODES) return false to "参数无效"
        val result = Shell.run("cmd appops set $pkg $op $mode")
        val failed = !result.ok ||
            result.text.contains("Error", ignoreCase = true) ||
            result.text.contains("Exception", ignoreCase = true)
        return !failed to result.text.ifBlank { "已设为 $mode" }
    }

    private fun parse(text: String): PrivacySnapshot {
        val now = System.currentTimeMillis()
        val live = LinkedHashMap<String, PrivacyLive>()
        val usages = LinkedHashMap<String, PrivacyUsage>()
        val modes = HashMap<String, String>()
        var pkg = ""
        var target: Target? = null
        var lineCount = 0

        text.lineSequence().forEach { raw ->
            lineCount++
            val line = raw.trim()
            when {
                line.startsWith("Uid ") -> {
                    pkg = ""
                    target = null
                }

                line.startsWith("Package ") -> {
                    pkg = line.removePrefix("Package ").trim().trimEnd(':')
                    target = null
                }

                else -> {
                    val header = OP_HEADER.find(line)
                    if (header != null) {
                        val opName = header.groupValues[1]
                        val mode = header.groupValues[2]
                        target = targetOf(opName)
                        if (target != null && pkg.isNotBlank()) {
                            modes[pkg + "|" + target!!.op] = mode
                        }
                        return@forEach
                    }
                    val current = target ?: return@forEach
                    if (pkg.isBlank()) return@forEach
                    if (line.startsWith("Running start at:")) {
                        val elapsed = parseDuration(line.substringAfter(':').trim()) ?: 0L
                        val key = pkg + "|" + current.kind
                        val startedAt = now - elapsed
                        val previous = live[key]
                        if (previous == null || startedAt < previous.startedAt) {
                            live[key] = PrivacyLive(current.kind, pkg, labelOf(pkg), startedAt)
                        }
                    } else if (line.startsWith("Access:")) {
                        val offset = ACCESS_OFFSET.find(line)
                            ?.groupValues?.get(1)
                            ?.let { parseDuration(it) }
                            ?: return@forEach
                        val lastUsedAt = now + offset
                        val key = pkg + "|" + current.op
                        val previous = usages[key]
                        if (previous == null || lastUsedAt > previous.lastUsedAt) {
                            usages[key] = PrivacyUsage(
                                kind = current.kind,
                                pkg = pkg,
                                label = labelOf(pkg),
                                op = current.op,
                                mode = modes[key] ?: "default",
                                lastUsedAt = lastUsedAt,
                            )
                        }
                    }
                }
            }
        }

        return PrivacySnapshot(
            live = PrivacyKind.entries.flatMap { kind ->
                live.values.filter { it.kind == kind }.sortedBy { it.startedAt }
            },
            usages = usages.values.sortedByDescending { it.lastUsedAt },
            privileged = true,
            scannedLines = lineCount,
            scannedAt = now,
        )
    }

    private fun labelOf(pkg: String): String = labels.getOrPut(pkg) {
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }

    private fun targetOf(raw: String): Target? = when (raw.substringAfter(':').lowercase().replace('-', '_')) {
        "camera" -> Target(PrivacyKind.CAMERA, "CAMERA")
        "record_audio", "record_audio_hotword" -> Target(PrivacyKind.MICROPHONE, "RECORD_AUDIO")
        "fine_location" -> Target(PrivacyKind.LOCATION, "FINE_LOCATION")
        "coarse_location" -> Target(PrivacyKind.LOCATION, "COARSE_LOCATION")
        "monitor_location", "monitor_high_power_location" -> Target(PrivacyKind.LOCATION, "FINE_LOCATION")
        "read_clipboard", "write_clipboard" -> Target(PrivacyKind.CLIPBOARD, "READ_CLIPBOARD")
        else -> null
    }

    private fun parseDuration(raw: String): Long? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        val negative = value.startsWith("-")
        val body = value.removePrefix("-").removePrefix("+")
        val clock = CLOCK_DURATION.find(body)
        if (clock != null) {
            val hours = clock.groupValues[1].toLong()
            val minutes = clock.groupValues[2].toLong()
            val seconds = clock.groupValues[3].toLong()
            val millis = clock.groupValues[4].padEnd(3, '0').take(3).toLong()
            val total = ((hours * 60 + minutes) * 60 + seconds) * 1000 + millis
            return if (negative) -total else total
        }
        var total = 0L
        var matched = false
        DURATION_TOKEN.findAll(body).forEach { token ->
            matched = true
            total += token.groupValues[1].toLong() * unitMillis(token.groupValues[2])
        }
        if (!matched) return null
        return if (negative) -total else total
    }

    private fun unitMillis(unit: String): Long = when (unit) {
        "ms" -> 1L
        "s" -> 1_000L
        "m" -> 60_000L
        "h" -> 3_600_000L
        else -> 86_400_000L
    }

    private data class Target(val kind: PrivacyKind, val op: String)

    private val labels = HashMap<String, String>()

    private companion object {
        val OP_PATTERN = Regex("[A-Z][A-Z0-9_]{2,40}")
        val MODES = setOf("allow", "foreground", "ignore", "default", "ask")

        /** `CAMERA (allow):` / `android:camera (foreground / switch CAMERA=allow):` */
        val OP_HEADER = Regex("""^([A-Za-z0-9_:.\-]+) \(([a-z_]+)(?: / switch .*)?\):?$""")

        /** `Access: ...,state=fg 2026-12-12 01:02:03.456 (-5s)` → 取括号里的带符号时长。 */
        val ACCESS_OFFSET = Regex("""\(([+\-][0-9][^)]*)\)""")

        val CLOCK_DURATION = Regex("""^(\d+):(\d{2}):(\d{2})(?:\.(\d{1,3}))?$""")
        val DURATION_TOKEN = Regex("""(\d+)(ms|d|h|m|s)""")
    }
}
