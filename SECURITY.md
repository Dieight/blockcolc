# 安全说明 / Security Policy

## 问题报告

如发现安全漏洞（例如签名校验绕过、云端同步鉴权/越权、备份解析或路径遍历风险），请通过 GitHub Security Advisories 私下提交，避免在公开 Issue 中直接披露可利用细节。

## 官方发布身份

- **Android 包名**：`com.blockcolc.app`
- **正式签名证书 SHA-256**：`6405e2ff95a32549699a3081372e8462317bee717c08caabf67678f211ddc6e3`（定义见 `tools/release-config.json`）
- **发布来源**：仅 [GitHub Releases](https://github.com/Dieight/blockcolc/releases)

## 已知边界

- 本应用默认本地离线运行；账户同步、好友状态与现实天气均为用户主动开启的可选能力。
- 现实天气（和风天气）凭据仅在正式 Android 候选构建时通过受控环境注入，不包含在公开源码中；但客户端内置凭据理论上仍可能被逆向提取。
- 账户服务根证书 `apps/native-android/platform-cloud/src/main/assets/blockcolc-cloud-ca.pem` 为公开信任锚点，发布签验阶段固定对照受保护 `main` 分支校验；对应私钥不进入本仓库。
