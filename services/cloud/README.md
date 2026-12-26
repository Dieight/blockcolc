# blockcolc 账户服务

Node 24 LTS，使用内置 HTTPS、密码派生和 SQLite。领域验证直接构建自本仓库的 TS 领域模块。Android 的同步适配器位于 `apps/native-android/platform-cloud`；页面与计时业务仍通过现有原生写入队列保存。

## 本地验证

在本目录运行 `python -m unittest discover -s test -p test_deploy_artifacts.py` 可离线检查部署文件权限（需要 Python 和 `cryptography`）。测试只使用临时目录，不连接服务器。部署脚本会在写入前收紧专用目录及已有密钥、归档和日志的访问权限：POSIX 使用目录 `0700` 和文件 `0600`，Windows 使用仅当前账户可访问的 ACL。此操作不会撤销已复制到其他位置的数据。

在本目录执行 `npm test`。测试使用临时目录、合成账号和模拟公开来源，退出后清理。HTTP 工厂仅供回环测试；生产入口要求明确的数据目录、TLS 证书和密钥。

**生产部署**　生产环境同时提供官网和账户中心。下方通用部署工具适用于独立 API 或旧版 viewer 环境，检测到在用的官网制品时会在打包前停止。更新生产环境时保留完整官网制品及现有服务配置，候选和回滚目标都必须支持本地 API 端口和当前数据库格式。切换前后分别检查官网首页、账户、版本页、API 域名及旧客户端的 8443 入口。

`node tools/build.mjs` 生成可重建的 `build/domain.mjs`。`python tools/deploy.py --reuse-tls` 更新现有独立 systemd 服务，沿用带 IP SAN 的 HTTPS 证书。续签服务端证书时需要原账户服务 CA 与私钥。Android 使用仓库中的公开 CA 证书 `blockcolc-cloud-ca.pem`，出包时核对其已正确封装。私钥和部署包保存在忽略目录中。

公网域名入口通过 `https://api.dieight.com`（由本机反向代理终结 Let's Encrypt TLS 并转发到仅监听 `127.0.0.1` 的 `BLOCKCOLC_CLOUD_LOCAL_PORT`，同时注入 `X-Blockcolc-Client-IP` 以保持按真实来源 IP 限流）对外提供服务；原有 `8443` 端口及带 IP SAN 的自签证书继续保留以兼容已安装的旧版客户端。服务器安全组需允许相应端口；服务内部 HTTPS 成功不能代替公网可达性。`tools/test-proxy.py` 是只监听电脑回环地址的实验桥，需要独立 SSH 转发；不随 App 打包，也不跳过 TLS 校验。

## 数据与恢复

- `/var/lib/blockcolc-cloud`：按账号隔离的 SQLite 与蓝图内容块。服务身份独占写入；登录令牌只存哈希。
- 建筑包和专注包各自有版本及 SHA-256。前台客户端每 10 秒读取 `GET /v1/sync/head`，包头变化时按版本拉增量。索引保留 512 个包版本的变更，过旧的客户端拉取对应包的快照。
- 仅改偏好时，若领域记录和计划与已验证内容完全一致，服务检查每个引用文件仍然存在、可读且文件标记未变，不再读取整库蓝图正文。偏好格式、条目和展开后的字节上限照常校验。校验记录只含摘要与文件元数据，限量保存在内存中，最多复用一小时。冷启动、内容或文件标记改变、备份、恢复和下载仍读取并核对实际蓝图内容。
- 专注状态、历史、日累计和相关奖励在同一事务提交。执行设备空缺时先提交成功的设备取得执行权，观看设备仍需主动接管。并发冲突采用已提交的状态，本机回滚点保留未合入的修改。
- 服务端持久保存专注状态。开始、续轮、休息和结束改变记录时立即提交，未确认的设备变化通过系统后台任务重试。实时展示在当前阶段结束 90 秒后转为等待同步，已保存的专注记录和执行权仍按实际提交更新。第三方报告沿用其公开接口的时限。
- 每日根和实时工作区分开。每日根先校验再事务换入，内容块去重，稳定时只留一份；主动恢复更换工作区代次，不恢复本机提醒或自动继续许可。
- 导入蓝图可同步；材质包和音频原件、登录凭据、天气配置、位置及派生缓存不上传。缺失素材的本机回退不改变共享选择。
- 好友需邀请确认。状态、任务名、起止时间及每日时长分别授权，服务端只返回获准投影。

Android 的上传队列与本地保存分开。包头读取有 8 秒期限，失败保留本地内容，并于前台每 10 秒重试。连续三次失败时，主页红色同步横幅覆盖导航区，重新同步操作显示下次自动重试的秒数。同步成功或选择忽略后恢复导航。

升级前用 SQLite 在线备份接口制作独立快照。新服务首次启动在事务内把旧 `entries` 导入 `sync_entries`。仍使用 `/v1/workspace` 的客户端和分包客户端共用同一份记录。无法识别第三方专注记录的版本仍需升级才能同步包含这些记录的账户。Android 升级后的首次同步从原有基线补发本地变化，校验分包摘要，增量对不上时重新获取快照。

旧表只用作迁移来源。切换后如需回退服务，先保存当前数据库和内容块，由当前数据库导出最新记录再移回旧格式。切换前的快照用于灾难恢复，恢复到该快照会丢失切换后的写入。

部署的自动回退会读取 SQLite 中已提交的迁移版本，对照目标制品的 `src/workspace-formats.json`。初检不支持时保持当前版本不动；支持时停止服务、再检一次，确认后才切换。如果停写后二检失败，会尝试重新启动当前版本。未附声明的旧制品只按未迁移（版本 0）处理，即使某个早期 Beta 实际能读新表。不要手工改库、补声明或只切换服务软链接来绕过检查。如果当前版本不能启动，先保全当前数据库及内容块，在副本上验证兼容的修复版或上述旧格式导出，并核对最新记录，再恢复服务。

空间音效偏好（即使设为关闭）、聚落规划或施工留言出现在当前存档或每日恢复块时，目标必须声明 `settlementExtensions: 1`。时长结算表有记录时，目标还须单独声明 `durationConstruction: 1`；空表不会阻止回退。部分早期 Beta 即使已有只读接口，也因没有显式声明而保守拒绝，此时请使用带声明并经过验证的兼容制品。

账户服务以独立系统账号运行。数据库、WAL 和 SHM 使用 0600，并设置 `UMask=0077` 与 `LimitCORE=0`。数据库快照应由 SQLite 在线备份接口生成，校验完整性后再与按摘要核对过的蓝图内容块一起归档。数据库恢复及 CA 私钥管理是独立操作。

云服务条款与隐私说明按[简体中文](policy/zh-CN.md)和[英语](policy/en.md)维护。Android 从账户页打开，官网提供 `/legal` 与 `/legal/en`。同一份说明随应用和服务构建。

## 蓝图投稿审核

应用只提供本人投稿、查看回执和撤回。待审图纸没有公开下载地址。以服务账户在服务器上操作，导出路径使用仅维护者可访问的目录。

```sh
cd /opt/blockcolc-cloud/current
export BLOCKCOLC_CLOUD_DATA=/var/lib/blockcolc-cloud
review_submission() { /opt/blockcolc-node/bin/node src/review-blueprints.mjs "$@"; }
review_submission list
review_submission export "$ID" "$PRIVATE_DIR/$ID.json"
```

每次发版前，核对图纸、来源、授权、署名及方块数量。导出的 JSON 已去掉告示牌文字、原始坐标和文件标识。用原生蓝图校验器检查后，为选中的作品登记稳定 ID、中英文名称、署名和来源，更新[随包清单与归档](../../docs/TESTING.md#补充蓝图打包)。不要把回执、账号或待审原件提交到 Git。

确定随版收录时运行 `review_submission select "$ID" "$TAG"`，例如将 `TAG` 设为 `v3.3.0-beta.2`。命令只登记回执，不会自行改包、推送或发布。未采用时运行 `review_submission reject "$ID"`。撤回、拒绝和待审满 90 天均会清除稿件，相关回执再保留 30 天。

## 专注公报（已停用）

官网已改为[产品介绍](https://blockcolc.dieight.com/)和[账户中心](https://blockcolc.dieight.com/account)。原公报登录和读取接口返回 HTTP 410。请参阅[停用与迁移说明](focus-viewer-api.zh-CN.md)。

## 第三方双向接入

账户页签发独立令牌。具备相应权限的软件可上报和结算本人的专注，也可读取好友授权披露的数据。官网仅转发这两条集成接口。详见[第三方接入 API](integrations-api.zh-CN.md)。

## 无法追溯起止时刻的外部投入

`GET /v1/duration-construction` 仅接受本人的设备会话，不接收查询参数或请求体。返回经摘要校验的时长、可信度分项、结算规则、蓝图编号和校验值，不暴露来源逐条记录。服务没有客户端写账接口。登录或手动同步即使没有普通工作区增量也会刷新，本次附加展示无需给旧同步协议增加键。

独立账本与当前账户及工作区 epoch 绑定，保留每批结算规则与余量。它不在普通工作区导出或滚动快照内。整库替换或恢复产生新 epoch 时，旧账本保持隔离并停止展示；须由维护者对照本人、来源、已入账的精确记录与新工作区，另行确认后重建投影，不能自动重放旧记录。迁移和灾备请保留含独立账本的完整服务数据库备份。

## Mutsumi Focus 只读来源

`external-focus.mjs` 只访问 `https://platform.arcol.site` 的访客入口和公开看板。使用独立、仅在内存保留的 Cookie；不需要上报 key，不调用专注、打卡或计划的写接口。配置里的 `username` 可指定要读取的账户，首次接入时应固定该值，避免以后站点所有者变化时读错人。相同来源 ID 不允许改绑另一外部账户。

服务每 30 秒读取一次，失败后等待 60 秒；实时投影最长保留 90 秒有效期。失败立即停止展示旧数据，保留最后一次成功回执供诊断。只保存当前专注、暂停状态、事项名称、真实开始时间和最多 366 天的日时长；对方没有提供确定结束时刻时留空。不保存整个看板，不把成绩、打卡、私有计划或外部会话写入本项目的任务和专注历史。

每个来源分配一个不能登录的只读账号，账号和好友码持久化。用户启用好友后主动添加其好友码即可查看，不需要模拟对方确认，也不会向对方披露本机内容。普通用户之间仍需邀请确认及独立的分享授权。移除来源配置后停止展示，保留已有好友关系；不自动给所有用户添加这个好友。

用 `node tools/probe-external.mjs <配置文件>` 在隔离数据库中核对真实接口，只输出状态和数量。配置格式见 `external-focus.example.json`。通过后执行 `python tools/configure-external.py --configuration <私有配置路径> --apply`：先校验，备份数据库和旧配置，再更新独立配置并重启本服务。生产服务从 `/etc/blockcolc-cloud/external-focus.json` 读取，访客 Cookie 不写入配置或日志。


## Optional QWeather short-lived credential issuer

Weather has no server proxy. A signed-in Android user can obtain a five-minute EdDSA JWT from `POST /v1/weather/token` (no location, request body or parameters). A device must opt in separately. It sends the grid coordinate and provider JWT directly to its specific HTTPS API host, not to this service. The service stores only issuance budget counters, not tokens or weather traffic.

To enable, provision a **dedicated QWeather JWT credential** in your service secret store: follow the [QWeather Ed25519 registration and authentication guide](https://dev.qweather.com/docs/configuration/authentication/) and upload only the public key to QWeather. Configure:
- `BLOCKCOLC_QWEATHER_HOST`: lower-case developer API host under `.qweatherapi.com`, no scheme, port or path.
- `BLOCKCOLC_QWEATHER_KID`, `BLOCKCOLC_QWEATHER_DEVELOPER_ID`, `BLOCKCOLC_QWEATHER_PROJECT_ID`: credential, developer and project IDs.
- `BLOCKCOLC_QWEATHER_PRIVATE_KEY_FILE`: an **absolute pathname** to a protected Ed25519 PKCS#8 private PEM, readable by the service only (e.g. Unix 0400). Never place it in Actions, build output, the app, a repo checkout, logs or ordinary backups.
- `BLOCKCOLC_QWEATHER_TOKEN_DAILY_LIMIT`: total persisted UTC-day token issuance allowance (1–10000).
- `BLOCKCOLC_QWEATHER_ACCOUNT_DAILY_LIMIT`: per-account UTC-day issuance allowance (1–200, default 96).

Keep provider credentials restricted to the two weather APIs and the intended Android release identity where possible ([QWeather security guide](https://dev.qweather.com/docs/best-practices/security-guidelines/)). Set provider-side request quotas, cost caps and alerts: the authenticated signer limits **issuance**, not the number of times an unexpired bearer can be used at QWeather; sign-out only clears the app's cache and does not revoke a token already issued. Separate release and test credentials. Never reuse the old APK-embedded credential; revocation would affect existing APKs, independently of this upgrade. Keep backend clocks synchronized. Do not log request headers or token responses.

Unset all new configuration to keep the issuer disabled; partially/incorrectly configured services still start with the signer disabled. Operator-driven staging verification is required for live provider entitlement. See [reproducible simulated tests](../../docs/assets/weather-jwt-verification.md); running those tests or building the app neither configures nor deploys a service.
