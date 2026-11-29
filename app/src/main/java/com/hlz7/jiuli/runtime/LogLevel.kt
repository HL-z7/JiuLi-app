package com.hlz7.jiuli.runtime

enum class LogLevel {
    ERROR, WARN, INFO, MARK, DEBUG, TRACE, TEXT;
    companion object {
        private val level = Regex("(?i)(?:^|[\\s\\[])(FATAL|ERROR|WARN|WARNING|INFO|MARK|DEBUG|TRACE)(?:[\\s\\]:]|$)")
        fun of(line: String): LogLevel = when (level.find(line)?.groupValues?.get(1)?.uppercase()) {
            "ERROR", "FATAL" -> ERROR
            "WARN", "WARNING" -> WARN
            "INFO" -> INFO
            "MARK" -> MARK
            "DEBUG" -> DEBUG
            "TRACE" -> TRACE
            else -> when {
                line.contains("失败") -> ERROR
                line.contains("完成") || line.contains("通过") -> MARK
                else -> TEXT
            }
        }
    }
}
