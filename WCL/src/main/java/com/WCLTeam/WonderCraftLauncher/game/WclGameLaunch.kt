package com.WCLTeam.WonderCraftLauncher.game

import android.app.Activity
import android.content.Intent
import com.WCLTeam.WonderCraftLauncher.activity.WclGameActivity

/**
 * 组包成功后交由默认进程的 [WclGameActivity] 处理。
 * 数据包通过 Intent extra 传递，不依赖跨进程静态字段，不回调壳侧单例。
 * 成功路径不再提示「游戏执行尚未接线」。
 */
object WclGameLaunch {
    fun start(activity: Activity, packet: WclLaunchPacket) {
        val intent = Intent(activity, WclGameActivity::class.java)
        intent.putExtra(WclLaunchPacket.EXTRA, packet)
        activity.startActivity(intent)
    }
}
