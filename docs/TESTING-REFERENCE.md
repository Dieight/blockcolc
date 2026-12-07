# 专项测试参考

本文件收纳原生真机/模拟器专项脚本、外部资源包整包对照与旧版升级回退命令；日常验证与 CI/发布主流程见 [TESTING](TESTING.md)。

## 原生设备专项（`Test-P3CoreDevice.ps1`）

先用 `-PnativeDiagnostics=true :app:assembleP3DebugPair` 构建成对主包与仪器测试包（按场景附 `-PworldInputs`、`-PconstructionInputs` 与 `-PmatcPath`）。`apps/native-android/tools/Test-P3CoreDevice.ps1` 在操作设备前自动核对两包源码与 SHA-256 摘要，结束后还原原预览包、库指针与受控权限。

| 场景 | `Test-P3CoreDevice.ps1` 参数 | 说明 |
| --- | --- | --- |
| 镜头、手势与建筑记忆 | `-SkipCore -Pages -PageCase world-interaction` | 单/双指、重置视角/地图、记忆关闭与奖励档案 |
| 真实渲染场景全集 | `-SkipCore -GeneratedWorld -GeneratedWorldCase all` | 可按 `entities`、`animals`、`atlas`、`models`、`terrain-materials`、`terrain-materials-visible` 定点 |
| GPU 上传与 owner 生命周期 | `-SkipCore -GeneratedPackets` | 验证 GLES 上传、替换与释放生命周期（画面效果另看截图） |
| 资源包 CPU 管线 | `-SkipCore` 配 `-ResourceAssets` / `-ResourceModels` / `-ResourceStack` / `-ResourceAtlas` / `-ResourceLibrary` | 归档、纹理、模型、叠包、图集与 AtomicFile 索引 |
| 系统文件选择器导入 | `-SkipCore -Pages -PageCase resource-picker-import` | 通过 OpenDocument 取消/导入 ZIP、启用、采用与删除恢复 |
| 天气权限与缓存（离线） | `-SkipCore -Weather` | 权限拒绝、私有缓存清除与取消 |
| 现实天气与天文（联网） | `-SkipCore -Weather -WeatherCase live` / `settings-live` | 单独运行；结束后自动恢复坐标缓存与权限 |

- 手机已装更高版本预览包时，诊断构筑可传 `-PnativePreviewVersionCode=<当前构建号>` 直接覆盖安装以保留数据。
- `-PnativeLargeHeap=true` 默认关闭，仅在明确的容量对照实验时开启。
- MIUI 隔离界面检查在获准后可传 `-AllowMiuiBackgroundUi`，结束后自动还原原值。
- 需要固定实验 APK 字节副本时使用 `apps/native-android/tools/Save-ExperimentApk.ps1`（独立复制，与 Gradle 输出隔离）。

## 外部资源包宿主整包对照

使用本地 Minecraft Java 26.3 客户端 JAR 与五份测试归档时，可通过环境变量 `BLOCKCOLC_RESOURCE_ORACLE_ARCHIVES` 传入路径 JSON 数组，或运行 `:world-core` 对应任务（参考原件与导出器仅留在本机和离线对照流程中，不打入主 APK）：

- `:world-core:archiveIntegrationTest`
- `:world-core:textureIntegrationTest`
- `:world-core:blockIntegrationTest`
- `:world-core:stackIntegrationTest`
- `:world-core:atlasIntegrationTest`
- `:world-core:geometryIntegrationTest`（参考由 `apps/native-android/tools/export-native-resource-geometry-files.mjs` 生成）

各任务的 oracle 路径参数见 [`apps/native-android/world-core/build.gradle`](../apps/native-android/world-core/build.gradle)。

## 着色器等价校验（WebGL2）

位于 `apps/native-android/tools/`，按需手动运行用于宿主等价检查（设备 GPU 行为以 Android 实测为准）：

- `verify-atlas-shaders.mjs`
- `verify-cascade-shaders.mjs`
- `verify-optics-shaders.mjs`
- `verify-surface-shaders.mjs`
- `verify-weather-shaders.mjs`

## 性能采样与容量夹具

- `am profile --sampling` 间隔单位为微秒（10 ms 传 `10000`）；采样后检查 trace 是否溢出，启动耗时与帧率以无采样记录为准。
- 分开记录提交确认、GPU 完成与屏幕实际呈现；SurfaceFlinger 旧接口返回全零或空白时视为无效样本。
- 模拟器耗时用于同环境前后对比；真实发布帧率在目标真机上采样。
- 容量测试沿用真实大文件输入字节数、展开数量与设备堆限制；获准使用的真实备份仅在隔离环境只读验证，保持主库与 APK 干净。
- 账户与外部只读好友联网定点使用隔离数据库与合成账号，日志中过滤令牌、Cookie 与任务正文。

## 旧版升级与回退

1. **升级演练**：在隔离 Android 实例安装代表性已发布旧包，保留数据并以同包名（`com.blockcolc.app`）、同证书、递增 `versionCode` 覆盖安装候选 APK；核对 UID、首次安装时间、历史记录、本地素材与进行中轮次，并验证暂存/资源采用在可重试失败后仍保留原数据。
2. **回退路径**：回退前先在原生端结算进行中计划并导出 JSON 备份；使用更高 `versionCode` 的同签名恢复包覆盖安装，确认旧库可读后导入备份并核对记录摘要。再次升级时从回退端重新导出最新备份导入原生端。

## 关联矩阵与 Web 对照

- 真机后台恢复与通知检查矩阵见 [ANDROID-RECOVERY-MATRIX.md](ANDROID-RECOVERY-MATRIX.md)。
- Web 扩展与 E2E 命令：`npm run test:extended`、`npm run test:web:smoke`、`npm run test:web:diagnostics`、`npm run test:web:release -- --collect-all-failures`。
- 已归档的旧 Capacitor 发布脚本与 P1/P2 实验工具封存于 Git 标签 `archive/docs-2026-12`（原路径 `docs/archive/v3-retired-tools/`）。
