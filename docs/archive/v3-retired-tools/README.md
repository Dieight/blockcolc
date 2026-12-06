# 已归档的旧版脚本与迁移实验工具（v3.2.0 整理）

2026-12-06 清理工具目录时，将不再被现役 CI、Gradle 构建、`package.json` 脚本或日常原生设备/着色器校验引用的 **76** 个文件通过 `git mv` 归档于此，保留完整 Git 重命名历史。

- `tools/`（39 个）：原 Capacitor / WebView 时代的双通道配对发布脚本（`Prepare-Release.ps1`、`Publish-PairedRelease.ps1`、`Build-Verification-Apk.ps1`、`Build-AndroidRelease.ps1`、`Release-Common.ps1` 等）、旧 APK 探针/启动测量脚本、一次性本地化脚本与 MC 26.3 离线审计脚本。
- `apps-native-android-tools/`（37 个）：v3.0.0 原生迁移期间一次性使用的 P1/P2 阶段审计脚本（`audit-p1-stage.mjs`、`audit-p2-*.mjs`）、P1/P2 设备验证/采样脚本（`measure-orbit-device.mjs`、`measure-p2-*.mjs`、`verify-p2-*.mjs`、`verify-*-device.mjs` 等）及其辅助模块和单测。

## 恢复使用

部分脚本内部使用相对路径引用仓库根目录或同级模块。如需重新运行其中某份历史脚本，请先临时移回原路径（`tools/<文件名>` 或 `apps/native-android/tools/<文件名>`）或用 `git checkout` 在独立 worktree 中检出。现役工具索引见 [`tools/README.md`](../../../tools/README.md)。
