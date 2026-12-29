# Blockcolc UI 视觉资产

## 应用图标

现行批准母版是 `apps/native-android/icon-source/blockcolc-pixel-tomato-approved-20261003.png`，已于 2026-10-03 批准：红色方块果皮包住浅色钟面，表盘凹入一层，绿色叶柄保留番茄语义。[本版生成与批准记录](icon-v2.4.0.md)。v2.7.0 按用户要求将通知图标改为阶梯像素轮廓，保留单色镂空番茄与凹入钟面语义，供系统通知着色；启动图标不变。旧通知图标摘要保留在版本历史中，新摘要在资产清单中登记。

Android 各密度启动图标 PNG，以及 PWA 192/512 图标，都由同一母版和 `tools/build-adaptive-icon-source.py` 生成。现行资源引用链由 `ui-assets-manifest.json` 检查，包括 PWA HTML/manifest、原生 Android manifest 和自适应启动图标 XML。manifest 中旧尺寸和摘要已按当前 tracked 文件更新，全部为完整 SHA-256。

重复生成命令（需要既有 Python Pillow 与 NumPy 环境）：

```powershell
py -3 tools/build-adaptive-icon-source.py `
  apps/native-android/icon-source/blockcolc-pixel-tomato-approved-20261003.png `
  "$env:TEMP\blockcolc-icon-preview" `
  --android-res "$env:TEMP\blockcolc-icon-preview\android-res" `
  --web-icons "$env:TEMP\blockcolc-icon-preview\web-icons"
```

该命令将预览与派生资源写入临时目录，不会覆盖仓库中的启动图标。资产 manifest 的命令会再次运行同一生成器并将输出与仓库资源逐字节比较：

```powershell
node tools/check-ui-assets.mjs --check
node tools/check-ui-assets.mjs --write
```

`--write` 只刷新已登记资产的字节数与摘要；它不会改动批准母版的固定批准摘要，也不会把未批准源、草案或来源未核实的文件标为已批准。派生输出若与母版生成结果不一致，`--write` 会失败。`--check` 校验完整摘要、文件存在性、重复/越界路径、源批准摘要、派生关系、实际生成字节和消费者引用。工具验证使用临时目录，退出时清理临时输出。

## 资产状态

- `blockcolc-pixel-tomato-approved-20261003.png`：当前批准母版。
- `blockcolc-pixel-cutaway-tomato-20261003.png`：定方向时的草案，左侧果皮和表盘深度尚未修正，不进入生成链。
- `blockcolc-four-periods-approved-20260913.png`：上版批准母版，保留原件和原批准摘要，不再用于现行派生资源。
- `blockcolc-icon-source.png`：较早的历史源；目前未证明与现行派生产物有关，不是批准母版。
- `blockcolc-four-periods-no-clock-draft.png`：未批准草案，不进入生成链。
- `ic_stat_tomato_outline.xml`：按原单色镂空番茄钟的椭圆果皮、叶柄与表盘位置做阶梯像素化，不重新设计轮廓，有原生通知代码引用。
- `ic_stat_blockcolc.xml`：当前全仓代码未发现引用；已随旧宿主归档，不再进入现行资产清单。
- `ic_ambient_play/pause/stop.xml`：本项目绘制的播放、暂停和停止像素矢量，用于同一条白噪音媒体通知，不替换品牌图标。
- 启动页改为 `res/drawable/splash.xml` 引用批准的前景图标，按系统浅深模式设置背景，Android 12+ 使用同一前景图标。旧 Capacitor 横竖屏／密度 PNG 及占位矢量已归档，manifest 的退役列表阻止重新入包；见[启动页修复](icon-v2.4.0.md#v290-启动页资源修复)。
- 自适应图标 XML/背景色资源：引用与摘要已登记；它们是静态 Android 资源，不是 Python 生成器输出。

导航和常用建造操作使用 `apps/web/src/ui/PixelIcon.tsx` 的共用 12 格 SVG 字形，沿用 demo 的像素方向。品牌另用 16 格彩色字形，红色果皮包住凹入的浅色表盘，与批准的启动图标方向一致，SVG 外围透明、不嵌入带底色的 PNG；不改原生桌面图标。刷新统一为双向像素箭头，通用忙碌指示是三枚像素圆的共享 SVG mask。它们不依赖外部素材或 Canvas 重绘。导入、警告等功能图标保留 `lucide-react`。世界材质为程序生成；用户导入资源包与用户蓝图按产品文档的来源和许可边界处理。

v2.5.6 字体试版使用可离线分发的缝合像素字体，来源、原件摘要和 OFL-1.1 许可见[字体记录](pixel-font-v2.5.6.md)。字体与完整许可随包提供，未覆盖字形回退到系统字体。

v3.0.0 独立原生预览复用这些字形、品牌和词条；Android 字体容器转换、矢量生成及许可副本见[原生资源记录](native-ui-v3.0.0.md)，不另立一套视觉基线。

节日挂件由 `HolidayEmblem.tsx` 的整数 SVG 网格原创绘制，二十种小建筑由 `holiday-buildings.ts` 生成，不下载或封装 MC 节日资产。历法使用 lunar-typescript 1.8.8，完整 MIT 声明在 `apps/web/public/licenses/lunar-typescript/LICENSE.txt`；天空星河与极光为本项目方向场 shader，未移植 Voxy 代码。

内置声音为完整林中鸟鸣、贴岸小浪与已批准的轻／重雨双层，来源、许可、处理方法与摘要见[环境录音](ambient-audio.md)。两通道使用同一份工作区成品；旧合成音频、湖畔、晨间鸟鸣、平静海浪和单层雨声已归档，不再封装。用户导入音频不纳入项目资产或公开发布。
