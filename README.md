# JiuLi Android

JiuLi 框架的 Kotlin 与 Jetpack Compose 原生 Android 控制台。

## 0.5.0 磨砂玻璃与管理工作台

- **磨砂透明主题**：蓝、粉、淡紫流动渐变，Haze 背景采样、边缘高光、噪点、按压与进入动效，浅色 / 深色 / 跟随系统。支持自定义主题色、玻璃透明度、模糊半径、减少动效；背景图可缩放、拖动、选择比例后裁剪。API 26–30 使用较高不透明度与高光降级。
- **丰富聊天**：重新设计的会话气泡，文字、图片与 GIF 发送，引用、@、QQ 表情、本地表情库、多选合并转发、转发详情、撤回、戳一戳与群成员。收到的语音、视频、文件可解析直链后交给外部应用；JSON/XML/音乐/位置等消息段有内容查看器。收藏表情存于 App 本机，可导入、搜索、重命名、删除与导出图片；不依赖 QQ 收藏接口。
- **交互终端与日志分开**：环境页三个标签为概览、日志、终端。日志支持级别高亮、筛选、暂停跟随、全屏和框架 stdin 输入；独立 PTY 终端保留 shell 工作目录，支持程序提示输入、方向键、Tab、Ctrl+C / Ctrl+D。概览中另有一次性命令入口。
- **完整文件编辑**：运行目录与共享目录切换、全屏预览、离线 CodeMirror 编辑器、行号、语法高亮、浅深主题、搜索替换、全选/复制/粘贴、撤回/重做及外部编辑器。JSON/JS/TS/YAML/HTML/CSS/Markdown/SQL 支持格式化；Python 等支持编辑与高亮，其他类型可用外部格式化器。UTF-8 编辑上限 2 MiB，本地保存创建最近 5 个备份并检查文件版本冲突。
- **首页管理工作台**：本机插件索引搜索、自定义 HTTPS Git 仓库安装、卸载回收站与恢复；SQLite 文件/表/分页浏览、只读 SQL、确认后备份写入；Git 仓库更新与上次更新检查点回退。远程 icqq-web 管理支持系统仪表盘、插件市场/任务/回收站、SQLite/Redis、框架与插件版本、账号登录/验证/退出/移除。权限由服务端决定。
- **NC / OneBot 部署**：环境页可配置用户自己的 GitHub 备份仓库、可选私库密钥、下载代理、启动命令，以及独立 Linux QQ DEB URL 和 SHA-256。默认源为 `hl-oo/NapCatQQ-backup`。用户选择 Release 附件后校验 SHA-256 安装；独立配置目录跨版本保留，可生成仅监听本机的 OneBot HTTP + WS 配置并保存为 App 连接。
- **维护**：设置页按类别统计并确认清理下载、媒体、日志、历史背景、编辑器/数据库备份、插件回收站和表情库。检查 App GitHub Releases，下载 APK 后验证 SHA-256、包名、版本码和签名，再调用 Android 安装器。

## 基础导航与运行

- **五个常驻入口**：首页、消息、环境、文件、设置；手机底部导航，大屏侧边导航。
- **统一原生视觉**：可定制配色、分组玻璃卡片与悬浮导航。页面按方向滑动淡入，会话与文件夹切换有过渡，列表更新、状态和进度平滑变化。切换页面保留滚动位置、筛选条件和会话草稿。
- **首页工作台**：集中启停 / 重启，展示实际应用内存、可用存储、服务运行时长及环境 / 消息 / 文件快捷入口。应用内存为 Android 应用 PSS，不包含全部 Linux 子进程。
- **独立消息界面**：会话搜索与群聊 / 私聊筛选，手机独立聊天页、宽屏双栏，收发气泡、时间、可选字复制与固定输入区。协议管理放入底部面板，支持添加、编辑、连接、断开及离线查看。
- **可视化环境安装**：安装前可选择共享文件夹，确认后才开始下载。六阶段概览与终端日志分开显示，支持取消安装、筛选 / 暂停跟随 / 复制 / 分享日志和确认后执行终端命令。复制或分享日志最多取筛选结果末尾 120000 字符。
- **系统文件夹授权**：安装前、文件页与设置页都可以选择自己的目录，自动创建 `JiuLi/config`、`JiuLi/data`、`JiuLi/plugins`，显示实际位置、同步状态和上次同步时间，并可交给外部文件管理器打开。
- **文件浏览与预览**：在 App 中逐层查看运行目录与共享目录，支持面包屑、文件名筛选、编辑与外部打开。只读预览最多 256 KiB，编辑最多 2 MiB，二进制与不合法 UTF-8 提示使用外部应用；复制文本最多 120000 字符。
- **运行设置**：Node.js 堆内存上限在下次启动时生效。Linux 运行进程由 Android 前台服务托管，关闭界面后可继续运行。

## 消息与协议

统一会话和消息兼容层支持 OneBot 11 HTTP API + 事件 WebSocket，以及 icqq-web 面板 API + WebSocket；NapCatQQ 使用 OneBot 11 标准接口。协议端需预先运行并完成账号登录，App 不模拟 QQ 登录。

图片通过标准 OneBot 消息段或 icqq 扁平消息段发送，媒体凭据仅用于相同来源及面板路径内的请求。向其他账号转发前会核对连接身份。普通 OneBot 服务只保证标准 API；历史消息、戳一戳等扩展取决于协议实现，不支持时会明确显示服务端错误。App 使用正向 WebSocket 事件客户端，不提供反向 WebSocket 服务端。语音与视频支持接收/外部播放，尚无录音发送和视频上传按钮；小程序/交互按钮卡片只读查看，不代执行其中的动作。

协议访问令牌和 GitHub 密钥通过 Android Keystore AES-GCM 加密保存。优先 HTTPS/WSS；本机/内网 HTTP 需显式启用，公网 HTTP/WS 另需每个连接独立确认，编辑地址后会清除这份授权。消息记录按协议端点、协议类型、机器人身份隔离，并以 Android Keystore AES-GCM 加密后保存在应用私有 SQLite。每个连接最多缓存 5000 条消息或约 32 MiB 密文，单条消息不超过 256 KiB；每个会话最多展示最近 500 条。出站内嵌媒体正文不写入消息数据库，媒体及本地表情另存应用私有文件。

NC Shell 包不包含 Linux QQ。本机启动还需要匹配设备架构的 Linux QQ 包与运行依赖；只安装 Shell 时会明确显示“文件已安装、QQ 尚未准备”。App 不内置个人 GitHub 凭据，私有备份需要用户在设备上填写有读取权限的密钥。密钥只发往 HTTPS `api.github.com:443`；下载代理可看到附件和临时签名 URL，但不会收到 GitHub Bearer 密钥。App 检查更新依赖仓库实际发布 Release 和同签名 APK；仓库没有 Release 时会如实提示，不会把源码提交当成可安装更新。

搜索会在本机解密缓存后匹配会话名称、编号、消息正文和发送者，也可命中较早消息；不会创建明文全文索引。清理只删除本机缓存，不删除服务端记录；重连读取 icqq-web 服务端历史时，已清理的消息可能再次显示。

## 自定义文件夹的工作方式

通过 Android 系统文件夹选择器授权一个目录，App 会在其下创建 `JiuLi/config`、`JiuLi/data`、`JiuLi/plugins`。这些副本可以由质感文件等文件管理器访问；App 的「文件」页可切换查看运行文件或共享副本。

Linux rootfs 和需要 POSIX 权限的运行文件保留在应用私有目录，SAF 文件夹不是实时运行挂载。安装成功后导出初始文件，启动前导入共享更改，机器人停止或退出后导出更新；也可以在服务停止时点击「立即双向同步」。更换共享位置后，可手动同步已有环境。取消授权不会删除共享文件。

**请先停止框架及交互终端，再编辑、管理或同步运行文件。** 共享目录不是实时同步。同步保存双方上次一致的内容哈希：仅一侧修改时保留更新；两侧均有不同修改时中止并提示核对，不用旧共享副本覆盖本地编辑或 Git 更新。首次接入已有文件夹时以共享副本导入为准。同步按文件合并，不会自动删除另一侧的多余文件；本机卸载插件会记录禁导入标记，避免从共享副本重新出现。`.git`、`node_modules` 和符号链接不参与共享同步。共享配置与插件数据是明文，请选择可信位置。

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
adb shell am instrument -w -r -e features true com.hlz7.jiuli.test/com.hlz7.jiuli.protocol.MessageHistoryStoreInstrumentation
```

单元测试还覆盖富消息段与合并转发接口、密钥/媒体认证来源限制、代理 URL、ZIP 越界与取消、共享三方合并、协议收发、账号隔离、共享路径及 Unicode / 二进制 / 大小限制。FeatureInstrumentation 使用本地隔离文件验证离线编辑器、文件冲突、SQLite 防写/备份与真实 PTY 输入，需要模拟器已安装运行环境。Windows 无符号链接创建权限时，对应 JVM 测试会跳过；Android 端仍验证符号链接拒绝。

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
