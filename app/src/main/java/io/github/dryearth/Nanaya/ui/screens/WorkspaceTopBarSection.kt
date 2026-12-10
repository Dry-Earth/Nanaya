package io.github.dryearth.Nanaya.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import io.github.dryearth.Nanaya.ui.components.GlassPanel
import io.github.dryearth.Nanaya.ui.components.Pill
import io.github.dryearth.Nanaya.ui.components.SectionHeader
import io.github.dryearth.Nanaya.ui.theme.Glass
import io.github.dryearth.Nanaya.workspace.WorkspaceSettings
import io.github.dryearth.Nanaya.workspace.config.SettingsRepository

@Composable
internal fun WorkspaceTopBarSection(
    state: SettingsRepository.TopBarSettings,
    settings: WorkspaceSettings,
    onChanged: () -> Unit,
) {
    var languageMenu by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader("外观", "工作台面板的液态玻璃与语言")
        GlassPanel {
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
