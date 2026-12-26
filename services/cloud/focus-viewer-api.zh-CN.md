# 方块钟专注公报已停用

[官网](https://blockcolc.dieight.com/)和[账户中心](https://blockcolc.dieight.com/account)已取代旧公报。原公报的登录、注册、实时状态、逐日统计及事件流接口已下线，返回 HTTP 410 和错误码 `BULLETIN_RETIRED`。收到此响应后请停止重试。

如需读取已授权的好友状态，请在 App 的「账户与云同步 → 第三方接入」为每个软件单独生成令牌，按[第三方接入 API](integrations-api.zh-CN.md)调用 `GET /v1/integrations/friends`。该接口仅返回授权范围内的数据，不提供原公报的逐日统计和事件流。旧公报 Cookie 不能用作接入令牌。
