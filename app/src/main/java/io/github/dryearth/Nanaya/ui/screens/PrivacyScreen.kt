package io.github.dryearth.Nanaya.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.dryearth.Nanaya.data.PrivacyKind
import io.github.dryearth.Nanaya.data.PrivacyLive
import io.github.dryearth.Nanaya.data.PrivacyRepository
import io.github.dryearth.Nanaya.data.PrivacySnapshot
import io.github.dryearth.Nanaya.data.PrivacyUsage
import io.github.dryearth.Nanaya.ui.components.AppIcon
import io.github.dryearth.Nanaya.ui.components.EmptyHint
import io.github.dryearth.Nanaya.ui.components.GlassBackButton
import io.github.dryearth.Nanaya.ui.components.GlassPanel
import io.github.dryearth.Nanaya.ui.components.Pill
import io.github.dryearth.Nanaya.ui.components.SectionHeader
import io.github.dryearth.Nanaya.ui.theme.Glass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { PrivacyRepository(context) }
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf(PrivacySnapshot()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            snapshot = withContext(Dispatchers.IO) { repo.scan() }
            delay(2_500)
        }
    }

    fun toggle(usage: PrivacyUsage) {
        if (busy != null) return
        busy = usage.pkg + "|" + usage.op
        scope.launch {
            val mode = if (usage.mode == "ignore") "default" else "ignore"
            val (ok, message) = withContext(Dispatchers.IO) { repo.setMode(usage.pkg, usage.op, mode) }
            notice = if (ok) {
                "${usage.label} 的${usage.kind.label}已${if (mode == "ignore") "禁止" else "恢复默认"}"
            } else {
                "失败：$message"
            }
            snapshot = withContext(Dispatchers.IO) { repo.scan() }
            busy = null
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassBackButton(onClick = onBack)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("隐私仪表盘", style = MaterialTheme.typography.headlineMedium, color = Glass.Text)
                    Text("谁在用相机、麦克风、位置和剪贴板", style = MaterialTheme.typography.bodySmall, color = Glass.Muted)
                }
                Pill(
                    if (snapshot.privileged) "实时" else "受限",
                    color = if (snapshot.privileged) Glass.Mint else Glass.Amber,
                )
            }
        }

        notice?.let { text ->
            item {
                GlassPanel(tint = if (text.startsWith("失败")) Glass.Rose else Glass.Mint, corner = 14.dp) {
                    Text(text, style = MaterialTheme.typography.bodySmall, color = Glass.Text)
                }
            }
        }

        if (!snapshot.privileged) {
            item {
                GlassPanel(tint = Glass.Amber) {
                    SectionHeader("需要特权访问", "当前信息不完整")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "读取实时占用需要 Root 或已连接的无线 ADB。在「工具 → ADB」里连接后回到这里即可。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Glass.Muted,
                    )
                }
            }
        }

        snapshot.error?.let { error ->
            item {
                GlassPanel(tint = Glass.Rose, corner = 14.dp) {
                    Text("读取 appops 失败：$error", style = MaterialTheme.typography.bodySmall, color = Glass.Muted)
                }
            }
        }

        item {
            SectionHeader(
                "正在使用",
                when {
                    !snapshot.privileged -> "无法读取实时状态"
                    snapshot.live.isEmpty() -> "当前没有应用占用敏感权限"
                    else -> "${snapshot.live.size} 个应用正在使用"
                },
            )
        }

        PrivacyKind.values().toList().chunked(2).forEach { kinds ->
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    kinds.forEach { kind ->
                        LiveCard(
                            kind = kind,
                            users = snapshot.live.filter { it.kind == kind },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        item {
            SectionHeader(
                "最近使用",
                if (snapshot.usages.isEmpty()) "没有记录到敏感操作" else "点按可禁止或恢复",
            )
        }

        if (snapshot.usages.isEmpty()) {
            item { EmptyHint(if (snapshot.privileged) "还没有可展示的记录" else "需要 Root 或无线 ADB") }
        } else {
            items(snapshot.usages, key = { it.pkg + "|" + it.op }) { usage ->
                UsageRow(
                    usage = usage,
                    busy = busy == usage.pkg + "|" + usage.op,
                    onClick = { toggle(usage) },
                )
            }
        }

        item {
            Text(
                buildString {
                    append("AppOps 解析 ${snapshot.scannedLines} 行 · 实时 ${snapshot.live.size} · 记录 ${snapshot.usages.size}")
                    if (snapshot.scannedAt > 0) append(" · ").append(clock(snapshot.scannedAt))
                },
                style = MaterialTheme.typography.labelSmall,
                color = Glass.Faint,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun LiveCard(kind: PrivacyKind, users: List<PrivacyLive>, modifier: Modifier = Modifier) {
    val active = users.isNotEmpty()
    val accent = kindColor(kind)
    GlassPanel(
        modifier = modifier,
        corner = 14.dp,
        padding = PaddingValues(12.dp),
        tint = if (active) accent else Color.White,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                kindIcon(kind),
                contentDescription = null,
                tint = if (active) accent else Glass.Faint,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                kind.label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) Glass.Text else Glass.Muted,
            )
        }
        Spacer(Modifier.height(6.dp))
        if (active) {
            val first = users.first()
            Text(
                first.label,
                style = MaterialTheme.typography.bodyMedium,
                color = Glass.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "已持续 ${duration(System.currentTimeMillis() - first.startedAt)}" +
                    if (users.size > 1) " · 另有 ${users.size - 1} 个" else "",
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                maxLines = 1,
            )
        } else {
            Text("空闲", style = MaterialTheme.typography.bodyMedium, color = Glass.Faint)
        }
    }
}

@Composable
private fun UsageRow(usage: PrivacyUsage, busy: Boolean, onClick: () -> Unit) {
    val blocked = usage.mode == "ignore"
    GlassPanel(corner = 14.dp, padding = PaddingValues(12.dp), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(usage.pkg, 34.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    usage.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Glass.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${usage.kind.label} · ${modeLabel(usage.mode)} · ${ago(System.currentTimeMillis() - usage.lastUsedAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Glass.Faint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Pill(
                when {
                    busy -> "处理中"
                    blocked -> "恢复"
                    else -> "禁止"
                },
                selected = blocked,
                color = if (blocked) Glass.Mint else Glass.Rose,
            )
        }
    }
}

private fun kindIcon(kind: PrivacyKind): ImageVector = when (kind) {
    PrivacyKind.CAMERA -> Icons.Rounded.Videocam
    PrivacyKind.MICROPHONE -> Icons.Rounded.Mic
    PrivacyKind.LOCATION -> Icons.Rounded.LocationOn
    PrivacyKind.CLIPBOARD -> Icons.Rounded.ContentPaste
}

private fun kindColor(kind: PrivacyKind): Color = when (kind) {
    PrivacyKind.CAMERA -> Glass.Rose
    PrivacyKind.MICROPHONE -> Glass.Amber
    PrivacyKind.LOCATION -> Glass.Ice
    PrivacyKind.CLIPBOARD -> Glass.Violet
}

private fun modeLabel(mode: String): String = when (mode) {
    "ignore" -> "已禁止"
    "allow" -> "允许"
    "foreground" -> "仅前台"
    "ask" -> "每次询问"
    else -> "默认"
}

private fun ago(elapsedMs: Long): String {
    val seconds = elapsedMs.coerceAtLeast(0) / 1000
    return when {
        seconds < 5 -> "刚刚"
        seconds < 60 -> "${seconds} 秒前"
        seconds < 3_600 -> "${seconds / 60} 分钟前"
        seconds < 86_400 -> "${seconds / 3_600} 小时前"
        else -> "${seconds / 86_400} 天前"
    }
}

private fun duration(elapsedMs: Long): String {
    val seconds = elapsedMs.coerceAtLeast(0) / 1000
    return when {
        seconds < 60 -> "${seconds} 秒"
        seconds < 3_600 -> "${seconds / 60} 分 ${seconds % 60} 秒"
        else -> "${seconds / 3_600} 小时 ${(seconds % 3_600) / 60} 分"
    }
}

private fun clock(at: Long): String {
    val date = java.util.Date(at)
    return java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(date)
}
