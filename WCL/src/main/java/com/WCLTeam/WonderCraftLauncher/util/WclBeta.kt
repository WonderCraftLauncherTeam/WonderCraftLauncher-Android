package com.WCLTeam.WonderCraftLauncher.util

import android.app.Activity
import android.content.Context

/**
 * 内测激活的挂钩。实际实现位于非公开的 WCL/private 目录（类名见 [IMPL]），
 * 公开源码不包含该实现，因而没有激活环节：未找到实现时视为无需激活。
 */
interface WclBetaHook {
    fun isActivated(context: Context): Boolean

    /** 在 [activity] 上覆盖激活页；激活成功后移除，并调用 [onActivated]。 */
    fun show(activity: Activity, onActivated: () -> Unit)
}

object WclBeta {
    private const val IMPL = "com.WCLTeam.WonderCraftLauncher.beta.WclBetaGate"

    private val hook: WclBetaHook? = try {
        Class.forName(IMPL).getField("INSTANCE").get(null) as? WclBetaHook
    } catch (_: Throwable) {
        null
    }

    /** 无激活实现（公开版）时恒为 true。 */
    fun isActivated(context: Context) = hook?.isActivated(context) ?: true

    /** 尚未激活时显示激活页，可重复调用。 */
    fun guard(activity: Activity, onActivated: () -> Unit = {}) {
        val h = hook ?: return
        if (h.isActivated(activity)) return
        h.show(activity, onActivated)
    }
}
