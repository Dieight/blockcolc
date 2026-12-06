# blockcolc 验证与交付

先运行覆盖受影响行为的现有验证，再按风险扩大范围；现有覆盖无法捕获回归时补充对应测试，交回时如实写明未覆盖项。专项设备命令、资源包整包对照与旧版回退细节见 [专项测试参考](TESTING-REFERENCE.md)。

## 选择验证范围

| 改动 | 常用入口 |
| --- | --- |
| 文档、模板 | 检查相对链接、标题锚点与 `npm run version:check`，不跑应用全量或出包 |
| 共享 TS / 工具 / 版本元数据 | `npm run test:fast`（依次执行 `version:check`、14 份工具单测、`typecheck` 与 workspaces 单测） |
| 账户与云同步服务 | `npm run test:cloud`（构建 `services/cloud/build/domain.mjs` 并运行全部 5 份服务端套件） |
| 原生单一模块 | 对应 Gradle 单测，如 `:domain-core:test`、`:state-store:test`、`:focus-core:test`、`:presentation-core:test`、`:export-core:test`、`:world-core:test`、`:app:testReleaseUnitTest` |
| 原生 UI / 动效 / 渲染 | 受影响的 `androidTest`（需 `-PnativeDiagnostics=true` 与模拟器/真机）并实际审看截图；着色器变更可补 `apps/native-android/tools/verify-*-shaders.mjs` |
| 原生正式发布全量 | `apps/native-android` 下 `:nativeReleaseHostChecks`（全 13 模块单测 + `lintRelease` + `checkAndroidJsonAbi`） |
| Web 对照回归（按需） | `npm run test:web:smoke` 或 `npm run test:e2e -w @blockcolc/web -- <spec>` |

本地原生命令示例（需 Node 24、JDK 21、Android SDK 35 与 Filament 1.56.0 的 `matc`）：

```powershell
.\apps\android\android\gradlew.bat -p apps/native-android :presentation-core:test :app:testReleaseUnitTest "-PmatcPath=C:\dev\filament\bin\matc.exe" --no-daemon
```

> **提示**：执行 `:app:testReleaseUnitTest` 时不要传 `-PnativeDiagnostics=true`；仅仪器测试（`:app:assembleP3DebugPair`）才开启诊断开关。

## 回归与结果原则

- 从用户复现路径建立反例，不靠放宽断言、阈值或盲目重试换取通过。
- 长任务直接等待自然结束或遇错退出，再集中查看退出码与原报告。
- 明确要求全量时，首轮加 `--continue` 集中收集全部失败；全部返修后去掉 `--continue`，遇错即停直到完整通过。
- 源码、依赖、配置与生成资产均未改变、仅卡在上传或打包步骤时，可复用已通过的验证证据；应用输入变化则重验受影响范围。
- 模拟器测试必须显式指定 serial 并核对 `ro.kernel.qemu`、AVD 名称与 `animator_duration_scale`；OEM 流体云通知、电池策略与真实帧率仍以对应真机证据为准。
- 截图要实际打开审看；固定导航与弹页需看真实视口截图（含浅/深主题、状态栏安全区与减少动态/透明度）。

## 补充蓝图打包

补充蓝图源码位于 `packages/voxel/src/local-blueprints/`（由 `.gitignore` 忽略），CI 干净检出通过 `node apps/native-android/tools/restore-ci-blueprints.mjs` 从 `apps/native-android/ci-assets/local-blueprints.zip` 还原并校验 SHA-256。新增或更新蓝图时运行：

```powershell
npm run package:local-builtins -w @blockcolc/litematic -- <输入目录>
```

同步更新 `docs/assets/local-blueprints-manifest.json`、`docs/assets/local-blueprints.md` 与 `apps/native-android/ci-assets/local-blueprints.zip`。当前随包蓝图总计 **89 份**（25 份内置 + 64 份补充/每日奖励，其中 49 份建筑、15 份每日奖励；精确数量以 `local-blueprints-manifest.json` 为准）。

## GitHub 原生构建

### 1. `Native Android CI`（日常检查）

触发条件：所有 PR（保留必过检查上报），以及 `main`、`codex/native-beta`、`issue-1-iris-rendering`、`test/**`、`release/**` 的非纯 `.md` 推送与手动 `workflow_dispatch`。

包含 5 个并行作业：
- **Fast quality gate**（`main` 必过）：`npm ci` + `restore-ci-blueprints.mjs` + `npm run test:fast`。
- **Test cloud service**：运行 `npm run test:cloud`（纯文档 PR 自动跳过）。
- **Test native Android**（`main` 必过）：运行 `:domain-core:test`、`:state-store:test`、`:focus-core:test`、`:presentation-core:test`、`:export-core:test`、`:platform-audio:testReleaseUnitTest`、`:platform-weather:testReleaseUnitTest`、`:platform-updates:testReleaseUnitTest`、`:platform-cloud:testReleaseUnitTest`、`:world-filament:testReleaseUnitTest`、`:app:testReleaseUnitTest`（纯文档 PR 秒过并上报绿色状态）。
- **Test world core**：当 `world-core`、`tools`、`ci-assets`、`packages/{voxel,litematic,resource-pack}`、`local-blueprints`、`.github/` 改动，或推送 `main` / 手动触发时，并行运行 `:world-core:test`（94 份单测文件）。
- **Build isolated Android APK**：构建并验签隔离预览包 `:app:recordUserPreview`（`com.blockcolc.preview`），上传 Artifact `blockcolc-native-preview`（保留 7 天；纯文档 PR 自动跳过）。

### 2. `Native Android signed candidate`（正式签名候选）

仅支持在受保护 **`main`** 分支手动 `workflow_dispatch` 触发，分 3 段最小权限作业执行：
1. **plan**：执行 `apps/native-android/tools/plan-native-release.mjs`（Node 24），按仓库变量 `BLOCKCOLC_SIGNED_SOURCE_BRANCHES` 解析白名单分支与 `source_sha`（`codex/native-beta` → `beta`、`issue-1-iris-rendering` → `iris-rendering`），读取 `source_sha` 的 `version.json`，并**对照 GitHub 已发布 Releases 强制 `version_code` 严格单调递增**（禁止低于或等于历史最高已发构建号）。
2. **compile**（`native-release-build`，`cache_dependencies: 'false'` 防缓存投毒）：检出 `source_sha`，注入和风天气凭据，运行 `npm run test:fast`、`npm --prefix services/cloud test`，Beta 运行 11 个核心/平台/宿主模块单测，正式版运行完整 `:nativeReleaseHostChecks`，输出无签名 APK 与 `candidate.json`。
3. **sign**（`native-release-signing`）：在 `main` 检出下复核 `unsignedSha256`，16 KiB `zipalign` 并使用正式证书签名，以 `check-user-preview-package.mjs` 核验包名、证书指纹、版本（从 `source_sha` 读取 `version.json` 与 `local-blueprints-manifest.json`）、禁用诊断符号、16 KiB 对齐及内嵌云端根 CA（`blockcolc-cloud-ca.pem` **故意固定对照受保护 `main` 校验**，轮换 CA 须先合入 `main`）。
4. **draft**（仅此作业持 `contents: write`）：执行 `verify-native-release-draft.mjs`（Node 24），自动生成规范标题（如 `v3.2.0 Beta 14`）与含 `versionCode` 的机器可读摘要页脚，上传 APK 后立即回下载逐字节核对 SHA-256；勾选 `publish_test_release` 时公开为 Pre-release。

勾选 `verify_credentials` 可单独核验天气与签名凭据；勾选 `rehearse` 使用 `native-ci-rehearsal` 测试证书演练全流程并在核验后自动清理临时草稿。

> **减少重复等待说明**：推送 `codex/native-beta` 会触发 `Native Android CI`，同分钟触发 `Native Android signed candidate` 时 `compile` 会在干净无缓存环境独立重跑 `test:fast`、云端单测与核心原生单测以确保签名包独立可追溯；直接发 Beta 时以 `Native Android signed candidate` 结果为准即可，无需先额外等待推送 CI 结束后再二次验证。

## Beta 发布

面向用户的 v3 预发布统一通过 [GitHub Releases](https://github.com/Dieight/blockcolc/releases) 交付；标签按 `vX.Y.Z-beta.1`、`vX.Y.Z-beta.2` 递增，`versionCode` 跨正式版与全部 Beta 通道严格递增。**GitHub Releases 正文为 Beta 发布说明的唯一真相**，无需在 `docs/releases/` 重复建 `.md`。

1. 完成本轮受影响的本地验证，审查待公开提交与文件（确保凭据、签名文件、诊断日志与 APK 未纳入提交）。
2. 将提交推送到受保护分支 `codex/native-beta`（Ruleset 仅放行 `@Dieight` 直推，协作者须经 PR 审批）。
3. 在 GitHub Actions 运行 **Native Android signed candidate**（workflow 分支固定选 `main`）：
   - `source_branch`: `codex/native-beta`
   - `version_code`: 高于历史所有已发布 APK 的整数（`plan` 会自动校验）
   - `beta_number`: 递增的 Beta 序号
   - `beta_target`: 目标正式版本线（如 `3.2.0`，与 `version.json` 一致时可留空）
   - `publish_test_release`: 确认即刻公开预发布时勾选 `true`
4. 等待工作流通过（已自动完成签名、16 KiB 对齐、蓝图清单、CA 指纹、上传与回下载 SHA-256 校验）。
5. 视需要用 `gh release edit` 补充面向用户的中文更新要点（**保留**末尾自动生成的 `Source branch ..., commit ..., versionCode ..., APK SHA-256 ...` 行以便后续单调递增校验），并确认正式 `Latest` 仍指向当前正式版。

如需离线本机签名回退（不走 Actions），参数见 [原生工程 Beta 通道](../apps/native-android/README.md#beta-通道)。

## 正式版发布

1. 将已验证的源码通过 PR 合入 `main`（须通过 `Fast quality gate` 与 `Test native Android` 必过检查及 CODEOWNER 审查）。
2. 同步 `version.json`、`npm run version:sync`、`BLOCKCOLC.md`、`docs/TODO.md`、`docs/versions/README.md` 与 `docs/releases/vX.Y.Z.md`，确保 `npm run version:check` 通过。
3. 在 `main` 上触发 **Native Android signed candidate**（`source_branch` 留空、`beta_number` 留空、`version_code` 填入高于所有已发 Beta 的整数、`publish_test_release=false`），自动执行完整 `:nativeReleaseHostChecks` 并生成已验签的 GitHub Release 草稿。
4. 核对设备升级/回退验收（见下节）与用户发布授权后，补充正式发布说明并公开 Release（设为 `Latest`），核对公开下载地址摘要。

### 首次正式原生升级与回退

变更数据库结构、备份格式或验证跨版本覆盖安装时，按 [专项测试参考 · 旧版升级与回退](TESTING-REFERENCE.md#旧版升级与回退) 执行同包名同签名隔离演练。已退役的旧 Capacitor 双通道配对发布脚本（`Prepare-Release.ps1`、`Build-Verification-Apk.ps1`、`Publish-PairedRelease.ps1` 等）已归档至 [`docs/archive/v3-retired-tools/`](archive/v3-retired-tools/README.md)。

## 原生用户预览与诊断构筑

- **用户预览**（默认）：`:app:recordUserPreview -PmatcPath=<matc>`，产出 `release/app-release.apk`（`com.blockcolc.preview`、非 debuggable、R8 启用、使用 `src/userPreview`），自动运行 `verifyUserPreviewPackage` 核验 manifest、DEX 类定义（确认诊断入口已移除）、内嵌 CA 与全部 89 份蓝图，记录 `p3-user-preview.json`。
- **诊断 / 仪器构筑**：显式传 `-PnativeDiagnostics=true` 并运行 `:app:assembleP3DebugPair`（按需传 `-PworldInputs` / `-PconstructionInputs` / `-PmatcPath`），产出主包与 `androidTest` 成对 APK 及 `p3-diagnostic-pair.json`。切勿把未重编主包的单独 `assembleDebugAndroidTest` 用于设备验证。
- **Benchmark 构筑**：`:app:recordBenchmarkPreview`（Release 优化 + 非 debuggable），用于排除 Debug 开销的性能采样，不作用户交付。
- **JSON ABI 门禁**：`checkAndroidJsonAbi` 挂在 `:app:preBuild` 之前，检查 `domain-core`、`state-store`、`focus-core`、`presentation-core`、`world-core`、`export-core` 六个 JVM 模块的字节码调用是否均存在于 Android SDK `org.json`，并先运行检查器自身反例测试。
