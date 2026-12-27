package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import com.WCL.launcher.core.auth.AuthServer
import com.WCL.launcher.core.auth.AuthService
import com.WCL.launcher.core.auth.AuthlibInjector
import com.WCL.launcher.core.auth.GameProfile
import com.WCL.launcher.core.auth.YggdrasilException
import com.WCL.launcher.core.auth.YggdrasilTokens
import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.session.AccountType
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID

/** 外置登录流程及启动前的准备工作。方法涉及网络请求，须在后台线程调用。 */
object WclAuthlibBridge {
    private const val TAG = "WclAuthlib"
    private const val HEAD_SIZE = 128

    data class Login(val server: AuthServer, val tokens: YggdrasilTokens)

    data class Launch(val session: AccountSession, val jvmArgs: List<String>)

    private fun <T> withService(block: suspend (AuthService) -> T): T {
        val service = AuthService()
        return try {
            runBlocking { block(service) }
        } finally {
            service.close()
        }
    }

    private fun injectorFile(ctx: Context) =
        File(ctx.applicationContext.filesDir, "authlib-injector/authlib-injector.jar")

    private fun ensureInjector(ctx: Context, onProgress: (String) -> Unit): File {
        val jar = injectorFile(ctx)
        if (jar.isFile) return jar
        onProgress("正在下载 authlib-injector…")
        val bytes = withService { it.downloadInjector() }
        jar.parentFile?.mkdirs()
        val temp = File(jar.path + ".tmp")
        temp.writeBytes(bytes)
        check(temp.renameTo(jar)) { "保存 authlib-injector 失败" }
        return jar
    }

    private fun skinFile(ctx: Context, account: WclAuthlibStore.Account) =
        File(ctx.applicationContext.cacheDir, "skins/${account.profileId.filter { it.isLetterOrDigit() }}-" +
            "${account.apiRoot.hashCode().toUInt()}.png")

    /** 上次获取到的皮肤头像；不发起网络请求。 */
    fun cachedHead(ctx: Context, account: WclAuthlibStore.Account): Bitmap? =
        skinFile(ctx, account).takeIf { it.isFile }?.let { headOf(it.readBytes()) }

    /** 联网获取最新皮肤并缓存；获取失败时返回 null，界面保持不变。 */
    fun fetchHead(ctx: Context, account: WclAuthlibStore.Account): Bitmap? = try {
        val bytes = withService { it.downloadSkin(account.apiRoot, account.profileId) }
        val head = bytes?.let(::headOf)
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

    /** 从皮肤图中裁取面部（8,8）并叠加帽子层（40,8），按像素风格放大。 */
    internal fun headOf(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        // 原版为 64x64 / 64x32，高清皮肤为其整数倍
        if (width < 64 || width > 1024 || width % 64 != 0) return null
        if (bounds.outHeight != width && bounds.outHeight != width / 2) return null
        val skin = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val unit = width / 64
        val face = Rect(8 * unit, 8 * unit, 16 * unit, 16 * unit)
        val hat = Rect(40 * unit, 8 * unit, 48 * unit, 16 * unit)
        val head = Bitmap.createBitmap(HEAD_SIZE, HEAD_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(head)
        val paint = Paint().apply { isFilterBitmap = false }
        val target = Rect(0, 0, HEAD_SIZE, HEAD_SIZE)
        canvas.drawBitmap(skin, face, target, paint)
        // 旧版 64x32 皮肤常将帽子区域整块涂黑，游戏中视为无帽子层
        val legacy = bounds.outHeight == width / 2
        val hatHasHole = (hat.left until hat.right).any { x ->
            (hat.top until hat.bottom).any { y -> Color.alpha(skin.getPixel(x, y)) < 255 }
        }
        if (!legacy || hatHasHole) canvas.drawBitmap(skin, hat, target, paint)
        return head
    }

    fun login(ctx: Context, serverInput: String, username: String, password: String): Login {
        val login = withService { service ->
            val server = service.yggdrasil.locate(serverInput)
            val clientToken = UUID.randomUUID().toString().replace("-", "")
            Login(server, service.yggdrasil.authenticate(server.apiRoot, username, password, clientToken))
        }
        if (login.tokens.selected == null && login.tokens.available.isEmpty()) {
            throw YggdrasilException("该账户下尚无角色，请先到 ${login.server.name} 网站创建。")
        }
        return login
    }

    /** 保存登录结果。账户有多个角色且服务器未指定时，[profile] 为用户所选角色。 */
    fun finishLogin(ctx: Context, login: Login, profile: GameProfile): WclAuthlibStore.Account {
        var tokens = login.tokens
        if (tokens.selected == null) {
            tokens = withService {
                it.yggdrasil.refresh(login.server.apiRoot, tokens.accessToken, tokens.clientToken, profile)
            }
        }
        val bound = tokens.selected ?: profile
        val account = WclAuthlibStore.Account(
            apiRoot = login.server.apiRoot,
            serverName = login.server.name,
            metadata = login.server.metadata,
            profileId = bound.id,
            profileName = bound.name,
            accessToken = tokens.accessToken,
            clientToken = tokens.clientToken,
        )
        WclAuthlibStore.save(ctx, account)
        return account
    }

    /**
     * 启动前：校验令牌，过期则刷新，并准备 authlib-injector。
     * 认证服务器无法连接时使用已保存的令牌继续，仍可进行单人游戏。
     * 令牌被服务器拒绝时抛出 [YggdrasilException]，需要重新登录。
     */
    fun prepareLaunch(ctx: Context, account: WclAuthlibStore.Account, onProgress: (String) -> Unit): Launch {
        onProgress("正在验证 ${account.serverName} 登录状态…")
        var current = account
        try {
            val refreshed = withService { service ->
                if (service.yggdrasil.validate(account.apiRoot, account.accessToken, account.clientToken)) {
                    null
                } else {
                    service.yggdrasil.refresh(account.apiRoot, account.accessToken, account.clientToken)
                }
            }
            if (refreshed != null) {
                current = account.copy(
                    accessToken = refreshed.accessToken,
                    clientToken = refreshed.clientToken,
                    profileName = refreshed.selected?.takeIf { it.id == account.profileId }?.name
                        ?: account.profileName,
                )
                WclAuthlibStore.save(ctx, current)
            }
        } catch (e: YggdrasilException) {
            if (e.rejected) throw YggdrasilException("${account.serverName} 的登录已失效，请重新登录（${e.message}）", true)
            Log.w(TAG, "skip token check: ${e.message}")
        }
        val jar = ensureInjector(ctx, onProgress)
        return Launch(
            session = AccountSession(
                id = "authlib-${current.profileId}",
                username = current.profileName,
                uuid = current.profileId,
                accessToken = current.accessToken,
                type = AccountType.AUTHLIB,
            ),
            jvmArgs = AuthlibInjector.jvmArgs(jar.absolutePath, current.apiRoot, current.metadata),
        )
    }
}
