# blockcolc v<版本> / <versionCode> 交付记录

- **发布提交**：`<commit SHA>`（分支：`main`）
- **状态**：`<待验证 / 待体验 / 已发布>`
- **GitHub Actions 运行**：`<Native Android signed candidate Run URL>`
- **GitHub Release**：`<Release URL>`
- **APK 资产**：`Blockcolc-v<版本>.apk`
- **APK SHA-256**：`<64 位十六进制摘要>`
- **包身份**：`com.blockcolc.app` · `accountBased=true` · `privateRelay=false` · 16 KiB 对齐已校验

## 验证摘要

| 范围 | 结果 | 证据 / 说明 |
| --- | --- | --- |
| `npm run test:fast` | 未执行 | <CI 或本地记录> |
| `npm run test:cloud` | 未执行 | <CI 或本地记录> |
| `:nativeReleaseHostChecks` | 未执行 | <13 模块单测 + lintRelease + checkAndroidJsonAbi> |
| 模拟器 / 真机专项 | 未执行 | <设备、用例与截图位置> |
| 覆盖升级 / 备份恢复 | 未执行 | <基线版本与结果> |

## 已知限制与延期项

- <如实记录未覆盖项与延期事项>
