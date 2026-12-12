# 安卓世界内界面的独立实图验收

打开项目后，用户先认出自己保存的建筑和它所在的地形，再读到悬浮在前景中的白色计时数字与交互入口。全像素模式使用原像素字，系统与混合模式在世界中使用原系统无衬线字。调时、进入专注、飞向正午总览和返回都从同一聚落取景。评审逐项核对建筑是否可辨、文字的细发光边缘在亮暗背景是否清晰、镜头经过哪些实体，以及操作后的存档状态。

## 逐页核对

| 实际状态或页面 | 画面与空间证据 | 用户操作与持久化证据 |
| --- | --- | --- |
| 快速计时 QUICK | 认出正在进行的真实工程。时间和标尺从建筑前景读到，字形边缘有厚度，建筑仍是画面的主角 | 保存工程 id、原始分钟，确认 SQLite 此时没有活动会话 |
| 拖动、取消 | 实际触摸有深度的刻度，连续观察数字改变。手指按住期间建筑和读数仍清楚 | 从投影中的真实数字读暂选值；取消后恢复原值，持久化会话仍为空 |
| 松手 ARMED | 镜头沿原方位轻微推进，读数稳定，开始动作出现，原建筑能继续辨认 | 从屏幕读出松手选中的分钟。此时 SQLite 无活动会话，用户还可以辨别下一步 |
| 专注 FOCUS | 同一栋建筑变近，构图更简洁，时钟仍可读。观察可见窗、屋顶与前景的近远位移 | 实际点开始后，核对 SQLite 的工程 id、唯一会话 id、选中时长与起止时间 |
| 正午总览 OVERVIEW | 镜头拉远到已保存建筑组成的聚落，天光、屋顶、植被及阴影呈现正午。用户能指出原建筑的位置 | 打开信息入口并返回，保存实际渲染诊断和回程镜头；核对相同工程、会话与时长 |
| 任务与便签 | 作业内容依附于该工程的场景。检查标题和其他文字漂浮在合适的深度，视角偏移后仍辨得清 | 从总览实际进入，开工程/目标/便签、输入与取消、保存后核对 SQLite |
| 统计与建筑巡览 | 可辨空日、低值、高值、某个日期和选区。沿聚落飞向自己的纪念堂、木屋与工坊，三个建筑有各自真实外形 | 进入前选非当前周的日期段；从热力图进入，点下一栋、滑轨换栋、上一栋，再退出，核对相同周次和日期段、建筑 ID、使用分钟、完成轮数以及没有变化的 domain SHA |
| 书房、好友与设置 | 房间/好友访问状态/当前设置具有能辨别的环境或信息，目视评估文字厚度、前后景遮挡与锚定 | 对照成就、账户空态、编辑取消与保存、返回、旋转。真实好友访问须有授权测试账户 |
| 休息、汇报 | 分别识别专注与休息的状态变化。汇报期间仍可从环境辨认正在推进的工程 | 从实际到期和提交动作记录焦点会话、休息、下一轮、汇报、最终回到快速计时的时间线 |

对每个转场分别记出发、途中和抵达三个观察。指出同一棵树、屋脊、入口、道路或地平线如何移动。记录画面被遮挡的区间、突然变平或锁死在屏幕的字、切黑、模型弹出、全屏白色、露出非用户存档建筑的帧号。旋转及捏合时比较建筑和同一个文字物件的相对位置，近处立体字应产生可见透视或视差。投影坐标以及渲染层对照用于复查人眼观察；逐页仍需看整个屏幕和原始连续画面。

## 采集并核对

先安装隔离的正式页面 APK 及 Android SDK instrumentation。以下命令在仓库根目录运行，指定一台正在使用的测试设备。两轮使用不同目录并记录 APK SHA-256、设备、方向和画质。

```sh
python apps/native-android/tools/capture-immersive-pages.py --serial SERIAL --output round-1 --round 1 --profile world-smoke --orientation portrait --quality paper --video
python apps/native-android/tools/capture-immersive-pages.py --serial SERIAL --output round-2 --round 2 --profile world-tour --orientation both --quality cinematic --video
python apps/native-android/tools/capture-immersive-pages.py --serial SERIAL --output round-3 --round 3 --profile world-focus --project archive-house --orientation portrait --quality cinematic --start-minutes 1050 --video
python apps/native-android/tools/capture-immersive-pages.py --serial SERIAL --output fonts --round 3 --profile world-fonts --orientation portrait --quality paper --start-minutes 1050 --video
python apps/native-android/tools/capture-immersive-pages.py --serial SERIAL --output gallery --round 4 --profile world-gallery --orientation portrait --quality cinematic --start-minutes 720 --video
python apps/native-android/tools/capture-immersive-pages.py --serial SERIAL --output gallery-entry --round 5 --profile world-gallery-entry --orientation portrait --quality cinematic --start-minutes 720 --video
python apps/native-android/tools/capture-immersive-pages.py --serial SERIAL --output round-2 --collect-group flow-regular
python apps/native-android/tools/review-immersive-world.py round-2 --out round-2-review --require-tour --require-flows
```

### 统计入口与直接触摸复测

使用专用模拟器和新的输出目录。以下两条路径独立初始化测试存档，不能在个人数据包上运行。先用 `-PnativePageInstrumentation=true :app:assemblePagesDebugPair` 构建配对包，执行 `node apps/native-android/tools/preview-apk-pair.mjs --pages` 核对同源后安装，记录应用和测试包哈希。不要把测试包和 `:app:recordUserPreview` 输出混装。

```sh
python apps/native-android/tools/capture-immersive-pages.py --serial SERIAL --output direct-landscape --round 1 --profile world-gallery-entry --project archive-house --orientation landscape --quality cinematic --motion reduced --start-minutes 1020
python apps/native-android/tools/capture-immersive-pages.py --serial SERIAL --output selected-portrait --round 2 --profile world-gallery --project archive-house --orientation portrait --quality cinematic --motion normal --start-minutes 1020
python apps/native-android/tools/capture-immersive-pages.py --serial SERIAL --output selected-landscape --round 3 --profile world-gallery --project archive-house --orientation landscape --quality cinematic --motion reduced --start-minutes 1020
```

`world-gallery-entry` 从总览直接点楼；`world-gallery` 先从投入行进楼。两者之后都通过「全部建筑」实点与滑动，验证日期、楼号、楼名、进度、详情和存档未变。回程必须先读原行坐标再滚动。检查清单的 `complete`、每次 `arrived` 及实际照片；`visibleMesh.targetHits` 是可触摸网格上的稀疏射线计数，不是图像占比。仅 `probeNs` 记录后台采样耗时，不含 Android 输入和转场。单测 `NativeSpatialHotPathTest` 还覆盖无穷搜索距离下的空点、楼间空隙、贴边和有限截止距离。

`world-smoke` 依次启动三份独立存档，分别采集拖动时长进入专注、正午总览往返、总览到五个主场景的真实操作。可用 `world-focus`、`world-overview`、`world-pages` 单独重跑。默认以 59.4% 进度的工坊为主角，`--project archive-house` 通过领域命令切换到同一存档里完成 82.5% 的木屋。截图前会检查用户选定工程、SQLite 当前工程和渲染者取景的建筑三者一致。每份总览同时核对已经落成的村口纪念堂。

针对天气与可访问性，可先用 `capture-world-weather.py --list` 查看八组参数。每组从真实时间和天气进入正午、退出并检查天光，再轮流触摸入口进入五个页面。四种环境包括晴天正午、正午降雪、下午雷雨和凌晨晴空；八组安排覆盖这些环境与屏幕方向、主题、画质和减少动态开关的每一种两两搭配。全组合共有 64 组。以输出 JSON 内实际完成并核验的行数报告实测范围。

```sh
python apps/native-android/tools/capture-world-weather.py --serial SERIAL --output weather --round 3 --matrix pairwise --video
python apps/native-android/tools/capture-world-weather.py --serial SERIAL --output weather --round 3 --matrix full --cases w18 --checks overview
python apps/native-android/tools/capture-immersive-pages.py --serial SERIAL --output readability --round 3 --profile world-readability --orientation both --quality both
python apps/native-android/tools/review-quick-matrix.py readability --out readability-review
```

`world-readability` 用一次 instrumentation 在快速计时页拍 48 张图。实体屏幕轮流旋转到竖、横屏，各自遍历纸雕和精致、明暗主题、正常和减少动态，再拍晴朗正午、雪天正午和晴朗暗夜。每张图核对当前 SQLite 工程、镜头、实际像素尺寸、Bloom/直接输出色彩路径、动态开关和 GPU 光照数值，保留真图的 SHA-256。`review-quick-matrix.py` 只将实际取回的图片排成四张联络图。

白色辉光版本逐页记录 `whiteGlow`、`modernLayout` 和 `contrast` 的实图观察，总览另记 `unbackedNavigation`。检查无背景五个导航的文字是否清晰、底下的地形是否连续，白字边缘的光是否吞掉细笔画，在亮雪和暗夜中能否区分同一时间和入口。真实设置路径分别采 mixed、pixel、system 的同一 QUICK 和总览，对照倒计时、施工标题、导航以及正在运行的会话截止时间。建筑维持各自存档里的像素形态。

快速巡检先确认真实用户建筑已提交到 GPU。完整巡检按各个可见出口遍历任务、统计、好友、书房和设置的有向路线，另拍快速计时经总览到各页、各页回到快速计时的路径。正式业务套件另提供专注、休息、等待与汇报的转换。每张定帧保留完整 Android 屏幕和前后两张 Filament Surface 原始像素，同时记录渲染者实际采用的场景状态、工程 id、镜头方位及距离、真实触点和单调时间。设备将 QUICK、预选、取消、ARMED 和 FOCUS 逐项关联到一份 SQLite 快照。测试 APK 使用三栋真正持久化的建筑，一栋是工坊，一栋为施工至 82.5% 的木屋，另一栋为已经落成的纪念堂。22 次专注会话由真实领域命令产生。在线社交与个人历史的实测范围单独披露。

每段 MP4 最长 165 秒，设备单调时间可对应动作与录像的秒数。工具会额外生成实截窗口序列和联络图，便于逐帧查看时间、遮挡与镜头。红色残差表示合成屏幕像素无法由前后两帧世界图解释，需与阴影变化、角色运动和系统输入法逐处核实。入口、原始图或途中录像缺失时记录“未实测”，保留空分。

独立评分分三个维度，各 0–3 分。画面美学看原建筑、现代字形与留白是否协调。空间结合看真实建筑、文字深度与相对位移，以及镜头轨迹是否可辨。可读与操作性看能否读到关键数值、发现场景入口并完成真实操作。0 表示相应表现缺失，1 表示会阻碍使用，2 表示可用且有明确瑕疵，3 表示对应观察在所列帧中成立。每个分数留下针对截图或帧号的一句观察。

`review.json` 包含每个定帧、每条转场、运行内每个截止时间或操作对应的 SQLite 事实、各方向缺失路线与待人工评分的行。可传入 `--scores` 合并人工结论。每条记录包含 `pixelArt`、`worldIntegration`、`readability` 和 `observation`，转场另填写 `departure`、`inTransit`、`arrival`。
