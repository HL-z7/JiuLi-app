# 第三方组件与运行时资产

## 应用内原生组件

- **PRoot 5.1.107.102**，Termux 二进制包，Termux `build.sh` 元数据标注 GPL-2.0；完整许可证见 `native/LICENSE-PRoot`。对应 Termux 二进制包 URL 与 SHA-256 见 `runtime/sources.lock.json`（ARM64、x86_64 各一份）。Termux 构建脚本：<https://github.com/termux/termux-packages/blob/master/packages/proot/build.sh>；其定义上游源码归档 `https://github.com/termux/proot/archive/v5.1.107.102.zip`，SHA-256 `30d12a6e2cc4147123756ff58edea262d3083bbc238c12d0ab9b39e3d1c40852`，并声明依赖 `libandroid-shmem`、`libtalloc` 和 `PROOT_WITH_LIBANDROID_SHMEM=true`。源码仓库对应标签：<https://github.com/termux/proot/tree/v5.1.107.102>。Termux 产物不是仅用上游归档即可重建：须使用与该二进制包对应的 `termux/termux-packages` 构建系统、该版本的 `packages/proot/build.sh` 及其全部关联补丁；本锁文件未记录生成这些二进制的 Termux 仓库提交号或补丁快照。`scripts/prepare_runtime.py` 只校验并提取已构建 `.deb`，等长改写 ELF 的 `DT_NEEDED`/SONAME 字符串，并用 NDK 编译本项目 `process_runner.c`，不从上游源码重建 Termux PRoot 或依赖库。
- **libtalloc 2.5.0**，Termux 二进制包的 `packages/libtalloc/build.sh` 元数据标注 GPL-3.0；该脚本对应源码归档 `https://www.samba.org/ftp/talloc/talloc-2.5.0.tar.gz`，SHA-256 `912afa237510ae542a7733998eb18a12bcda35ab6729c8e2ddb43e8d0ebab007`。核验该版本归档发现根目录 `LICENSE`、`talloc.c` 与 `talloc.h` 明确采用 GNU LGPL 3.0 或更高版本；完整 LGPL 3.0 与其引用的 GPL 3.0 正文列于 `native/LICENSE-talloc`，GPL 正文单独列于 `native/LICENSE-GPL-3.0`。这是上游代码许可与 Termux 包元数据的差异，需保留该差异供发行审查，不应把源代码说成只采用 GPL-3.0。Termux 构建脚本：<https://github.com/termux/termux-packages/blob/master/packages/libtalloc/build.sh>；源码版本信息与该包脚本对应。Termux 二进制包 URL 与 SHA-256 见锁文件。重建该 Termux 二进制须使用匹配的 Termux 包脚本/构建系统和相关补丁；锁文件同样未记录其确切 Termux 仓库提交号及补丁快照。
- **libandroid-shmem 0.7**，Termux 二进制包，Termux 元数据标注 BSD 3-Clause；完整许可文本见 `native/LICENSE-android-shmem`。对应源码标签 <https://github.com/termux/libandroid-shmem/tree/v0.7>，源码归档 `https://github.com/termux/libandroid-shmem/archive/refs/tags/v0.7.tar.gz`，SHA-256 `1e5ff8459bc0a8c229dd8a94b27d119987e09ef3414331c2b5ebfff20b98e867`。Termux 构建脚本：<https://github.com/termux/termux-packages/blob/master/packages/libandroid-shmem/build.sh>。Termux 二进制包 URL 与 SHA-256 见锁文件；重建 Termux 二进制须使用匹配的 Termux 包构建系统、脚本与相关补丁，锁文件未记录生成现有包的 Termux 仓库提交号/补丁快照。
- **process_runner.c** 改编自 AstrBot Android 的 MIT 许可实现，版权声明及完整许可证见 `native/LICENSE-AstrBot`。
- **Apache Commons Compress 1.27.1**，Apache-2.0，许可证正文见 `native/LICENSE-Apache-2.0`；上游 <https://github.com/apache/commons-compress/blob/rel/commons-compress-1.27.1/LICENSE.txt>。
- **Haze 1.7.3**（`dev.chrisbanes.haze:haze`），Christopher Banes 与 Haze 项目贡献者，Apache-2.0；用于玻璃主题的背景采样与模糊。许可证正文见 `native/LICENSE-Apache-2.0`，对应上游版本 <https://github.com/chrisbanes/haze/tree/1.7.3>。
- **terminal_runner.c** 改编自 AstrBot Android 的 MIT 许可 PTY 实现，保留源码版权头，完整许可见 `native/LICENSE-AstrBot`。
- **Coil 3.6.3**，Apache-2.0，用于本机图片及 GIF 解码；网络媒体先由应用按来源权限下载到受限缓存。
- **CodeMirror 6、xterm 6、Prettier、sql-formatter 及其依赖**：离线编辑器与终端资源由 `studio/package-lock.json` 锁定，运行 `npm ci && npm run build` 重新打包。实际进入资源包的各 npm 包完整许可证汇总在 `app/src/main/assets/studio/THIRD_PARTY_LICENSES.txt`，构建时自动生成，另保留 esbuild 生成的 legal 文件。

上述 Termux 包的可复核发行来源是 `runtime/sources.lock.json` 所锁定、按架构列出的 `.deb` URL 与 SHA-256；脚本可校验并提取这些包。Termux 包的源码归档、版本与上游哈希见各包的 Termux `build.sh` 及上述说明。由于锁文件没有 Termux 包的源码仓库提交 ID、补丁集或构建日志，仅凭仓库当前文件不能精确复现已有 Termux `.deb`；完整复现需找到生成该锁定 `.deb` 的 Termux 仓库修订版和配套补丁后，使用 Termux 构建系统构建，再运行 `scripts/prepare_runtime.py` 组装本应用资产。不得将运行本仓库脚本描述为从上游源重建 Termux 二进制。

## 安装时下载的上游软件

- Ubuntu Base 24.04.3：Canonical 官方镜像，`runtime/sources.lock.json` 有各架构 URL 与 SHA-256；Ubuntu 发行包保留各自版权与许可。
- Node.js 22.23.5：Node.js 官方发行资产，MIT 许可，URL 与 SHA-256 见锁文件。
- JiuLi 框架：`HL-z7/JiuLi` 的 `release` 分支，遵循该上游仓库的许可。

这些资产不会在 APK 构建阶段静默安装；运行环境仅在用户触发后下载与校验。
