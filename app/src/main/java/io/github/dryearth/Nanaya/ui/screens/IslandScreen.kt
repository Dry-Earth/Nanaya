package io.github.dryearth.Nanaya.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.dryearth.Nanaya.ui.components.ActionButton
import io.github.dryearth.Nanaya.ui.components.GlassBackButton
import io.github.dryearth.Nanaya.ui.components.GlassPanel
import io.github.dryearth.Nanaya.ui.components.SectionHeader
import io.github.dryearth.Nanaya.ui.theme.Glass
import io.github.dryearth.Nanaya.workspace.WorkspaceSettings
import io.github.dryearth.Nanaya.workspace.apps.LauncherAppRepository
import io.github.dryearth.Nanaya.workspace.island.IslandActivityContract

@Composable
fun IslandScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { WorkspaceSettings(context) }
    var state by remember { mutableStateOf(settings.snapshot()) }
    var apps by remember { mutableStateOf<List<LauncherAppRepository.AppEntry>>(emptyList()) }
    var showRules by remember { mutableStateOf(false) }

    fun refresh() {
        state = settings.snapshot()
    }

    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            apps = settings.appCatalog()
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassBackButton(onClick = onBack)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("灵动岛", style = MaterialTheme.typography.headlineMedium, color = Glass.Text)
                    Text("顶部胶囊与通知规则", style = MaterialTheme.typography.bodySmall, color = Glass.Muted)
                }
            }
        }

        item {
            SectionHeader("外观", "尺寸、位置与测试")
        }
        item {
            GlassPanel(corner = 16.dp, padding = PaddingValues(14.dp)) {
                ToggleRow("灵动岛", "顶部黑色胶囊显示媒体、充电和第三方活动", state.islandEnabled) {
                    settings.setIslandEnabled(it)
                    refresh()
                }
                var scale by remember(state.islandScale) {
                    mutableFloatStateOf(state.islandScale.toFloat())
                }
                Text("大小 ${scale.toInt()}%", style = MaterialTheme.typography.bodySmall, color = Glass.Muted)
                Slider(
                    value = scale,
                    onValueChange = { scale = it },
                    onValueChangeFinished = {
                        settings.setIslandScale(scale.toInt())
                        refresh()
                    },
                    valueRange = 80f..150f,
                    steps = 13,
                )
                var margin by remember(state.islandBottomMarginTenths) {
                    mutableFloatStateOf(state.islandBottomMarginTenths / 10f)
                }
                Text(
                    "底边距 ${"%.1f".format(margin)}dp",
                    style = MaterialTheme.typography.bodySmall,
                    color = Glass.Muted,
                )
                Slider(
                    value = margin,
                    onValueChange = { margin = it },
                    onValueChangeFinished = {
                        settings.setIslandBottomMargin((margin * 10).toInt())
                        refresh()
                    },
                    valueRange = 2f..6f,
                    steps = 7,
                )
                ActionButton("发送测试活动", modifier = Modifier.fillMaxWidth()) {
                    context.sendBroadcast(
                        Intent(IslandActivityContract.ACTION_PUBLISH)
                            .setPackage(context.packageName)
                            .putExtra(IslandActivityContract.EXTRA_ID, "nanaya-test")
                            .putExtra(IslandActivityContract.EXTRA_TITLE, "灵动岛测试")
                            .putExtra(IslandActivityContract.EXTRA_SUBTITLE, "来自 Nanaya")
                            .putExtra(IslandActivityContract.EXTRA_TTL_MS, 15_000L),
                    )
                    Toast.makeText(context, "已发送测试活动", Toast.LENGTH_SHORT).show()
                }
            }
        }

        item {
            SectionHeader("通知上岛", "导航、打车、计时器、下载进度")
        }
        item {
            GlassPanel(corner = 16.dp, padding = PaddingValues(14.dp)) {
                ToggleRow("通知上岛", "符合规则的通知自动显示", state.islandNotifyEnabled) {
                    settings.setIslandNotifyEnabled(it)
                    refresh()
                }
                if (state.islandNotifyEnabled) {
                    ToggleRow("导航与打车", "导航类通知优先上岛", state.islandNotifyNavigation) {
                        settings.setIslandNotifyNavigation(it)
                        refresh()
                    }
                    ToggleRow("下载与进度", "带进度条的通知", state.islandNotifyProgress) {
                        settings.setIslandNotifyProgress(it)
                        refresh()
                    }
                    ToggleRow("计时器", "倒计时和秒表", state.islandNotifyTimer) {
                        settings.setIslandNotifyTimer(it)
                        refresh()
                    }
                    ToggleRow("其他常驻通知", "没有类别但持续存在的通知", state.islandNotifyOngoing) {
                        settings.setIslandNotifyOngoing(it)
                        refresh()
                    }
                    var include by remember(state.islandNotifyInclude) {
                        mutableStateOf(state.islandNotifyInclude)
                    }
                    var exclude by remember(state.islandNotifyExclude) {
                        mutableStateOf(state.islandNotifyExclude)
                    }
                    TextField(include, "包含关键字（空格分隔，仅常驻通知）") {
                        include = it
                        settings.setIslandNotifyKeywords(include, exclude)
                    }
                    TextField(exclude, "排除关键字（空格分隔）") {
                        exclude = it
                        settings.setIslandNotifyKeywords(include, exclude)
                    }
                    ActionButton(
                        "应用规则（屏蔽 ${state.islandNotifyBlock.size} / 仅允许 ${state.islandNotifyAllow.size}）",
                        modifier = Modifier.fillMaxWidth(),
                    ) { showRules = true }
                }
            }
        }
    }

    if (showRules) {
        IslandAppRulesDialog(
            apps = apps,
            allow = state.islandNotifyAllow,
            block = state.islandNotifyBlock,
            onAllowChanged = {
                settings.setIslandNotifyAllow(it)
                refresh()
            },
            onBlockChanged = {
                settings.setIslandNotifyBlock(it)
                refresh()
            },
            onDismiss = { showRules = false },
        )
    }
}
