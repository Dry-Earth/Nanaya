package io.github.dryearth.Nanaya.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Launch
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.dryearth.Nanaya.ui.components.ActionButton
import io.github.dryearth.Nanaya.ui.components.GlassPanel
import io.github.dryearth.Nanaya.ui.components.SectionHeader
import io.github.dryearth.Nanaya.ui.theme.Glass

@Composable
internal fun WorkspaceLaunchSection(
    active: Boolean,
    supported: Boolean,
    busy: Boolean,
    message: String?,
    onToggleWorkspace: () -> Unit,
    onAddTile: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader("启动", "需要 Root + LSPosed，作用域勾选系统界面、系统框架与桌面")
        GlassPanel {
            Text(
                if (active) "工作台正在接管桌面：顶栏、侧栏和窗口槽位由 SystemUI 渲染。"
                else "启动后会进入类桌面多窗口模式；再次退出即可恢复普通桌面。",
                style = MaterialTheme.typography.bodyMedium,
                color = Glass.Text,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(
                    text = if (active) "退出工作台" else "进入工作台",
                    icon = if (active) Icons.Rounded.PowerSettingsNew else Icons.AutoMirrored.Rounded.Launch,
                    accent = !active,
                    enabled = supported && !busy,
                    modifier = Modifier.weight(1f),
                ) { onToggleWorkspace() }
                ActionButton(
                    text = "快捷开关",
                    enabled = supported,
                    modifier = Modifier.weight(1f),
                ) { onAddTile() }
            }
            if (busy) {
                Spacer(Modifier.height(8.dp))
                Text("正在等待 SystemUI / 桌面响应…", style = MaterialTheme.typography.bodySmall, color = Glass.Muted)
            }
            message?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = Glass.Amber)
            }
        }

        GlassPanel(tint = Glass.Violet) {
            SectionHeader("LSPosed 设置", "首次使用")
            Spacer(Modifier.height(6.dp))
            Text(
                "1. 在 LSPosed 中启用 Nanaya。\n" +
                    "2. 作用域勾选：系统界面（com.android.systemui）、系统框架（android）、桌面（com.android.launcher3 / com.android.launcher）。\n" +
                    "3. 重启系统界面或重启手机。\n" +
                    "4. 回到这里点击「进入工作台」。",
                style = MaterialTheme.typography.bodySmall,
                color = Glass.Text,
            )
        }
    }
}
