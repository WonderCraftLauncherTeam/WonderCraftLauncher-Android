package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import android.util.Log
import com.WCL.launcher.core.render.RendererCompat
import com.WCL.launcher.core.render.RendererDeviceCaps
import com.WCLTeam.WonderCraftLauncher.game.WclRendererPlugins

/**
 * 壳侧渲染器目录：仅保存 id / 显示名，供设置页与启动包 extras.rendererId 使用。
 * 不引入上游 Renderer 实现，本阶段也不执行渲染。
 */
data class WclRendererInfo(
    val id: String,
    val name: String,
    val des: String,
    val minMcVer: String = "",
    val maxMcVer: String = "",
    /** 来自已安装的渲染器插件应用。 */
    val fromPlugin: Boolean = false,
)

/** 所选渲染器与游戏版本或设备不匹配。[recommendedId] 为空表示没有可推荐的渲染器。 */
data class WclRendererMismatch(
    val chosenId: String,
    val chosenName: String,
    val gameVersion: String,
    val reason: String,
    val recommendedId: String?,
    val recommendedName: String?,
)

object WclRendererCatalog {
    const val PREFS = "wcl_renderer_prefs"
    const val KEY_ID = "selected_renderer_id"
    private const val TAG = "WclRenderer"

    val builtin: List<WclRendererInfo> = listOf(
        WclRendererInfo("gl4es", "GL4ES", "GL4ES"),
        WclRendererInfo("mobileglues", "MobileGlues", "MobileGlues"),
        WclRendererInfo("zink", "Zink", "Zink"),
    )

    /** 内置渲染器加上自动扫描到的渲染器插件。 */
    fun list(): List<WclRendererInfo> = builtin + pluginInfos()

    private fun pluginInfos(): List<WclRendererInfo> = WclRendererPlugins.cachedList().map {
        WclRendererInfo(
            id = it.id,
            name = it.displayName,
            des = "${it.displayName}（${it.appName}）",
            minMcVer = it.minMcVer,
            maxMcVer = it.maxMcVer,
            fromPlugin = true,
        )
    }

    /** 重新扫描设备上已安装的渲染器插件。须在界面刷新渲染器列表之前调用。 */
    fun refreshPlugins(context: Context) {
        runCatching { WclRendererPlugins.scan(context) }
            .onFailure { Log.w(TAG, "scan plugins failed: ${it.message}") }
    }

    fun find(id: String?): WclRendererInfo? {
        val key = id?.trim().orEmpty()
        if (key.isEmpty()) return null
        return list().find { it.id == key }
    }

    fun label(id: String?): String {
        val info = find(id)
        return info?.des?.ifEmpty { info.name }?.ifEmpty { info.id } ?: id?.trim()?.ifEmpty { "-" } ?: "-"
    }

    /** 该版本单独指定的渲染器；未指定时为 null（跟随全局）。 */
    fun versionRenderer(context: Context, versionId: String): String? =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("renderer.$versionId", null)?.trim()?.takeIf { it.isNotEmpty() }

    fun setVersionRenderer(context: Context, versionId: String, rendererId: String?) {
        val editor = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (rendererId.isNullOrBlank()) editor.remove("renderer.$versionId") else editor.putString("renderer.$versionId", rendererId)
        editor.apply()
    }

    /** 该版本生效的“所选渲染器”：版本单独指定的优先，其次为全局选择。 */
    fun selectedIdFor(context: Context, versionId: String?): String? =
        versionId?.let { versionRenderer(context, it) } ?: selectedId(context)

    fun selectedId(context: Context): String? =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ID, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    /**
     * 本次启动由用户在提示框中确认的渲染器，优先于一切自动选择。
     * 仅在一次启动的组包期间有效，不写入设置。
     */
    @Volatile
    var launchOverride: String? = null

    /** 检查所选渲染器能否运行指定版本；未手动选择渲染器（自动）时不检查。 */
    fun check(context: Context, versionId: String): WclRendererMismatch? {
        val chosen = selectedIdFor(context, versionId) ?: return null
        val info = find(chosen)
        val gameVersion = WclInstallerBridge.gameVersionOf(versionId)
        val verdict = RendererCompat.check(
            rendererId = chosen,
            gameVersion = gameVersion,
            caps = deviceCaps(context),
            pluginMinVersion = info?.minMcVer.orEmpty(),
            pluginMaxVersion = info?.maxMcVer.orEmpty(),
        )
        if (verdict.ok) return null
        val recommended = verdict.recommendedId?.takeIf { rid -> list().any { it.id == rid } }
        return WclRendererMismatch(
            chosenId = chosen,
            chosenName = info?.name?.ifEmpty { chosen } ?: chosen,
            gameVersion = gameVersion,
            reason = verdict.reason,
            recommendedId = recommended,
            recommendedName = recommended?.let { RendererCompat.displayName(it) },
        )
    }

    private fun deviceCaps(context: Context): RendererDeviceCaps {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val gles = am?.deviceConfigurationInfo?.reqGlEsVersion ?: 0
        val vulkan = context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)
        return RendererDeviceCaps(gles3 = gles >= 0x30000, vulkan = vulkan)
    }

    /** 启动时实际使用的渲染器：未选择时按游戏版本自动选择；所选渲染器不支持该版本时，同样改为自动选择。 */
    fun effectiveId(context: Context, versionId: String?, installedId: String? = null): String {
        launchOverride?.let { return it }
        val auto = autoFor(versionId)
        val chosen = selectedIdFor(context, installedId) ?: return auto
        // GL4ES 与 MobileGlues 各自仅覆盖一段版本，选择不当会导致白屏或崩溃
        val pair = setOf("gl4es", "mobileglues")
        return if (chosen in pair && auto in pair) auto else chosen
    }

    /** GL4ES 仅支持到 OpenGL 2.x，而 1.17 起游戏要求 3.2，因此改用 MobileGlues。 */
    fun autoFor(versionId: String?): String {
        val version = versionId?.let { Regex("""(?<![\d.])1\.(\d+)""").findAll(it).lastOrNull() }
        val minor = version?.groupValues?.get(1)?.toIntOrNull()
        return if (minor != null && minor <= 16) "gl4es" else "mobileglues"
    }

    fun persist(context: Context, id: String): Boolean {
        val ok = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ID, id)
            .commit()
        Log.i(TAG, "persist renderer=$id commit=$ok")
        return ok
    }
}
