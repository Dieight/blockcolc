# blockcolc 工作约定

Android 原生客户端（`apps/native-android`，Kotlin + Jetpack Compose + SQLite + Filament）是当前唯一发布端；共享 TS 模块（`packages/*`）服务于 `services/cloud` 领域校验、离线对照 Oracle 与资产工具。仓库使用 npm workspaces。旧 WebView 宿主及历史桥接代码已[退役归档](docs/legacy-capacitor-retirement.md)，Web 对照只使用合成参考 fixture。

## 协作与权限边界

| 类型 | 处理方式 | 包含内容 |
| --- | --- | --- |
| 常规本地工作 | 直接推进 | 阅读代码与文档、编辑文件、运行单测与模拟器验收、代码审查、问题诊断，以及按任务要求创建本地提交 |
| 对外状态变更 | 先获本轮授权 | 推送远程分支、向真机安装、上传产物、部署 `services/cloud`、触发签名候选或公开 GitHub Release |

- **发布无需绑定真机**：Beta 发布由 GitHub Actions 在干净环境构建验签，`services/cloud` 独立部署在服务端，两者均不要求本机连接真机。未接真机时，把单测/模拟器结果与真机专属视觉项分开说明即可。
- **工作树与并行隔离**：改动前先检查 `git status` 并保留已有修改；并行任务各自使用独立 worktree。源码、端口、`dist` 与 Android 构建输出同一时间保持单一写入者。
- **跨会话接续**：先查看 `docs/TODO.md` 与近期 Git 提交记录。

## 工程与数据习惯

- 修改前确认受影响模块、调用方与数据格式，优先复用现有实现；涉及存储、恢复或平台桥接时一并核对失败与恢复路径。
- 保留用户数据、原始素材、历史 APK 与验证记录：验证 `com.blockcolc.app` 升级或恢复时采用同包名覆盖安装，**保留应用数据**（不执行 `pm clear` 或卸载）；凭据与签名文件留在私有工作区。
- 面向用户的 v3 预发布统一称为 **Beta**，在受保护 `main` 分支通过 GitHub Actions 工作流 **Native Android signed candidate**（`source_branch=codex/native-beta`）构建签名并发布至 GitHub Releases，步骤见 [Beta 发布](docs/TESTING.md#beta-发布)。
- **GitHub Releases 是 Beta 发布说明的唯一来源**；`docs/releases/` 仅维护正式版（`vX.Y.Z`）说明。

## 常用验证入口

按改动范围运行最小充分验证（完整门禁与发布流程见 [docs/TESTING.md](docs/TESTING.md)）：

| 改动范围 | 推荐命令 |
| --- | --- |
| 纯文档 | 核对相对链接、标题锚点与 `npm run version:check`（无需编译应用或出包） |
| 共享 TS / 工具 / 版本元数据 | `npm run test:fast` |
| 账户与云同步服务 | `npm run test:cloud` |
| 原生单一模块 | `./apps/native-android/gradlew -p apps/native-android :<module>:test -PmatcPath=<matc> --no-daemon` |
| 原生宿主单测 | `./apps/native-android/gradlew -p apps/native-android :app:testReleaseUnitTest -PmatcPath=<matc> --no-daemon` |

- Windows 下使用 `.\apps\native-android\gradlew.bat`。
- 运行 `:app:testReleaseUnitTest` 时保持默认关闭诊断开关；仅仪器测试（`:app:assembleP3DebugPair`）传入 `-PnativeDiagnostics=true`。
- 失败用例按根因修复，保持原有断言强度。

## 文档导航

每条规则只在所属文档维护一次，其他位置通过链接引用；已采纳的长期决定及时写回对应文档。文档与代码出现偏差时，核对最新用户决定后直接修订原条目。历史过程文档与退役脚本已封存于 Git 标签 `archive/docs-2026-12`。

| 文件 | 负责内容 | 何时阅读 |
| --- | --- | --- |
| `AGENTS.md` | 工作约定、权限边界与常用命令 | 每轮自动加载 |
| `BLOCKCOLC.md` | 当前产品行为、默认值与功能范围 | 改动业务规则、计时/汇报/奖励逻辑 |
| `ARCHITECTURE.md` | 模块职责、状态、存储、恢复与接口约束 | 改动状态流、SQLite、同步、渲染生命周期 |
| `DESIGN.md` | 视觉、交互、输入、响应式与无障碍要求 | 改动 Compose UI、动效、玻璃/主题 |
| `MINECRAFT-VISUAL-COMPATIBILITY.md` | Minecraft Java 资源包视觉兼容边界 | 改动资源包导入、模型/纹理/图集/染色 |
| `docs/TODO.md` | 当前正式版本摘要与未关闭待办 | 跨会话接续、规划下一步 |
| `docs/TESTING.md` | 日常验证、CI 门禁、Beta 与正式版发布流程 | 执行测试、排查 CI、发布版本 |
| `docs/TESTING-REFERENCE.md` | 原生设备专项测试、资源包对照与升级回退 | 跑 `Test-P3CoreDevice.ps1`、Oracle 或升级演练 |
| `docs/ANDROID-RECOVERY-MATRIX.md` | 后台恢复与 ColorOS 16 实时活动验证矩阵 | 改动通知、闹钟、进程恢复或做真机验收 |
| `docs/releases/` | 正式版发布说明（Beta 见 GitHub Releases） | 发布或核对正式版 |
| `docs/versions/` | 版本索引（`README.md`）与当前正式版交付索引 | 同步正式版元数据 |
| `docs/research/` | 被根规范直链的现役参考（资源包审计、节日清单） | 查阅固定基线审计数据 |
| `docs/assets/` | 素材来源、许可与蓝图校验清单 | 新增/更新内置素材或补充蓝图 |
| `tools/README.md` | 现役根目录与原生工程工具脚本索引 | 查找或维护工具脚本 |

## 交付汇报

完成后简洁写明：改了什么、跑了哪些验证及结果、交付了什么，以及明确尚未覆盖或跳过的项。
