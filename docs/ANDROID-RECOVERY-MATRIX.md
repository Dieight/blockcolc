# Android 恢复与实时活动验证矩阵

> 适用版本：v3.0.0+ 原生 Android 客户端（Kotlin + Jetpack Compose + SQLite）；历史 v2.x Capacitor 恢复排查见 [`docs/research/2.5.6-background-recovery.md`](research/2.5.6-background-recovery.md)。
> 真相来源：SQLite 持久化的绝对 `endsAt` 与会话/计划记录；通知与流体云只是系统呈现，不是计时真相。

本矩阵把自动化单测、ADB 可观察证据和真机（如 OnePlus / ColorOS 16）人工视觉确认分开。自动化通过不等于 OEM 流体云视觉通过；系统强制停止后通知被移除也不得记为应用缺陷或伪造成成功。

## 自动门禁

| 边界 | 自动检查 | 通过条件 |
| --- | --- | --- |
| 计划调度与到点恢复 | `:focus-core:test`、`:domain-core:test`、`:state-store:test` | 前台 UI 不运行时仍按持久化 `endsAt` 结算或进入待汇报状态；同轮不重复归属 |
| 通知与流体云投影 | `:app:testReleaseUnitTest` | 同计划跨阶段及进入加时沿用稳定 tag 原地更新；分段进度按实际专注/休息时长比例生成（休息为 0 时不插休息段）；单轮去冗余标题与副标题 |
| 闹钟早醒重排 | `:focus-core:test`、`:app:testReleaseUnitTest` | 系统精确闹钟早于目标 `endsAt` 唤醒时自动重排，不静默丢弃 |
| 权限与降级守卫 | `:app:testReleaseUnitTest` | 实时通知/promotion 拒绝或系统不支持 `ProgressStyle` 时降级为普通持续通知，业务行为一致 |
| 注意力 / 专注完整性 | `:focus-core:test`、`:app:testReleaseUnitTest` | 锁屏不计离开；前后台往返不重复计次，不覆盖原始离开时间戳 |

## 真机验证矩阵（含 ColorOS 16 流体云）

每行记录 APK SHA-256、设备序列号、Android / OEM 版本、开始/结束绝对时间、通知 tag/ID、应用进程 PID（若存在）与结果。视觉项必须由人工审看真机画面确认。

| 场景 | 操作 | 业务预期 | 系统呈现预期 | 证据 |
| --- | --- | --- | --- | --- |
| 专注 / 休息实时活动 | 开始多轮计划并经过休息（分别测试休息 > 0 与休息 = 0） | 阶段与 `endsAt` 正确 | Android 16 / ColorOS 16 展示 `Notification.ProgressStyle` 分段条、像素房屋/时钟追踪图标与紧凑胶囊；休息 = 0 时无多余休息段缝 | 截图 + `dumpsys notification` |
| 后台进入加时专注 | 开启自动续专注，计划在后台自然到时 | 自动进入加时并累计实际时长 | 不必重开应用，流体云与通知自动原地更新为「加时中」 | 录屏/截图 + `dumpsys notification` |
| Home 后台与锁屏 | 专注/休息中切后台或锁屏再返回 | 剩余时间连续，不增删轮次 | 稳定 tag 原地保留，不闪烁或产生重复通知 | 截图 + `dumpsys notification` |
| 息屏显示 | 专注与休息中息屏 | `endsAt` 不变 | 通知保持公开可见状态（OEM 息屏固定模板可能忽略 chronometer，如实记录） | 实拍 + `dumpsys notification` |
| 通知栏停留 / Home 往返 | 开启专注完整性，下拉通知栏或按 Home 超过阈值 | 按规则计一次有效离开 | 通知保持连续，不取消重发 | UI 计数 + `dumpsys` |
| 最近任务划走 | 专注/休息时划走任务卡片 | 重开后按 SQLite `endsAt` 恢复或结算 | 若 OEM 视为强行停止，系统可移除通知；不得承诺常驻 | 录屏 + 进程证据 |
| 进程回收恢复 | 后台进程被系统回收后重开应用 | 状态从 SQLite 原子恢复，世界渐进加载不打断计时 | 活动通知按当前阶段重建或复用，无重复 | `logcat` + UI |
| 主题、玻璃与弹页安全区 | 浅/深主题切换、降低透明度、打开切换任务/调整弹页 | 状态与草稿保留，不闪白屏 | 弹页边缘覆盖状态栏与导航栏，状态栏图标明暗反转正确 | 视口截图 |
| 电源策略对照 | 同机对比默认电池策略与用户手动放宽后台 | 计时仍依绝对时间，不重复入账 | ColorOS 电源入口指向本应用详情；不把电池豁免当作保活保证 | 退出原因 + 厂商版本 |
| 通知快捷操作 | 点击通知主体、「开始下一轮」或「跳过休息」 | 进入对应阶段或打开计时页 | 通知原地更新或清理，不残留过期提醒 | UI + `dumpsys notification` |
| 权限拒绝 / 实时通知关闭 | 关闭通知权限或系统流体云权限 | 业务与计时完全一致 | 降级为普通持续通知或静默受限提示 | 设置截图 + UI |

## ADB 取证命令

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb -s <serial> shell dumpsys notification --noredact | Select-String 'com\.blockcolc\.app|ProgressStyle|chronometer|isPromotedOngoing'
& $adb -s <serial> shell dumpsys alarm | Select-String 'com\.blockcolc\.app'
& $adb -s <serial> shell dumpsys activity processes com.blockcolc.app
```

- 禁止使用 `pm clear` 或卸载应用模拟进程回收；这会清除真实用户数据，验证的是全新安装而非恢复。
- 浏览器测试、编译与 lint 均不能替代上述真机通知与 OEM 恢复检查。旧 Capacitor 时代的 `tools/Measure-AndroidStartup.ps1` 已归档至 [`docs/archive/v3-retired-tools/`](archive/v3-retired-tools/README.md)；原生启动/帧率测量使用 `:app:recordBenchmarkPreview`（见 [TESTING-REFERENCE](TESTING-REFERENCE.md)）。
