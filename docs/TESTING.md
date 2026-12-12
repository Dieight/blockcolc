# blockcolc 验证与交付

按改动范围先跑受影响的现有验证，再根据风险决定是否扩大；现有测试覆盖不到新回归时补充对应反例，交回时写清未覆盖项。设备专项脚本、资源包整包对照与升级回退细节见 [专项测试参考](TESTING-REFERENCE.md)。

## 验证范围速查

| 改动 | 常用入口 |
| --- | --- |
| 文档、模板 | 检查相对链接、标题锚点与 `npm run version:check`（无需全量测试或出包） |
| 共享 TS / 工具 / 版本元数据 | `npm run test:fast`（依次运行 `version:check`、工具单测、`typecheck` 与 workspaces 单测） |
| 账户与云同步服务 | `npm run test:cloud`（构建 `services/cloud/build/domain.mjs` 并运行全部 5 份服务端套件） |
| 原生单一模块 | 对应 Gradle 单测，如 `:domain-core:test`、`:state-store:test`、`:focus-core:test`、`:presentation-core:test`、`:export-core:test`、`:world-core:test`、`:app:testReleaseUnitTest` |
| 原生 UI / 动效 / 渲染 | 受影响的 `androidTest`（传 `-PnativeDiagnostics=true`，在模拟器或真机运行）并打开审看截图；着色器改动可补跑 `apps/native-android/tools/verify-*-shaders.mjs` |
| 原生正式发布全量 | `apps/native-android` 下 `:nativeReleaseHostChecks`（全 13 模块单测 + `lintRelease` + `checkAndroidJsonAbi`） |
| Web 对照回归（按需） | `npm run test:web:smoke` 或 `npm run test:e2e -w @blockcolc/web -- <spec>` |

本地原生命令示例（环境要求：Node 24、JDK 21、Android SDK 35 与 Filament 1.56.0 `matc`；Windows 使用 `.\apps\android\android\gradlew.bat`）：

```bash
./apps/android/android/gradlew -p apps/native-android :presentation-core:test :app:testReleaseUnitTest -PmatcPath=<path-to-matc> --no-daemon
```

> **提示**：执行 `:app:testReleaseUnitTest` 时保持默认关闭诊断开关；仅构建仪器测试包（`:app:assembleP3DebugPair`）时传入 `-PnativeDiagnostics=true`。

## 回归与证据原则

- **根因修复**：从用户复现路径构造反例，直接修复根因并保持原有断言与阈值强度。
- **长任务处理**：让构建或测试自然跑完（或遇错退出），再集中读取退出码与原始报告。
- **全量回归两步法**：明确需要跑全量时，首轮加 `--continue` 一次收集所有失败；全部修完后去掉 `--continue`，以遇错即停模式完整通过。
- **证据复用**：若源码、依赖、配置与生成资产均未改动、仅卡在上传或打包环节，可直接复用已通过的验证记录；输入有变化时重验受影响范围。
- **模拟器 vs 真机分工**：
  - 跑模拟器测试时显式指定 serial，并记录 `ro.kernel.qemu`、AVD 名称与 `animator_duration_scale`。
  - 模拟器足以覆盖绝大多数业务逻辑、Compose 交互与广播/恢复回归；ColorOS 16 流体云外观、OEM 电池策略与真实帧率属于真机专属项，单独标明即可。
  - **Beta 发布与 `services/cloud` 部署均不要求本机连接真机。**
- **视觉审看**：涉及 UI 或渲染时实际打开截图核对；固定导航与弹页覆盖浅/深主题、状态栏安全区，以及减少动态/降低透明度状态。

### 沉浸式工作区的页面测试

交互页面验收可用 `-PnativePageInstrumentation=true :app:assemblePagesDebugPair`。此构筑使用独立包名 `com.blockcolc.preview.pages`、正常产品 Activity 与 Android SDK 的 UiAutomation。测试按场景生成自己的 SQLite 工作区，经过产品的世界生成、绘制和输入路径。与设备交互前，在 `apps/native-android` 运行 `node tools/preview-apk-pair.mjs --pages` 核对目标 APK、测试 APK、仪器入口和源码摘要，再安装 `app/build/outputs/apk/debug/app-debug.apk`、`app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`。

`adb -s SERIAL shell am instrument -w -e suite flow-draft com.blockcolc.preview.pages.test/com.blockcolc.preview.ImmersivePageInstrumentation` 检查便签草稿。其他专注用例使用 `flow-regular`、`flow-habit`、`flow-minimal`、`flow-marathon` 和 `flow-control`。视觉用例使用 `suite visuals`，可传 `-e visualProfile smoke -e visualQuality paper -e orientation portrait` 先检查一个竖屏场景。截图保存在该测试目标的 `files/page-instrumentation/`。只准备同一组数据供冷启动、旋转测量时，使用 `-e suite prepare -e style classic` 或 `-e suite prepare -e style immersive`，随后直接启动产品 Activity。页面 Debug 包用于流程核验，交付性能另在实际优化型 APK 上测量。


## 补充蓝图打包

每次发版前检查[投稿队列](../services/cloud/README.md#蓝图投稿审核)。待审稿保持私有。只有经维护者确认入选、核对授权与署名、通过蓝图验证的作品才随包发布。

补充蓝图源码位于 `packages/voxel/src/local-blueprints/`（由 `.gitignore` 忽略）。CI 干净检出通过 `node apps/native-android/tools/restore-ci-blueprints.mjs` 从 `apps/native-android/ci-assets/local-blueprints.zip` 还原并校验 SHA-256。新增或更新蓝图时运行：

```powershell
npm run package:local-builtins -w @blockcolc/litematic -- <输入目录>
```

同步更新 `docs/assets/local-blueprints-manifest.json`、`docs/assets/local-blueprints.md` 与 `apps/native-android/ci-assets/local-blueprints.zip`。v3.2.0 随包校验 **102 份**蓝图资产，含 26 份基础资产和 76 份目录资产（61 份建筑、15 份每日奖励）。可建造的问号雕塑和提示选图的问号占位各占一份。

## GitHub 原生构建

### 1. `Native Android CI`（日常检查）

触发条件：所有 PR（保持必过检查上报），以及 `main`、`codex/native-beta`、`issue-1-iris-rendering`、`test/**`、`release/**` 的非纯 `.md` 推送与手动 `workflow_dispatch`。

包含 5 个并行作业：
- **Fast quality gate**（`main` 必过）：`npm ci` + `restore-ci-blueprints.mjs` + `npm run test:fast`。
- **Test cloud service**：运行 `npm run test:cloud`（纯文档 PR 自动跳过）。
- **Test native Android**（`main` 必过）：运行 `:domain-core:test`、`:state-store:test`、`:focus-core:test`、`:presentation-core:test`、`:export-core:test`、`:platform-audio:testReleaseUnitTest`、`:platform-weather:testReleaseUnitTest`、`:platform-updates:testReleaseUnitTest`、`:platform-cloud:testReleaseUnitTest`、`:world-filament:testReleaseUnitTest`、`:app:testReleaseUnitTest`（纯文档 PR 直接上报通过）。
- **Test world core**：当 `world-core`、`tools`、`ci-assets`、`packages/{voxel,litematic,resource-pack}`、`local-blueprints`、`.github/` 有改动，或推送 `main` / 手动触发时，并行运行 `:world-core:test`（94 份单测文件）。
- **Build isolated Android APK**：构建并验签隔离预览包 `:app:recordUserPreview`（`com.blockcolc.preview`），上传 Artifact `blockcolc-native-preview`（保留 7 天；纯文档 PR 自动跳过）。

### 2. `Native Android signed candidate`（正式签名候选）

在受保护 **`main`** 分支手动 `workflow_dispatch` 触发，按最小权限拆分为 4 段作业：
1. **plan**：运行 `apps/native-android/tools/plan-native-release.mjs`（Node 24），按仓库变量 `BLOCKCOLC_SIGNED_SOURCE_BRANCHES` 解析白名单分支与 `source_sha`（`codex/native-beta` → `beta`、`issue-1-iris-rendering` → `iris-rendering`），读取 `source_sha` 的 `version.json`，并**按 APK 摘要和真实 AndroidManifest（不靠 release notes）对照受保护台账及 GitHub 所有已发布渠道，校验 `version_code` 严格递增**（高于历史最高已发构建号）。
2. **compile**（`native-release-build`，关闭依赖缓存 `cache_dependencies: 'false'`）：检出 `source_sha`，运行 `npm run test:fast` 与 `npm --prefix services/cloud test`。所有渠道在同一候选 SHA 上跑完整 `:nativeReleaseHostChecks`（包括 world-core、state-store-android、Android lint、JSON ABI），输出无签名 APK 与 `candidate.json`。现实天气使用运行时短期令牌。
3. **sign**（`native-release-signing`）：在 `main` 检出下复核 `unsignedSha256`，执行 16 KiB `zipalign` 与正式证书签名，并由 `check-user-preview-package.mjs` 核验包名、证书指纹、版本（从 `source_sha` 读取 `version.json` 与 `local-blueprints-manifest.json`）、诊断符号已移除、16 KiB 对齐及内嵌云端根 CA（`blockcolc-cloud-ca.pem` **固定对照受保护 `main` 校验**，轮换 CA 需先合入 `main`）。
4. **draft**（唯一持 `contents: write` 权限）：运行 `verify-native-release-draft.mjs`（Node 24），自动生成规范标题（如 `v3.2.0 Beta 14`）与含 `versionCode` 的元数据页脚，上传 APK 后立即回下载逐字节核对 SHA-256；勾选 `publish_test_release` 时公开为 Pre-release。

辅助开关：勾选 `verify_credentials` 可单独核验签名凭据；勾选 `rehearse` 使用 `native-ci-rehearsal` 测试证书演练全流程并在核验后自动清理临时草稿。

> **跳过重复等待**：推送 `codex/native-beta` 会自动触发 `Native Android CI`。直接发 Beta 时，`Native Android signed candidate` 的 `compile` 会在干净无缓存环境独立重跑 `test:fast`、云端单测与全部原生宿主发布门禁，以签名候选工作流结果为准即可，无需先等推送 CI 跑完。

## 新功能速递

分发前复核 [NativeUpdateBrief.kt](../apps/native-android/app/src/main/kotlin/com/blockcolc/preview/updates/NativeUpdateBrief.kt) 的单份 `releaseBrief`。写入**本次实际安装**的版本名、构建号，二者必须同时吻合；没有合格变化就留空（`null`）。这是离线卡片，不能复制发布日志，也不从更新源读取正文。

- 页头固定「新功能速递」和当前版本号。按影响排序 **1–3 条**，每条为「新增／改进／修复」之一、短标题和一句可执行的操作或用户收益。修复项只收影响正常使用的明显问题。
- 中文标题 2–14 字、正文 6–48 字，以句号结束；英文标题 3–44 字符、正文 8–120 字符，以英文句点结束。字数含标点、空格。两种语言共用分类与顺序；标题不可重复，不含换行、链接或格式标记。
- 只写随此包交付且已验收的变化；排除预告、占位、营销、内部账户与个人数据、依赖、构建、提交、测试等工程细节。编辑须逐条确认中英同义、用户可见和验收事实；`:platform-updates:testReleaseUnitTest` 与 `:app:testReleaseUnitTest` 校验结构、常见禁词、二进制匹配与展示回执。
- 首个带速递版本无法从旧包读取上次版本号：旧更新器只留渠道和下载记录。无回执时，仅在 Android 更新时间晚于首装时间且已有工作区时推定为升级；旧包从未完成初始化则按首次使用静默。若回执丢失但工作区保留，系统时间无法区分同版覆盖与真正升级。此后回执绑定本机首装时间，记录版本名和构建号的历史最高值、是否待展示；预览与私人包跳过。验收应覆盖首次安装、跨版升级、同版覆盖、回退、重启，以及首次引导和已有弹窗的避让。

## Beta 发布

面向用户的 v3 预发布统一通过 [GitHub Releases](https://github.com/Dieight/blockcolc/releases) 交付；标签按 `vX.Y.Z-beta.1`、`vX.Y.Z-beta.2` 递增，`versionCode` 跨正式版与全部 Beta 通道严格递增。**GitHub Releases 正文是 Beta 说明的唯一来源**，`docs/releases/` 保持只放正式版 `.md`。

1. 完成受影响的本地验证，确认待公开提交里只含源码与受控资产（不含凭据、签名文件、诊断日志或 APK）。
2. 将提交推送到受保护分支 `codex/native-beta`（Ruleset 放行 `@Dieight` 直推，协作者走 PR 审批）。
3. 在 GitHub Actions 运行 **Native Android signed candidate**（workflow 分支固定选 `main`）：
   - `source_branch`: `codex/native-beta`
   - `expected_source_sha`: 已审查并验收的完整 40 位提交 SHA；分支移动后需重新验收
   - `version_code`: 高于历史所有已发布 APK 的整数（`plan` 自动校验）
   - `beta_number`: 递增的 Beta 序号
   - `beta_target`: 目标正式版本线（如 `3.2.0`，与 `version.json` 一致时可留空）
   - `publish_test_release`: 确认即刻公开预发布时选 `true`
4. 等待工作流通过（自动完成签名、16 KiB 对齐、蓝图清单、CA 指纹、上传与回下载 SHA-256 校验）。
5. 按需用 `gh release edit` 润色面向用户的中文更新要点，**保留**末尾自动生成的 `Source branch ..., commit ..., versionCode ..., APK SHA-256 ...` 元数据行（供读者追溯；构建门禁使用实际 APK，不从说明文字猜测），并确认 `Latest` 标签仍指向当前正式版。

发布前如需人工验收：先生成草稿（`publish_test_release=false`），用草稿内同一 APK 核对真机与 SHA-256；公开之前，从**已审查的 main** 再执行 `GITHUB_REPOSITORY=Dieight/blockcolc node apps/native-android/tools/check-published-apk-code.mjs <versionCode>` 并复核 tag/commit。若期间其他渠道发了相同或更大的号，丢弃旧候选，用更大号重新构建和验收。自动公开路径会在公开前再次执行相同检查。

`tools/published-apk-ledger.json` 只存已复核的公开 APK 的 SHA-256、包名、构建号和 tag。首次遇到新摘要，门禁从 GitHub 下载、对照 API 的文件大小/摘要并用 Android SDK 的 aapt2 读取 manifest；若无法验证，停止发布。删除/替换已公开的 APK 前，先把核实过的旧摘要、包名和构建号留在受保护台账，避免已安装版本丢失历史下限。

如需离线本机签名回退（不走 Actions），参数见 [原生工程 Beta 通道](../apps/native-android/README.md#beta-通道)。

## 正式版发布

1. 将已验证的源码通过 PR 合入 `main`（通过 `Fast quality gate`、`Test native Android` 必过检查及 CODEOWNER 审查）。
2. 同步 `version.json`、`npm run version:sync`、`BLOCKCOLC.md`、`docs/TODO.md`、`docs/versions/README.md` 与 `docs/releases/vX.Y.Z.md`，确认 `npm run version:check` 通过。
3. 在 `main` 上触发 **Native Android signed candidate**（`source_branch` 与 `beta_number` 留空、`version_code` 填高于所有已发 Beta 的整数、`publish_test_release=false`），自动跑完 `:nativeReleaseHostChecks` 并生成已验签的 Release 草稿。
4. 完成升级/回退验收（见下节）并确认发布授权后，补充正式发布说明、公开 Release（设为 `Latest`）并核对公开下载地址摘要。

### 首次正式原生升级与回退

变更数据库结构、备份格式或验证跨版本覆盖安装时，按 [专项测试参考 · 旧版升级与回退](TESTING-REFERENCE.md#旧版升级与回退) 执行同包名同签名隔离演练。已退役的旧 Capacitor 双通道配对发布脚本封存于 Git 标签 `archive/docs-2026-12`（原路径 `docs/archive/v3-retired-tools/`）。

## 原生构筑类型与门禁

- **用户预览**（默认）：`:app:recordUserPreview -PmatcPath=<matc>`，产出 `release/app-release.apk`（`com.blockcolc.preview`、非 debuggable、启用 R8、使用 `src/userPreview`），自动运行 `verifyUserPreviewPackage` 核验 manifest、DEX 类定义（确认诊断入口已剥离）、内嵌 CA 与全部已注册内置蓝图，并写入 `p3-user-preview.json`。
- **诊断 / 仪器构筑**：显式传 `-PnativeDiagnostics=true` 运行 `:app:assembleP3DebugPair`（按需附 `-PworldInputs` / `-PconstructionInputs` / `-PmatcPath`），成对产出主包与 `androidTest` APK 及 `p3-diagnostic-pair.json`。改动 `src/main` 后始终成对重编，保持主包与测试包一致。
- **Benchmark 构筑**：`:app:recordBenchmarkPreview`（Release 优化 + 非 debuggable），用于排除 Debug 开销的性能采样，仅作测试用途。
- **JSON ABI 门禁**：`checkAndroidJsonAbi` 挂在 `:app:preBuild` 之前，先运行自身反例测试，再校验 `domain-core`、`state-store`、`focus-core`、`presentation-core`、`world-core`、`export-core` 六个 JVM 模块的字节码 `org.json` 调用是否均存在于目标 Android SDK。
