# 工作台（Linbox / NeXtep 引擎）

Nanaya 现在同时是一个普通应用和一个 **LSPosed 模块**。工作台核心位于独立的
`:workspace` Gradle 模块，避免和 Nanaya 的设备管家代码、Compose UI 相互污染。

## 能力

- 虚拟显示槽位：主窗口 + 多个侧边/浮动窗口，可交换、拖拽、最大化、关闭。
- 工作台 UI：顶栏（图标 / 时间 / 日期 / 文字 / 空白）、应用栏、监控区、侧栏、
  最近任务页、控制区与视频小窗。
- 系统 hooks：`com.android.systemui`、`android`（system_server）、
  `com.android.launcher3` / `com.android.launcher`。
- 手势：状态栏右上角下拉、双指捏合、槽位背景滑动、应用栏切换。
- 任务与动画：最近任务选择、窗口交换动画、跨 display 迁移、固定方向 letterbox。
- 安全：紧急禁用文件、FeatureGate、异常保护模式。

仅支持 **Android 15（API 35）及以上**；旧系统上模块仍会安装，但 hooks 不会启用。

## 结构

```
workspace/src/main/kotlin/io/github/dryearth/Nanaya/workspace/
├── xposed/       LSPosed 入口 WorkspaceHookEntry
├── systemui/     SystemUI hooks、顶栏/侧栏/监控/最近任务
├── systemserver/ system_server hooks、窗口层级、输入、视频
├── launcher/     Launcher hooks 与手势
├── display/      虚拟显示、槽位、拖拽、任务协调
├── workspace/    几何、状态桥、布局与转场
├── task/         任务查询与呈现
├── framework/    隐藏 API 兼容层
├── trigger/      广播协议、QS 快捷开关、状态协调
├── monitoring/   监控指标与采样
├── config/       设置读写、Provider、语言
├── apps/         应用目录（含多用户/分身）
├── safety/       紧急禁用与特性开关
└── WorkspaceModule / WorkspaceSettings / WorkspaceEntryContract
```

## 数据流

1. Nanaya 设置页写入 `SettingsRepository`（`nanaya_workspace_settings` SharedPreferences）。
2. 写入后广播 `ACTION_CHANGED` 给 SystemUI。
3. SystemUI 通过 `WorkspaceConfigClient` 向模块的 `WorkspaceConfigProvider`
   查询配置；查询失败时使用上次成功快照。
4. 工作台状态写入 `Settings.Global` 的 `nanaya_workspace_*` 键。
5. 设置页的“进入/退出工作台”通过 `TriggerCoordinator` 向 SystemUI / Launcher
   发有序广播，二者都确认后才生效。

模块元数据版本由构建任务从 `workspace/module.prop.template` 生成，自动跟随 App 的
`versionName` / `versionCode`，不需要手工同步。

## 首次启用

1. 安装 APK。
2. 在 LSPosed 中启用 **Nanaya**。
3. 作用域勾选：
   - 系统界面 `com.android.systemui`
   - 系统框架 `android`
   - 桌面 `com.android.launcher3` 或 `com.android.launcher`
4. 重启系统界面或重启手机。
5. 打开 Nanaya → 设置 → 工作台 → 进入工作台。

也可以把“快捷开关”添加到通知栏，用 QS tile 切换。

## 构建

```bash
./gradlew :app:assembleDebug
```

Release 构建启用了 R8；`workspace/consumer-rules.pro` 会保留 LSPosed 入口并改写
`META-INF/xposed/java_init.list`。不要删除这条规则，否则模块会被混淆后无法加载。

## 排错

- “没有找到 HOME”/“SystemUI 无响应”：确认 LSPosed 作用域和系统界面重启。
- 启动后黑屏/闪回：关闭其他同时 hook SystemUI 的模块，或使用紧急禁用文件
  `/data/adb/nanaya_workspace/disable`（沿用上游路径）。
- 设置改了没生效：确认 SystemUI 收到 `ACTION_CHANGED`，或重启系统界面。
- 工作台设置页打不开：确认 `AppActivity` 未被禁用，且模块包名与
  `WorkspaceModule.packageName` 一致。

## 许可

`:workspace` 为 Apache-2.0 衍生代码，见 `workspace/LICENSE`；
Nanaya 其余部分为 MIT。上游为 Linbox / NeXtep，详见 `THIRD_PARTY_NOTICES.md`。
