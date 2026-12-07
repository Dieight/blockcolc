# 工具入口索引

## 根目录 `tools/`

| 用途 | 文件 | 说明 |
| --- | --- | --- |
| 发布身份配置 | `release-config.json` | 正式包名 `com.blockcolc.app` 与签名证书 SHA-256 |
| 版本与摘要校验 | `sync-version.mjs`、`current-docs.mjs` | 由 `npm run version:check` / `version:sync` 调用，对齐 `version.json`、`package.json`、`BLOCKCOLC.md`、`docs/TODO.md` |
| 图标与 UI 资产校验 | `check-ui-assets.mjs`、`build-adaptive-icon-source.py` | 校验并派生应用图标及清单摘要 |
| 环境录音准备 | `prepare-ambient-recordings.py` | 离线处理内置自然录音素材 |
| Web E2E 编排 | `run-web-e2e.mjs`、`full-run-policy.mjs`、`web-release-report.mjs` | 由 `@blockcolc/web` 测试脚本调用 |
| 工具单测 | `*.test.mjs`（5 个） | 纳入 `npm run test:tools` |

## 原生工程 `apps/native-android/tools/`

- **CI 与签名发布**：`restore-ci-blueprints.mjs`、`plan-native-release.mjs`、`check-user-preview-package.mjs`、`verify-native-release-draft.mjs`、`native-apk-identity.mjs`、`preview-apk-pair.mjs`
- **构建与字节码门禁**：`check-android-json-abi.mjs`、`compile-materials.mjs`、`prepare-native-audio.mjs`、`prepare-native-weather.mjs`、`prepare-native-font.py`
- **设备与着色器验证**：`Test-P3CoreDevice.ps1`、`Save-ExperimentApk.ps1`、`verify-*-shaders.mjs`（5 个）
- **TS → Kotlin 对照 Oracle 与诊断参考**：`export-*.mjs`、`*-oracle.mjs`、`*-source.*`、`fixtures/reviewed-*.json`、`reference-*`（由各 Gradle 子模块自动触发）
- **工具单测**：`native-release-tools.test.mjs` 及 8 个 `*.test.mjs`（全部纳入 `npm run test:tools`）

## 已归档脚本

已停用的旧 Capacitor 双通道发布脚本与一次性 P1/P2 迁移实验脚本（共 76 个）已从当前工作树移除并封存于 Git 标签 `archive/docs-2026-12`（原路径 `docs/archive/v3-retired-tools/`），需要查证时可用 `git show archive/docs-2026-12:docs/archive/v3-retired-tools/README.md` 浏览。
