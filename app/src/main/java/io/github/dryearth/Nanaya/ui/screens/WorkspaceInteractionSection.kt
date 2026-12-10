package io.github.dryearth.Nanaya.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import io.github.dryearth.Nanaya.ui.components.GlassPanel
import io.github.dryearth.Nanaya.ui.components.SectionHeader
import io.github.dryearth.Nanaya.ui.theme.Glass
import io.github.dryearth.Nanaya.workspace.WorkspaceSettings
import io.github.dryearth.Nanaya.workspace.config.SettingsRepository

@Composable
internal fun WorkspaceInteractionSection(
    state: SettingsRepository.TopBarSettings,
    settings: WorkspaceSettings,
    onChanged: () -> Unit,
) {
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
}
