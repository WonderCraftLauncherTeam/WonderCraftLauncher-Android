package com.WCL.launcher.core.launch

/**
 * 经典直连进服参数：`--server <host> --port <port>`。
 *
 * 传给 [JsonLaunchSpecFactory.buildFromInstalled] 的 `extraGameArgs`，
 * 或 [LaunchRequest.extraGameArgs]。自主实现，未复制 ZL2/PCL2。
 */
object JoinServer {
    const val DEFAULT_PORT: Int = 25565

    /**
     * @param host 服务器主机名或 IP；为 null 或空白时返回空列表（不附加 server/port）
     * @param port 端口，默认 [DEFAULT_PORT]
     */
    fun args(host: String?, port: Int = DEFAULT_PORT): List<String> {
        val h = host?.trim().orEmpty()
        if (h.isEmpty()) return emptyList()
        require(port in 1..65535) { "port out of range: $port" }
        return listOf("--server", h, "--port", port.toString())
    }

    /**
     * 解析「host」「host:port」「[IPv6]:port」。空白或端口不合法时返回 null。
     */
    fun parse(address: String): Pair<String, Int>? {
        val text = address.trim().replace('：', ':')
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val host: String
        val portText: String?
        if (text.startsWith("[")) {
            val close = text.indexOf(']')
            if (close < 0) return null
            host = text.substring(1, close)
            val rest = text.substring(close + 1)
            if (rest.isNotEmpty() && !rest.startsWith(":")) return null
            portText = rest.removePrefix(":").takeIf { rest.isNotEmpty() }
        } else if (text.count { it == ':' } == 1) {
            host = text.substringBefore(':')
            portText = text.substringAfter(':')
        } else {
            host = text
            portText = null
        }
        if (host.isEmpty()) return null
        val port = if (portText == null) DEFAULT_PORT else portText.toIntOrNull() ?: return null
        return if (port in 1..65535) host to port else null
    }

    /** [args] 的别名，语义更直观。 */
    fun serverGameArgs(host: String?, port: Int = DEFAULT_PORT): List<String> = args(host, port)
}
