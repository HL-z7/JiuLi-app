<div align="center">
  <img src="./assets/jiuli-app-icon.svg" width="144" alt="JiuLi App icon" />
  <h1>JiuLi App</h1>
  <p><strong>把 JiuLi 框架装进口袋里的原生 Android 控制台、消息中心与移动工作台。</strong></p>
  <p>
    <a href="https://github.com/HL-z7/JiuLi-app/releases/latest"><img src="https://img.shields.io/github/v/release/HL-z7/JiuLi-app?display_name=tag&label=release" alt="Latest release" /></a>
    <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+" />
    <img src="https://img.shields.io/badge/Kotlin-2.x-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin" />
    <img src="https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
    <a href="./LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-blue" alt="Apache 2.0" /></a>
  </p>
  <p>
    <a href="https://github.com/HL-z7/JiuLi-app/releases/latest"><strong>下载最新 APK</strong></a>
    ·
    <a href="https://hlz7.com/jiuli/app/"><strong>App 介绍</strong></a>
    ·
    <a href="https://hlz7.com/jiuli/app-install/"><strong>安装指南</strong></a>
    ·
    <a href="https://github.com/HL-z7/JiuLi"><strong>JiuLi 框架</strong></a>
  </p>
</div>

JiuLi App 是 [JiuLi](https://github.com/HL-z7/JiuLi) 框架的原生 Android 客户端，使用 Kotlin、Jetpack Compose 与 Material 3 编写。它把环境部署、运行控制、日志终端、文件编辑、插件与数据库维护、账号管理、协议消息和独立 AI 助手放进一套移动端界面，适合随时查看框架状态、处理告警和维护运行中的机器人。

App 不会内置 QQ 账号、访问令牌或模型密钥。JiuLi 环境、OneBot 11、NapCat/NC、icqq-web 和第三方 AI 服务都由用户自行配置；所有运行时下载都会在用户明确触发后执行，并校验固定来源与 SHA-256。

| 你想做的事 | JiuLi App 提供什么 |
| --- | --- |
| 在手机上部署和维护 JiuLi | 一键安装环境、共享工作区、启停与重启、Node 堆配置、运行诊断 |
| 随时查看机器人在做什么 | 仪表盘、彩色日志、交互 stdin、独立 PTY 终端、历史会话与全屏阅读 |
| 不打开电脑也能处理配置 | 文件管理、原生代码编辑器、插件市场、锅巴配置、SQLite/Redis 与 Git 版本管理 |
| 在一个客户端里收发消息 | OneBot 11、NapCat/NC、icqq-web 统一消息适配层，支持富媒体、引用、合并转发、戳一戳与管理操作 |
| 框架故障时仍能排障 | 与框架分离的 AI 助手、功能知识树、上下文用量、权限控制和工具链调用 |

> 当前版本：**0.13.0** · 最低支持 Android 8.0（API 26） · 下载与更新记录见 [GitHub Releases](https://github.com/HL-z7/JiuLi-app/releases/latest)。

## 目录

- [核心能力](#核心能力)
- [消息与协议](#消息与协议)
- [工作区与共享文件夹](#工作区与共享文件夹)
- [内置 AI 助手](#内置-ai-助手)
- [安装与首次使用](#安装与首次使用)
- [安全边界](#安全边界)
- [从源码构建](#从源码构建)
- [自动构建与发布](#自动构建与发布)
- [项目结构](#项目结构)
- [已知限制](#已知限制)
- [参与贡献](#参与贡献)
- [鸣谢](#鸣谢)
- [开源许可证](#开源许可证)

## 核心能力

### 0.13.0 更新

- 日志默认黑底，支持预设色与自定义色值。日志、全屏日志和终端共享各自保存的字号设置。
- 外观提供关闭、轻柔、标准和明显四档动效。工作台、助手设置、文件预览、日志和聊天展开区增加过渡。
- App 启动时检查稳定版，设置及更新入口显示未读红点。查看更新页后记录已读，更新检查与 APK 下载分开。
- App 更新默认代理为 `https://v4.gh-proxy.org/`，既有手动配置保留，私库使用默认代理时改为直连。
- 左右滑动均可引用。消息与引用使用独立圆角描边。区分长消息与合并转发，并尝试从展开内容恢复图片预览。

### 0.12.0 更新

- 本机锅巴配置和沙盒使用App自有框架桥接，无需安装icqq-web。启动框架后可扫描guoba.support.js、读取与保存Schema表单、执行规则匹配和模拟消息、查看捕获结果；升级App后重启框架生效。
- 桥接随App启动注入，通过应用私有目录交换请求，不增加公网端口。沙盒执行真实插件链，不能隔离插件自身的文件和网络副作用；操作超时后应核对状态，不重复提交写操作。
- 工作台顶部改为紧凑标签，扩大插件列表空间。打开市场自动载入索引，名称可直接预览README；安装支持直连/HTTPS GitHub仓库代理、分支、标签、提交。私库凭据拒绝经第三方仓库代理发送。
- 版本页展示分支标签、提交时间线和工作区差异，切换本地分支会保留分支身份；历史提交与标签使用分离提交方式。
- 仪表盘增加设备、Android、架构、系统内存、电池、App/框架版本、运行时长、协议连接与配置概览。
- Markdown两三列表格自动适应可用宽度、正文自然换行；上下文改为可点击的百分比圆环，百分比表示App历史字符预算占用，接口实际Token数据仍在详情中。
- 消息列表显示按连接隔离的未读计数，打开会话清零；新增气泡旁+1与聊天显示设置。OneBot/NapCat可读取实际登录账号，并快速填写本机常用地址。数据库识别.sq3，并可通过本机桥接编辑Redis。

### 0.11.0 更新

- 助手新增独立供应商列表，支持查看、编辑、删除和切换；已读取的模型列表加密缓存，并提供模型与思考强度快捷入口。
- 用量面板显示接口实际报告的输入、输出、缓存命中和平均 Token 速度，以及会话轮数、正文长度和脱敏请求上下文。接口未提供的字段显示未知，不使用估算值冒充实际用量。
- 文件页新增文件/文件夹的新建、重命名、置顶、移动、复制及回收站。回收站支持多选恢复和永久清理；固定工作区根目录受保护，同名目标不覆盖。
- 插件市场点击“选择安装”直接打开安装面板。缺少本机环境时明确提示；安装插件不要求启动框架，本机文件安装要求框架与交互终端停止。
- 插件 Markdown 使用原生排版渲染标题、列表、表格、引用、代码高亮、链接和 HTTPS 图片。
- 工作台新增插件/框架配置中心和远程插件沙盒。可读取服务端 Schema 表单、编辑 JSON、匹配规则、模拟群聊/私聊并查看捕获结果；服务端沙盒依赖已加载插件，不能当成操作系统安全隔离。
- 数据库增加分层文件树与远程记录编辑工具；版本管理增加仓库多选、批量检查/更新及分支标签快捷选择。
- 聊天输入重排为六个常驻入口，新增内嵌相册、多工具展开区、本地音频、文件扩展上传和合并转发编辑器。
- Markdown 消息和常见键盘按钮改为原生显示；文本按钮发送前预览确认，链接按钮仅打开网页，依赖协议回调的按钮保留内容查看而不伪造执行成功。
- 群详情改为底部面板，提供头像成员网格、搜索、群管理、禁言名单、本机免打扰和聊天缓存入口。消息通知受系统授权和连接存活状态限制，免打扰保留 @我/@全体提醒。

### 原生 Android 工作台

- Kotlin、Jetpack Compose 与 Material 3 原生界面，支持 Android 8.0（API 26）及以上。
- 首页、消息、助手、环境、文件、设置六个常驻入口；底部导航悬浮在内容之上，列表可以穿过并显示在其后方。
- 手机使用底部导航，宽屏自动调整布局；切换页面时保留滚动位置、筛选条件和会话草稿。
- 首页集中展示本机或远程连接状态、框架启停、实际应用内存、可用存储、运行时长和常用入口。
- 仪表盘会记住上次选择的本机或远程连接，框架启动失败时直接展示可操作的错误信息。

### 环境安装与运行控制

- 进入 App 后单独触发运行环境安装，安装前可选择共享文件夹。
- 以步骤卡片显示下载、校验、解包、组装和初始化进度，并提供可筛选、暂停跟随、复制、分享和全屏查看的安装日志。
- 首次安装可选 Ubuntu 24.04 或 Debian 13。已有或尚未装完的环境会沿用原系统，可以修改镜像后继续安装。
- APT 可选官方、清华、中科大、上海交大或自定义 HTTPS 源。启用自动换源时，软件包索引或下载失败会尝试下一个源。软件包仍由发行版签名校验。
- 系统镜像支持自定义下载地址，必须与所选系统、版本及架构的固定 SHA-256 一致。Termux PRoot 和 Node.js 也使用固定校验值。
- 安装后可启动、停止和重启框架，调整 Node.js 堆上限，查看状态与诊断信息。
- 「环境维护」提供框架快进更新、APT 快捷换源、已安装与候选依赖版本检查，以及基础依赖、FFmpeg 和 Debian Chromium 的安装或更新。换源验证通过后，独立终端也会使用新源。
- 卸载会保留内部框架项目和共享目录中的资料。清理旧 Linux 系统后可重新选择 Ubuntu 或 Debian，安装时自动恢复项目并重新安装 Node 依赖。框架目录外的系统配置、已安装的软件包和浏览器需要在新环境中重新设置。
- 框架运行进程由 Android 前台服务托管，退出界面后可继续运行。
- 支持本机运行和已保存的 icqq-web 远程管理连接；两种目标状态分开保存。

### 日志与交互终端

- 运行日志与命令终端使用独立页面和数据流，不再把 Shell 命令混入框架日志。
- 日志支持 INFO、DEBUG、TRACE、WARN、ERROR 等级别着色、筛选、暂停跟随、换行切换、字号缩放、全屏、选择和复制。
- 日志输入框用于向运行中的框架 stdin 发送交互内容。
- 独立 PTY 终端支持真实交互、方向键、Tab、Ctrl+C、Ctrl+D、历史输入回填、滚动和自由复制。
- 若 APT 等待确认，可通过终端输入框回复。要安装 Chromium，可在 Debian 环境中使用其 APT 软件包。Ubuntu 24.04 的 Chromium 过渡包依赖 Snap，PRoot 无法提供 Snap 所要求的系统服务。
- 终端保留加密历史快照，可重新打开、查看和删除；大量输出使用增量追加，避免整屏重建和视口跳回底部。
- 日志和终端都支持放大、缩小、恢复字号及专注模式。
- 终端和运行日志默认黑底，颜色分别保存。点调色板可选择色样或用色相、饱和度和亮度滑杆预览。

### 文件、编辑器与存储

- 浏览 App 私有运行目录或用户授权的共享文件夹，支持路径面包屑、搜索、排序、隐藏文件、网格与列表布局。
- 在「文件 → ⋮ → 系统文件访问」启用入口后，从 Android 系统文件选择器的侧栏选「JiuLi」，可直接查看和编辑本机框架的已有文件。框架运行时可保存普通文件，写回时发现原文件有变化会在同目录保留外部编辑稿。正在使用的数据库应由数据库工具修改。无需配置共享目录，关闭入口后旧链接失效。
- 集成离线代码编辑器，提供行号、语法高亮、浅色/深色主题、搜索替换、全选、复制、撤回/重做和外部编辑器打开。
- 支持双指缩放；手势期间只变换绘制层，松手后提交字号，避免持续重建编辑器造成卡顿。
- 文件与文件夹支持新建、重命名、移动、复制、置顶和移到回收站；回收站可多选恢复和永久删除。
- JSON、JavaScript、TypeScript、YAML、HTML、CSS、Markdown、SQL 等格式支持代码格式化。
- 文本预览和编辑设置独立大小上限；二进制、非法 UTF-8 和超大文件会提示改用外部应用。
- 编辑保存前检查文件版本冲突并保留最近备份。
- 存储页分开统计更新包、媒体、导出缓存、APT 软件包与索引、Linux 临时文件、日志、背景、备份及回收站。运行中的框架或终端占用文件时，页面会显示清理限制。

### 插件、数据库与版本管理

- 插件页提供已安装、市场、文档和回收站视图。
- 支持 HTTPS Git 仓库安装、指定历史版本、私有仓库认证、更新、分支/标签/提交切换和恢复检查点。
- 可查看插件根目录及子目录中的 Markdown 文档。
- 卸载先移入回收站，支持多选恢复或永久清理；恢复不会覆盖同名目录。
- SQLite 工作台支持文件、表、索引、视图、分页、搜索排序、只读 SQL、结构检查、备份恢复和 CSV 导出。
- 数据库写入使用参数绑定和整笔事务，破坏性操作会要求确认并在恢复前保留备份。
- 版本页可查看框架与插件 Git 历史、分支、标签、差异和更新检查点。
- 账号页管理本机或远程协议连接，支持连接诊断、账号状态、二维码登录、验证、退出和部分 icqq-web 账号管理接口。

### 外观与移动体验

- 内置暖纸工作台和液态玻璃两套设计语言，支持浅色、深色和跟随系统。
- 可自定义主色、背景图、裁剪比例、缩放位置、玻璃透明度、模糊半径和动效强度。
- 背景使用渐变、噪点和缓慢位移动画；Android 12 以下会降级为较高不透明度、边框与高光，避免不支持的模糊崩溃。
- 支持自定义开屏背景、裁剪预览和过渡动画；减少动效时自动跳过复杂动画。
- App 自带封面、开屏图标与中心晶体八节点图案，不依赖外部图片资源完成基础主题。

## 消息与协议

消息页使用统一的会话和消息兼容层，当前支持：

- **OneBot 11**：HTTP API 发送动作，正向 WebSocket 接收事件。
- **NapCatQQ / NC 兼容服务**：使用 OneBot 11 标准接口，扩展能力取决于服务端实现。
- **icqq-web**：面板 API 与 WebSocket，可读取在线账号、历史记录、头像和账号诊断信息。

主要聊天能力包括：

- 群聊与私聊会话、搜索、筛选、置顶和本机备注。
- 头像、昵称、时间分组、引用预览、未读状态和新消息定位。
- 文字、图片、GIF、语音、视频、文件和合并转发消息的显示。
- 文字、图片、GIF、引用、@、QQ 表情、本地表情库、合并转发、戳一戳和群文件发送入口。
- 拍照、录音附件、批量图片、群成员、聊天记录搜索和标准消息段编辑器。
- 撤回、复读、成员禁言、全员禁言、群名片、管理员设置、踢人和退群等协议支持的管理操作。
- 表情包的导入、保存、搜索、重命名、删除和导出；不依赖 QQ 收藏接口。
- 原始 JSON/XML、音乐、位置和其他消息段的内容查看器。

协议端需要提前运行并完成 QQ 登录。App 不模拟 QQ 登录，也不保证某个第三方协议端长期可用。OneBot 标准之外的群文件、历史消息、戳一戳和账号管理能力取决于服务端接口；不支持时会显示协议错误，不会假装执行成功。

访问令牌和私有仓库密钥使用 Android Keystore AES-GCM 加密保存。本机和内网 HTTP 需要显式开启；编辑连接地址后会清除原有的明文网络授权。

## 工作区与共享文件夹

用户可以通过 Android 系统文件夹选择器授权一个目录。App 会在其中创建：

```text
JiuLi/
  config/
  data/
  plugins/
```

这些文件可以由质感文件等系统文件管理器查看。共享文件夹是同步副本，并非 Linux rootfs 的实时挂载点：

- 安装成功后导出初始配置和插件。
- 启动框架前导入共享目录中的改动。
- 框架停止或退出后导出运行目录中的更新。
- 服务停止时也可以手动执行双向同步。
- `.git`、`node_modules` 和符号链接不参与共享同步。
- 两侧同时修改同一文件时会中止并提示核对，不使用旧文件覆盖新编辑或 Git 更新。
- 文件管理中的移动、重命名与删除只影响当前所选来源；旧路径有防复活标记，另一侧旧副本不会自动覆盖回来。另一侧仍存在的旧副本可以手动核对与清理。
- 同步保存最后一致内容哈希，单文件、单次同步、条目数和目录深度均有限制。

管理插件或手动同步目录前应先停止框架和交互终端。编辑运行目录里的普通文件时，框架可以继续运行。共享目录中的配置与插件数据仍是明文，应选择可信的存储位置。

## 内置 AI 助手

AI 助手独立于 JiuLi 框架运行。即使框架无法启动，也可以使用历史会话、功能知识树和已配置的独立工作区进行排障。

任务失败后可从「继续任务」恢复。已完成的工具结果会随会话保存，未确认结果的操作会标记为待核对。

### 接口格式

- OpenAI Chat Completions
- OpenAI Responses 原生格式
- Anthropic Messages

支持普通与流式回复、工具参数增量、工具结果回传、思考摘要和接口返回的私有思考签名。认证方式包括格式默认、Bearer、`x-api-key`、无鉴权及自定义请求头。

内置连接预设覆盖 OpenAI、Anthropic、DeepSeek、通义千问和硅基流动；填写地址和密钥后可以读取服务端实际可用模型。接口可填写根地址、`/v1` 前缀或完整请求路径。已保存供应商在独立列表中查看、编辑和切换，模型与思考强度可从聊天顶部快捷调整。

上下文与用量面板按接口报告统计 Token、缓存读取和输出速度。累计输入含每轮重复发送的历史，速度按输出 Token / 请求总耗时计算，包含网络等待和思考。最近请求快照只保留在本次运行内存中，显示系统指令、历史和工具定义；密钥已脱敏，私有推理签名不展示。接口没有报告的字段显示未知。

### 权限等级

| 权限 | 文件修改 | 命令与管理操作 |
| --- | --- | --- |
| 只读诊断 | 禁止 | 禁止 |
| 逐次确认 | 每次确认 | 每次确认 |
| 工作区编辑 | 当前工作区自动执行 | 仍需确认 |
| 完全控制 | 自动执行 | 自动执行，仍受 Android 授权范围限制 |

权限由运行时检查，不依赖模型自行遵守。切换连接不会自动提高权限；完全控制可以在设置中撤销。

### 工具与工作区

助手目前提供 33 种工具，覆盖：

- 页面导航、功能知识检索、运行状态和脱敏日志。
- 文件浏览、读取、新建、精确替换、搜索和备份。
- 独立工作区、框架工作区及用户授权的 SAF 工作区。
- 前台和后台命令、任务结果、取消及命令历史。
- 插件清单、Markdown 文档、安装、回收站恢复。
- Git 状态、分支、标签、更新检查和版本切换。
- SQLite 结构、查询和备份。
- 网页 HTTPS 读取、任务计划、向用户提问和同工作区会话搜索。
- 外观读取与修改、框架堆配置及启停请求。

文件和命令都受工作区边界、符号链接拒绝、并发修改检查和 Android 文件授权约束。凭证、模型密钥和访问令牌不会写入 AI 会话明文。

## 安装与首次使用

### 使用发布 APK

1. 登录有权访问本仓库的 GitHub 账号，打开 [Releases](https://github.com/HL-z7/JiuLi-app/releases/latest)。
2. 下载 `JiuLi-<版本>.apk` 和同名 `.sha256` 文件。
3. 校验 SHA-256 后安装 APK。覆盖安装应使用同一签名证书。
4. 如需使用普通文件管理器维护配置和插件，在设置或首次安装时授权共享文件夹。
5. 在「环境」页显式触发框架环境安装。
6. 在「消息」页添加 OneBot 11、NapCat/NC 或 icqq-web 连接。
7. 如需 AI，在「助手」的接口设置中填写第三方服务地址、密钥和模型。

本仓库目前为私有仓库，App 内检查更新和下载 Release 需要能够访问该仓库的 GitHub 凭据。不要把个人令牌发送给下载代理或其他第三方。

更新页优先显示最新版和安装操作，旧版本可展开查看。可开启「下载完成后跳转安装」，APK 校验通过且 App 位于前台时会打开 Android 安装页。安装来源授权和安装确认由系统处理。建议配置自己的 GitHub 访问令牌，以减少匿名 API 限流。

### 使用源码

需要 JDK 17、Android SDK 37 和项目自带的 Gradle Wrapper。第一次构建需要访问 Google Maven、Maven Central 和 Gradle 分发服务器。

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
```

生成的调试 APK：

```text
app/build/outputs/apk/debug/app-debug.apk
```

首次安装运行环境会下载所选的 Linux 系统镜像、APT 软件包和 Node.js 资产，并从 GitHub 获取 JiuLi `release` 分支。所有下载都必须由用户操作触发。

- 环境 → 环境维护 → 框架浏览器可以一键安装截图所需的浏览器。Debian 使用 APT Chromium，Ubuntu 使用经 SHA-256 校验的 Chrome for Testing 无头构建。框架下次启动时把浏览器路径交给 Puppeteer。
- 设置 → GitHub 下载加速可为本机插件市场、公开仓库和文档启用代理。默认关闭，留空沿用 App 更新代理。Git 克隆代理必须支持 Git over HTTPS，自动代理不可用时会尝试直连。私库凭据走原仓库直连。
- 设置 → App 更新与下载源 → 选择历史版本可下载并导出已验证的旧 APK。自动打开系统安装页只用于版本号更高的同签名安装包。

## 安全边界

- QQ、OneBot、icqq-web 和 AI 服务均可能接收账号、消息与工作区内容，请先阅读对应服务端的隐私政策。
- App 不内置个人 GitHub Token、API Key、QQ 密码或模型订阅。
- App 偏好中的敏感值使用 Android Keystore 加密；日志会对已知密钥进行脱敏。
- 私有 Git 凭据只通过受限 stdin 传给 Git，不进入仓库 URL、命令行参数或普通日志。
- 消息历史按协议类型、端点和机器人身份隔离，以 AES-GCM 加密后保存到 SQLite。
- 清理只影响 App 本机缓存；重新从服务端读取时，已清理的远程历史可能再次出现。
- 完全控制权限允许 AI 自动编辑已授权文件并执行命令。只应连接可信模型与接口，并定期检查工具记录。
- 「完全控制」不能突破 Android 已授予的目录范围，也不能绕过系统沙箱。
- 共享文件夹、Linux rootfs 之外的用户副本和导出文件可能保持明文；安全清理取决于存储提供方。

安全问题请避免在公开 Issue 中附带访问令牌、完整配置、聊天记录或未脱敏日志。

## 从源码构建

### 调试构建

```bash
./gradlew :app:testDebugUnitTest \
  :app:lintDebug \
  :app:assembleDebug \
  :app:assembleDebugAndroidTest
```

### Release 构建

CI 通过环境变量配置签名：

```text
ANDROID_SIGNING_STORE_FILE
ANDROID_SIGNING_STORE_PASSWORD
ANDROID_SIGNING_KEY_ALIAS
ANDROID_SIGNING_KEY_PASSWORD
```

不要提交 keystore、密码、Local.properties 或 APK。Release 工作流会恢复签名文件、构建 APK、执行 `apksigner verify`，并在任务结束时删除临时密钥文件。

### 设备测试

先安装 App 和 `androidTest` APK，再运行：

```bash
adb shell am instrument -w -r \
  com.hlz7.jiuli.test/com.hlz7.jiuli.protocol.MessageHistoryStoreInstrumentation

adb shell am instrument -w -r -e features true \
  com.hlz7.jiuli.test/com.hlz7.jiuli.protocol.MessageHistoryStoreInstrumentation

adb shell am instrument -w -r -e advanced true \
  com.hlz7.jiuli.test/com.hlz7.jiuli.protocol.MessageHistoryStoreInstrumentation
```

可选的 `livePanel` 测试要求使用隔离的本地 icqq-web 测试面板和虚拟账号，不能连接真实用户账号。`console` 检查还需要隔离面板的配置插件、沙盒事件桩与测试 AI 接口，用于验证真实路由、Token 用量和供应商保存；该检查会写入模拟器的测试配置与会话，必须在专用测试设备执行。

## 自动构建与发布

`.github/workflows/android.yml` 提供以下流程：

- Pull Request：运行 JVM 测试、Debug Lint，并编译调试 APK 和设备测试 APK。
- `main` 上的应用相关变更：检查通过后构建签名 Release APK、验证签名并发布 GitHub Release。
- Release 附件：`JiuLi-<版本>.apk`、`.apk.sha256` 和 `release.json`。
- 版本机器人：未发布版本沿用现有 `versionName`；版本已有标签时自动增加 patch 与 `versionCode`。
- 手动发版：Actions → Android build and release → Run workflow，可选择 `patch`、`minor` 或 `major`。
- 只为文档等非应用文件提交时，不重复生成 APK。

工作流默认只读权限，只有发布任务获得当前仓库的内容写权限。Action 固定到提交 SHA，Dependabot 每周检查 Actions 更新。发布任务使用原子推送同时更新主分支版本提交和标签；构建期间若主分支前进，旧任务会拒绝发布。

## 项目结构

```text
app/src/main/java/com/hlz7/jiuli/
  ai/         AI 协议、工具、工作区、任务和加密存储
  protocol/   OneBot 11、NapCat/NC、icqq-web 兼容层及消息管理
  runtime/    环境安装、PRoot、进程托管、日志、终端、GitHub 下载
  ui/         Compose 页面、主题、玻璃组件、富消息与编辑器入口
  service/    前台运行与后台服务

app/src/main/assets/
  runtime/    内置运行资产清单
  studio/     离线 CodeMirror、xterm、格式化器及第三方许可证

native/       PRoot 依赖、进程/PTY 托管源码与许可证
runtime/      固定下载来源和 SHA-256 锁文件
scripts/      运行时组装、来源锁定、发布与自动化脚本
studio/       离线编辑器前端源码与锁文件
```

修改 `src/**` 后至少运行相关单元测试、Lint 和 APK 编译。涉及安装、进程、协议、数据库或加密的改动还应运行对应设备测试。

## 已知限制

- 本项目需要用户自己的 QQ 协议端、JiuLi 环境和模型服务；仓库不会替你提供这些账号或凭据。
- 第三方协议端可能停更、变更接口或限制扩展功能。OneBot 标准之外的能力不能保证通用。
- icqq-web、NapCat/NC 和自定义 GitHub 镜像都要由用户确认来源、版本、权限与 SHA-256。
- 自动化测试覆盖隔离协议服务、面板接口、消息持久化和主要 UI 流程；真实 QQ 账号、付费模型、实体相机与麦克风仍需实际设备验证。
- SAF 共享文件夹不是实时双向挂载，Linux 权限、符号链接和 `node_modules` 不参与同步。
- PRoot 和 Android 内核限制可能影响部分 Linux 程序；不同厂商的省电策略也可能终止后台服务。
- App 完全控制权限只能操作 Android 已授权范围，不能替代系统 root。
- 私有仓库、私有 Git 仓库和部分媒体 URL 需要用户自行提供有效凭据。

## 参与贡献

提交改动前请：

1. 保持 Kotlin/Compose 原生实现和现有主题组件风格。
2. 不提交密钥、聊天数据、用户目录、运行时下载、APK 或仅用于本地验证的文件。
3. 为协议、加密、文件边界、数据库或版本逻辑补充有意义的测试。
4. 用实际测试结果说明改动范围；真实账号或付费服务未测试时明确写出。
5. 参考项目只作为行为与设计研究输入，引入其代码前必须核对许可证并更新 `NOTICE` 与第三方许可文件。

Issue 应包含 App 版本、Android 版本、设备架构、协议类型和脱敏后的错误信息。不要公开 QQ 号、Token、Cookie、API Key、私库地址或完整聊天记录。

## 鸣谢

感谢以下项目、维护者和社区提供的公开实现、协议文档、运行时与设计参考。这里的鸣谢不改变各项目自己的许可证。

### 核心项目与产品参考

- [HL-z7/JiuLi](https://github.com/HL-z7/JiuLi)：JiuLi 框架、运行方式、配置与管理能力。框架采用 GPL-3.0，App 在运行时单独安装并调用该上游项目。
- [JunWan666/astrbot-for-android](https://github.com/JunWan666/astrbot-for-android)：Android 运行环境、进程与 PTY 托管的公开实现。相关 C 代码按上游 MIT 许可保留版权与许可。
- [ccch1mneyyy/dsh-Go](https://github.com/ccch1mneyyy/dsh-Go)：AI 工作区、工具记录、确认交互和移动端产品设计参考。上游采用 AGPL-3.0；本仓库没有将其作为依赖打包。
- [fox-glaze/hl-icqq-web](https://gitee.com/fox-glaze/hl-icqq-web)：icqq-web 面板接口、账号、消息与群管理行为参考。具体使用遵循该仓库最新许可与服务端授权。
- [AstrBot](https://github.com/AstrBotDevs/AstrBot)：机器人框架和 Android 生态的重要参考。
- [OneBot 11](https://github.com/botuniverse/onebot-11)：消息段、HTTP API 和事件协议标准。
- [NapCatQQ](https://github.com/NapNeko/NapCatQQ)：OneBot 11 协议端与 QQ 适配生态。

### 运行时与系统工具

- [Termux Packages](https://github.com/termux/termux-packages)、[Termux PRoot](https://github.com/termux/proot)：PRoot、libandroid-shmem 和 libtalloc 的 Android 构建与兼容支持。
- [Ubuntu Base](https://cdimage.ubuntu.com/ubuntu-base/)：Linux rootfs 基础镜像。
- [Termux PRoot Distro](https://github.com/termux/proot-distro)：可选的 Debian 13 系统镜像。
- [Node.js](https://nodejs.org/)：框架运行环境。

### Android 与开发库

- [Kotlin](https://kotlinlang.org/)：App 主要开发语言。
- [AndroidX 与 Jetpack Compose](https://developer.android.com/jetpack)：原生 UI、生命周期与应用基础组件。
- [Haze](https://github.com/chrisbanes/haze)：液态玻璃主题的背景采样与模糊。
- [Coil](https://github.com/coil-kt/coil)：图片与 GIF 解码。
- [OkHttp](https://github.com/square/okhttp)：HTTP、WebSocket、下载与协议连接。
- [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/)：压缩包处理。

### 编辑器与终端资源

- [CodeMirror](https://codemirror.net/)：离线代码编辑器、搜索和语法高亮。
- [xterm.js](https://xtermjs.org/)：终端显示与交互。
- [Prettier](https://prettier.io/)：Web 与文档代码格式化。
- [sql-formatter](https://github.com/sql-formatter-org/sql-formatter)：SQL 格式化。

完整 npm 依赖和许可证正文位于 `app/src/main/assets/studio/THIRD_PARTY_LICENSES.txt`。原生运行时、下载软件与开发依赖的版本、来源和许可见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) 及 `native/LICENSE-*`。

## 开源许可证

本项目原创的 Kotlin、Compose、脚本和文档采用 **Apache License 2.0**。完整正文见 [`LICENSE`](LICENSE)，版权与再分发说明见 [`NOTICE`](NOTICE)。

你可以依照 Apache-2.0 使用、修改和再分发本项目原创代码，但必须保留许可证、版权和 NOTICE，并遵守第三方组件的额外要求。

第三方代码、二进制与运行时资产继续采用各自许可证，包括但不限于：

- PRoot：GPL-2.0。
- libtalloc：上游 LGPL-3.0-or-later；现有 Termux 包元数据与上游许可证存在声明差异，详见第三方说明。
- AstrBot Android 的进程与 PTY 代码：MIT。
- Commons Compress、Haze、Coil、OkHttp、AndroidX、Kotlin 等：Apache-2.0。
- libandroid-shmem：BSD-3-Clause。
- CodeMirror、xterm.js、Prettier、sql-formatter 及其 npm 依赖：以随包生成的全部许可证文本为准。
- JiuLi 框架：GPL-3.0，由用户在运行时单独获取。

Apache-2.0 只适用于本项目有权许可的原创内容，不会重新许可任何第三方组件。分发包含 GPL、LGPL、MIT、BSD 或其他组件的 APK、二进制或资源包时，必须同时满足相应许可证的源码、通知、署名和再分发条件。参考项目中的界面或功能概念不自动成为本项目代码；如果未来合入其实际源码，必须在该次贡献中一并更新许可证和 NOTICE。
