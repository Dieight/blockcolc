# 补充蓝图来源

蓝图包括用户提供的作品和方块钟原创套系。文件名作为展示名称。用户提供的作品沿用已有作者说明，`byMC烤河马` 标注保留在名称和说明中。原创套系分别是潮汐港、霜岭山站、赤岩绿洲、林间工艺村与微缩瓶景，方块结构与内饰均为本地建模（其中「微缩瓶景·浮鸭倒影」构图灵感参考小红书 `27460261614` 的瓶中浮鸭倒影作品，纯方块结构为本地重新建模）。

## 当前封装

归档打包的蓝图共 76 张，其中 61 张建筑和 15 张每日奖励。「村史第一卷」把林边工坊、河岸木屋和村庄礼拜堂与新建的村口驿站、桥头杂货铺、石墩粮仓收为一册。当前新任务默认使用「微缩瓶景·樱落庭灯」。潮汐港含 12 座建筑，霜岭山站、赤岩绿洲、林间工艺村各含 5 座建筑和 3 件每日奖励，微缩瓶景含 6 件面向单体展示的正面盒景蓝图（默认正面平视 `3°` 俯角、仍可 360° 自由旋转），哈基米原创套系含「哈基米的猫爪小馆」「暮云星廊」「青瓦竹院」各 3 座建筑（共 9 座，均为本地体素建模）。新增奖励底面最大 3×5 格。v2.3.0 新增的 12 张见下表；v2.4.0 修正负尺寸选区的坐标解释，重新转换仪式剑和昔涟 Q 版手办。此前清理了 7 张普通补充蓝图的选区残留；后续同步清理了「Dieight的圣诞树」底部误框入的草土、砖墙、樱花围边、告示牌与花簇并使树干、树下摆设及篝火／灯笼贴地对齐（`11×19×11`，541 格）。稳定 ID、分类和名称保留。完整文件与派生摘要见 [资源清单](local-blueprints-manifest.json)，运行时名称、分类和描述由 [目录元数据](../../packages/voxel/src/local-blueprint-sources.ts)统一维护。

坐标依据 [Litematica 的容器写入实现](https://github.com/maruohon/litematica/blob/ornithe/1.12.2/src/main/java/litematica/scheduler/task/LocalCreateSchematicTask.java)：选区可以反向选择，方块与方块实体始终相对最小角保存。用户提供的“月湾画廊”仅用于本地回归，不加入内置目录。

| 新增名称 | 分类 | 稳定 ID |
| --- | --- | --- |
| Dieight的圣诞树 | 普通补充蓝图 | `builtin-local-dieight-christmas-tree` |
| Dieight的挂机池 | 每日奖励 | `builtin-local-dieight-afk-pool` |
| Dieight的昔涟Q版手办_byMC烤河马 | 普通补充蓝图 | `builtin-local-dieight-xilian-figurine` |
| GYPpro的挂机点 | 每日奖励 | `builtin-local-gyp-afk-spot` |
| GYPpro的昔涟-仪式剑 | 普通补充蓝图 | `builtin-local-gyp-ritual-sword` |
| GYPpro的樱花仓库熔炉 | 普通补充蓝图 | `builtin-local-gyp-cherry-storage-furnace` |
| GYPpro的樱花树 | 普通补充蓝图 | `builtin-local-gyp-cherry-tree` |
| Togawa15akiko的刷铁机 | 普通补充蓝图 | `builtin-local-togawa-iron-farm` |
| Togawa15akiko的豪宅 | 普通补充蓝图 | `builtin-local-togawa-mansion` |
| m0m0kA_QWQ的神秘小房子 | 普通补充蓝图 | `builtin-local-momo-mysterious-house` |
| zdrcgubjo4的小喷泉 | 普通补充蓝图 | `builtin-local-zdrcgubjo4-small-fountain` |
| zdrcgubjo4的铁傀儡 | 每日奖励 | `builtin-local-zdrcgubjo4-iron-golem` |

## 原件与再转换

当前维护快照位于 `artifacts/blueprints/supplemental-sources-20261205-bottles/`（沿用 `20261129-collections` 的 58 份原件并新增 6 份微缩瓶景），包含 64 份封装源图纸及原创建模脚本 `build_tidal_harbor.py`、`build_blueprint_collections.py` 与 `build_bottle_dioramas.py`。原始导出保存在主工作树的 `artifacts/v2.3.0/build-inputs/local-builtins-01/`。App 构建读取 `packages/voxel/src/local-blueprints/` 中的 JSON。 GitHub 构建从 [素材包](../../apps/native-android/ci-assets/local-blueprints.zip) 恢复这 73 份 JSON，并核对清单里的摘要。

新增时先登记元数据，再从仓库根目录运行转换命令。

```powershell
npm run package:local-builtins -w @blockcolc/litematic -- <快照目录>
```

转换器在任何文件、ID、分类或尺寸检查失败时不写资产；成功报告包含原件与 JSON 摘要。按报告更新资源清单，核对旧资产摘要，并检查新增目录、预览和奖励注册。原件与 JSON 留在本机资产目录，两种构筑使用同一份输入；不把 MC 客户端 JAR 作为 App 内置素材。

## 保留范围

这是建筑外观，不运行挂机或刷铁装置的游戏逻辑。方块名称、状态及支持的告示牌/方块实体数据随规范化蓝图保留；其他实体与计划刻沿用导入器现有处理方式，详情留在转换报告，原始 NBT 文件不修改。

新版告示牌兼容直接 NBT 文本，旧版继续按 JSON 读取，二者以文件的数据版本区分。对文字长度、嵌套与节点数量的限制仍生效，动态文本不转换成可执行内容。格式依据 [25w02a 官方说明](https://www.minecraft.net/en-us/article/minecraft-snapshot-25w02a)及其[游戏生成元数据](https://raw.githubusercontent.com/misode/mcmeta/25w02a-summary/version.json)。
