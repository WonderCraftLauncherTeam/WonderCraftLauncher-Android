package com.WCL.launcher.core.diagnostics

/** 导出日志前移除登录令牌，因日志常被发送给他人用于排查问题。 */
object LogRedactor {
    private const val HIDDEN = "<redacted>"
    private val patterns = listOf(
        Regex("""(?i)(--accessToken[\s,=]+)[^\s,\]]+"""),
        Regex("""(?i)((?:access_?token|refresh_?token|client_?token)["']?\s*[:=]\s*["']?)[^\s,"'\]}]+"""),
        Regex("""(?i)(\bbearer\s+)[A-Za-z0-9._~+/=-]{8,}"""),
        Regex("""(\btoken:)[^\s:]+"""),
        Regex("""()\beyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+"""),
    )

    /** [secrets] 为已知的令牌原文，无论出现在何种格式中均予以移除。 */
    fun redact(text: String, secrets: Collection<String> = emptyList()): String {
        var out = text
        secrets.filter { it.length >= 8 }.forEach { out = out.replace(it, HIDDEN) }
        patterns.forEach { pattern -> out = pattern.replace(out) { it.groupValues[1] + HIDDEN } }
        return out
    }
}
