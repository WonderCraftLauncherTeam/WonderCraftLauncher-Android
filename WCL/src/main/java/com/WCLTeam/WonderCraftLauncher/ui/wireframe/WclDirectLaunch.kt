package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.app.Activity
import android.content.Context
import android.util.Log
import com.WCLTeam.WonderCraftLauncher.game.WclGameLaunch
import com.WCLTeam.WonderCraftLauncher.game.WclLaunchPacket
import com.WCLTeam.WonderCraftLauncher.util.WclInstallMessages
import com.WCLTeam.WonderCraftLauncher.util.WclInstalledVersions
import com.WCLTeam.WonderCraftLauncher.util.WclLaunchAssembler
import com.WCLTeam.WonderCraftLauncher.util.WclPaths
import com.WCLTeam.WonderCraftLauncher.util.WclTheme
import java.io.File

/**
 * WCL 主页的启动包组装入口：WclOfflineAccountStore + PathLayout +
 * LaunchConfigFactory.buildFromInstalled。
 * 组装成功后交给默认进程的 WclGameActivity，不再提示「游戏执行尚未接线」。
 */
object WclDirectLaunch {
    const val TAG = "WclLaunch"
    const val EXTRA_VERSION_ID = "wcl_version_id"
    const val EXTRA_RENDERER = "wcl_renderer"

    private val gate = Any()

    sealed class PrepareResult {
        data class Ready(
            val versionId: String,
            val username: String,
            val rendererLabel: String,
            /** 仅外置登录时有值；离线账户按用户名创建会话。 */
            val account: WclAuthlibBridge.Launch? = null,
        ) : PrepareResult()
        data object NeedDownload : PrepareResult()
        data object NeedAccount : PrepareResult()
        data class Error(val message: String) : PrepareResult()
    }

    fun loadPathsQuietly(context: Context) {
        runCatching {
            val layout = WclPaths.androidLayout()
            File(layout.logDir).mkdirs()
            File(layout.gameDir).mkdirs()
            Log.i(TAG, "android layout root=${layout.root} gameDir=${layout.gameDir} logDir=${layout.logDir}")
        }.onFailure { Log.w(TAG, "loadPaths", it) }
    }

    fun startLoggingQuietly() {
        runCatching { File(WclPaths.androidLayout().logDir).mkdirs() }
    }

    /**
     * 轻量就绪：仅准备路径与主题偏好，不安装运行库，不启动 JVM。
     * @return 错误信息；成功时为 null
     */
    fun ensureReadyBlocking(context: Context, onProgress: (String) -> Unit = {}): String? {
        val app = context.applicationContext
        synchronized(gate) {
            return try {
                onProgress("正在初始化路径…")
                WclTheme.setup(app)
                loadPathsQuietly(app)
                startLoggingQuietly()
                null
            } catch (t: Throwable) {
                Log.e(TAG, "ensureReady failed", t)
                "初始化失败：${t.javaClass.simpleName}: ${t.message}"
            }
        }
    }

    fun selectedOfflineUsername(context: Context): String? =
        WclOfflineAccountStore.selectedUsername(context)?.trim()?.takeIf { it.isNotEmpty() }

    fun hasOfflineAccount(context: Context): Boolean =
        !selectedOfflineUsername(context).isNullOrEmpty()

    fun prepareForLaunch(context: Context, onProgress: (String) -> Unit = {}): PrepareResult {
        val err = ensureReadyBlocking(context, onProgress)
        if (err != null) return PrepareResult.Error(err)

        val authlib = WclAuthlibStore.active(context)
        val microsoft = WclMicrosoftStore.active(context)
        val username = microsoft?.profileName ?: authlib?.profileName ?: selectedOfflineUsername(context)
        if (username.isNullOrEmpty()) {
            return PrepareResult.NeedAccount
        }

        onProgress("正在检查已安装版本…")
        WclInstalledVersions.refresh(context)
        val versionId = resolveInstalledVersionId(context)
        if (versionId.isNullOrEmpty()) {
            val fail = WclInstalledVersions.combinedFailureMessage()
            return if (!fail.isNullOrEmpty()) PrepareResult.Error(fail) else PrepareResult.NeedDownload
        }

        val androidLayout = WclPaths.androidLayout()
        try {
            WclInstalledVersions.inspectLaunchable(versionId)
        } catch (t: IllegalArgumentException) {
            return PrepareResult.Error(WclInstallMessages.inspectFailed(versionId, t.message))
        } catch (t: Throwable) {
            return PrepareResult.Error("检查已安装版本 $versionId 失败：${t.message ?: t.javaClass.simpleName}")
        }
        if (!WclPaths.isInstalled(androidLayout, versionId)) {
            val fail = WclInstalledVersions.failureMessageFor(versionId)
                ?: WclInstallMessages.missingInstalled(versionId, androidLayout.versionJson(versionId))
            return PrepareResult.Error(fail)
        }

        val account = when {
            microsoft != null -> try {
                WclMicrosoftBridge.prepareLaunch(context, microsoft, onProgress)
            } catch (t: Exception) {
                return PrepareResult.Error(t.message ?: "微软登录准备失败")
            }
            authlib != null -> try {
                WclAuthlibBridge.prepareLaunch(context, authlib, onProgress)
            } catch (t: Exception) {
                return PrepareResult.Error(t.message ?: "外置登录准备失败")
            }
            else -> null
        }
        val rendererLabel = rendererDisplay(context, versionId)
        return PrepareResult.Ready(versionId, account?.session?.username ?: username, rendererLabel, account)
    }

    /**
     * 须在主线程调用，且调用前 [prepareForLaunch] 已成功。
     * 组装 packet 后交给 [com.WCLTeam.WonderCraftLauncher.activity.WclGameActivity]。
     */
    fun launchPrepared(activity: Activity, ready: PrepareResult.Ready) {
        var extras = WclLaunchAssembler.extrasFromShell(activity, versionId = ready.versionId)
        ready.account?.let { extras = extras.copy(extraJvmArgs = it.jvmArgs + extras.extraJvmArgs) }
        val result = WclLaunchAssembler.buildFromInstalled(
            activity,
            ready.versionId,
            ready.username,
            extras,
            ready.account?.session,
        )
        when (result) {
            is WclLaunchAssembler.Result.Ok -> {
                val packet = result.packet
                Log.i(TAG, "packet ready ${packet.describeForLog()}")
                WclGameLaunch.start(activity, packet)
            }
            is WclLaunchAssembler.Result.Err -> {
                throw IllegalStateException(result.message)
            }
        }
    }

    fun describeError(t: Throwable, versionId: String? = null): String {
        val parts = mutableListOf<String>()
        parts += "${t.javaClass.simpleName}: ${t.message ?: "null"}"
        var c = t.cause
        var depth = 0
        while (c != null && depth < 3) {
            parts += "cause=${c.javaClass.simpleName}: ${c.message ?: "null"}"
            c = c.cause
            depth++
        }
        if (!versionId.isNullOrEmpty()) parts += "versionId=$versionId"
        WclLaunchAssembler.lastError?.let { parts += "lastError=$it" }
        return parts.joinToString("；")
    }

    fun ensureConfigBlocking(context: Context): String? = ensureReadyBlocking(context)

    fun resolveInstalledVersionId(context: Context): String? {
        val candidates = LinkedHashSet<String>()
        runCatching {
            val sel = WclCoreBridge.selectedVersion().trim()
            if (sel.isNotEmpty()) candidates += sel
            WclCoreBridge.persistedSelectedVersion()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                candidates += it
            }
        }
        val installed = listInstalledVersionIds(context)
        if (installed.isEmpty()) return null
        candidates.firstOrNull { it in installed }?.let { return it }
        return installed.first()
    }

    fun listInstalledVersionIds(context: Context): List<String> =
        WclInstalledVersions.listLaunchableIds(context)

    fun rendererDisplay(context: Context, versionId: String?): String {
        val id = WclRendererCatalog.selectedIdFor(context, versionId)
        return if (id.isNullOrEmpty()) "-" else WclRendererCatalog.label(id)
    }

    fun lastPacket(): WclLaunchPacket? = WclLaunchAssembler.lastPacket
}
