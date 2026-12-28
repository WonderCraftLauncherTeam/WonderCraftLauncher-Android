package com.WCL.launcher.core.render

/** 设备图形能力，由应用层探测后传入。 */
data class RendererDeviceCaps(
    /** 设备支持 OpenGL ES 3.0 及以上。 */
    val gles3: Boolean,
    /** 设备支持 Vulkan。 */
    val vulkan: Boolean,
)

/** 渲染器检查结果。[ok] 为 false 时，[reason] 说明原因，[recommendedId] 为建议改用的渲染器（可能为空）。 */
data class RendererVerdict(
    val ok: Boolean,
    val reason: String = "",
    val recommendedId: String? = null,
)

/**
 * 渲染器与游戏版本、设备能力的兼容性规则。
 *
 * - GL4ES 仅支持到 OpenGL 2.x，而 Minecraft 1.17 起要求 OpenGL 3.2；
 * - MobileGlues 面向 1.17 及以上版本，并要求设备支持 OpenGL ES 3.0；
 * - Zink 基于 Vulkan，设备不支持 Vulkan 时无法运行；
 * - 渲染器插件按其声明的适配范围判断。
 */
object RendererCompat {
    const val GL4ES = "gl4es"
    const val MOBILEGLUES = "mobileglues"
    const val ZINK = "zink"

    enum class Era { LEGACY, MODERN, UNKNOWN }

    fun displayName(id: String): String = when (id) {
        GL4ES -> "GL4ES"
        MOBILEGLUES -> "MobileGlues"
        ZINK -> "Zink"
        else -> id
    }

    /** 1.16.5 及更早（含 Alpha、Beta、Classic）为 [Era.LEGACY]；1.17 起及 26.x 为 [Era.MODERN]。 */
    fun eraOf(gameVersion: String): Era {
        val id = gameVersion.trim().lowercase()
        if (id.isEmpty()) return Era.UNKNOWN
        if (Regex("""^(rd|inf|in)-\d+""").containsMatchIn(id)) return Era.LEGACY
        if (Regex("""^[abc]\d+\.\d""").containsMatchIn(id)) return Era.LEGACY
        Regex("""^(\d{2})w(\d{2})[a-z]$""").matchEntire(id)?.let {
            val year = it.groupValues[1].toInt()
            val week = it.groupValues[2].toInt()
            return if (year > 20 || (year == 20 && week >= 45)) Era.MODERN else Era.LEGACY
        }
        val parts = numbers(id) ?: return Era.UNKNOWN
        val major = parts[0]
        val minor = parts.getOrElse(1) { 0 }
        return when {
            major >= 26 -> Era.MODERN
            major == 1 && minor >= 17 -> Era.MODERN
            major == 1 -> Era.LEGACY
            else -> Era.UNKNOWN
        }
    }

    /** 比较形如 1.20.1 的版本号；任一方无法解析时返回 null。 */
    fun compareVersions(a: String, b: String): Int? {
        val x = numbers(a) ?: return null
        val y = numbers(b) ?: return null
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    private fun numbers(text: String): List<Int>? {
        val m = Regex("""^(\d+(?:\.\d+){0,3})""").find(text.trim()) ?: return null
        return m.groupValues[1].split('.').map { it.toInt() }
    }

    fun check(
        rendererId: String,
        gameVersion: String,
        caps: RendererDeviceCaps,
        pluginMinVersion: String = "",
        pluginMaxVersion: String = "",
    ): RendererVerdict {
        val era = eraOf(gameVersion)
        val fallback = autoFor(era, caps)
        val name = displayName(rendererId)
        return when (rendererId) {
            GL4ES ->
                if (era == Era.MODERN) {
                    RendererVerdict(
                        false,
                        "$name 仅支持到 OpenGL 2.x，而 Minecraft 1.17 及以上要求 OpenGL 3.2，继续使用可能出现白屏或崩溃。",
                        fallback?.takeIf { it != GL4ES },
                    )
                } else RendererVerdict(true)
            MOBILEGLUES -> when {
                !caps.gles3 -> RendererVerdict(
                    false,
                    "$name 需要设备支持 OpenGL ES 3.0，而此设备不满足该要求。",
                    fallback?.takeIf { it != MOBILEGLUES },
                )
                era == Era.LEGACY -> RendererVerdict(
                    false,
                    "$name 面向 Minecraft 1.17 及以上版本，较早的版本可能出现白屏或崩溃。",
                    GL4ES,
                )
                else -> RendererVerdict(true)
            }
            ZINK ->
                if (!caps.vulkan) {
                    RendererVerdict(
                        false,
                        "$name 基于 Vulkan 运行，而此设备不支持 Vulkan。",
                        fallback?.takeIf { it != ZINK },
                    )
                } else RendererVerdict(true)
            else -> checkPluginRange(name, gameVersion, pluginMinVersion, pluginMaxVersion, fallback)
        }
    }

    private fun checkPluginRange(
        name: String,
        gameVersion: String,
        min: String,
        max: String,
        fallback: String?,
    ): RendererVerdict {
        if (min.isEmpty() && max.isEmpty()) return RendererVerdict(true)
        val belowMin = min.isNotEmpty() && (compareVersions(gameVersion, min) ?: 0) < 0
        val aboveMax = max.isNotEmpty() && (compareVersions(gameVersion, max) ?: 0) > 0
        if (!belowMin && !aboveMax) return RendererVerdict(true)
        val range = when {
            min.isNotEmpty() && max.isNotEmpty() -> "$min~$max"
            min.isNotEmpty() -> "$min 及以上"
            else -> "$max 及以下"
        }
        return RendererVerdict(false, "$name 声明适配的游戏版本为 $range，当前版本 $gameVersion 不在此范围内。", fallback)
    }

    /** 按版本年代与设备能力给出推荐渲染器；没有可用者时返回 null。 */
    fun autoFor(era: Era, caps: RendererDeviceCaps): String? = when (era) {
        Era.LEGACY -> GL4ES
        Era.MODERN -> if (caps.gles3) MOBILEGLUES else null
        Era.UNKNOWN -> if (caps.gles3) MOBILEGLUES else GL4ES
    }
}
