package com.WCL.launcher.core.launch

/**
 * 替换 Mojang 启动参数占位符（自主实现，基于公开协议的字段名）。
 */
object ArgumentInterpolator {
    private val PLACEHOLDER = Regex("""\$\{([^}]*)\}""")

    /** 仅扫描一遍：已填入的值（如用户名）即使包含占位符写法，也不会被再次替换。 */
    fun replace(template: String, vars: Map<String, String>): String =
        // 未替换的占位符保持原样，由应用层处理
        PLACEHOLDER.replace(template) { match -> vars[match.groupValues[1]] ?: match.value }

    fun replaceAll(templates: List<String>, vars: Map<String, String>): List<String> =
        templates.map { replace(it, vars) }
}
