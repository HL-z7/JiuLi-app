# 第三方组件与运行时资产

## 本仓库许可证边界

JiuLi Android 仓库中有权许可的原创 Kotlin、Compose、脚本和文档采用 Apache-2.0，完整正文见 `LICENSE`，版权与再分发说明见 `NOTICE`。

Apache-2.0 不会重新许可本文件列出的第三方代码、二进制、运行时、npm 包或下载资产。发布含 GPL、LGPL、MIT、BSD 或其他组件的 APK、二进制或资源包时，必须同时满足相应许可证的署名、源码、通知和再分发条件。参考项目的产品设计或接口行为不自动进入本项目许可证；若后续合入了参考项目的实际源码，贡献者必须同时更新本文件及相关许可证。

## 应用内原生组件

- **PRoot 5.1.107.102**，Termux 二进制包，Termux `build.sh` 元数据标注 GPL-2.0；完整许可证见 `native/LICENSE-PRoot`。对应 Termux 二进制包 URL 与 SHA-256 见 `runtime/sources.lock.json`（ARM64、x86_64 各一份）。Termux 构建脚本：<https://github.com/termux/termux-packages/blob/master/packages/proot/build.sh>；其定义上游源码归档 `https://github.com/termux/proot/archive/v5.1.107.102.zip`，SHA-256 `30d12a6e2cc4147123756ff58edea262d3083bbc238c12d0ab9b39e3d1c40852`，并声明依赖 `libandroid-shmem`、`libtalloc` 和 `PROOT_WITH_LIBANDROID_SHMEM=true`。源码仓库对应标签：<https://github.com/termux/proot/tree/v5.1.107.102>。Termux 产物不是仅用上游归档即可重建：须使用与该二进制包对应的 `termux/termux-packages` 构建系统、该版本的 `packages/proot/build.sh` 及其全部关联补丁；本锁文件未记录生成这些二进制的 Termux 仓库提交号或补丁快照。`scripts/prepare_runtime.py` 只校验并提取已构建 `.deb`，等长改写 ELF 的 `DT_NEEDED`/SONAME 字符串，并用 NDK 编译本项目 `process_runner.c`，不从上游源码重建 Termux PRoot 或依赖库。
- **libtalloc 2.5.0**，Termux 二进制包的 `packages/libtalloc/build.sh` 元数据标注 GPL-3.0；该脚本对应源码归档 `https://www.samba.org/ftp/talloc/talloc-2.5.0.tar.gz`，SHA-256 `912afa237510ae542a7733998eb18a12bcda35ab6729c8e2ddb43e8d0ebab007`。核验该版本归档发现根目录 `LICENSE`、`talloc.c` 与 `talloc.h` 明确采用 GNU LGPL 3.0 或更高版本；完整 LGPL 3.0 与其引用的 GPL 3.0 正文列于 `native/LICENSE-talloc`，GPL 正文单独列于 `native/LICENSE-GPL-3.0`。这是上游代码许可与 Termux 包元数据的差异，需保留该差异供发行审查，不应把源代码说成只采用 GPL-3.0。Termux 构建脚本：<https://github.com/termux/termux-packages/blob/master/packages/libtalloc/build.sh>；源码版本信息与该包脚本对应。Termux 二进制包 URL 与 SHA-256 见锁文件。重建该 Termux 二进制须使用匹配的 Termux 包脚本/构建系统和相关补丁；锁文件同样未记录其确切 Termux 仓库提交号及补丁快照。
- **libandroid-shmem 0.7**，Termux 二进制包，Termux 元数据标注 BSD 3-Clause；完整许可文本见 `native/LICENSE-android-shmem`。对应源码标签 <https://github.com/termux/libandroid-shmem/tree/v0.7>，源码归档 `https://github.com/termux/libandroid-shmem/archive/refs/tags/v0.7.tar.gz`，SHA-256 `1e5ff8459bc0a8c229dd8a94b27d119987e09ef3414331c2b5ebfff20b98e867`。Termux 构建脚本：<https://github.com/termux/termux-packages/blob/master/packages/libandroid-shmem/build.sh>。Termux 二进制包 URL 与 SHA-256 见锁文件；重建 Termux 二进制须使用匹配的 Termux 包构建系统、脚本与相关补丁，锁文件未记录生成现有包的 Termux 仓库提交号/补丁快照。
- **process_runner.c** 改编自 AstrBot Android 的 MIT 许可实现，版权声明及完整许可证见 `native/LICENSE-AstrBot`。
- **Apache Commons Compress 1.27.1**，Apache-2.0，许可证正文见 `native/LICENSE-Apache-2.0`；上游 <https://github.com/apache/commons-compress/blob/rel/commons-compress-1.27.1/LICENSE.txt>。
- **XZ for Java 1.12**，0BSD，用于解包 Debian 系统镜像；上游 <https://tukaani.org/xz/java.html>。
- **Haze 1.7.3**（`dev.chrisbanes.haze:haze`），Christopher Banes 与 Haze 项目贡献者，Apache-2.0；用于玻璃主题的背景采样与模糊。许可证正文见 `native/LICENSE-Apache-2.0`，对应上游版本 <https://github.com/chrisbanes/haze/tree/1.7.3>。
- **terminal_runner.c** 改编自 AstrBot Android 的 MIT 许可 PTY 实现，保留源码版权头，完整许可见 `native/LICENSE-AstrBot`。
- **Coil 3.6.3**，Apache-2.0，用于本机图片及 GIF 解码；网络媒体先由应用按来源权限下载到受限缓存。
- **CodeMirror 6、xterm 6、Prettier、sql-formatter 及其依赖**：离线编辑器与终端资源由 `studio/package-lock.json` 锁定，运行 `npm ci && npm run build` 重新打包。实际进入资源包的各 npm 包完整许可证汇总在 `app/src/main/assets/studio/THIRD_PARTY_LICENSES.txt`，构建时自动生成，另保留 esbuild 生成的 legal 文件。
- **Kotlin、Kotlin Coroutines、AndroidX、Jetpack Compose、Material 3、Lifecycle 与 Activity Compose**：主要采用 Apache-2.0；具体版本由 `gradle/libs.versions.toml` 和 Gradle 依赖解析确定，上游版权归 JetBrains、Google 及各项目贡献者所有。
- **OkHttp、MockWebServer**：Square 与贡献者开发，Apache-2.0；用于 HTTP、WebSocket、下载、协议连接及测试。
- **JUnit 4**：Eclipse Foundation 与贡献者开发，Eclipse Public License 1.0；仅用于测试。

上述 Termux 包的可复核发行来源是 `runtime/sources.lock.json` 所锁定、按架构列出的 `.deb` URL 与 SHA-256；脚本可校验并提取这些包。Termux 包的源码归档、版本与上游哈希见各包的 Termux `build.sh` 及上述说明。由于锁文件没有 Termux 包的源码仓库提交 ID、补丁集或构建日志，仅凭仓库当前文件不能精确复现已有 Termux `.deb`；完整复现需找到生成该锁定 `.deb` 的 Termux 仓库修订版和配套补丁后，使用 Termux 构建系统构建，再运行 `scripts/prepare_runtime.py` 组装本应用资产。不得将运行本仓库脚本描述为从上游源重建 Termux 二进制。

## 产品行为与设计参考

以下项目用于协议行为、Android 运行方式、AI 工作区或移动交互研究。它们与本仓库原创 Apache-2.0 代码的授权范围分开计算：

- **JiuLi**：<https://github.com/HL-z7/JiuLi>。本项目是其 Android 客户端，JiuLi 框架本体采用 GPL-3.0，由用户在运行时单独获取。
- **astrbot-for-android**：<https://github.com/JunWan666/astrbot-for-android>。MIT；本项目的部分原生进程与 PTY 支持改编自该项目，具体版权与许可保留在 `native/LICENSE-AstrBot`。
- **dsh-Go**：<https://github.com/ccch1mneyyy/dsh-Go>。AGPL-3.0；公开实现为本项目 AI 工作区、工具记录和确认交互提供研究参考，本仓库未将其作为依赖打包。
- **hl-icqq-web**：<https://gitee.com/fox-glaze/hl-icqq-web>。用于 icqq-web 面板接口、账号、消息和群管理行为参考；使用其代码或运行其服务时须遵循该仓库当时有效的许可证与服务端授权。
- **AstrBot**：<https://github.com/AstrBotDevs/AstrBot>。机器人框架与 Android 生态参考。
- **OneBot 11**：<https://github.com/botuniverse/onebot-11>。消息段、HTTP API 和事件协议规范。
- **NapCatQQ**：<https://github.com/NapNeko/NapCatQQ>。OneBot 11 协议端和 QQ 适配生态。

## 安装时下载的上游软件

- Ubuntu Base 24.04.3：Canonical 官方镜像，`runtime/sources.lock.json` 有各架构 URL 与 SHA-256；Ubuntu 发行包保留各自版权与许可。
- Node.js 22.23.5：Node.js 官方发行资产，MIT 许可，URL 与 SHA-256 见锁文件。
- JiuLi 框架：`HL-z7/JiuLi` 的 `release` 分支，GPL-3.0；实际下载版本以上游仓库当时包含的许可证为准。

这些资产不会在 APK 构建阶段静默安装；运行环境仅在用户触发后下载与校验。
