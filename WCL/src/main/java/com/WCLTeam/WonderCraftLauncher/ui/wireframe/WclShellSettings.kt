package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context

/**
 * 壳侧设置持久化（SharedPreferences），替代已删除的 ConfigHolder / VersionSetting。
 */
object WclShellSettings {
    const val PREFS = "launcher"

    const val SRC_DEFAULT = "DEFAULT"
    const val SRC_OFFICIAL = "OFFICIAL"
    const val SRC_MIRROR = "MIRROR"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun fileDownloadSource(context: Context): String =
        prefs(context).getString("fileDownloadSource", SRC_DEFAULT) ?: SRC_DEFAULT

    fun setFileDownloadSource(context: Context, name: String) {
        prefs(context).edit().putString("fileDownloadSource", name).apply()
    }

    fun maxMemoryMb(context: Context, versionId: String? = null): Int {
        val global = prefs(context).getInt(memoryKey(null), 1024)
        // 版本未单独设置时，沿用默认值
        return prefs(context).getInt(memoryKey(versionId), global).coerceAtLeast(256)
    }

    fun setMaxMemoryMb(context: Context, value: Int, versionId: String? = null) {
        prefs(context).edit().putInt(memoryKey(versionId), value.coerceAtLeast(256)).apply()
    }

    fun hasVersionMemory(context: Context, versionId: String): Boolean =
        prefs(context).contains(memoryKey(versionId))

    fun clearVersionMemory(context: Context, versionId: String) {
        prefs(context).edit().remove(memoryKey(versionId)).apply()
    }

    fun autoMemory(context: Context, versionId: String? = null): Boolean =
        prefs(context).getBoolean(autoMemoryKey(versionId), true)

    fun setAutoMemory(context: Context, value: Boolean, versionId: String? = null) {
        prefs(context).edit().putBoolean(autoMemoryKey(versionId), value).apply()
    }

    fun isolateGameDir(context: Context): Boolean =
        prefs(context).getBoolean("isolateGameDir", false)

    fun setIsolateGameDir(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("isolateGameDir", value).apply()
    }

    /** 启动前为尚未设置语言的游戏目录写入 lang:zh_cn。默认开启。 */
    fun autoChinese(context: Context): Boolean =
        prefs(context).getBoolean("autoChinese", true)

    fun setAutoChinese(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("autoChinese", value).apply()
    }

    fun java(context: Context): String =
        prefs(context).getString("java", "Auto") ?: "Auto"

    fun setJava(context: Context, value: String) {
        prefs(context).edit().putString("java", value).apply()
    }

    fun serverIp(context: Context): String =
        prefs(context).getString("serverIp", "") ?: ""

    fun setServerIp(context: Context, value: String) {
        prefs(context).edit().putString("serverIp", value).apply()
    }

    fun envText(context: Context): String =
        prefs(context).getString("env", "") ?: ""

    fun setEnvText(context: Context, value: String) {
        val lines = value.lines().map { it.trim() }.filter { ENV_LINE.matches(it) }
        prefs(context).edit().putString("env", lines.joinToString("\n")).apply()
    }

    /** 用户自定义的游戏进程环境变量。 */
    fun envVars(context: Context): Map<String, String> =
        envText(context).lines().filter { ENV_LINE.matches(it) }
            .associate { it.substringBefore('=') to it.substringAfter('=') }

    private val ENV_LINE = Regex("[A-Za-z_][A-Za-z0-9_]*=.*")

    fun minecraftArgs(context: Context): String =
        prefs(context).getString("minecraftArgs", "") ?: ""

    fun setMinecraftArgs(context: Context, value: String) {
        prefs(context).edit().putString("minecraftArgs", value).apply()
    }

    fun javaArgs(context: Context): String =
        prefs(context).getString("javaArgs", "") ?: ""

    fun setJavaArgs(context: Context, value: String) {
        prefs(context).edit().putString("javaArgs", value).apply()
    }

    fun scaleFactor(context: Context): Float? {
        if (!prefs(context).contains("scaleFactor")) return null
        return prefs(context).getFloat("scaleFactor", 1f)
    }

    fun controller(context: Context): String? =
        prefs(context).getString("controller", null)?.trim()?.takeIf { it.isNotEmpty() }

    fun extraJvmArgs(context: Context): List<String> =
        tokenize(javaArgs(context))

    fun extraGameArgs(context: Context): List<String> =
        tokenize(minecraftArgs(context))

    private fun tokenize(raw: String): List<String> =
        raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun memoryKey(versionId: String?): String {
        val id = versionId?.trim().orEmpty()
        return if (id.isEmpty()) "maxMemoryMb" else "maxMemoryMb.$id"
    }

    private fun autoMemoryKey(versionId: String?): String {
        val id = versionId?.trim().orEmpty()
        return if (id.isEmpty()) "autoMemory" else "autoMemory.$id"
    }
}
