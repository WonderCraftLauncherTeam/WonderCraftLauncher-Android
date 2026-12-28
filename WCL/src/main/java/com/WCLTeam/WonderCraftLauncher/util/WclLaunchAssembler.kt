package com.WCLTeam.WonderCraftLauncher.util

import com.WCL.launcher.core.path.PathLayout
import java.io.File
import android.content.Context
import android.util.Log
import com.WCLTeam.WonderCraftLauncher.game.WclLaunchPacket
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclCoreBridge
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclInstallerBridge
import com.WCL.launcher.core.version.InstalledVersionIndex
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclOfflineAccountLogic
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclOfflineAccountStore
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclRendererCatalog
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclShellSettings
import com.WCL.launcher.core.launch.JoinServer
import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.launch.LaunchConfigExtras
import com.WCL.launcher.core.launch.LaunchConfigFactory
import com.WCL.launcher.core.launch.LaunchKind
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.session.AccountSession

/**
 * 通过核心门面组装 [WclLaunchPacket]：
 * WclAndroidPathLayoutFactory + LaunchConfigFactory.buildFromInstalled。
 */
object WclLaunchAssembler {
    private const val TAG = "WclLaunchAssembler"

    @Volatile
    var lastPacket: WclLaunchPacket? = null
        private set

    @Volatile
    var lastError: String? = null
        private set

    sealed class Result {
        data class Ok(val packet: WclLaunchPacket) : Result()
        data class Err(val message: String) : Result()
    }

    /** 版本目录中存在该文件时，游戏目录固定为版本目录（整合包）。 */
    const val ISOLATED_MARKER = ".wcl-isolated"

    /** [id] 启动时使用的游戏目录。 */
    fun gameDirOf(context: Context, layout: PathLayout, id: String): String {
        val index = WclCoreBridge.coreOrNull()?.installedVersions() ?: InstalledVersionIndex()
        // 加载器版本始终隔离（不同版本的 mods 混放会导致崩溃）；原版按设置决定
        val isolated = runCatching { index.inspect(id, layout).inheritsFrom != null }.getOrDefault(false) ||
            File(layout.versionDir(id), ISOLATED_MARKER).isFile ||
            WclShellSettings.isolateGameDir(context)
        return if (isolated) layout.versionDir(id) else layout.gameDir
    }

    fun sessionFromUsername(username: String): AccountSession =
        WclOfflineAccountLogic.sessionFor(username)

    fun sessionFromStore(context: Context, usernameOverride: String? = null): AccountSession? {
        val name = usernameOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: WclOfflineAccountStore.selectedUsername(context)?.trim()?.takeIf { it.isNotEmpty() }
        return name?.let { sessionFromUsername(it) }
    }

    fun extrasFromShell(
        context: Context,
        host: String? = null,
        port: Int? = null,
        kind: LaunchKind = LaunchKind.MINECRAFT,
        versionId: String? = null,
    ): LaunchConfigExtras {
        val extraGame = if (!host.isNullOrBlank()) {
            JoinServer.args(host, port ?: JoinServer.DEFAULT_PORT)
        } else {
            JoinServer.parse(WclShellSettings.serverIpFor(context, versionId))
                ?.let { JoinServer.args(it.first, it.second) }.orEmpty()
        }
        val javaPref = WclShellSettings.javaFor(context, versionId)
        val javaPath = javaPref.trim().takeIf { it.isNotEmpty() && !it.equals("Auto", ignoreCase = true) }
        return LaunchConfigExtras(
            javaPath = javaPath,
            rendererId = WclRendererCatalog.effectiveId(context, versionId?.let(WclInstallerBridge::gameVersionOf), versionId),
            logDir = null,
            scaleFactor = WclShellSettings.scaleFactor(context),
            controller = WclShellSettings.controller(context),
            // 内存设置在前，用户自定义参数中的 -Xmx 可覆盖该设置
            extraJvmArgs = listOf("-Xmx${WclShellSettings.maxMemoryMb(context, versionId)}M") +
                WclShellSettings.extraJvmArgsFor(context, versionId),
            extraGameArgs = extraGame + WclShellSettings.extraGameArgsFor(context, versionId),
            kind = kind,
        )
    }

    /**
     * 按已核对的真实签名组包：
     * layout = WclAndroidPathLayoutFactory().create("/storage/emulated/0/WCL")
     * factory.buildFromInstalled(versionId, layout, session, extras)
     */
    fun buildFromInstalled(
        context: Context,
        versionId: String,
        username: String,
        extras: LaunchConfigExtras = extrasFromShell(context, versionId = versionId),
        account: AccountSession? = null,
    ): Result {
        val id = versionId.trim()
        if (id.isEmpty()) {
            return fail("版本 ID 为空，无法组包")
        }
        val name = username.trim()
        if (name.isEmpty()) {
            return fail("尚无账户，无法组包")
        }
        WclInstalledVersions.refresh(context)
        var layout = WclAndroidPathLayoutFactory().create(WclPaths.EXTERNAL_ROOT)
        val session = account ?: sessionFromUsername(name)
        val index = WclCoreBridge.coreOrNull()?.installedVersions() ?: InstalledVersionIndex()
        try {
            val info = index.inspect(id, layout)
            val modded = info.inheritsFrom != null
            if (modded || File(layout.versionDir(id), ISOLATED_MARKER).isFile ||
                WclShellSettings.isolateGameDir(context)
            ) {
                layout = layout.copy(gameDir = prepareIsolatedGameDir(layout, id))
            }
        } catch (t: IllegalArgumentException) {
            val raw = t.message.orEmpty()
            val msg = when {
                raw.contains("version json missing", ignoreCase = true) ||
                    raw.contains("version not found", ignoreCase = true) ->
                    WclInstallMessages.missingInstalled(id, layout.versionJson(id))
                raw.contains("failed to read version json", ignoreCase = true) ||
                    raw.contains("failed to parse version json", ignoreCase = true) ->
                    WclInstallMessages.inspectFailed(id, raw)
                else -> WclInstallMessages.inspectFailed(id, raw)
            }
            return fail(msg, t)
        }
        val factory = WclCoreBridge.coreOrNull()?.launchConfigFactory()
            ?: LaunchConfigFactory()
        return try {
            val config: LaunchConfig = factory.buildFromInstalled(id, layout, session, extras)
            val packet = WclLaunchPacket.from(config)
            lastPacket = packet
            lastError = null
            Log.i(TAG, "built ${packet.describeForLog()}")
            Result.Ok(packet)
        } catch (t: IllegalArgumentException) {
            val raw = t.message.orEmpty()
            val msg = when {
                raw.contains("version json missing", ignoreCase = true) ->
                    WclInstallMessages.missingInstalled(id, layout.versionJson(id))
                raw.contains("failed to read version json", ignoreCase = true) ||
                    raw.contains("failed to parse version json", ignoreCase = true) ->
                    WclInstallMessages.inspectFailed(id, raw)
                else -> "组包失败：$raw"
            }
            fail(msg, t)
        } catch (t: Throwable) {
            fail("组包失败：${t.javaClass.simpleName}: ${t.message}", t)
        }
    }

    /** 以 versions/<id>/ 作为游戏目录；首次使用时带入共用目录中的设置（语言、键位等）。 */
    private fun prepareIsolatedGameDir(layout: PathLayout, id: String): String {
        val dir = File(layout.versionDir(id))
        File(dir, "mods").mkdirs()
        val shared = File(layout.gameDir, "options.txt")
        val own = File(dir, "options.txt")
        if (shared.isFile && !own.exists()) {
            runCatching { shared.copyTo(own) }.onFailure { Log.w(TAG, "copy options.txt", it) }
        }
        return dir.absolutePath
    }

    private fun fail(message: String, t: Throwable? = null): Result.Err {
        lastError = message
        if (t != null) Log.e(TAG, message, t) else Log.w(TAG, message)
        return Result.Err(message)
    }
}
