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
import io.github.dryearth.Nanaya.workspace.config.SettingsRepository

@Composable
internal fun WorkspaceMonitorSection(
    state: SettingsRepository.TopBarSettings,
    settings: WorkspaceSettings,
    metrics: List<WorkspaceSettings.MonitorOption>,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current

    fun toggleMetric(id: String) {
        val selected = state.monitorItems.toMutableList()
        if (selected.contains(id)) {
            selected.remove(id)
        } else {
            if (selected.size >= MONITOR_SLOTS) {
                Toast.makeText(context, "监控区最多 $MONITOR_SLOTS 项", Toast.LENGTH_SHORT).show()
                return
            }
            selected += id
        }
        settings.setMonitor(selected, state.monitorHidden)
        onChanged()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader("监控区", "顶栏下方 3 × 3 实时监控")
        GlassPanel {
            ToggleRow("隐藏监控区", "保留配置但不在工作台显示", state.monitorHidden) {
                settings.setMonitor(state.monitorItems, it)
                onChanged()
            }
            Text(
                "已选 ${state.monitorItems.size} / $MONITOR_SLOTS",
                style = MaterialTheme.typography.bodySmall,
                color = Glass.Muted,
            )
            Spacer(Modifier.height(6.dp))
            metrics.forEach { metric ->
                val checked = metric.id in state.monitorItems
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { toggleMetric(metric.id) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(metric.label, style = MaterialTheme.typography.bodySmall, color = Glass.Text, modifier = Modifier.weight(1f))
                    Pill(if (checked) "显示" else "隐藏", selected = checked, color = Glass.Mint)
                }
            }
            ActionButton("恢复默认监控", modifier = Modifier.fillMaxWidth()) {
                settings.setMonitor(DEFAULT_MONITOR, false)
                onChanged()
            }
        }
    }
}
