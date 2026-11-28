# JiuLi Android

JiuLi 框架的 Kotlin 与 Jetpack Compose 原生 Android 控制台首版。

## 功能

- 仪表盘、消息、环境和设置采用 Jetpack Compose 原生布局；主页面切换带方向感淡入/滑动过渡，状态卡片和安装进度平滑动画。
- 设置页可通过 Android 系统文件夹选择器授权共享工作区，在其中镜像 JiuLi 的 `config`、`data`、`plugins`，便于文件管理器浏览或离线编辑。
- 环境页由用户显式安装 Ubuntu、Node.js、pnpm 和 JiuLi `release` 分支，显示阶段进度、终端输出并支持取消；终端命令需用户确认。
- 消息页提供统一会话与消息模型，支持 OneBot 11 HTTP API + 事件 WebSocket，以及 icqq-web 面板 API + WebSocket；NapCatQQ 使用 OneBot 11 接口。
- 访问令牌通过 Android Keystore AES-GCM 加密保存；公网连接仅接受 HTTPS/WSS，局域网明文连接需用户明确开启。
- 堆内存上限可设置。Linux 运行进程由 Android 前台服务托管，应用关闭界面后仍可运行。

当前消息收发以文本为主。媒体段只显示类型提示并在原始事件 JSON 保留；未实现媒体发送、NapCat 私有扩展或完整 OneBot 反向 WebSocket 服务端。消息记录会按协议端点/协议类型/机器人身份隔离，并用 Android Keystore AES-GCM 加密后保存在应用私有 SQLite；消息缓存上限为每个连接 5000 条消息或约 32 MiB 密文，单条消息不超过 256 KiB；每个会话最多展示最近 500 条。会话搜索会在本机解密缓存后匹配会话名称、编号、消息正文和发送者，因此也可命中较早消息；不会创建明文全文索引。清理操作只删除本机加密缓存，不删除服务端记录；重连读取 icqq-web 服务端历史时，已清理的消息可能再次显示。协议端需预先运行并完成账号登录，应用不会模拟 QQ 登录。

## 构建与测试

需要 JDK 17、Android SDK 37 与 Gradle 9.8：

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebugAndroidTest :app:assembleDebug :app:lintDebug
```

在已启动的 Android 模拟器上安装 `app-debug.apk` 与 `app-debug-androidTest.apk` 后，可运行工作区路径边界/符号链接拒绝以及 AES-GCM/SQLite 持久化、账号隔离、重复消息去重、清理和密文篡改验证：

```bash
adb shell am instrument -w -r com.hlz7.jiuli.test/com.hlz7.jiuli.protocol.MessageHistoryStoreInstrumentation
```

`app/build/outputs/apk/debug/app-debug.apk` 为调试构建产物。首次构建需访问 Maven 仓库；首次安装运行环境需从 Ubuntu、Termux 和 Node.js 官方地址下载数百 MB 资产，并从 GitHub 获取 JiuLi。下载或仓库网络不可用时会显示失败与日志，不会跳过校验。

## 运行时资产

锁文件 `runtime/sources.lock.json` 固定 Ubuntu Base、Termux PRoot、libtalloc、libandroid-shmem 和 Node.js 的来源及 SHA-256。运行 `python scripts/pin_sources.py` 更新官方源版本后，审核锁文件差异，再执行：

```bash
python scripts/prepare_runtime.py --ndk <Android NDK 路径>
```

脚本解出校验通过的 Termux 包，构建进程托管器并生成 ABI 原生资产与 APK 内 SHA-256 清单。安装时会再次校验这些资产；Ubuntu 解包限制条目数、大小和目标路径，并在暂存目录完成后切换。运行时 Linux rootfs 仍保存在应用私有目录（SAF 文件夹不能作为可靠的 POSIX rootfs 挂载）。选定共享文件夹后，应用会在其下建立 `JiuLi/config`、`JiuLi/data`、`JiuLi/plugins`：安装成功后导出初始文件，启动前导入共享副本，机器人停止或退出后导出更新；启动前会把共享文件安全暂存后导入；本地同名文件先备份，再替换，导入失败会回滚，且不会通过符号链接写出私有目录。运行期间不是实时挂载。请先停止机器人，再通过文件管理器编辑共享文件；下次启动前会导入更改。运行期间修改共享文件可能被停止时的导出覆盖。同步采用不删除多余文件的合并策略。导出同名但内容变化的文件时先暂存新内容、将旧文件改名备份后再替换。若系统文件提供方不支持安全重命名，应用会保留旧文件并报告失败，不会直接截断覆盖。单文件上限 512 MiB、每次单向导入或导出上限 2 GiB、最多 100000 项、目录深度最多 64 层；符号链接会跳过或拒绝。共享文件夹中的配置和插件数据是明文，请选择可信目录。重试安装不会主动删除已有 `config`、`data` 或日志。

## 支持范围

支持 arm64-v8a、x86_64，Android 8.0（API 26）及以上。公网协议端必须使用 HTTPS/WSS；HTTP/WS 仅允许用户显式启用且地址为 localhost 或数字格式的内网地址。

## 第三方组件

应用包含 PRoot（GPL-2.0）、libtalloc 2.5.0（上游源码采用 LGPL-3.0-or-later，Termux 包元数据标注 GPL-3.0，差异和来源均单独列明）、libandroid-shmem（BSD-3-Clause）、AstrBot 项目 MIT 许可的 `process_runner.c`，以及 Apache-2.0 许可的 Commons Compress。Termux 二进制的确切构建仓库提交号和补丁快照未锁定，因此仓库脚本只负责校验、提取和组装，不能声称完全可复现上游二进制。来源、许可证及限制见 `THIRD_PARTY_NOTICES.md` 与 `native/LICENSE-*`。
