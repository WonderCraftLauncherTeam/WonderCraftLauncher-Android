package com.WCLTeam.WonderCraftLauncher.game

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * 渲染器插件：自动扫描设备上已安装的渲染器插件应用（FCL / ZalithLauncher 的旧格式，
 * 以及 ZalithLauncher2 的 V2 格式），并将其中的渲染器作为可选渲染器。
 *
 * 旧格式（meta-data）：fclPlugin 或 zalithRendererPlugin = true，renderer = "id:gl库:egl库"，
 * des = 显示名，pojavEnv = "KEY=VALUE:KEY=VALUE"（DLOPEN 为逗号分隔的库名）。
 * V2 格式：meta-data fclPlugin_V2 指向一段 JSON 配置（路径以 "**|" 开头表示位于插件自身的 nativeLibraryDir）。
 */
data class WclRendererPlugin(
    val packageName: String,
    val appName: String,
    val displayName: String,
    /** 传递给原生层的 POJAV_RENDERER。 */
    val pojavRenderer: String,
    /** GL 库绝对路径（可能为空字符串）。 */
    val glPath: String,
    /** EGL 库：绝对路径或系统库名。 */
    val eglPath: String,
    val dlopen: List<String>,
    val env: Map<String, String>,
    val nativeDir: String,
    val minMcVer: String = "",
    val maxMcVer: String = "",
) {
    val id: String get() = ID_PREFIX + packageName

    companion object {
        const val ID_PREFIX = "plugin:"
    }
}

object WclRendererPlugins {
    private const val TAG = "WclRendererPlugins"

    fun isPluginId(id: String?): Boolean = id?.startsWith(WclRendererPlugin.ID_PREFIX) == true

    @Volatile
    private var cached: List<WclRendererPlugin> = emptyList()

    fun cachedList(): List<WclRendererPlugin> = cached

    fun find(context: Context, id: String?): WclRendererPlugin? {
        if (!isPluginId(id)) return null
        return cached.find { it.id == id } ?: scan(context).find { it.id == id }
    }

    /** 重新扫描并更新缓存。 */
    fun scan(context: Context): List<WclRendererPlugin> {
        val pm = context.packageManager
        val apps = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(PackageManager.GET_META_DATA)
            }
        }.getOrElse {
            Log.w(TAG, "list apps failed: ${it.message}")
            emptyList()
        }
        val found = ArrayList<WclRendererPlugin>()
        for (info in apps) {
            if (info.packageName == context.packageName) continue
            if (info.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
            val meta = info.metaData ?: continue
            val plugin = runCatching {
                parseV2(context, info, meta) ?: parseV1(context, info, meta)
            }.onFailure { Log.w(TAG, "parse ${info.packageName} failed: ${it.message}") }.getOrNull()
            if (plugin != null) found += plugin
        }
        cached = found
        Log.i(TAG, "found ${found.size} renderer plugin(s): ${found.joinToString { it.packageName }}")
        return found
    }

    // ---------- 旧格式 ----------

    private fun parseV1(context: Context, info: ApplicationInfo, meta: Bundle): WclRendererPlugin? {
        if (!meta.getBoolean("fclPlugin", false) && !meta.getBoolean("zalithRendererPlugin", false)) return null
        val rendererString = meta.getString("renderer") ?: return null
        val des = meta.getString("des") ?: return null
        val pojavEnv = meta.getString("pojavEnv") ?: return null
        val nativeDir = info.nativeLibraryDir
        val parts = rendererString.split(":")
        if (parts.size < 3) return null
        var rendererId = parts[0]
        val env = LinkedHashMap<String, String>()
        val dlopen = ArrayList<String>()
        pojavEnv.split(":").forEach { entry ->
            if (!entry.contains("=")) return@forEach
            val key = entry.substringBefore("=")
            val value = entry.substringAfter("=")
            when (key) {
                "POJAV_RENDERER" -> rendererId = value
                "DLOPEN" -> value.split(",").filter { it.isNotBlank() }.forEach { dlopen += "$nativeDir/$it" }
                "LIB_MESA_NAME", "MESA_LIBRARY" -> env[key] = "$nativeDir/$value"
                else -> env[key] = value
            }
        }
        val egl = parts[2].let { if (it.startsWith("/")) nativeDir + it else it }
        return WclRendererPlugin(
            packageName = info.packageName,
            appName = info.loadLabel(context.packageManager).toString(),
            displayName = des,
            pojavRenderer = rendererId,
            glPath = "$nativeDir/${parts[1]}",
            eglPath = egl,
            dlopen = dlopen,
            env = env,
            nativeDir = nativeDir,
            minMcVer = meta.getString("minMCVer").orEmpty(),
            maxMcVer = meta.getString("maxMCVer").orEmpty(),
        )
    }

    // ---------- V2 格式 ----------

    private fun parseV2(context: Context, info: ApplicationInfo, meta: Bundle): WclRendererPlugin? {
        val res = meta.getInt("fclPlugin_V2", -1).takeIf { it > 0 } ?: return null
        val json = context.packageManager.getResourcesForApplication(info).getString(res)
        val root = JSONObject(json)
        val nativeDir = info.nativeLibraryDir
        fun path(value: String) = if (value.startsWith("**|")) File(nativeDir, value.removePrefix("**|")).absolutePath else value

        val env = LinkedHashMap<String, String>()
        root.optJSONArray("env")?.let { arr ->
            for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i)
                val key = e.optString("key")
                if (key.isEmpty()) continue
                when (e.optString("type")) {
                    "NormalEnv" -> env[key] = path(e.optString("value"))
                    "ToggleableEnv" -> if (e.optBoolean("toggle", true)) env[key] = path(e.optString("value"))
                    "SelectableEnv" -> {
                        val enabled = if (e.isNull("check")) true else e.optBoolean("check", true)
                        val default = e.optJSONObject("items")?.optString("defaultValue").orEmpty()
                        if (enabled && default.isNotEmpty()) env[key] = default
                    }
                    "CustomizableEnv" -> {
                        val default = if (e.isNull("defaultValue")) "" else e.optString("defaultValue")
                        if (default.isNotEmpty()) env[key] = default
                    }
                }
            }
        }
        val dlopen = ArrayList<String>()
        root.optJSONArray("dlopenLibPaths")?.let { arr ->
            for (i in 0 until arr.length()) dlopen += path(arr.getString(i))
        }
        return WclRendererPlugin(
            packageName = info.packageName,
            appName = info.loadLabel(context.packageManager).toString(),
            displayName = root.optString("displayName").ifEmpty { info.packageName },
            pojavRenderer = root.optString("rendererId"),
            glPath = path(root.optString("rendererGLPath")),
            eglPath = path(root.optString("rendererEGLPath")),
            dlopen = dlopen,
            env = env,
            nativeDir = nativeDir,
            minMcVer = if (root.isNull("minMCVer")) "" else root.optString("minMCVer"),
            maxMcVer = if (root.isNull("maxMCVer")) "" else root.optString("maxMCVer"),
        )
    }
}
