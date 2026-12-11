# 安全说明 / Security Policy

## 问题报告

如发现安全漏洞（例如签名校验绕过、云端同步鉴权/越权、备份解析或路径遍历风险），请通过 GitHub Security Advisories 私下提交，避免在公开 Issue 中直接披露可利用细节。

## 官方发布身份

- **Android 包名**：`com.blockcolc.app`
- **正式签名证书 SHA-256**：`6405e2ff95a32549699a3081372e8462317bee717c08caabf67678f211ddc6e3`（定义见 `tools/release-config.json`）
- **发布来源**：仅 [GitHub Releases](https://github.com/Dieight/blockcolc/releases)

## 已知边界

- 本应用默认本地离线运行；账户同步、好友状态与现实天气均为用户主动开启的可选能力。
- 原生 Android 新版与候选构建均不使用和风天气服务商凭据。可选天气中转只接受已认证会话、固定精度网格和固定路径；服务端独立配置凭据与每日硬额度。已分发旧包无法追更移除凭据，应由运营方在迁移时轮换旧凭据。
- 账户服务根证书 `apps/native-android/platform-cloud/src/main/assets/blockcolc-cloud-ca.pem` 为公开信任锚点，发布签验阶段固定对照受保护 `main` 分支校验；对应私钥不进入本仓库。
