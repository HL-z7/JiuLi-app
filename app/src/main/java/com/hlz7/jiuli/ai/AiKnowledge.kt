package com.hlz7.jiuli.ai

data class KnowledgeNode(val id: String, val branch: String, val title: String, val route: String, val body: String)

/** Versioned, searchable product knowledge. Real local files/logs take precedence over these notes. */
object AiKnowledge {
    val nodes = listOf(
        KnowledgeNode("dashboard", "应用 / 运行", "仪表盘与本机／远程", "home",
            "首页选择本机或已配置的 icqq-web 远程源；选择会保存。启动、停止和重启在首页。本机框架与远程协议面板是不同服务。远程仪表盘只支持 icqq-web 管理接口。"),
        KnowledgeNode("environment", "应用 / 运行", "环境安装与启动失败", "environment",
            "环境页提供独立安装进度、日志和协议安装。先检查运行环境是否已安装，再看日志。框架启动前需要结束交互终端和文件同步。不要自动重装或删除运行数据。"),
        KnowledgeNode("terminal", "应用 / 运行", "交互终端和运行日志", "environment",
            "运行日志里的输入发送给框架 stdin；交互终端是真正持久 PTY，可执行 shell 命令，当前目录默认 /root/jiuli。新建会话等待时可取消。终端支持历史、选字复制、字号和全屏。命令执行与框架 stdin 不可混为一谈。"),
        KnowledgeNode("workspace", "应用 / 文件", "共享目录与安装目录", "files",
            "设置或环境页选择共享目录，框架仍在应用内部 Linux 文件系统执行；共享目录是 config/data/plugins 的导入导出副本。停止框架和终端后同步。共享副本可能不带 .git。git clone 插件应进入 /root/jiuli/plugins。"),
        KnowledgeNode("editor", "应用 / 文件", "文件编辑与恢复", "files",
            "文件页可选运行或共享来源。编辑器支持中文查找替换、格式化、高亮、撤回、行号和双指缩放。保存前会备份并检查 revision，冲突应重新读文件，不能盲目覆盖。外部编辑器通过文件页打开。"),
        KnowledgeNode("file-operations", "应用 / 文件", "文件夹操作与回收站", "files",
            "文件右侧菜单可重命名、移动、复制、置顶和移到回收站；右上菜单可新建文件和文件夹。回收站支持多选恢复和彻底删除，恢复不覆盖同名项。固定的config/data/plugins根目录不可移除。操作只影响选定来源，另一侧旧副本不会被同步自动复活。"),
        KnowledgeNode("plugin-config", "管理 / 配置", "插件与框架配置", "plugin_config",
            "配置中心通过App内置框架桥接扫描本机guoba.support.js，执行supportGuoba/configInfo，显示Schema表单和JSON；无需安装icqq-web。本机锅巴需要框架运行，原始配置文件停止后编辑。升级App后须重启框架启用桥接。保存前复查内容避免覆盖并发修改。"),
        KnowledgeNode("sandbox", "管理 / 调试", "规则匹配与插件沙盒", "sandbox",
            "本机沙盒由App内置框架桥接提供，启动本机框架即可使用，不依赖icqq-web；远程目标才使用其面板API。可匹配已加载规则、模拟群或私聊和捕获回复；插件文件网络副作用仍存在。升级App后重启框架启用。安装插件需要环境已安装且停止框架和终端。"),
        KnowledgeNode("appearance", "应用 / 设置", "玻璃、背景图与主题", "settings",
            "设置→外观：浅深色、主题色、玻璃透明度、模糊半径、自定义背景裁剪、开屏背景、减少动效、字号。Android 12 以下用高不透明度降级。底部导航允许页面内容在背后滑动。"),
        KnowledgeNode("updates", "应用 / 设置", "App 更新与下载源", "settings",
            "设置→App 更新：配置 GitHub 仓库、可选密钥和下载代理。App 更新源与 NapCat 安装源独立；私库令牌加密保存，不能放进 URL、日志或交给模型。下载包需要校验摘要。"),
        KnowledgeNode("storage", "应用 / 设置", "存储清理", "settings",
            "设置→管理存储可按下载缓存、媒体、备份、终端历史、回收站等分类清理。回收站彻底清理后无法恢复。只读诊断不应清理存储。"),
        KnowledgeNode("plugins", "管理 / 插件", "安装、历史版本与回收站", "plugins",
            "工作台→插件：市场搜索、仓库安装、更新、指定 ref、查看 Markdown 文档、Git 历史、版本切换、移到回收站、恢复与多选清理。重装先下载校验，再归档旧目录并保留 config/data/.env。缺依赖先读 package.json 与错误堆栈。"),
        KnowledgeNode("database", "管理 / 数据", "数据库编辑", "database",
            "工作台→数据库提供库表浏览、分页、只读 SQL、修改前备份和备份恢复。查询仅使用 SELECT/WITH/EXPLAIN。SQLITE_CORRUPT 先保留原文件和备份，检查文件是否截断，不直接重建。"),
        KnowledgeNode("versions", "管理 / 版本", "框架／插件版本", "versions",
            "工作台→版本管理可查看 Git 状态、分支标签、历史和检查点，切换前检查本地修改。JiuLi master 是源码，release 是预编译产物，lib/core 是构建输出。源码修改要 pnpm exec tsc；不要把 release 当源码目录。"),
        KnowledgeNode("accounts", "管理 / 账号", "账号与协议", "accounts",
            "消息页管理 OneBot 11/NapCat/icqq-web 连接；工作台账号管理使用 icqq-web 对应服务端能力。OneBot 连接需区分 HTTP action 与事件 WebSocket、正向或反向连接，核对端口、token、自身账号和手机可达地址。手机的 localhost 是手机自己。"),
        KnowledgeNode("chat", "消息 / 聊天", "图片、引用、转发与表情", "messages",
            "聊天支持文本图片、语音/文件内容、引用、@、合并转发及嵌套内容、戳一戳、撤回、资料、群成员、群文件、搜索、媒体列表、本地表情保存。不同协议支持的动作不同；不要虚构不支持的标准接口或代替用户发送测试消息。"),
        KnowledgeNode("framework", "框架 / 入门", "JiuLi 路径与命令", "files",
            "框架根目录有 package.json、jiuli、plugins、config、data。默认配置在 config/default_config，实际配置先通过 list_files 确认。CLI 有 node jiuli status、deps --dry、tune --show、list；插件 import 缺依赖可先诊断再 node jiuli deps。文档 https://hlz7.com/jiuli/。"),
        KnowledgeNode("login", "框架 / 故障", "登录超时与协议连接", "messages",
            "登录失败先查协议进程、网络和代理。坏代理可能表现为 token 过期、验证码循环、启动卡住或握手超时。先读日志和配置、确认实际服务地址，再提出修改。不要把私有令牌打印或发到诊断上下文。"),
        KnowledgeNode("ai", "助手 / 使用", "独立 AI 与工具链", "assistant",
            "助手独立保存接口、加密密钥、渠道、工作区与会话；框架未安装或停止时仍可用。支持三种接口及流式工具调用，正常任务默认不限轮数。新会话清空模型上下文但保留旧会话与工作区文件。"),
        KnowledgeNode("ai-providers", "助手 / 配置", "接口格式与连接预设", "ai_settings",
            "助手顶部供应商按钮打开已保存列表，可切换、查看和编辑。模型与思考按钮可快捷选择模型和思考强度。支持Chat Completions、Responses、Anthropic Messages及自定义认证。用量面板显示真实接口Token、缓存命中、速度、会话长度和本次运行的脱敏上下文快照；接口未返回的用量不伪造。"),
        KnowledgeNode("ai-permissions", "助手 / 配置", "权限和无限工具处理", "ai_settings",
            "设置→权限与工具，或输入栏权限标签：只读诊断、逐次确认、工作区编辑、完全控制。工作区可覆盖全局权限。完全控制自动执行已启用操作，不代表安卓Root。正常任务默认不限轮数，可设置轮数与重复失败保护，随时点停止。"),
        KnowledgeNode("ai-plans", "助手 / 任务", "计划、提问和后台命令", "assistant",
            "update_plan展示进度，ask_user等待用户回答，session_search检索同工作区会话。run_command可background=true，使用command_result读取和cancel_command停止；输入栏加号→后台任务可看记录。框架命令使用Ubuntu；独立本机工作区使用Android Shell。"),
        KnowledgeNode("warm-theme", "应用 / 设置", "暖纸工作台主题", "settings",
            "设置→外观与动效→界面主题→暖纸工作台，使用米色背景、白色卡片和蓝色重点。可继续自定义配色、深浅模式和背景图；原液态玻璃主题仍可切回。"),
    )
    fun tree() = nodes.groupBy { it.branch }.entries.joinToString("\n") { (branch, items) ->
        "$branch\n" + items.joinToString("\n") { "  ${it.id} · ${it.title} → ${it.route}" }
    }
    fun search(query: String): String {
        val words = buildList {
            addAll(query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() })
            Regex("[\\p{IsHan}]{2,}").findAll(query).forEach { match -> addAll(match.value.windowed(2)) }
        }.distinct()
        return nodes.sortedByDescending { node -> words.sumOf {
            (if (node.title.lowercase().contains(it)) 4 else 0) + (if (node.body.lowercase().contains(it)) 1 else 0)
        } }
            .filter { words.isEmpty() || words.any { word -> "$it".lowercase().contains(word) } }.take(8)
            .joinToString("\n\n") { "${it.branch} / ${it.title}\n入口：${it.route}\n${it.body}" }.ifBlank { "没有匹配项，可先读取知识树目录。" }
    }
}
