package com.hlz7.jiuli.runtime

internal enum class MaintenancePackage(
    val label: String,
    val apt: List<String> = emptyList(),
    val npm: String? = null,
    val selectedByDefault: Boolean = true,
) {
    CERTIFICATES("HTTPS 证书", listOf("ca-certificates")),
    GIT("Git", listOf("git")),
    REDIS("Redis", listOf("redis-server")),
    PYTHON("Python 3", listOf("python3")),
    BUILD("C/C++ 构建工具", listOf("make", "g++", "libatomic1", "libstdc++6")),
    PNPM("pnpm", npm = "pnpm", selectedByDefault = false),
    NPM("npm", npm = "npm", selectedByDefault = false),
    FFMPEG("FFmpeg", listOf("ffmpeg"), selectedByDefault = false),
    UNZIP("ZIP 命令行工具", listOf("unzip"), selectedByDefault = false),
    SQLITE("SQLite 命令行工具", listOf("sqlite3"), selectedByDefault = false),
}

internal data class PackageSelection(val packageId: MaintenancePackage, val version: String = "") {
    fun validate() {
        require(version.isEmpty() || (if (packageId.npm == null)
            packageId.apt.size == 1 && aptVersion.matches(version) else npmVersion.matches(version))) { "软件包版本无效" }
    }

    companion object {
        val aptVersion = Regex("[0-9][A-Za-z0-9.+:~_-]{0,119}")
        val npmVersion = Regex("[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}")
        fun decode(input: List<String>?): List<PackageSelection> {
            val parsed = if (input == null) MaintenancePackage.entries.filter { it.selectedByDefault }.map { PackageSelection(it) }
            else input.map { spec ->
                val id = spec.substringBefore('=')
                PackageSelection(MaintenancePackage.valueOf(id), spec.substringAfter('=', ""))
            }
            require(parsed.isNotEmpty() && parsed.size == parsed.map { it.packageId }.distinct().size) { "请选择至少一项，且每项仅选一个版本" }
            parsed.forEach(PackageSelection::validate)
            return parsed
        }
    }
}
