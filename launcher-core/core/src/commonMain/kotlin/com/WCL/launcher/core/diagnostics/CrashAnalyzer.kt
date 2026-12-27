package com.WCL.launcher.core.diagnostics

/** 从游戏日志中查找崩溃原因，给出一条可操作的建议和若干行关键日志。 */
object CrashAnalyzer {
    data class Report(val advice: String, val excerpt: List<String>)

    private class Rule(val advice: String, vararg val markers: String)

    // 顺序具有意义：越具体的规则越靠前
    private val RULES = listOf(
        Rule(
            "Sodium（钠）不支持手机启动器，会主动拒绝运行。请在「Mod 管理」中删除 Sodium 及依赖它的 Mod（如 Iris）。",
            "which is not supported when using Sodium",
        ),
        Rule(
            "内存不足。请在「设置」中调大当前版本的内存，或减少 Mod 数量。",
            "java.lang.OutOfMemoryError", "Could not reserve enough space",
        ),
        Rule(
            "存在 Mod 缺少前置，或版本不匹配。请按下方提示补装或删除对应的 Mod。",
            "Incompatible mods found", "Incompatible mod set", "Mod resolution failed",
            "Missing or unsupported mandatory dependencies", "Missing mandatory dependencies",
            "requires any version of",
        ),
        Rule("同一个 Mod 安装了两份，请在「Mod 管理」中删除较旧的一份。", "DuplicateModsFoundException", "Found duplicate mods", "Duplicate mods"),
        Rule("Java 版本过低，请在「设置」中将 Java 版本改回 Auto。", "UnsupportedClassVersionError"),
        Rule(
            "某个 Mod 与当前游戏版本冲突。请删除最近安装的 Mod 后重试。",
            "MixinApplyError", "Mixin apply failed", "MixinTransformerError", "InvalidMixinException",
        ),
        Rule("画面初始化失败，请更换渲染器后重试。", "Failed to create window", "GLFW error", "Failed to initialize OpenGL", "No OpenGL context"),
    )

    private val ERROR_LINE = Regex("""Exception|Error\b|/FATAL\]|/ERROR\]|^Caused by|requires|Missing""")

    fun analyze(log: String): Report {
        val lines = log.lines()
            // 启动参数中含有访问令牌，且不属于报错
            .filterNot { it.startsWith("argument:") || it.startsWith("Env:") }
        for (rule in RULES) {
            // 按标记的先后顺序查找：面向用户可读的标记排在前面
            val at = rule.markers.firstNotNullOfOrNull { marker ->
                lines.indexOfFirst { marker in it }.takeIf { it >= 0 }
            }
            if (at != null) return Report(rule.advice, excerpt(lines.subList(at, minOf(lines.size, at + 6))))
        }
        val errors = lines.filter { ERROR_LINE.containsMatchIn(it) }.takeLast(6)
        val shown = errors.ifEmpty { lines.filter { it.isNotBlank() }.takeLast(6) }
        return Report("未能识别具体原因。请先删除最近安装的 Mod，或更换渲染器后重试。", excerpt(shown))
    }

    private fun excerpt(lines: List<String>) = lines.map { it.trim() }.filter { it.isNotEmpty() }.map { it.take(160) }
}
