# `:workspace` — Nanaya 工作台引擎

Nanaya 的 LSPosed 工作台内核，来源于 [Linbox](https://github.com/Dry-Earth/linbox)，
后者基于 [NeXtep](https://github.com/lujinxin/NeXtep)（Apache-2.0）。

本模块保留了工作台运行所需的虚拟显示、槽位协调、SystemUI/系统框架/Launcher hooks、
任务交换、手势、顶栏、监控与触发器；Nanaya 自己的 Compose 设置页通过
`WorkspaceSettings` / `TriggerCoordinator` 两个公开入口访问它。

## 相对上游的改动

- 包名迁移到 `io.github.dryearth.Nanaya.workspace`，模块身份由
  `WorkspaceModule` 在 App 进程和 LSPosed 进程分别初始化。
- 去掉 Linbox 独立的 AppCompat 设置界面、主题、更新检查、启动器图标主题等外围代码，
  设置由 Nanaya 的 Compose 页面重做。
- 模块入口改为 `WorkspaceHookEntry`；只在 Android 15（API 35）及以上安装 hooks。
- 设置入口改为 Nanaya `AppActivity` 的工作台页；广播/Provider authority 跟随安装包名。
- 资源中的用户可见品牌统一为 Nanaya。

## 许可证

本目录代码遵循 Apache License 2.0，见 `LICENSE`。Nanaya 其余部分仍为 MIT。
