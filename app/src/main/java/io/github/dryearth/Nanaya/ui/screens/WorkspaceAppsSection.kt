package io.github.dryearth.Nanaya.ui.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.dryearth.Nanaya.ui.components.ActionButton
import io.github.dryearth.Nanaya.ui.components.GlassPanel
import io.github.dryearth.Nanaya.ui.components.Pill
import io.github.dryearth.Nanaya.ui.components.SectionHeader
import io.github.dryearth.Nanaya.ui.theme.Glass
import io.github.dryearth.Nanaya.workspace.WorkspaceSettings
import io.github.dryearth.Nanaya.workspace.apps.LauncherAppRepository
import io.github.dryearth.Nanaya.workspace.config.SettingsRepository

@Composable
internal fun WorkspaceAppsSection(
    state: SettingsRepository.TopBarSettings,
    settings: WorkspaceSettings,
    apps: List<LauncherAppRepository.AppEntry>,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    var appQuery by remember { mutableStateOf("") }

    fun toggleApp(entry: LauncherAppRepository.AppEntry) {
        val selected = state.appComponents
        val next = if (entry.key in selected) {
            selected - entry.key
        } else {
            if (selected.size >= MAX_TOP_APPS) {
                Toast.makeText(context, "最多选择 $MAX_TOP_APPS 个应用", Toast.LENGTH_SHORT).show()
                return
            }
            selected + entry.key
        }
        settings.setTopApps(next)
        onChanged()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader("应用栏", "自动排序，或手动挑选并调整顺序")
        GlassPanel {
            ToggleRow(
                "手动选择应用",
                "关闭时使用桌面已安装应用的自动排序",
                state.manualAppOrder,
            ) {
                settings.setManualAppOrder(it)
                onChanged()
            }
            if (state.manualAppOrder) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "已选 ${state.appComponents.size} / $MAX_TOP_APPS",
                    style = MaterialTheme.typography.bodySmall,
                    color = Glass.Muted,
                )
                TextField(value = appQuery, hint = "搜索应用", onValueChange = { appQuery = it })
                val byKey = apps.associateBy { it.key }
                if (state.appComponents.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("当前顺序", style = MaterialTheme.typography.labelLarge, color = Glass.Accent)
                    state.appComponents.forEachIndexed { index, key ->
                        val entry = byKey[key]
                        Text(
                            "${index + 1}. ${entry?.label ?: key.substringAfter('|')}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Glass.Text,
                        )
                    }
                    ActionButton("清空选择", modifier = Modifier.fillMaxWidth()) {
                        settings.setTopApps(emptyList())
                        onChanged()
                    }
                }
                Spacer(Modifier.height(8.dp))
                val filtered = apps.filter {
                    appQuery.isBlank() || it.label.contains(appQuery, ignoreCase = true)
                }.take(40)
                filtered.forEach { entry ->
                    val checked = entry.key in state.appComponents
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { toggleApp(entry) }
                            .padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(entry.label, style = MaterialTheme.typography.bodyMedium, color = Glass.Text, modifier = Modifier.weight(1f))
                        Pill(if (checked) "已选" else "加入", selected = checked, color = Glass.Mint)
                    }
                }
            }
        }
    }
}
