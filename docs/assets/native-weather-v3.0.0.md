# 原生天气协议与数据来源

原生客户端的天气平台实现位于 `apps/native-android/platform-weather`（历史迁移验收见 `archive/docs-2026-12:docs/versions/3.0.0-p3.md`），本文记录来源和转换边界。

## 代码复用

| 输入 | 原生采用 |
| --- | --- |
| `apps/android/android/app/src/main/java/com/blockcolc/app/WeatherPlugin.java` | 复用响应／错误解码、Gzip 双重限额、主机和坐标校验、缓存编码及签名指纹格式；不带入定位桥或 Capacitor |
| 同目录 `QWeatherAstronomy.java` | 复用日历解码、极地空事件、时区／夏令时和缓存覆盖规则 |
| 上述两类对应的现行 Java 测试 | 原断言继续检查生成后的同一算法 |
| `apps/web/src/qweather-visual.ts` | `WeatherAppearance` 采用同样的天气码、雨雪优先级、毫米／英寸换算和显式雷雨判断；世界继续负责非线性视觉放大 |

`tools/prepare-native-weather.mjs` 校验提取边界，将 Java 桥对象换成标准 `JSONObject`／`JSONArray`，补充相应受检异常声明。生成物位于该模块的 `build/generated`；`native-weather-source.json` 只记录两份代码、两份测试和生成器的摘要，不读取或记录凭据。运行时不执行 TypeScript 或 JavaScript。原文件保留，共享源的最终目录整理随旧宿主迁移处理。

## 接口与身份

原生 APK 不包含和风签名私钥或共享 API key；手机也不会向方块时钟云发位置或天气查询。用户须先登录，并在本机设置中单独允许和风接收粗略位置。此前授权（包括旧直连或代理的同意）不会迁移为新授权；关闭同步撤销本机授权，清除位置缓存和内存令牌。

客户端用现有云 TLS 与会话发不带参数、无请求体的 `POST /v1/weather/token`，获取和风专用 Host 和短期令牌。响应不缓存到磁盘。发行量限制由云端的账号、IP 和全局限速，以及账号和全局持久日额度约束。按照[和风身份认证文档](https://dev.qweather.com/docs/configuration/authentication/)，后台使用 Ed25519，令牌有效期 5 分钟（含 30 秒时钟余量）；令牌不含方块时钟用户信息。短期令牌过期前按需刷新；云端没有天气代理或坐标路由。超过额度、未配置或旧服务返回明确的本地天气状态。

有可用令牌和 Android 位置授权时，手机仅把 0.1° 精度的网格位置直接发给专用和风 HTTPS 域名。只使用固定的实时和 7 天日历路径，不跟随跳转，不向和风发方块时钟登录凭据。Android 包名和签名证书指纹支持[和风的 Android 应用限制](https://dev.qweather.com/docs/best-practices/security-guidelines/#android-apps)。天气链路失败时仍显示本地天气。和风根据凭据设置和独立使用额度决定数据可用性；云端的令牌限额不等同于和风 API 请求限额。

## 位置与数据展示

定位最长等待 15 秒；当前授权仍有效时，无法获取新位置才使用本机缓存。缓存位于 `no_backup/qweather-last-location-v1`，最多 64 字节，关闭同步时清除。坐标和天文日历不进入领域备份。天气请求和天文请求彼此独立，天气失败仍可按已授权坐标计算日月。

天气与日历的归因在设置中合并去重。HTTPS 归因显示为可点链接，普通声明显示为文字；不把不支持的 URL 协议变成链接。界面只显示来源、同步状态和安全失败原因，不显示 API Host、密钥或坐标。

网络、定位及系统选择器等实际设备行为，以对应设备报告为准；协议和调度单元检查不代替服务成功、授权流程或画面验收。
