package com.WCL.launcher.core.net

/**
 * 将网络异常转换为面向用户的说明：给出事实与可操作的建议，不直接暴露异常类名。
 * 证书无法验证时，常见原因是设备日期时间不准确，或代理、VPN、抓包工具替换了服务器证书。
 */
fun describeNetworkFailure(service: String, e: Throwable): String {
    val chain = generateSequence(e) { it.cause }.take(8).toList()
    val text = chain.joinToString(" ") { "${it::class.simpleName} ${it.message.orEmpty()}" }.lowercase()
    val detail = (chain.lastOrNull()?.message ?: e.message ?: e::class.simpleName).orEmpty()
        .replace(Regex("\\s+"), " ").take(120)
    return when {
        "certpath" in text || "trust anchor" in text || "certificate" in text || "pkix" in text ->
            "无法验证${service}的安全证书。请确认设备的日期与时间准确，并关闭代理、VPN 或抓包工具后重试。（$detail）"
        "sslhandshake" in text || "handshake" in text || "ssl" in text ->
            "与${service}建立安全连接失败。请检查网络环境，关闭代理或 VPN 后重试。（$detail）"
        "unknownhost" in text || "unable to resolve" in text || "nodename" in text ->
            "无法解析${service}的域名。请检查网络连接或 DNS 设置。（$detail）"
        "timeout" in text || "timed out" in text ->
            "连接${service}超时。请检查网络连接后重试。（$detail）"
        else -> "连接${service}失败。请检查网络连接后重试。（$detail）"
    }
}
