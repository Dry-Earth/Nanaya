package io.github.dryearth.Nanaya.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dryearth.Nanaya.ui.components.Pill
import io.github.dryearth.Nanaya.ui.theme.Glass

@Composable
internal fun ToggleRow(
    title: String,
    summary: String? = null,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = Glass.Text)
            if (summary != null) {
                Text(summary, style = MaterialTheme.typography.bodySmall, color = Glass.Muted)
            }
        }
        Pill(if (checked) "开" else "关", selected = checked, color = Glass.Mint, onClick = { onChange(!checked) })
    }
}

@Composable
internal fun TextField(value: String, hint: String, onValueChange: (String) -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(Color(0x18FFFFFF), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (value.isEmpty()) {
            Text(hint, style = MaterialTheme.typography.bodyMedium, color = Glass.Faint)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = TextStyle(color = Glass.Text, fontSize = 14.sp, fontWeight = FontWeight.Normal),
            cursorBrush = SolidColor(Glass.Accent),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
    }
}

internal const val MAX_TOP_APPS = 36
internal const val MONITOR_SLOTS = 9
internal val DEFAULT_MONITOR = listOf(
    "upload_speed", "memory", "battery_temperature",
    "download_speed", "cpu_frequency", "cpu_load",
    "free_storage", "gpu_frequency", "gpu_load",
)
