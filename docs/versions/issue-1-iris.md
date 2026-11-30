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

- `apps/iris-runtime/build_bridge.py --help` 列出使用本机合法 MC 26.2 实例编译桥接模组的参数。`tools/smoke_desktop.py` 位于同一目录，使用隔离的官方 demo 配置验证桌面光影。
- `apps/iris-runtime/android/build_pack.py --help` 列出构建参数。固定输入为 Amethyst 1.1.7 APK、对应架构 Android OpenJDK 25 压缩包、上游 LICENSE 和本项目桥接 JAR。脚本验证上游输入摘要，使用 Android NDK（已测 r29）编译本项目的能力探测器，输出已对齐的拆分 APK。通过 Android 官方签名工具使用基础包的同一证书完成签名。仅本地隔离测试可使用同一测试证书重签基础包副本与拆分包。
- `apps/iris-runtime/tools/smoke_android_split.py --help` 列出系统安装往返测试参数，要求新的隔离设备。它核验基础包身份、增装路径和卸载路径，并输出 JSON。
- 桌面运行脚本的 `--second-shader` 和 `--verify-invalid` 可复现热切换和损坏包检查。使用 `apps/iris-runtime/tools/smoke_android_render.py build --help` 编译测试 APK，使用 `run --help` 对指定 AVD 上同一测试签名的预览包、拆分包及用户本地输入运行测试。只有收到当前 MC 世界光影回执、随后观察到 TextureView 缓冲更新，才会记录呈现成功。测试报告和含个人路径的日志保存在本机。
- `apps/iris-runtime/tools/prepare_android_game.py --help` 列出个人游戏导入包的生成参数。使用本人已有的 MC 26.2 客户端、资源和相符的 Fabric 组件，生成的 ZIP 仅供本机导入。启动器刷新过编号 32 的资源索引时，可用 `--index` 指定该版本的精确元数据。[Mojang 26.2 资源索引](https://piston-meta.mojang.com/v1/packages/a7b53da5fa967c3e8196712f1b734bbc9df44bb6/32.json)

Android 光影世界可交互时间、真实聚落实测、缓存失效用例、正式预发布和整体验收仍在进行。
