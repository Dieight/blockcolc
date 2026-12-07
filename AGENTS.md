# blockcolc 工作约定

Android 原生客户端（`apps/native-android`，Kotlin + Jetpack Compose + SQLite + Filament）是当前唯一发布端；共享 TS 模块（`packages/*`）继续用于 `services/cloud` 领域校验、离线对照 Oracle 与资产工具。仓库使用 npm workspaces。

## 开始工作

- 按用户当前请求做事；跨会话接续先看 `docs/TODO.md` 与 Git 提交记录。
- 修改前先看工作树，保留已有改动；并行任务各用独立 worktree。源码、端口、`dist` 与 Android 构建输出同一时间仅由一个执行者写入。
- 审查、诊断和草案按各自范围进行；推送、安装、上传、部署和发布须获本轮授权。
- 面向用户的 v3 预发布统一称为 **Beta**，通过 `main` 上的 GitHub Actions 工作流 **Native Android signed candidate**（`source_branch=codex/native-beta`）构建签名并发布至 GitHub Releases，步骤见 [Beta 发布](docs/TESTING.md#beta-发布)。
- **GitHub Releases 是 Beta 发布说明的唯一真相**，不在 `docs/releases/` 复制 Beta `.md`；正式版（`vX.Y.Z`）保留在 `docs/releases/`。
- 修改前确认受影响模块、调用方和数据格式，优先复用现有实现；涉及存储、恢复或平台桥接时检查失败与恢复路径。
- 保留用户数据、原始素材、历史 APK 和验证记录。不清应用数据，不用卸载解决升级问题；凭据留在私有工作区。

## 文档归属

同一规则只在所属文件维护，其他位置用链接；不把测试流水写进产品规范，也不把已采纳的长期决定只留在提交说明里。**历史过程文档与退役脚本已封存于 Git 标签 `archive/docs-2026-12`**，不在主干继续堆叠。

| 文件 | 内容 |
| --- | --- |
| `AGENTS.md` | 工作约定与文档归属 |
| `BLOCKCOLC.md` | 当前产品行为、默认值与功能范围 |
| `ARCHITECTURE.md` | 模块职责、状态、存储、恢复与接口约束 |
| `DESIGN.md` | 视觉、交互、输入、响应式与无障碍要求 |
| `MINECRAFT-VISUAL-COMPATIBILITY.md` | Minecraft Java 26.3 资源包视觉兼容边界 |
| `docs/TODO.md` | 当前正式版本摘要与未关闭待办（不堆历史日志） |
| `docs/TESTING.md` | 日常验证、CI 门禁、Beta 与正式版发布流程 |
| `docs/TESTING-REFERENCE.md` | 原生设备专项测试、资源包对照与升级回退参考 |
| `docs/releases/` | 正式版发布说明（Beta 说明仅维护在 GitHub Releases） |
| `docs/versions/` | 版本索引（`README.md`）与当前正式版交付索引 |
| `docs/research/` | 仅保留被根规范直链的现役参考（资源包审计、节日清单） |
| `docs/assets/` | 素材来源、许可与校验清单（含 CI / App 内链） |
| `tools/README.md` | 现役根目录与原生工程工具脚本索引 |

只读本次任务需要的章节。文档与代码不一致时，核对最新用户决定后直接更新原条目，不另加相反规则。

## 验证与交回

- 按 [docs/TESTING.md](docs/TESTING.md) 选择最小充分验证范围；纯文档改动只查链接、一致性与 `npm run version:check`，不跑应用全量或出包。
- 常用本地入口：`npm run test:fast`（`version:check` + 14 份工具单测 + `typecheck` + workspaces 单测）、`npm run test:cloud` 及受影响的原生 Gradle `:test` / `:testReleaseUnitTest`。
- 交回时如实写清做了什么、测了什么、交付了什么，以及未测、跳过或中断的部分。
