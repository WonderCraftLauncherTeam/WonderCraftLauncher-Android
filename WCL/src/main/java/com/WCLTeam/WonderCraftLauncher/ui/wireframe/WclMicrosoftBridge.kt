package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.WCL.launcher.core.auth.AuthService
import com.WCL.launcher.core.auth.MicrosoftAuthException
import com.WCL.launcher.core.auth.MicrosoftDeviceCode
import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.session.AccountType
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.coroutines.coroutineContext

/** 微软登录流程及启动前的准备工作。方法涉及网络请求，须在后台线程调用。 */
object WclMicrosoftBridge {
    private const val TAG = "WclMicrosoft"

    /** Azure 公共客户端应用 ID。该值并非机密，所有启动器的安装包中均包含此值。 */
    const val CLIENT_ID = "fbb92842-0f3e-4369-a1e0-7eecc901ce92"

    /** 令牌距过期时间不足该值时，提前刷新。 */
    private const val REFRESH_MARGIN_MS = 5 * 60 * 1000L

    /** 供界面取消正在等待的登录。 */
    class LoginHandle {
        @Volatile private var job: Job? = null
        @Volatile var cancelled = false
            private set

        internal fun attach(job: Job?) { this.job = job }

        fun cancel() {
            cancelled = true
            job?.cancel()
        }
    }

    private fun <T> withService(block: suspend (AuthService) -> T): T {
        val service = AuthService()
        return try {
            runBlocking { block(service) }
        } finally {
            service.close()
        }
    }

    /**
     * 设备码登录：先通过 [onCode] 将验证码交给界面，再等待用户在浏览器中完成验证，
     * 最后换取 Minecraft 令牌并保存。被 [handle] 取消时抛出 [kotlinx.coroutines.CancellationException]。
     */
    fun login(ctx: Context, handle: LoginHandle, onCode: (MicrosoftDeviceCode) -> Unit): WclMicrosoftStore.Account =
        withService { service ->
            handle.attach(coroutineContext[Job])
            val ms = service.microsoft(CLIENT_ID)
            val code = ms.requestDeviceCode()
            onCode(code)
            val tokens = ms.pollToken(code)
            val mc = ms.loginMinecraft(tokens.accessToken)
            val account = WclMicrosoftStore.Account(
                profileId = mc.profileId,
                profileName = mc.profileName,
                refreshToken = tokens.refreshToken,
                accessToken = mc.accessToken,
                expiresAtMs = System.currentTimeMillis() + mc.expiresInSeconds * 1000L,
                skinUrl = mc.skinUrl,
            )
            WclMicrosoftStore.save(ctx, account)
            account
        }

    /**
     * 启动前：令牌即将过期时，使用刷新令牌换取新令牌。
     * 联网失败但原令牌尚未过期时继续使用（仍可进行单人游戏）；
     * 服务器明确拒绝时抛出 [MicrosoftAuthException]，需要重新登录。
     */
    fun prepareLaunch(
        ctx: Context,
        account: WclMicrosoftStore.Account,
        onProgress: (String) -> Unit,
    ): WclAuthlibBridge.Launch {
        var current = account
        val now = System.currentTimeMillis()
        if (current.expiresAtMs - now < REFRESH_MARGIN_MS) {
            onProgress("正在刷新微软登录状态…")
            try {
                current = withService { service ->
                    val ms = service.microsoft(CLIENT_ID)
                    val tokens = ms.refresh(account.refreshToken)
                    val mc = ms.loginMinecraft(tokens.accessToken)
                    account.copy(
                        profileId = mc.profileId,
                        profileName = mc.profileName,
                        refreshToken = tokens.refreshToken,
                        accessToken = mc.accessToken,
                        expiresAtMs = System.currentTimeMillis() + mc.expiresInSeconds * 1000L,
                        skinUrl = mc.skinUrl ?: account.skinUrl,
                    )
                }
                WclMicrosoftStore.save(ctx, current, activate = false)
            } catch (e: MicrosoftAuthException) {
                if (e.rejected) throw MicrosoftAuthException("微软登录已失效，请重新登录（${e.message}）", true)
                if (account.expiresAtMs <= now) throw MicrosoftAuthException("无法联网刷新微软登录：${e.message}")
                Log.w(TAG, "refresh skipped: ${e.message}")
            }
        }
        return WclAuthlibBridge.Launch(
            session = AccountSession(
                id = "msa-${current.profileId}",
                username = current.profileName,
                uuid = current.profileId,
                accessToken = current.accessToken,
                type = AccountType.MICROSOFT,
            ),
            jvmArgs = emptyList(),
        )
    }

    private fun skinFile(ctx: Context, account: WclMicrosoftStore.Account) =
        File(ctx.applicationContext.cacheDir, "skins/msa-${account.profileId.filter { it.isLetterOrDigit() }}.png")

    fun cachedHead(ctx: Context, account: WclMicrosoftStore.Account): Bitmap? =
        skinFile(ctx, account).takeIf { it.isFile }?.let { WclAuthlibBridge.headOf(it.readBytes()) }

    fun fetchHead(ctx: Context, account: WclMicrosoftStore.Account): Bitmap? {
        val url = account.skinUrl ?: return null
        return try {
            val bytes = withService { it.downloadSkinUrl(url) }
            val head = bytes?.let(WclAuthlibBridge::headOf)
            if (head != null) {
                val file = skinFile(ctx, account)
                file.parentFile?.mkdirs()
                file.writeBytes(bytes)
            }
            head
        } catch (t: Exception) {
            Log.w(TAG, "skin fetch failed: ${t.message}")
            null
        }
    }
}
