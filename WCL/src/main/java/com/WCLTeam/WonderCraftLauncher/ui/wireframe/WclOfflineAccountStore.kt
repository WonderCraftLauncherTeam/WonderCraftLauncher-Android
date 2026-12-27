package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import android.util.Log
import org.json.JSONArray

/**
 * 壳侧离线账户的唯一持久化存储（应用私有 SharedPreferences）。
 *
 * - 文件：SharedPreferences name=[PREFS_NAME]
 * - 键：[KEY_ACCOUNTS]=JSON 字符串数组；[KEY_SELECTED]=当前选中用户名
 * - 冷启动时若本存储无选中名，则迁入旧键 [LEGACY_PREFS]/[LEGACY_USERNAME_KEY]，此后不再写入旧键
 * - 会话通过 [WclOfflineAccountLogic.sessionFor] 创建（与 WclLaunchAssembler.sessionFromStore 一致）
 */
object WclOfflineAccountStore {

    const val PREFS_NAME = WclOfflineAccountLogic.PREFS_NAME
    const val KEY_ACCOUNTS = WclOfflineAccountLogic.KEY_ACCOUNTS
    const val KEY_SELECTED = WclOfflineAccountLogic.KEY_SELECTED
    const val LEGACY_PREFS = WclOfflineAccountLogic.LEGACY_PREFS
    const val LEGACY_USERNAME_KEY = WclOfflineAccountLogic.LEGACY_USERNAME_KEY

    private const val TAG = "WclOfflineAccount"

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun legacyPrefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)

    private fun rawList(ctx: Context): List<String> {
        val raw = prefs(ctx).getString(KEY_ACCOUNTS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val n = arr.optString(i, "").trim()
                    if (n.isNotEmpty()) add(n)
                }
            }.distinct()
        } catch (t: Throwable) {
            Log.w(TAG, "listUsernames parse failed", t)
            emptyList()
        }
    }

    private fun rawSelected(ctx: Context): String? =
        prefs(ctx).getString(KEY_SELECTED, null)?.trim()?.takeIf { it.isNotEmpty() }

    private fun rawState(ctx: Context) =
        WclOfflineAccountLogic.State(accounts = rawList(ctx), selected = rawSelected(ctx))

    private fun legacyUsername(ctx: Context): String? =
        legacyPrefs(ctx).getString(LEGACY_USERNAME_KEY, null)?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * 冷启动迁移：仅当 wcl_shell_offline 没有选中名，且旧键中存在用户名时调用 addAndSelect。
     * 不回写旧键。
     */
    fun migrateLegacyIfNeeded(ctx: Context): String? {
        val current = rawState(ctx)
        val next = WclOfflineAccountLogic.migrateLegacy(current, legacyUsername(ctx))
        if (next.selected != current.selected || next.accounts != current.accounts) {
            val name = next.selected
            if (!name.isNullOrBlank()) {
                persist(ctx, next.accounts, name)
                Log.i(TAG, "migrated legacy username=$name into $PREFS_NAME")
            }
        }
        return next.selected?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun listUsernames(ctx: Context): List<String> {
        migrateLegacyIfNeeded(ctx)
        return rawList(ctx)
    }

    fun selectedUsername(ctx: Context): String? {
        migrateLegacyIfNeeded(ctx)
        return rawSelected(ctx)
    }

    /** 添加账户（已存在则仅选中）并设为当前；返回选中名。用户名为空时抛出异常。 */
    fun addAndSelect(ctx: Context, username: String): String {
        migrateLegacyIfNeeded(ctx)
        val next = WclOfflineAccountLogic.addAndSelect(rawState(ctx), username)
        val name = next.selected!!
        persist(ctx, next.accounts, name)
        WclAuthlibStore.deactivate(ctx)
        WclMicrosoftStore.deactivate(ctx)
        Log.i(TAG, "addAndSelect name=$name count=${next.accounts.size} prefs=$PREFS_NAME")
        return name
    }

    /** 选中已有账户；账户不存在时返回 false。 */
    fun select(ctx: Context, username: String): Boolean {
        migrateLegacyIfNeeded(ctx)
        val next = WclOfflineAccountLogic.select(rawState(ctx), username) ?: return false
        persist(ctx, next.accounts, next.selected!!)
        WclAuthlibStore.deactivate(ctx)
        WclMicrosoftStore.deactivate(ctx)
        Log.i(TAG, "select name=${next.selected}")
        return true
    }

    private fun persist(ctx: Context, accounts: List<String>, selected: String) {
        val arr = JSONArray()
        accounts.forEach { arr.put(it) }
        prefs(ctx).edit()
            .putString(KEY_ACCOUNTS, arr.toString())
            .putString(KEY_SELECTED, selected)
            .commit() // 同步写入磁盘，便于终止进程后立即验证
    }

    /** 调试摘要：prefs 路径信息及内容。 */
    fun debugSummary(ctx: Context): String {
        val list = listUsernames(ctx)
        val sel = selectedUsername(ctx)
        return buildString {
            appendLine("prefs=$PREFS_NAME")
            appendLine("keys: $KEY_ACCOUNTS / $KEY_SELECTED")
            appendLine("selected=${sel ?: "(无)"}")
            appendLine("accounts(${list.size}): ${list.joinToString(", ").ifEmpty { "(空)" }}")
        }.trimEnd()
    }
}
