# blockcolc 原生 Android 工程

`apps/native-android` 是方块钟自 v3.0.0 起的正式 Android 客户端，基于 Kotlin 2.0.21、Jetpack Compose、SQLite 与 Filament 1.56.0 构建；可选账户与云同步连接 [账户服务](../../services/cloud/README.md)。

> 历史 P0–P2 迁移阶段的长篇实验命令已从本 README 精简，如需查阅可执行 `git show v3.1.0:apps/native-android/README.md`；已停用的 P1/P2 工具脚本归档于 [`docs/archive/v3-retired-tools/`](../../docs/archive/v3-retired-tools/README.md)。

## 模块结构（13 个常驻模块）

| 层级 | 模块 | 职责 |
| --- | --- | --- |
| 核心 JVM | `:domain-core` | 完整存档模型、领域校验与业务命令 |
| 核心 JVM | `:focus-core` | 计时计划、轮次、休息与加时协调 |
| 核心 JVM | `:state-store` | 逐项 SQL、CAS、滚动每日合并备份与恢复控制 |
| 核心 JVM | `:presentation-core` | 只读页面投影、表单草稿、偏好与奖励帧 |
| 核心 JVM | `:export-core` | 专注快照与日汇总导出 |
| 核心 JVM | `:world-core` | 引擎无关世界生成、地形、动物与 Java 26.3 资源包解析 |
| Android 平台 | `:state-store-android` | Android 系统 SQLite 适配 |
| Android 平台 | `:world-filament` | Filament 渲染线程、材质编译与 GPU 生命周期 |
| Android 平台 | `:platform-audio` | 自然录音、雨声混合与媒体通知 |
| Android 平台 | `:platform-weather` | 定位缓存、和风实时天气与天文日历 |
| Android 平台 | `:platform-updates` | 应用内更新检查（正式版 / Beta / Iris Rendering）与验签 |
| Android 平台 | `:platform-cloud` | 账户登录、分包增量同步、好友与根 CA 信任锚点 |
| 应用宿主 | `:app` | Compose 界面、桌面小组件、流体云通知、后台服务与入口 |

另有可选模块 `:performance-checks`（仅 `-PnativePerformanceChecks=true` 时纳入）。上述 6 个核心 JVM 模块全部受根 `build.gradle` 的 `checkAndroidJsonAbi` 字节码门禁检查。

## 环境与共享依赖

- **工具链**：Node.js 24、JDK 21（编译目标字节码 `JDK 17`）、Android SDK 35（`minSdk 23` / `targetSdk 35`）、AGP 8.7.2、Filament 1.56.0 `matc`。
- **Gradle Wrapper**：复用 `apps/android/android/gradlew`（已锁定 `gradle-8.11.1-bin.zip` 与 `distributionSha256Sum`）。
- **对 `apps/android/android/` 的现行引用**：`:app` 复用启动图标与启动屏 XML；`:platform-audio` 与 `:platform-weather` 复用部分共享 Java/XML 源码。在拆分迁入原生目录前请勿删除 `apps/android/android/`。
- **干净检出蓝图还原**：首次构建或测试前运行 `node apps/native-android/tools/restore-ci-blueprints.mjs`。

## 本地构建与测试

```powershell
# 开发 Debug 包
.\apps\android\android\gradlew.bat -p apps/native-android :app:assembleDebug "-PmatcPath=C:\dev\filament\bin\matc.exe"

# 优化的隔离用户预览包（com.blockcolc.preview，启用 R8 与包校验）
.\apps\android\android\gradlew.bat -p apps/native-android :app:recordUserPreview "-PmatcPath=C:\dev\filament\bin\matc.exe"

# 核心与平台单元测试（勿传 -PnativeDiagnostics=true）
.\apps\android\android\gradlew.bat -p apps/native-android :domain-core:test :state-store:test :focus-core:test :presentation-core:test :export-core:test :app:testReleaseUnitTest "-PmatcPath=C:\dev\filament\bin\matc.exe"

# 完整电脑端发布门禁（全部 13 模块单测 + lintRelease + checkAndroidJsonAbi）
.\apps\android\android\gradlew.bat -p apps/native-android :nativeReleaseHostChecks "-PmatcPath=C:\dev\filament\bin\matc.exe"
```

仪器测试包需显式传 `-PnativeDiagnostics=true` 与 `-PworldInputs=<冻结目录>` 执行 `:app:assembleP3DebugPair`。设备与资源包专项命令见 [专项测试参考](../../docs/TESTING-REFERENCE.md)，现役脚本索引见 [`tools/README.md`](../../tools/README.md)。

## Beta 通道

**推荐方式**：推送 `codex/native-beta` 后，在 GitHub Actions 运行 **Native Android signed candidate**（运行分支选 `main`，详见 [Beta 发布](../../docs/TESTING.md#beta-发布)）。

**离线本机签名回退**：配置 `BLOCKCOLC_STORE_FILE`、`BLOCKCOLC_STORE_PASSWORD`、`BLOCKCOLC_KEY_ALIAS`、`BLOCKCOLC_KEY_PASSWORD` 与天气凭据文件（默认仓库根目录 `weather_api.txt`，独立 worktree 传 `-PnativeWeatherConfigFile=<绝对路径>`），执行：

```powershell
.\apps\android\android\gradlew.bat -p apps/native-android :app:recordUpgradeCandidate `
  -PnativeUpgradeCandidate=true `
  -PnativeBetaNumber=<N> `
  -PnativeBetaVersionCode=<CODE> `
  "-PnativeBetaTargetVersion=<X.Y.Z>" `
  "-PmatcPath=C:\dev\filament\bin\matc.exe"
```

正式版以 `-PnativeReleaseVersionCode=<CODE>` 替换 Beta 参数。构建任务会自动核对包名 `com.blockcolc.app`、正式证书指纹、版本、禁用诊断符号、内嵌 CA 与 16 KiB 对齐。手动安装 Beta 后默认跟随 Beta 更新渠道，已有渠道偏好保持不变。
