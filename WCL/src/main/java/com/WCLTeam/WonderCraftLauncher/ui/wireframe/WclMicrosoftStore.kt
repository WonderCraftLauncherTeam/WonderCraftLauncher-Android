package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 微软账户。仅保存令牌，不保存密码。
 * 存放于 noBackupFilesDir：应用私有，且不纳入系统备份。
 */
object WclMicrosoftStore {
    private const val TAG = "WclMicrosoft"
    private const val FILE = "microsoft_accounts.json"

    data class Account(
        val profileId: String,
        val profileName: String,
        /** 微软刷新令牌，用于换取新的 Minecraft 令牌。 */
        val refreshToken: String,
        val accessToken: String,
        /** Minecraft 令牌过期时间（毫秒时间戳）。 */
        val expiresAtMs: Long,
        val skinUrl: String?,
    ) {
        val key: String get() = profileId
        override fun toString(): String = "Account($profileName @ microsoft)"
    }

    private data class State(val active: String?, val accounts: List<Account>)

    private fun file(ctx: Context) = File(ctx.applicationContext.noBackupFilesDir, FILE)

    private fun read(ctx: Context): State {
        val file = file(ctx)
        if (!file.isFile) return State(null, emptyList())
        return try {
            val json = JSONObject(file.readText())
            val list = json.getJSONArray("accounts")
            State(
                active = json.optString("active").ifEmpty { null },
                accounts = (0 until list.length()).map { i ->
                    val a = list.getJSONObject(i)
                    Account(
                        profileId = a.getString("profileId"),
                        profileName = a.getString("profileName"),
                        refreshToken = a.getString("refreshToken"),
                        accessToken = a.getString("accessToken"),
                        expiresAtMs = a.optLong("expiresAtMs"),
                        skinUrl = a.optString("skinUrl").ifEmpty { null },
                    )
                },
            )
        } catch (t: Exception) {
            Log.w(TAG, "read accounts failed: ${t.javaClass.simpleName}")
            State(null, emptyList())
        }
    }

    private fun write(ctx: Context, state: State) {
        val list = JSONArray()
        state.accounts.forEach { a ->
            list.put(
                JSONObject()
                    .put("profileId", a.profileId)
                    .put("profileName", a.profileName)
                    .put("refreshToken", a.refreshToken)
                    .put("accessToken", a.accessToken)
                    .put("expiresAtMs", a.expiresAtMs)
                    .put("skinUrl", a.skinUrl.orEmpty()),
            )
        }
        val file = file(ctx)
        val temp = File(file.path + ".tmp")
        temp.writeText(JSONObject().put("active", state.active.orEmpty()).put("accounts", list).toString())
        check(temp.renameTo(file)) { "保存账户失败" }
    }

    fun list(ctx: Context): List<Account> = read(ctx).accounts

    fun active(ctx: Context): Account? {
        val state = read(ctx)
        return state.accounts.firstOrNull { it.key == state.active }
    }

    /** 新增或更新（同一角色将被覆盖）。选中该账户时，外置登录账户的选中状态会被取消。 */
    @Synchronized
    fun save(ctx: Context, account: Account, activate: Boolean = true) {
        val state = read(ctx)
        val others = state.accounts.filterNot { it.key == account.key }
        write(ctx, State(if (activate) account.key else state.active, others + account))
        if (activate) WclAuthlibStore.deactivate(ctx)
    }

    @Synchronized
    fun activate(ctx: Context, key: String) {
        write(ctx, read(ctx).copy(active = key))
        WclAuthlibStore.deactivate(ctx)
    }

    /** 切换为离线账户或外置登录账户时调用。 */
    @Synchronized
    fun deactivate(ctx: Context) {
        val state = read(ctx)
        if (state.active != null) write(ctx, state.copy(active = null))
    }

    @Synchronized
    fun remove(ctx: Context, key: String) {
        val state = read(ctx)
        write(ctx, State(state.active.takeIf { it != key }, state.accounts.filterNot { it.key == key }))
    }
}
