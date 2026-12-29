# 旧 Android WebView 宿主退役

Android v3 的唯一发行工程是 [apps/native-android](../apps/native-android/README.md)。v2 时代用于将 Web 层打包成 Android 应用的 Capacitor 工程已退役，不再属于工作区、安装依赖、版本同步、CI 或出包入口。

## 回溯

退役前最后一个完整源码基线：`b89db50375eed976080eea86ce056c3f21429013`，Git 标签 `archive/capacitor-v2-shell-2026-12`。旧 `apps/android`、真实 `packages/platform-capacitor`、各桥接插件、测试、Gradle 配置及原 npm 锁文件均可从该基线找回。历史 APK 和版本说明仍按原 Release 保留；需要复核旧版时在独立 worktree 使用该基线，避免污染当前原生工程。

    git worktree add --detach ../blockcolc-legacy-v2 archive/capacitor-v2-shell-2026-12

该基线保留 CLI/Core/Android 7.x；单独上调 CLI 到 9.x 曾在旧壳 Gradle 配置失败，已无现行迁移价值。

## 现役代码与数据

- Gradle Wrapper、批准的图标母版、启动图标与启动屏资源迁入原生工程；现行图标字节摘要及许可保持可核验。
- 音频播放器、天气协议/日历及对应 Java 测试改为直接编译已验证的原生实现；原生成器从旧桥适配代码的职责结束。来源摘要仍入包，公共录音与许可仍保持单份输入。
- `apps/web`、共享 TS 模块、资源生成器、Python/Node 工具和云服务继续保留。它们是离线对照、共享领域校验、资源与 Oracle 的现役输入，而非另一个 Android 客户端。
- `packages/platform-reference` 保留 Web 对照所需的原平台契约、数据规范化和相关测试。只有 Web 测试构建（Vite test 模式）接受显式注入的合成 fixture，普通浏览器构建无宿主或插件能力；没有真实原生桥或 Capacitor 依赖。合成设备能力只能用于验证 Web 参考行为，Android 的功能和权限验收以原生测试为准。
- 本次不修改应用包名、签名、正式版本号、状态格式、数据库或用户数据，不生成正式 Release。新的封装/权限功能应在原生模块实现。

现行入口见 [测试与发布](TESTING.md)。
