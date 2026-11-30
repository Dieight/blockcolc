# Issue #1 · Iris 可选渲染

工作分支为 `issue-1-iris-rendering`。MC 26.2、Fabric、Sodium 与 Iris 运行于单独进程，使用 GL 后端和 Amethyst 1.1.7 的预编译 Kopper Zink。Android 扩展采用与基础 APK 同包名、同 versionCode、同签名的功能拆分包，每个 ABI 单独构建。

## 已核验

- 桌面 MC 26.2 和 Iris 1.11.4 在 RTX 3080 Laptop、OpenGL 4.3 下启用了用户本机的 Bliss 光影。草方块改为金块前后均得到经过客户端区块可见性和 Iris 状态检查的独立回执。在同一进程中切换到 Photon v1.2a 后，回执中的光影包名称改变，世界修订号保持一致。随后选择损坏包，Iris 返回激活失败。
- Android 15 x86_64 隔离模拟器，使用同一本地测试证书签署预览基础包和第一版拆分包。仅安装主包、增加拆分、移除拆分后，`pm path` 分别返回 1、2、1 个 APK。主应用的 UID 和首次安装时间保持一致。该测试覆盖系统安装生命周期。设置页、应用内用户数据、渲染帧和冷启动另行实测。
- 基线预览 APK 为 26,101,087 字节。加入安装管理后的同渠道 CI 产物为 26,150,315 字节，增加 49,228 字节。基础包未引入 JRE、MC 或 Mesa。第一版 x86_64 签名测试拆分包为 112,408,492 字节。
- 从已有实例生成的个人导入包含 54 个固定文件和 5,057 个资源对象。主机上实际校验并写入 588,041,148 字节，损坏的替换包被拒绝，前一份已验证导入仍可读取。
- Android 15 专用 AVD 已通过应用的游戏文件及光影导入器并启动 MC、Fabric、Sodium 和 Iris。Kopper 在软件模拟图形和宿主 RTX 3080 两种模拟器配置下均未成功创建 GL 窗口；Android 活态首帧及其耗时尚无通过记录。
- 为可选包增加了先于 JVM 的 Mesa EGL 与 GL 4.3 计算着色器探测。API 35 x86_64 宿主 GPU 模拟器没有可用的 Mesa EGL 显示。测试从准备显示控件至收到明确的图形能力错误耗时 2,360 毫秒，包含本次拆分变更后的运行时准备。该结果衡量不支持设备的错误反馈。通过此项测试不会产生光影首帧时间。

## 复现入口

### 独立启动选项与模拟器量测

设置入口位于「Iris 光影渲染可选包」。四个开关默认关闭，下一次启动光影进程时读取。优先检测图形驱动时，首次展开先校验并写入本 ABI 的原生库，接着用包内 Mesa 实测桌面 GL 4.3 和计算着色器读回，再展开 JRE。中断的展开在下次准备时重新开始。已有完整运行时仍会检测当前驱动。

一级即时编译传入 `-XX:TieredStopAtLevel=1`。JVM 基础类归档只使用本机拆分包的 JDK，在已呈现当前世界第一张新缓冲后尝试生成并严格验证；后续使用 HotSpot 的自动回退模式。提前解码在 Fabric 初始化时预读经过哈希校验的可视区块，世界修订或视距改变、读取中断或校验失败均重新走常规加载。

模拟器可以通过 `emulator -avd <专用AVD> -no-snapshot -shell` 的访客终端操作。基础版从 `am force-stop com.blockcolc.preview` 后的 MAIN/LAUNCHER 启动测量系统首次显示和 `Fully drawn`。记录测前的主机 CPU/GPU、可用内存及其他模拟器的 CPU。真实 Iris 首帧另以当前世界回执和后续 Surface 缓冲为准。

2026-11-30 的 Android 15 x86_64 串口测试在专属 AVD 的临时只读覆盖层中运行。开启 Iris 前，连续三次全杀应用进程，首次 Activity 显示分别为 3.738、4.042、4.875 秒，工作区可交互分别为 6.402、8.995、8.233 秒。测前整机 CPU 平均占用 91.08%，可用内存 2.97 GiB，另外两台运行中的模拟器共占整机 CPU 18.28%。该组记录用于描述高竞争条件下的基础版表现。

同签名预览包、拆分包、探针与个人测试素材准备好后，在专用模拟器用 `am instrument -w -r -e fixtureId <32位标识> -e expectUnsupported true -e freshRuntime true -e earlyGraphics true com.blockcolc.iris.test/.RenderProbe` 测量不兼容驱动的首次展开。将 `earlyGraphics` 在 false 和 true 之间交错切换。探针报告从准备显示控件到收到能力错误的时间与最近一次展开进度，freshRuntime 只重建测试专用的派生运行时。JVM 级的独立串口测试脚本可用 `python apps/iris-runtime/tools/smoke_android_vm.py --guest-script` 生成。

同一 x86_64 Android 15 专用模拟器通过本机游戏文件校验，载入 Bliss 和世界输入，使用真实 TextureView。四轮均清除探针自己的派生运行时，保留用户输入与操作系统文件缓存，均收到包内 Mesa 的 EGL 0x3001。该项衡量首次展开时的回退等待。

| 优先检测图形驱动 | 测前整机 CPU 均值 | 准备显示控件至能力错误 | 最近一次展开进度 |
| --- | ---: | ---: | ---: |
| 关 | 63.80% | 3.258 s | 219,265,199 B |
| 开 | 86.20% | 0.854 s | 37,294,960 B |
| 开 | 99.00% | 1.701 s | 37,294,960 B |
| 关 | 96.47% | 2.195 s | 219,265,199 B |

包内原生库合计 37,919,232 字节。提前探测在原生库全部校验后运行，实际跳过其余 181,345,967 字节；进度按约 1 MiB 间隔上报。四轮均未进入 MC 的活态光影呈现阶段。

### 四种聚落与进程冷启动

八个项目共用真实工作区生成器，其中一个建筑施工进度为 50%。原生测试验证了施工推进、书房进入和退出、天气更新及损坏区块重建。[CI 结果与程序化聚落样本](https://github.com/Dieight/blockcolc/actions/runs/46350640366)

在 RTX 3080 Laptop、NVIDIA 581.80、OpenGL 4.3 的桌面 MC 26.2 官方 demo 中，把导出样本交给集成服务端。计时截止于客户端确认指定见证方块已编译可见且 Iris 光影生效。首次启动载入自然山谷用时 41.516 秒。同一进程中的切换结果如下。

| 目标聚落 | 导出区段数（每段 16³） | 聚落动物记录 | 切换至可见回执 |
| --- | ---: | ---: | ---: |
| 拼贴海岸 | 6,929 | 31 | 2.375 秒 |
| 海洋群岛 | 22,606 | 23 | 3.000 秒 |
| 经典浮岛 | 52 | 8 | 2.125 秒 |
| 返回自然山谷 | 14,757 | 26 | 2.313 秒 |

同一山谷从 Bliss 切到 Photon 的回执耗时 2.687 秒。保留磁盘缓存，彻底结束桌面 JVM 后重新启动三次，分别耗时 **35.765、32.469、32.281 秒**。这组数据包含 JVM、Fabric、MC、光影及集成服务端的启动。桌面结果未达到 0.5 秒；Android 首次可交互时间和真实光影首帧仍需分别测量。最后一次启动后选择损坏光影包，Iris 返回激活失败。

复现时向桌面脚本传入 `--towns <解压后的 iris-town-fixtures 目录> --second-shader <本地第二套光影> --cold-runs 3 --verify-invalid`。每轮的进程 ID、场景修订、GL 驱动、光影名、计时及日志均写入所选本机工作目录。

在自然山谷进入真实 MC 书房后，客户端收到室内见证方块回执，用时 781 毫秒。返回原聚落用时 766 毫秒。宿主将聚落时钟设为雨夜、雪天正午和晴天黄昏后，桌面客户端读到的时刻分别为 18000、6000、12000 tick。雨量达到 0.80 用时 4.140 秒，切雪并观察到雪地生物群系的降水类型用时 0.407 秒，转晴后雨量降至 0.05 以下用时 5.047 秒。MC 保留实体与服务端 tick，昼夜及天气的变更由宿主驱动。复现时增加 `--verify-study-weather`。

### Android 设置页

修复了设置子界面离开前台时丢失系统文件选择结果的问题。在 API 35 的真实系统文件选择器中选取 112,457,866 字节的 x86_64 测试 APK 后，设置页显示已校验、待安装，并列出至少 331,680,650 字节的安装及展开空间。此版同渠道 CI 主包为 26,163,882 字节，较基线增加 62,795 字节。[Android 预览包与门禁](https://github.com/Dieight/blockcolc/actions/runs/46351480213)

通过设置页授权系统安装，实际点击系统确认后，拆分包加入已有工作区。通过系统文件选择器导入个人游戏包时，界面记录到 514,667,206 / 588,041,148 字节的中间进度。随后导入并选中 Photon，先手动启用、切回原渲染，再次启用并返回计时页。模拟器报告 Mesa EGL 错误后，应用自动恢复原渲染，计时页可操作。Android 15 的系统确认通过限定到本包和当前安装会话的 PendingIntent 返回。[Android 系统确认权限说明](https://developer.android.com/guide/components/activities/secure-bal)

卸载前运行时及应用内导入数据占 796,129,451 字节，已安装拆分 APK 占 112,470,154 字节。点击设置页卸载及系统确认后，运行时、暂存和拆分 APK 均为零，主包保留。系统「下载」目录中由测试者选取的原始 ZIP 保留。安装前、自动回退后、卸载后的业务库逐行摘要一致。此对照包含 2 个项目、3 条专注记录、17 份蓝图资产和 2 个备份根。首次恢复备份后，应用又写入了 15 份蓝图资产；量测基线取自这次变化结束后、安装拆分之前。

在另一次桌面山谷运行中，分别从 MC 客户端的实际玩家坐标与角度确认了旋转、缩放、复位，命令发出至观测值匹配耗时 125、94、109 毫秒。向桌面复现命令增加 `--verify-camera` 可复核这三项。

### 世界呈现与下载复测

在同一山谷的原生场景中加入地球仪与扶手椅后，MC 客户端实际注册了 17 个展示实体。切入书房耗时 781 ms，退出也耗时 781 ms，室外的陈设实体数恢复为零。实测暴露了 MC 26.2 要求先给客户端展示实体分配 ID 的问题，修正后才取得上述结果。宿主控制世界时钟和天气。客户端观测到雨夜 18,000 ticks、月相 3；切换为中午雪天后读到 SNOW，随后在 12,000 ticks 读到雨量低于 0.05。

使用 Bliss、固定午夜和镜头，对成品光影画面执行「关、开、关」三次取样。星河与极光切换产生的天空区域平均 RGB 差分别为 3.025、3.024（8 位色阶），恢复原状态后为 1.081，相邻两帧的自然差异为 1.072。这里复用经典渲染器的程序夜空，在 Iris 完成光影合成后、MC 清除世界深度前绘制。深度测试保留前景遮挡。可用桌面脚本的 `--verify-night --verify-study-weather` 复现，需安装 Pillow。

Android 15 的系统下载测试实际读到 73,520 字节后执行取消，检查暂存清理，触发 HTTP 404，随后重试并校验了完整的 12,582,912 字节。此测试以隔离的 HTTP 数据源覆盖系统下载状态；正式资源沿用 GitHub HTTPS 发布渠道。[DownloadManager 验收日志](https://github.com/Dieight/blockcolc/actions/runs/46360002665/job/141652789578)

### 材质优先级与分段计时

原生单元测试导入两份自制的 16 × 16 石材纹理，导出叠加顺序和摘要，故意破坏两份导出 ZIP，再由原始导入重建。将此 CI 的 `iris-town-fixtures/resource-stack` 交给桌面 MC，依次启用第一层、叠加第二层、移除两层。每次等资源重新加载和当前聚落区块可见后，从 MC 资源管理器读取实际来源包和 PNG 的 SHA-256。三个结果均与预期匹配，耗时分别为 5.172、4.235、4.359 秒。[原生导出与修复门禁](https://github.com/Dieight/blockcolc/actions/runs/46405258229/job/141801836284)

桌面保留磁盘缓存、重启 JVM 后的两次分段读数如下。各列都是从创建新进程起算的累计时间。计时由外部进程观测，粒度约 50 ms。

| 采样 | Fabric 客户端入口 | 开始打开世界 | 客户端加入世界 | 真实光影区块可见 |
| --- | ---: | ---: | ---: | ---: |
| Photon 第一次 | 10.093 s | 20.031 s | 23.390 s | 30.953 s |
| Photon 第二次 | 10.594 s | 19.875 s | 23.125 s | 30.562 s |

其中 JVM 和 Fabric 启动在第一列之前，MC 的客户端及资源初始化在前两列之间。保留几何、世界和材质缓存后，这两段仍超过 0.5 秒。Android 根据真实启动阶段检测停滞，单次启动受总时限保护，成功显示过光影的设备再次冷启动也使用相同规则。

在同一个已保存的山谷中，另一次验收保留旧摘要并故意清空索引中的坐标。客户端从 MC 已保存的区块中重新读取了 **791 个非空区段**，以相同的世界修订号和 Photon 管线显示山谷。含修复的进程冷启动用时 70.672 秒。随后分别结束并重启进程，得到 34.687、47.031 秒。另一次运行直接破坏了索引 JSON 语法，也成功重建了索引。一次 Windows 采样曾因外部读者短暂占用状态文件而中断，修正原子替换的短暂冲突后，才取得上述三次完整记录。每次都等到 MC 区块实际可见；单独的修复读数包含启动的所有阶段。

后续版本把临时下载文件交由 Android DownloadProvider 持有，使取消时的数据行和临时文件由同一服务回收。在隔离 Android 15 AVD 上，测试等待 Wi-Fi 验证稳定后重新验证部分进度、取消清理、失败重试和完整摘要。[复测日志](https://github.com/Dieight/blockcolc/actions/runs/46407315119/job/141808911379)

可用以下命令复核材质加载、各冷启动阶段和损坏世界索引重建。将路径替换为本机合法实例、光影 ZIP 和解压的 CI 样本目录，将输出写入新的空目录。

```sh
python apps/iris-runtime/tools/smoke_desktop.py --minecraft-root MC_ROOT --instance MC_INSTANCE --shader BLISS_ZIP --second-shader PHOTON_ZIP --towns FIXTURES --verify-resources FIXTURES/resource-stack --verify-camera --verify-journal-repair --verify-invalid --cold-runs 3 --work NEW_OUTPUT
```

### 基础版冷启动对照

同一台 API 35 x86_64 AVD 使用同一份已恢复的真实工作区，移除可选包。按基线、候选、候选、基线顺序安装，每组测三次。每次先彻底停止应用进程，再从 Android 的 MAIN/LAUNCHER 入口启动。首个 Activity 显示采用系统 TotalTime，工作区可交互采用应用的 reportFullyDrawn 事件。磁盘缓存保留。两版各有六个样本。

| 预览主包 | APK 字节数 | Activity 显示中位数 | 工作区可交互中位数 | 可交互范围 |
| --- | ---: | ---: | ---: | ---: |
| 原生基线 | 26,101,087 | 707 ms | 874.5 ms | 545–1,408 ms |
| 候选 03d79df | 26,166,743 | 497.5 ms | 629.5 ms | 597–970 ms |

候选增加 65,656 字节。可用 `apps/iris-runtime/tools/smoke_android_cold.py --help` 查看复现参数。开启 Iris 时还需单独测量真实光影呈现时间。模拟器在能力探测阶段回退，因此此列没有 Android 样本。

### 可选包构建与发布

两个架构可以通过 `apps/iris-runtime/android/build_candidate.py` 从固定摘要的公开输入构建。编译目录中的 MC 客户端和 Fabric 模组只参与编译；最终拆分的内容清单由 `build_pack.py` 和 `verify_split.py` 核对。本机使用相同摘要输入构建的 arm64-v8a 为 120,151,645 字节，x86_64 为 112,446,466 字节，均为签名前的对齐 APK。

分支 CI 单独构建、检查并保留两个未签名测试拆分。正式分发需要受保护的发布工作流用基础包证书签署两个 ABI，再从 GitHub 草稿逐个下载并校验摘要。公共发布渠道以该流程通过并实际发布的记录为准。[完整原生发布门禁、静态质量检查和基础包构建](https://github.com/Dieight/blockcolc/actions/runs/46356474578)

### 隔离设备测试包

分支 CI 的 `iris-device-preview-arm64-v8a` 和 `iris-device-preview-x86_64` 各包含基础包 `base.apk`、可离线导入的 `iris.apk`、仪器测试包 `probe.apk` 和 APK 的 SHA-256 清单。同一次运行中的三个 APK 使用同一临时测试证书，包名为 `com.blockcolc.preview`。请使用独立的测试设备或干净的测试用户配置文件。不同运行的测试签名可能不同，保留已有工作区及其安装。

先安装基础包，再在设置的 Iris 管理页选择本架构的 `iris.apk`。游戏与光影由测试者从本机导入。测试已授权的 arm64 真机可使用 `smoke_android_render.py run --physical --serial <设备序列号>`，通过 `--probe`、`--game`、`--shader`、`--scene` 和 `--report` 指定同签名测量包、本机输入和报告位置。探针检查已有可选包数据的所有者。日常设置流程不依赖探针。

### 构建和检查命令

- `apps/iris-runtime/build_bridge.py --help` 列出使用本机合法 MC 26.2 实例编译桥接模组的参数。`tools/smoke_desktop.py` 位于同一目录，使用隔离的官方 demo 配置验证桌面光影。
- 桌面启动对照可运行 `python apps/iris-runtime/tools/smoke_desktop.py --minecraft-root <游戏根目录> --instance <26.2实例目录> --shader <光影ZIP> --towns <四聚落样本目录> --work <新的输出目录> --startup-suite 4`。四轮共 16 次，每次从同一份已保存的聚落启动新 JVM，交错测试基线、提前解码、一级即时编译和两项同时启用。输出目录中的 `desktop-result.json` 记录桌面进程启动到当前世界与光影的回执时间、首次镜头转动确认时间，以及提前解码的命中情况。单测一档可传 `--startup-mode early-decode`、`quick-jit`、`both` 或 `baseline`。
- `apps/iris-runtime/android/build_pack.py --help` 列出构建参数。固定输入为 Amethyst 1.1.7 APK、对应架构 Android OpenJDK 25 压缩包、上游 LICENSE 和本项目桥接 JAR。脚本验证上游输入摘要，使用 Android NDK（已测 r29）编译本项目的能力探测器，输出已对齐的拆分 APK。通过 Android 官方签名工具使用基础包的同一证书完成签名。仅本地隔离测试可使用同一测试证书重签基础包副本与拆分包。
- `apps/iris-runtime/tools/smoke_android_split.py --help` 列出系统安装往返测试参数，要求新的隔离设备。它核验基础包身份、增装路径和卸载路径，并输出 JSON。
- 桌面运行脚本的 `--second-shader` 和 `--verify-invalid` 可复现热切换和损坏包检查。使用 `apps/iris-runtime/tools/smoke_android_render.py build --help` 编译测试 APK，使用 `run --help` 对指定 AVD 上同一测试签名的预览包、拆分包及用户本地输入运行测试。只有收到当前 MC 世界光影回执、随后观察到 TextureView 缓冲更新，才会记录呈现成功。测试报告和含个人路径的日志保存在本机。
- `apps/iris-runtime/tools/prepare_android_game.py --help` 列出个人游戏导入包的生成参数。使用本人已有的 MC 26.2 客户端、资源和相符的 Fabric 组件，生成的 ZIP 仅供本机导入。启动器刷新过编号 32 的资源索引时，可用 `--index` 指定该版本的精确元数据。[Mojang 26.2 资源索引](https://piston-meta.mojang.com/v1/packages/a7b53da5fa967c3e8196712f1b734bbc9df44bb6/32.json)

支持 GL 的 Android 真机上仍需测量从点击图标到可交互界面及真实 Iris 世界的时间，并复核该设备上的聚落、光影热换和缓存失效。桌面实测已超过 0.5 秒目标；正式签名 Beta 与整体验收尚待完成。
