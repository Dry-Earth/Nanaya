package io.github.dryearth.Nanaya.ui.screens

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.dryearth.Nanaya.ui.components.ActionButton
import io.github.dryearth.Nanaya.ui.components.GlassPanel
import io.github.dryearth.Nanaya.ui.components.SectionHeader
import io.github.dryearth.Nanaya.ui.theme.Glass
import io.github.dryearth.Nanaya.workspace.WorkspaceSettings
import io.github.dryearth.Nanaya.workspace.apps.LauncherAppRepository
import io.github.dryearth.Nanaya.workspace.config.SettingsRepository
import io.github.dryearth.Nanaya.workspace.island.IslandActivityContract

@Composable
internal fun WorkspaceInteractionSection(
    state: SettingsRepository.TopBarSettings,
    settings: WorkspaceSettings,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<LauncherAppRepository.AppEntry>>(emptyList()) }
    var showRules by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            apps = settings.appCatalog()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader("交互", "手势、窗口动画与导航")
        GlassPanel {
            ToggleRow("右上角状态栏手势", "在状态栏右侧下滑切换工作台", state.statusBarGestureEnabled) {
                settings.setStatusBarGestureEnabled(it)
                onChanged()
            }
            ToggleRow("双指手势", "双指向内捏合进入工作台，向外张开支退一台", state.fourFingerGestureEnabled) {
                settings.setFourFingerGestureEnabled(it)
                onChanged()
            }
            ToggleRow("游戏中屏蔽双指手势", "避免游戏误触", state.fourFingerGestureBlockGames) {
                settings.setFourFingerGestureBlockGames(it)
                onChanged()
            }
            ToggleRow("槽位背景滑动", "在空槽位左右滑动切换背景", state.slotBackgroundSwipeEnabled) {
                settings.setSlotBackgroundSwipeEnabled(it)
                onChanged()
            }
            ToggleRow("顶部应用切换时最小化主窗口", "给顶部应用更多空间", state.autoMinimizeMainOnTopAppSwitch) {
                settings.setAutoMinimizeMainOnTopAppSwitch(it)
                onChanged()
            }
            ToggleRow("显示导航按钮", "在工作台底部显示返回/主页/最近任务", state.navigationButtonsEnabled) {
                settings.setNavigationButtonsEnabled(it)
                onChanged()
            }
            ToggleRow("拦截系统拖拽分享", "工作台内拖拽时不触发系统分享", state.blockSystemDragShareEnabled) {
                settings.setBlockSystemDragShareEnabled(it)
                onChanged()
            }
            ToggleRow("分享后返回工作台", "从工作台分享内容后自动回来", state.returnAfterSharingEnabled) {
                settings.setReturnAfterSharingEnabled(it)
                onChanged()
            }
            ToggleRow("灵动岛", "顶部黑色胶囊显示媒体、充电和第三方活动", state.islandEnabled) {
                settings.setIslandEnabled(it)
                onChanged()
            }
            ToggleRow("通知上岛", "导航、打车、计时器、下载进度自动显示", state.islandNotifyEnabled) {
                settings.setIslandNotifyEnabled(it)
                onChanged()
            }
            if (state.islandNotifyEnabled) {
                ToggleRow("导航与打车", "导航类通知优先上岛", state.islandNotifyNavigation) {
                    settings.setIslandNotifyNavigation(it)
                    onChanged()
                }
                ToggleRow("下载与进度", "带进度条的通知", state.islandNotifyProgress) {
                    settings.setIslandNotifyProgress(it)
                    onChanged()
                }
                ToggleRow("计时器", "倒计时和秒表", state.islandNotifyTimer) {
                    settings.setIslandNotifyTimer(it)
                    onChanged()
                }
                ToggleRow("其他常驻通知", "没有类别但持续存在的通知", state.islandNotifyOngoing) {
                    settings.setIslandNotifyOngoing(it)
                    onChanged()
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
            var islandScale by remember(state.islandScale) {
                mutableFloatStateOf(state.islandScale.toFloat())
            }
            Text("灵动岛大小 ${islandScale.toInt()}%", style = MaterialTheme.typography.bodySmall, color = Glass.Muted)
            Slider(
                value = islandScale,
                onValueChange = { islandScale = it },
                onValueChangeFinished = {
                    settings.setIslandScale(islandScale.toInt())
                    onChanged()
                },
                valueRange = 80f..150f,
                steps = 13,
            )
            var bottomMargin by remember(state.islandBottomMarginTenths) {
                mutableFloatStateOf(state.islandBottomMarginTenths / 10f)
            }
            Text("灵动岛底边距 ${"%.1f".format(bottomMargin)}dp", style = MaterialTheme.typography.bodySmall, color = Glass.Muted)
            Slider(
                value = bottomMargin,
                onValueChange = { bottomMargin = it },
                onValueChangeFinished = {
                    settings.setIslandBottomMargin((bottomMargin * 10).toInt())
                    onChanged()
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
                        .putExtra(IslandActivityContract.EXTRA_SUBTITLE, "来自 Nanaya 工作台")
                        .putExtra(IslandActivityContract.EXTRA_TTL_MS, 15_000L),
                )
                Toast.makeText(context, "已发送测试活动", Toast.LENGTH_SHORT).show()
            }
            var swap by remember(state.swapAnimationDurationMs) {
                mutableFloatStateOf(state.swapAnimationDurationMs.toFloat())
            }
            Text("窗口交换动画 ${swap.toInt()} ms", style = MaterialTheme.typography.bodySmall, color = Glass.Muted)
            Slider(
                value = swap,
                onValueChange = { swap = it },
                onValueChangeFinished = {
                    settings.setSwapAnimationDurationMs(swap.toInt())
                    onChanged()
                },
                valueRange = 100f..1_000f,
                steps = 8,
            )
        }
    }
    if (showRules) {
        IslandAppRulesDialog(
            apps = apps,
            allow = state.islandNotifyAllow,
            block = state.islandNotifyBlock,
            onAllowChanged = {
                settings.setIslandNotifyAllow(it)
                onChanged()
            },
            onBlockChanged = {
                settings.setIslandNotifyBlock(it)
                onChanged()
            },
            onDismiss = { showRules = false },
        )
    }
}
