package io.github.dryearth.Nanaya.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.dryearth.Nanaya.ui.components.ActionButton
import io.github.dryearth.Nanaya.ui.theme.Glass
import io.github.dryearth.Nanaya.workspace.apps.LauncherAppRepository

@Composable
internal fun IslandAppRulesDialog(
    apps: List<LauncherAppRepository.AppEntry>,
    allow: Set<String>,
    block: Set<String>,
    onAllowChanged: (Set<String>) -> Unit,
    onBlockChanged: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    val selected = if (mode == 0) block else allow
    val filtered = apps.filter {
        query.isBlank() || it.label.contains(query, ignoreCase = true) ||
            it.component.packageName.contains(query, ignoreCase = true)
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Color(0xF20B0F16), RoundedCornerShape(20.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("应用上岛规则", style = MaterialTheme.typography.titleMedium, color = Glass.Text)
            Text(
                "屏蔽优先；「仅允许」为空表示所有应用",
                style = MaterialTheme.typography.bodySmall,
                color = Glass.Muted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(
                    "屏蔽 ${block.size}",
                    accent = mode == 0,
                    modifier = Modifier.weight(1f),
                ) { mode = 0 }
                ActionButton(
                    "仅允许 ${allow.size}",
                    accent = mode == 1,
                    modifier = Modifier.weight(1f),
                ) { mode = 1 }
            }
            TextField(query, "搜索应用") { query = it }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(filtered, key = { it.component.packageName }) { app ->
                    val pkg = app.component.packageName
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                app.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Glass.Text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                pkg,
                                style = MaterialTheme.typography.bodySmall,
                                color = Glass.Faint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Switch(
                            checked = pkg in selected,
                            onCheckedChange = {
                                if (mode == 0) {
                                    onBlockChanged(if (pkg in block) block - pkg else block + pkg)
                                } else {
                                    onAllowChanged(if (pkg in allow) allow - pkg else allow + pkg)
                                }
                            },
                        )
                    }
                }
            }
            ActionButton("完成", accent = true, modifier = Modifier.fillMaxWidth()) { onDismiss() }
        }
    }
}
