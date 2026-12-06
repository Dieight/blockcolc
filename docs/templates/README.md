# 版本文档模板

长期规则直接在所属规范文件更新。日常开发与 Beta 预发布以 Git 提交和 GitHub Releases 为准，**无需**为每个 Beta 复制模板；仅在正式版立项、交付或需要书面调研时按需选用：

| 时机 | 模板 | 生成位置 | 用途 |
| --- | --- | --- | --- |
| 正式版范围较复杂时（可选） | [开发记录](version-development.md) | `docs/versions/<版本>-development.md` | 目标、需求、当前进展与待决定项 |
| 正式版交付归档（可选） | [交付工作包](version-work-packet.md) | `docs/versions/V<versionCode>.md` | 提交、CI 运行、APK 摘要与升级验收 |
| 正式版发布 | [发布说明](release-notes.md) | `docs/releases/v<版本>.md` | 面向用户的可见变化、已知问题与下载身份 |
| 方案比较 / 性能排查 | [调研记录](research-note.md) | `docs/research/<版本>-<主题>.md` | 来源、取舍、实测数据与结论 |

使用时替换尖括号占位符并删掉不需要的小节，不保留空白模板文件。缺失的测试或确认如实写“未执行 / 待确认”。创建文档本身不递增 `versionCode`。
