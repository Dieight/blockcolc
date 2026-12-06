# 专项测试参考

本文件收纳原生真机/模拟器专项脚本、外部资源包整包对照与旧版升级回退命令；日常验证与 CI/发布主流程见 [TESTING](TESTING.md)。

## 原生设备专项（`Test-P3CoreDevice.ps1`）

先使用 `-PnativeDiagnostics=true :app:assembleP3DebugPair` 构建成对主包与仪器测试包（按场景传入 `-PworldInputs`、`-PconstructionInputs` 与 `-PmatcPath`）。`apps/native-android/tools/Test-P3CoreDevice.ps1` 会在接触设备前核对两包源码与 SHA-256 摘要，结束后恢复原预览包、库指针与受控权限。

| 场景 | `Test-P3CoreDevice.ps1` 参数 | 说明 |
| --- | --- | --- |
| 镜头、手势与建筑记忆 | `-SkipCore -Pages -PageCase world-interaction` | 单/双指、重置视角/地图、记忆关闭与奖励档案 |
| 真实渲染场景全集 | `-SkipCore -GeneratedWorld -GeneratedWorldCase all` | 可按 `entities`、`animals`、`atlas`、`models`、`terrain-materials`、`terrain-materials-visible` 定点 |
| GPU 上传与 owner 生命周期 | `-SkipCore -GeneratedPackets` | 仅验证 GLES 上传/替换/释放，不代替画面验收 |
| 资源包 CPU 管线 | `-SkipCore` 配 `-ResourceAssets` / `-ResourceModels` / `-ResourceStack` / `-ResourceAtlas` / `-ResourceLibrary` | 归档、纹理、模型、叠包、图集与 AtomicFile 索引 |
| 系统文件选择器导入 | `-SkipCore -Pages -PageCase resource-picker-import` | 通过 OpenDocument 取消/导入 ZIP、启用、采用与删除恢复 |
| 天气权限与缓存（离线） | `-SkipCore -Weather` | 权限拒绝、私有缓存清除与取消 |
| 现实天气与天文（联网） | `-SkipCore -Weather -WeatherCase live` / `settings-live` | 不与其他检查混跑；结束后恢复坐标缓存与权限 |

- 手机已装更高版本预览包时，诊断构筑可显式传 `-PnativePreviewVersionCode=<当前构建号>` 覆盖，不卸载或清数据。
- `-PnativeLargeHeap=true` 仅用于明确的容量对照，默认关闭。
- MIUI 隔离界面检查按授权可传 `-AllowMiuiBackgroundUi`，结束后自动还原原值。
- 运行中需固定实验 APK 字节时使用 `apps/native-android/tools/Save-ExperimentApk.ps1`（不与 Gradle 输出建硬链接）。

## 外部资源包宿主整包对照

使用真实本地 Minecraft Java 26.3 客户端 JAR 与五份测试归档时，可通过环境变量 `BLOCKCOLC_RESOURCE_ORACLE_ARCHIVES` 传入文件路径 JSON 数组，或调用 `:world-core` 下对应任务（原件与参考导出器严禁进入主 APK）：

- `:world-core:archiveIntegrationTest`
- `:world-core:textureIntegrationTest`
- `:world-core:blockIntegrationTest`
- `:world-core:stackIntegrationTest`
- `:world-core:atlasIntegrationTest`
- `:world-core:geometryIntegrationTest`（参考由 `apps/native-android/tools/export-native-resource-geometry-files.mjs` 生成）

各任务的 oracle 路径参数见 [`apps/native-android/world-core/build.gradle`](../apps/native-android/world-core/build.gradle)。

## 着色器等价校验（WebGL2）

位于 `apps/native-android/tools/`，按需手动运行（不代替 Android 设备实测）：

- `verify-atlas-shaders.mjs`
- `verify-cascade-shaders.mjs`
- `verify-optics-shaders.mjs`
- `verify-surface-shaders.mjs`
- `verify-weather-shaders.mjs`

## 性能采样与容量夹具

- `am profile --sampling` 间隔单位为微秒（10 ms 传 `10000`）；检查 trace 溢出标记，启动耗时与帧率以无采样记录为准。
- 区分提交确认、GPU 完成与屏幕实际呈现；SurfaceFlinger 旧接口返回全零或空白时样本无效。
- 模拟器耗时仅作同环境诊断对照，不代表真机发布帧率。
- 容量测试保留真实大文件输入字节数、展开数量与设备堆限制，不使用获准真实备份替换主库或打入 APK。
- 账户与外部只读好友联网定点使用隔离数据库与合成账号，日志不得输出令牌、Cookie 或任务正文。

## 旧版升级与回退

1. **升级演练**：在隔离 Android 实例安装代表性已发布旧包，保留数据并以同包名（`com.blockcolc.app`）、同证书、递增 `versionCode` 覆盖安装候选 APK；核对 UID、首次安装时间、历史记录、本地素材与进行中轮次，并验证暂存/资源采用可重试失败后仍保留原数据。
2. **回退路径**：回退前在原生端结算进行中计划并导出 JSON 备份；使用更高 `versionCode` 的同签名恢复包覆盖安装，确认旧库可读后导入备份并核对记录摘要。再次升级时从回退端重新导出最新备份导入原生端。

## 历史通知矩阵与 Web 对照

- 真机后台恢复与通知检查矩阵见 [ANDROID-RECOVERY-MATRIX.md](ANDROID-RECOVERY-MATRIX.md)。
- Web 扩展与 E2E 命令：`npm run test:extended`、`npm run test:web:smoke`、`npm run test:web:diagnostics`、`npm run test:web:release -- --collect-all-failures`。
- 已归档的旧 Capacitor 发布脚本与 P1/P2 实验工具见 [`docs/archive/v3-retired-tools/README.md`](archive/v3-retired-tools/README.md)。
