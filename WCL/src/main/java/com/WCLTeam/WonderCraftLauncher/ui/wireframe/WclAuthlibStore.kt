package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 外置登录账户。仅保存令牌，不保存密码。
 * 存放于 noBackupFilesDir：应用私有，且不纳入系统备份。
 */
object WclAuthlibStore {
    private const val TAG = "WclAuthlib"
    private const val FILE = "authlib_accounts.json"

    data class Account(
        val apiRoot: String,
        val serverName: String,
        val metadata: String,
        val profileId: String,
        val profileName: String,
        val accessToken: String,
        val clientToken: String,
    ) {
        val key: String get() = "$apiRoot#$profileId"
        override fun toString(): String = "Account($profileName @ $serverName)"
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
                        apiRoot = a.getString("apiRoot"),
                        serverName = a.getString("serverName"),
                        metadata = a.getString("metadata"),
                        profileId = a.getString("profileId"),
                        profileName = a.getString("profileName"),
                        accessToken = a.getString("accessToken"),
                        clientToken = a.getString("clientToken"),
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
                    .put("apiRoot", a.apiRoot)
                    .put("serverName", a.serverName)
                    .put("metadata", a.metadata)
                    .put("profileId", a.profileId)
                    .put("profileName", a.profileName)
                    .put("accessToken", a.accessToken)
                    .put("clientToken", a.clientToken),
            )
        }
        val file = file(ctx)
        val temp = File(file.path + ".tmp")
        temp.writeText(JSONObject().put("active", state.active.orEmpty()).put("accounts", list).toString())
        check(temp.renameTo(file)) { "保存账户失败" }
    }

    fun list(ctx: Context): List<Account> = read(ctx).accounts

    /** 当前选中的外置登录账户；使用离线账户时为 null。 */
    fun active(ctx: Context): Account? {
        val state = read(ctx)
        return state.accounts.firstOrNull { it.key == state.active }
    }

    /** 新增或更新（同一服务器、同一角色将被覆盖）。 */
    @Synchronized
    fun save(ctx: Context, account: Account, activate: Boolean = true) {
        val state = read(ctx)
        val others = state.accounts.filterNot { it.key == account.key }
        write(ctx, State(if (activate) account.key else state.active, others + account))
        if (activate) WclMicrosoftStore.deactivate(ctx)
    }

    @Synchronized
    fun activate(ctx: Context, key: String) {
        write(ctx, read(ctx).copy(active = key))
        WclMicrosoftStore.deactivate(ctx)
    }

    /** 切换为离线账户时调用。 */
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
