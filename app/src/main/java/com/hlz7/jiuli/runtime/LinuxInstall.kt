package com.hlz7.jiuli.runtime

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class LinuxDistribution(val label: String, val codename: String, val archive: String) {
    UBUNTU("Ubuntu 24.04", "noble", "ubuntu.tar.gz"),
    DEBIAN("Debian 13", "trixie", "debian.tar.xz"),
}

enum class LinuxMirror(val label: String, val host: String = "") {
    OFFICIAL("官方源"),
    TUNA("清华 TUNA", "mirrors.tuna.tsinghua.edu.cn"),
    USTC("中科大 USTC", "mirrors.ustc.edu.cn"),
    SJTU("上海交大 SJTUG", "mirror.sjtu.edu.cn"),
    CUSTOM("自定义"),
}

enum class EnvironmentAction(val label: String) {
    UPDATE_FRAMEWORK("更新 JiuLi 框架"),
    CHECK_PACKAGES("检查依赖与可用更新"),
    INSTALL_BASE("安装基础依赖"),
    INSTALL_MEDIA("安装 / 更新 FFmpeg"),
    INSTALL_BROWSER("安装 / 更新框架浏览器"),
    SWITCH_MIRROR("切换 APT 软件源"),
    UNINSTALL("卸载运行环境"),
}

internal const val BASE_LINUX_PACKAGES = "ca-certificates git libatomic1 libstdc++6 python3 make g++ redis-server"

internal const val UBUNTU_BROWSER_PACKAGES = "unzip fonts-noto-cjk libasound2t64 libatk1.0-0t64 libatk-bridge2.0-0t64 " +
    "libatspi2.0-0t64 libcairo2 libcups2t64 libdbus-1-3 libdrm2 libgbm1 libglib2.0-0t64 libnspr4 libnss3 " +
    "libpango-1.0-0 libx11-6 libxcomposite1 libxdamage1 libxext6 libxfixes3 libxkbcommon0 libxrandr2"

data class LinuxInstallOptions(
    val distribution: LinuxDistribution = LinuxDistribution.UBUNTU,
    val mirror: LinuxMirror = LinuxMirror.OFFICIAL,
    val customPackages: String = "",
    val customSecurity: String = "",
    val customImage: String = "",
    val fallback: Boolean = true,
) {
    fun validate() {
        if (mirror == LinuxMirror.CUSTOM) {
            checkedMirrorUrl(customPackages)
            if (customSecurity.isNotBlank()) checkedMirrorUrl(customSecurity)
        }
        if (customImage.isNotBlank()) checkedMirrorUrl(customImage)
    }

    internal fun mirrors() = if (fallback) (listOf(mirror) + LinuxMirror.entries.filter { it != LinuxMirror.CUSTOM }).distinct()
        else listOf(mirror)

    internal fun packageSources(source: LinuxMirror, abi: String): String {
        val isDebian = distribution == LinuxDistribution.DEBIAN
        val ports = abi == "arm64-v8a"
        val section = if (isDebian) "main" else "main universe"
        val path = if (isDebian) "debian" else if (ports) "ubuntu-ports" else "ubuntu"
        val main = when (source) {
            LinuxMirror.CUSTOM -> customPackages.trim().trimEnd('/')
            LinuxMirror.OFFICIAL -> if (isDebian) "https://deb.debian.org/debian" else
                if (ports) "https://ports.ubuntu.com/ubuntu-ports" else "https://archive.ubuntu.com/ubuntu"
            else -> "https://${source.host}/$path"
        }
        val security = when (source) {
            LinuxMirror.CUSTOM -> customSecurity.trim().trimEnd('/').ifBlank { main }
            LinuxMirror.OFFICIAL -> if (isDebian) "https://deb.debian.org/debian-security" else
                if (ports) main else "https://security.ubuntu.com/ubuntu"
            else -> if (isDebian) "https://${source.host}/debian-security" else main
        }
        val suite = distribution.codename
        val keyring = if (isDebian) "debian-archive-keyring.gpg" else "ubuntu-archive-keyring.gpg"
        val signed = "[signed-by=/usr/share/keyrings/$keyring]"
        return "deb $signed $main $suite $section\ndeb $signed $main $suite-updates $section\ndeb $signed $security $suite-security $section\n"
    }
}

internal fun checkedMirrorUrl(raw: String): String {
    val input = raw.trim()
    val url = requireNotNull(input.toHttpUrlOrNull()) { "请输入完整的 HTTPS 镜像地址" }
    require(input.none { it.isWhitespace() || it.isISOControl() } && url.isHttps &&
        url.username.isEmpty() && url.password.isEmpty() && url.fragment == null && url.query == null) {
        "镜像须使用 HTTPS，且不能包含凭据、空白、查询参数或片段"
    }
    return url.toString()
}
