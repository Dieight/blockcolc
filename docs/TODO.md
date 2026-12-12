# blockcolc 当前任务

正式版本：[v3.2.0 / 147](releases/v3.2.0.md)。

这里只维护当前开发线状态与未关闭待办；正式版索引见 [版本索引](versions/README.md)，Beta 说明见 [GitHub Releases](https://github.com/Dieight/blockcolc/releases)，已归档历史过程文档见 Git 标签 `archive/docs-2026-12`。

## v3.3.0 Beta

开发分支为 `codex/native-beta`。八项功能已在 [v3.3.0 Beta 1](https://github.com/Dieight/blockcolc/releases/tag/v3.3.0-beta.1) 集成，上一版见 [v3.2.0 交付索引](versions/V147.md)。

[沉浸式工作区](versions/immersive-workspace-continuation.md) 追踪建筑巡览、专注计时与启动轮廓交接。

## 待办与延后项

- **延后处理的 PR**（在 `v3.2.0` 正式版基础上复核）：
  - PR #12（`issue-1-iris-rendering`：按需安装的 Iris 光影渲染与聚落桥接）
  - PR #13（`immersive-interface-95b71520`，Draft：真实聚落巡览）
- **发布环境审批加固**（待 `v3.2.0` 正式版发布及上述 PR 合入后复核）：评估为 `native-release-build` / `native-release-signing` 增加 `@Dieight` 人工审批门禁，并收紧 `BLOCKCOLC_SIGNED_SOURCE_BRANCHES`。
- **长期性能观察**：较低性能设备偶发的单帧长停顿，待有设备或可稳定复现时排查（历史启动火焰图调研见 `archive/docs-2026-12:docs/research/3.0.0-startup-flamegraph.md`）。
- **本地待确认补丁**：维护者本机主工作树中 `services/cloud/tools/deploy.py` 存在一处未提交的叶子证书有效期改动（`825 → 365` 天），待确认是否纳入仓库。
