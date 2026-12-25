# blockcolc 当前任务

正式版本：[v3.2.0 / 147](releases/v3.2.0.md)。

这里只维护当前开发线状态与未关闭待办；正式版索引见 [版本索引](versions/README.md)，Beta 说明见 [GitHub Releases](https://github.com/Dieight/blockcolc/releases)，已归档历史过程文档见 Git 标签 `archive/docs-2026-12`。

## v3.3.0 Beta

开发分支为 `codex/native-beta`，当前推进至 `v3.3.0-beta.14`（161）。正式版交付见 [v3.2.0 交付索引](versions/V147.md)。

## 待办与延后项

- **[多设备共用一份专注计划](research/multi-device-focus.md)**：云服务与 Android 客户端（含账户开启、SSE 实时推送、跨端开始/结束/汇报、发起端独占提醒、断网临时专注与重叠冲突选择）已实现；iPad 独立工程待同步接入后可全面默认启用。

- **延后处理的 PR**（在 `v3.2.0` 正式版基础上复核）：
  - PR #12（`issue-1-iris-rendering`：按需安装的 Iris 光影渲染与聚落桥接）
  - PR #13（`immersive-interface-95b71520`，Draft：真实聚落巡览）
- **发布环境审批加固**（待上述 PR 合入后复核）：评估为 `native-release-build` / `native-release-signing` 增加 `@Dieight` 人工审批门禁，并收紧 `BLOCKCOLC_SIGNED_SOURCE_BRANCHES`。
- **长期性能观察**：较低性能设备偶发的单帧长停顿，待有设备或可稳定复现时排查（历史启动火焰图调研见 `archive/docs-2026-12:docs/research/3.0.0-startup-flamegraph.md`）。
- **本地待确认补丁**：维护者本机主工作树中 `services/cloud/tools/deploy.py` 存在一处未提交的叶子证书有效期改动（`825 → 365` 天），待确认是否纳入仓库。
