# blockcolc 当前任务

正式版本：[v3.1.0 / 127](releases/v3.1.0.md)。

这里只维护当前开发线状态与未关闭待办，不堆叠历史版本流水；历史记录见 [版本索引](versions/README.md) 与 [GitHub Releases](https://github.com/Dieight/blockcolc/releases)。

## 当前开发线

- **分支**：`codex/native-beta`（受 Ruleset `#28857964` 保护，最新预发布 `v3.2.0-beta.13 / 140`，Beta 变更说明以 GitHub Releases 为准）。
- **版本记录参考**：[v3.1.0 开发记录](versions/3.1.0-development.md) · [v3.1.0 交付索引](versions/V127.md)。

## 待办与延后项

- **v3.2.0 正式版收口**：完成本轮 Beta 验证后通过 PR 合入 `main`，同步 `version.json` 与 `docs/releases/v3.2.0.md`，并触发 `Native Android signed candidate` 正式版构建（同时使本分支更新后的 `.github/workflows/native-android-release.yml` 在 `main` 生效）。
- **延后处理的 PR**（待 `v3.2.0` 正式版发布后统一合入/变基）：
  - PR #12（`issue-1-iris-rendering`：按需安装的 Iris 光影渲染与聚落桥接）
  - PR #13（`immersive-interface-95b71520`，Draft：真实聚落巡览）
- **发布环境审批加固**（待 `v3.2.0` 正式版发布及上述 PR 合入后复核）：评估为 `native-release-build` / `native-release-signing` 增加 `@Dieight` 人工审批门禁，并收紧 `BLOCKCOLC_SIGNED_SOURCE_BRANCHES`。
- **长期性能观察**：较低性能设备偶发的单帧长停顿，待有设备或可稳定复现时排查（[启动火焰图调研](research/3.0.0-startup-flamegraph.md)）。
- **本地待确认补丁**：主目录 `C:/Codex/blockcolc` 中 `services/cloud/tools/deploy.py` 存在一处未提交的叶子证书有效期改动（`825 → 365` 天），待确认是否纳入仓库。
