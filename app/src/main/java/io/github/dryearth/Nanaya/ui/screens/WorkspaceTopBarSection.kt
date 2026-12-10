package io.github.dryearth.Nanaya.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.dryearth.Nanaya.ui.components.ActionButton
import io.github.dryearth.Nanaya.ui.components.GlassPanel
import io.github.dryearth.Nanaya.ui.components.Pill
import io.github.dryearth.Nanaya.ui.components.SectionHeader
import io.github.dryearth.Nanaya.ui.theme.Glass
import io.github.dryearth.Nanaya.workspace.WorkspaceSettings
import io.github.dryearth.Nanaya.workspace.config.SettingsRepository
import io.github.dryearth.Nanaya.workspace.config.TopContentMode
import io.github.dryearth.Nanaya.workspace.config.TopTextStyle

@Composable
internal fun WorkspaceTopBarSection(
    state: SettingsRepository.TopBarSettings,
    settings: WorkspaceSettings,
    fonts: List<Pair<String, String>>,
    onChanged: () -> Unit,
) {
    var fontMenu by remember { mutableStateOf(false) }
    var languageMenu by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader("顶栏", "工作台顶部状态区的内容与外观")
        GlassPanel {
            Text("显示内容", style = MaterialTheme.typography.titleMedium, color = Glass.Text)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    TopContentMode.ICON to "图标",
                    TopContentMode.TIME to "时间",
                    TopContentMode.DATE to "日期",
                    TopContentMode.EMPTY to "空白",
                    TopContentMode.TEXT to "文字",
                ).forEach { (mode, label) ->
                    Pill(label, selected = state.contentMode == mode, onClick = {
                        settings.setContentMode(mode)
                        onChanged()
                    })
                }
            }
            if (state.contentMode == TopContentMode.TIME) {
                Spacer(Modifier.height(6.dp))
                ToggleRow("显示秒", "时间模式是否带秒", state.showSeconds) {
                    settings.setShowSeconds(it)
                    onChanged()
                }
            }
            if (state.contentMode == TopContentMode.TEXT) {
                Spacer(Modifier.height(10.dp))
                var draft by remember { mutableStateOf(settings.titleDraft()) }
                TextField(value = draft, hint = "自定义标题", onValueChange = {
                    draft = it
                    settings.setTitleDraft(it)
                })
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("保存标题", accent = true, modifier = Modifier.weight(1f)) {
                        settings.setTitle(draft)
                        onChanged()
                    }
                    ActionButton("跟随图标", modifier = Modifier.weight(1f)) {
                        settings.setTitle("")
                        onChanged()
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            ToggleRow("文字滚动", "标题过长时循环滚动", state.textScroll) {
                settings.setTextScroll(it)
                onChanged()
            }
            Spacer(Modifier.height(6.dp))
            Text("字体", style = MaterialTheme.typography.titleMedium, color = Glass.Text)
            Spacer(Modifier.height(6.dp))
            Box {
                ActionButton(
                    text = settings.fontFamilyLabel(state.textFontFamily),
                    modifier = Modifier.fillMaxWidth(),
                ) { fontMenu = true }
                DropdownMenu(expanded = fontMenu, onDismissRequest = { fontMenu = false }) {
                    fonts.take(16).forEach { (family, label) ->
                        DropdownMenuItem(
                            text = { Text(label, color = Glass.Text) },
                            onClick = {
                                settings.setTextFontFamily(family)
                                fontMenu = false
                                onChanged()
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            ToggleRow("粗体", "标题使用粗体字重", state.textBold) {
                settings.setTextBold(it)
                onChanged()
            }
            ToggleRow("莫奈取色", "顶栏文字跟随壁纸动态配色", state.textMonet) {
                settings.setTextMonet(it)
                onChanged()
            }
            var size by remember(state.textSizeSp) { mutableFloatStateOf(state.textSizeSp.toFloat()) }
            Text("字号 ${size.toInt()}sp", style = MaterialTheme.typography.bodySmall, color = Glass.Muted)
            Slider(
                value = size,
                onValueChange = { size = it },
                onValueChangeFinished = {
                    settings.setTextSize(size.toInt())
                    onChanged()
                },
                valueRange = TopTextStyle.MIN_SIZE_SP.toFloat()..TopTextStyle.MAX_SIZE_SP.toFloat(),
                steps = TopTextStyle.MAX_SIZE_SP - TopTextStyle.MIN_SIZE_SP - 1,
            )
            var frost by remember(state.frostStrength) { mutableFloatStateOf(state.frostStrength.toFloat()) }
            Text("磨砂强度 ${frost.toInt()}", style = MaterialTheme.typography.bodySmall, color = Glass.Muted)
            Slider(
                value = frost,
                onValueChange = { frost = it },
                onValueChangeFinished = {
                    settings.setFrostStrength(frost.toInt())
                    onChanged()
                },
                valueRange = 0f..100f,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("语言", style = MaterialTheme.typography.titleMedium, color = Glass.Text)
                Spacer(Modifier.weight(1f))
                Box {
                    Pill(settings.languageLabel(settings.selectedLanguageTag()), onClick = { languageMenu = true })
                    DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                        settings.languageTags().forEach { tag ->
                            DropdownMenuItem(
                                text = { Text(settings.languageLabel(tag), color = Glass.Text) },
                                onClick = {
                                    settings.selectLanguage(tag)
                                    languageMenu = false
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
