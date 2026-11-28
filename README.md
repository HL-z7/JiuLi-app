# JiuLi Android

JiuLi 框架的 Kotlin 与 Jetpack Compose 原生 Android 控制台。

## 0.4.0 界面与文件管理

- **五个常驻入口**：首页、消息、环境、文件、设置；手机底部导航，大屏侧边导航。
- **统一原生视觉**：松绿色配色、分组卡片、浅色 / 深色 / 跟随系统主题。页面按方向滑动淡入，会话与文件夹切换有过渡，列表更新、状态和进度平滑变化；可开启「减少动效」。切换页面保留滚动位置、筛选条件和会话草稿。
- **首页工作台**：集中启停 / 重启，展示实际应用内存、可用存储、服务运行时长及环境 / 消息 / 文件快捷入口。应用内存为 Android 应用 PSS，不包含全部 Linux 子进程。
- **独立消息界面**：会话搜索与群聊 / 私聊筛选，手机独立聊天页、宽屏双栏，收发气泡、时间、可选字复制与固定输入区。协议管理放入底部面板，支持添加、编辑、连接、断开及离线查看。
- **可视化环境安装**：安装前可选择共享文件夹，确认后才开始下载。六阶段概览与终端日志分开显示，支持取消安装、筛选 / 暂停跟随 / 复制 / 分享日志和确认后执行终端命令。复制或分享日志最多取筛选结果末尾 120000 字符。
- **系统文件夹授权**：安装前、文件页与设置页都可以选择自己的目录，自动创建 `JiuLi/config`、`JiuLi/data`、`JiuLi/plugins`，显示实际位置、同步状态和上次同步时间，并可交给外部文件管理器打开。
- **文件浏览与预览**：在 App 中逐层查看共享目录，支持面包屑返回、文件名筛选、UTF-8 文本只读预览、复制和外部打开。预览最多 256 KiB，二进制与不合法 UTF-8 会提示使用外部应用；复制文本最多 120000 字符。
- **运行设置**：Node.js 堆内存上限在下次启动时生效。Linux 运行进程由 Android 前台服务托管，关闭界面后可继续运行。

## 消息与协议

统一会话和消息兼容层支持 OneBot 11 HTTP API + 事件 WebSocket，以及 icqq-web 面板 API + WebSocket；NapCatQQ 使用 OneBot 11 标准接口。协议端需预先运行并完成账号登录，App 不模拟 QQ 登录。

当前收发以文本为主。媒体段显示类型提示并在原始事件 JSON 保留；尚未实现媒体发送、NapCat 私有扩展或完整 OneBot 反向 WebSocket 服务端。

访问令牌通过 Android Keystore AES-GCM 加密保存。公网连接使用 HTTPS/WSS；HTTP/WS 仅允许用户显式启用且地址为 localhost 或数字格式的内网地址。消息记录按协议端点、协议类型、机器人身份隔离，并以 Android Keystore AES-GCM 加密后保存在应用私有 SQLite。每个连接最多缓存 5000 条消息或约 32 MiB 密文，单条消息不超过 256 KiB；每个会话最多展示最近 500 条。

搜索会在本机解密缓存后匹配会话名称、编号、消息正文和发送者，也可命中较早消息；不会创建明文全文索引。清理只删除本机缓存，不删除服务端记录；重连读取 icqq-web 服务端历史时，已清理的消息可能再次显示。

## 自定义文件夹的工作方式

通过 Android 系统文件夹选择器授权一个目录，App 会在其下创建 `JiuLi/config`、`JiuLi/data`、`JiuLi/plugins`。这些副本可以由质感文件等文件管理器访问；App 的「文件」页读取的也是这份共享副本。

Linux rootfs 和需要 POSIX 权限的运行文件保留在应用私有目录，SAF 文件夹不是实时运行挂载。安装成功后导出初始文件，启动前导入共享更改，机器人停止或退出后导出更新；也可以在服务停止时点击「立即双向同步」。更换共享位置后，可手动同步已有环境。取消授权不会删除共享文件。

**请先停止服务，再通过外部应用编辑文件。** 运行期间共享目录不是实时同步，期间修改的共享文件可能被停止时的导出覆盖。同步按文件合并，不会自动删除另一侧的多余文件。共享配置与插件数据是明文，请选择可信位置。

同步在导入前安全暂存；本地同名文件先备份再替换，导入失败会回滚，不通过符号链接写出私有目录。导出同名且内容变化的文件时先暂存新内容、将旧文件改名备份后再替换；系统文件提供方不支持安全重命名时会保留旧文件并报告失败。单文件上限 512 MiB、每次单向同步上限 2 GiB、最多 100000 项、深度最多 64 层，符号链接跳过或拒绝。重试安装不会主动删除已有配置、数据或日志。

## 构建与验证

需要 JDK 17、Android SDK 37 与 Gradle 9.8：

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebugAndroidTest :app:assembleDebug :app:lintDebug
```

调试 APK：`app/build/outputs/apk/debug/app-debug.apk`。

在已启动的 Android 模拟器上安装 App 与测试 APK 后，运行目录边界、符号链接拒绝、AES-GCM / SQLite 持久化、账号隔离、消息去重、清理及密文篡改验证：

```bash
adb shell am instrument -w -r com.hlz7.jiuli.test/com.hlz7.jiuli.protocol.MessageHistoryStoreInstrumentation
```

单元测试还覆盖协议收发、账号身份、共享路径边界和文本预览的 Unicode / 二进制 / 大小限制。Windows 无符号链接创建权限时，对应 JVM 测试会跳过；Android 端仍验证符号链接拒绝。

首次构建需访问 Maven 仓库。首次安装运行环境需从 Ubuntu、Termux 和 Node.js 官方地址下载数百 MB 资产，并从 GitHub 获取 JiuLi `release` 分支。网络不可用时显示失败与日志，不跳过校验。

## 运行时资产

`runtime/sources.lock.json` 固定 Ubuntu Base、Termux PRoot、libtalloc、libandroid-shmem 和 Node.js 的来源与 SHA-256。执行 `python scripts/pin_sources.py` 更新官方源版本，审核差异后运行：

```bash
python scripts/prepare_runtime.py --ndk <Android NDK 路径>
```

脚本解出校验通过的 Termux 包，构建进程托管器并生成 ABI 原生资产与 APK 内 SHA-256 清单；安装时再次校验这些资产。Ubuntu 解包限制条目数、大小和目标路径，在暂存目录完成后切换。

## 支持范围与第三方组件

支持 arm64-v8a、x86_64，Android 8.0（API 26）及以上。

应用包含 PRoot（GPL-2.0）、libtalloc 2.5.0（上游 LGPL-3.0-or-later，Termux 包元数据标注 GPL-3.0）、libandroid-shmem（BSD-3-Clause）、AstrBot 项目 MIT 许可的 `process_runner.c` 和 Apache-2.0 许可的 Commons Compress。Termux 二进制的确切构建仓库提交与补丁快照未锁定，脚本负责校验、提取与组装，不声称完全可复现上游二进制。来源、许可证与限制见 `THIRD_PARTY_NOTICES.md` 和 `native/LICENSE-*`。
