package io.github.dryearth.Nanaya.ui.screens

import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.dryearth.Nanaya.R
import io.github.dryearth.Nanaya.ui.components.GlassBackButton
import io.github.dryearth.Nanaya.ui.components.GlassPanel
import io.github.dryearth.Nanaya.ui.components.Pill
import io.github.dryearth.Nanaya.ui.theme.Glass
import io.github.dryearth.Nanaya.workspace.WorkspaceSettings
import io.github.dryearth.Nanaya.workspace.apps.LauncherAppRepository
import io.github.dryearth.Nanaya.workspace.trigger.TriggerCoordinator
import io.github.dryearth.Nanaya.workspace.trigger.TriggerCoordinator.RequestResult
import io.github.dryearth.Nanaya.workspace.trigger.TriggerSource
import io.github.dryearth.Nanaya.workspace.workspace.SystemServerWorkspaceBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun WorkspaceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { WorkspaceSettings(context) }
    var state by remember { mutableStateOf(settings.snapshot()) }
    val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
    var active by remember { mutableStateOf(SystemServerWorkspaceBridge.isWorkspaceActive(context)) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var apps by remember { mutableStateOf<List<LauncherAppRepository.AppEntry>>(emptyList()) }
    var metrics by remember { mutableStateOf(settings.monitorOptions()) }
    var fonts by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    fun refresh() {
        state = settings.snapshot()
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            apps = settings.appCatalog()
            metrics = settings.monitorOptions()
            fonts = settings.fontFamilies()
        }
        TriggerCoordinator.queryState(context) { result ->
            when (result) {
                is RequestResult.Ready -> {
                    active = result.active
                    message = null
                }
                is RequestResult.NotReady -> {
                    message = result.reason
                }
            }
        }
    }

    fun setWorkspace(target: Boolean) {
        if (busy) return
        busy = true
        message = null
        TriggerCoordinator.requestSet(context, target, TriggerSource.SETTINGS) { result ->
            busy = false
            when (result) {
                is RequestResult.Ready -> {
                    active = result.active
                    message = if (result.active) "工作台已启动" else "工作台已退出"
                }
                is RequestResult.NotReady -> message = result.reason
            }
        }
    }

    fun addTile() {
        runCatching {
            val manager = context.getSystemService(StatusBarManager::class.java) ?: return@runCatching
            manager.requestAddTileService(
                ComponentName(context, io.github.dryearth.Nanaya.workspace.trigger.WorkspaceTileService::class.java),
                "Nanaya 工作台",
                Icon.createWithResource(context, R.mipmap.ic_launcher),
                context.mainExecutor,
            ) { result ->
                val text = when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "快捷开关已添加"
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "快捷开关已存在"
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> "没有添加快捷开关"
                    else -> "当前系统不支持自动添加"
                }
                Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            }
        }.onFailure {
            Toast.makeText(context, "请手动在快捷设置中添加", Toast.LENGTH_LONG).show()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlassBackButton(onClick = onBack)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("工作台", style = MaterialTheme.typography.headlineMedium, color = Glass.Text)
                Text("Linbox 多窗口引擎 · Nanaya 设置", style = MaterialTheme.typography.bodySmall, color = Glass.Muted)
            }
            Pill(if (active) "运行中" else "未启动", selected = active, color = if (active) Glass.Mint else Glass.Faint)
        }

        if (!supported) {
            GlassPanel(tint = Glass.Amber) {
                Text(
                    "工作台需要 Android 15（API 35）及以上系统。当前为 Android ${Build.VERSION.RELEASE}，引擎已随 APK 安装，但不会在旧系统上启用。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Glass.Amber,
                )
            }
        }

        WorkspaceLaunchSection(
            active = active,
            supported = supported,
            busy = busy,
            message = message,
            onToggleWorkspace = { setWorkspace(!active) },
            onAddTile = ::addTile,
        )
        WorkspaceTopBarSection(state, settings, fonts, ::refresh)
        WorkspaceAppsSection(state, settings, apps, ::refresh)
        WorkspaceInteractionSection(state, settings, ::refresh)
        WorkspaceBlacklistSection(state, settings, apps, ::refresh)
        WorkspaceMonitorSection(state, settings, metrics, ::refresh)

        GlassPanel(tint = Glass.Accent) {
            Text(
                "工作台由 Nanaya 内置的 LSPosed 模块提供。若启动失败，请确认 LSPosed 作用域包含 SystemUI、系统框架和桌面，并重启系统界面。",
                style = MaterialTheme.typography.bodySmall,
                color = Glass.Muted,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "命令行进入：settings get global nanaya_workspace_active_v1",
                style = MaterialTheme.typography.bodySmall,
                color = Glass.Faint,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}
