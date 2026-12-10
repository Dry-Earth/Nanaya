package io.github.dryearth.Nanaya.ui.screens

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
import androidx.compose.ui.unit.dp
import io.github.dryearth.Nanaya.ui.components.GlassPanel
import io.github.dryearth.Nanaya.ui.components.Pill
import io.github.dryearth.Nanaya.ui.components.SectionHeader
import io.github.dryearth.Nanaya.ui.theme.Glass
import io.github.dryearth.Nanaya.workspace.WorkspaceSettings
import io.github.dryearth.Nanaya.workspace.apps.LauncherAppRepository
import io.github.dryearth.Nanaya.workspace.config.SettingsRepository

@Composable
internal fun WorkspaceBlacklistSection(
    state: SettingsRepository.TopBarSettings,
    settings: WorkspaceSettings,
    apps: List<LauncherAppRepository.AppEntry>,
    onChanged: () -> Unit,
) {
    var blacklistQuery by remember { mutableStateOf("") }

    fun toggleBlacklist(packageName: String) {
        val next = state.fourFingerGestureBlacklist.toMutableSet()
        if (!next.add(packageName)) next.remove(packageName)
        settings.setFourFingerGestureBlacklist(next)
        onChanged()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader("四指手势黑名单", "黑名单应用内不响应四指手势")
        GlassPanel {
            TextField(value = blacklistQuery, hint = "搜索应用", onValueChange = { blacklistQuery = it })
            Spacer(Modifier.height(6.dp))
            val packages = apps.map { it.component.packageName }.distinct()
            packages.filter {
                blacklistQuery.isBlank() || it.contains(blacklistQuery, ignoreCase = true)
            }.take(40).forEach { packageName ->
                val label = apps.firstOrNull { it.component.packageName == packageName }?.label ?: packageName
                val checked = packageName in state.fourFingerGestureBlacklist
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { toggleBlacklist(packageName) }
                        .padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = Glass.Text, modifier = Modifier.weight(1f))
                    Pill(if (checked) "已屏蔽" else "屏蔽", selected = checked, color = Glass.Amber)
                }
            }
        }
    }
}
