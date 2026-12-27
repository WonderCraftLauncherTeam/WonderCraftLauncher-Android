package com.WCLTeam.WonderCraftLauncher.util

import android.app.Activity
import android.content.Context
import android.util.Log
import android.widget.Toast
import com.WCLTeam.WonderCraftLauncher.BuildConfig
import com.WCLTeam.WonderCraftLauncher.game.WclGameLaunch
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclOfflineAccountStore

/**
 * 线框交接：通过核心门面组装 [com.WCLTeam.WonderCraftLauncher.game.WclLaunchPacket]。
 * 组包成功后交由默认进程的 WclGameActivity 处理，不再提示「游戏执行尚未接线」。
 */
object WireframeLaunchHandoff {
    private const val TAG = "WireframeHandoff"
    private const val PREFS = "wcl_launch_handoff"
    private const val KEY_ARMED = "armed"
    private const val KEY_VERSION = "version_id"
    private const val KEY_USERNAME = "offline_username"
    private const val KEY_HOST = "join_host"
    private const val KEY_PORT = "join_port"
    private const val DEFAULT_OFFLINE_USERNAME = "WireframePlayer"

    data class Pending(
        val versionId: String,
        val username: String?,
        val host: String,
        val port: Int,
    )

    fun isFordebugBuild(): Boolean = BuildConfig.BUILD_TYPE == "fordebug"

    fun arm(
        context: Context,
        versionId: String,
        username: String?,
        host: String?,
        port: Int,
    ) {
        val ed = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        ed.putBoolean(KEY_ARMED, true)
        ed.putString(KEY_VERSION, versionId.trim().ifEmpty { "1.21.1" })
        val u = username?.trim().orEmpty()
        if (u.isEmpty()) ed.remove(KEY_USERNAME) else ed.putString(KEY_USERNAME, u)
        val h = host?.trim().orEmpty()
        if (h.isEmpty()) {
            ed.remove(KEY_HOST)
            ed.remove(KEY_PORT)
        } else {
            ed.putString(KEY_HOST, h)
            ed.putInt(KEY_PORT, if (port in 1..65535) port else 25565)
        }
        ed.apply()
        Log.i(TAG, "armed version=$versionId user=${u.ifEmpty { "-" }} server=${h.ifEmpty { "-" }}:$port")
    }

    fun peek(context: Context): Pending? {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.getBoolean(KEY_ARMED, false)) return null
        return Pending(
            versionId = p.getString(KEY_VERSION, null)?.trim().orEmpty().ifEmpty { "1.21.1" },
            username = p.getString(KEY_USERNAME, null)?.trim()?.takeIf { it.isNotEmpty() },
            host = p.getString(KEY_HOST, null)?.trim().orEmpty(),
            port = p.getInt(KEY_PORT, 25565).let { if (it in 1..65535) it else 25565 },
        )
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        Log.i(TAG, "cleared")
    }

    /** 本阶段不跳转已删除的启动页，改为立即尝试组包。 */
    fun startSplashChain(activity: Activity) {
        Log.i(TAG, "startSplashChain → assemble packet (no splash)")
        tryConsumeAndLaunch(activity)
    }

    fun onControllersReadyHint() {
        Log.i(TAG, "onControllersReadyHint ignored (no controller wait this wave)")
    }

    /**
     * 处理已登记的启动意图并组包。成功或失败均给出提示；不启动已删除的游戏进程页。
     */
    fun tryConsumeAndLaunch(activity: Activity): Boolean {
        val pending = peek(activity) ?: return false
        clear(activity)
        val username = pending.username?.trim()?.takeIf { it.isNotEmpty() }
            ?: WclOfflineAccountStore.selectedUsername(activity)?.trim()?.takeIf { it.isNotEmpty() }
            ?: run {
                WclOfflineAccountStore.addAndSelect(activity, DEFAULT_OFFLINE_USERNAME)
            }
        Log.i(
            TAG,
            "consume version=${pending.versionId} user=$username " +
                "server=${pending.host.ifEmpty { "-" }}:${pending.port}",
        )
        val extras = WclLaunchAssembler.extrasFromShell(
            activity,
            host = pending.host.ifEmpty { null },
            port = pending.port,
            versionId = pending.versionId,
        )
        return when (
            val result = WclLaunchAssembler.buildFromInstalled(
                activity,
                pending.versionId,
                username,
                extras,
            )
        ) {
            is WclLaunchAssembler.Result.Ok -> {
                val packet = result.packet
                Log.i(TAG, "packet ready ${packet.describeForLog()}")
                WclGameLaunch.start(activity, packet)
                true
            }
            is WclLaunchAssembler.Result.Err -> {
                Log.e(TAG, "handoff assemble failed: ${result.message}")
                Toast.makeText(activity, result.message, Toast.LENGTH_LONG).show()
                true
            }
        }
    }
}
