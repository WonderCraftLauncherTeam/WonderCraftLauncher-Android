package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.session.OfflineUuid

/**
 * 离线账户唯一存储的纯逻辑（无 Android 依赖），便于使用夹具验证。
 * 会话通过 [AccountSession.offline] 创建（OfflineUuid.fromUsername，id=offline-$uuid，accessToken=0，type=OFFLINE）。
 */
object WclOfflineAccountLogic {

    const val PREFS_NAME = "wcl_shell_offline"
    const val KEY_ACCOUNTS = "offline_accounts_json"
    const val KEY_SELECTED = "offline_selected_username"
    const val LEGACY_PREFS = "fcl_fordebug_offline"
    const val LEGACY_USERNAME_KEY = "offline_username"

    data class State(
        val accounts: List<String> = emptyList(),
        val selected: String? = null,
    )

    object Messages {
        const val EMPTY_USERNAME = "用户名不能为空，未添加离线账户。"
        const val NO_SELECTED = "尚未选择离线账户，请先添加账户后再组装启动配置。"
        const val ADDED = "已添加离线账户"
        const val SAVED = "已设为当前离线账户（已保存，退出应用后仍然有效）"
        const val MISSING_CONTEXT = "尚未准备就绪，请先打开启动器再添加离线账户。"
    }

    fun addAndSelect(state: State, username: String): State {
        val name = username.trim()
        require(name.isNotEmpty()) { "username empty" }
        val list = state.accounts.toMutableList()
        if (name !in list) list.add(name)
        return State(accounts = list.distinct(), selected = name)
    }

    fun select(state: State, username: String): State? {
        val name = username.trim()
        if (name.isEmpty() || name !in state.accounts) return null
        return state.copy(selected = name)
    }

    /**
     * 仅当新存储没有选中名、旧键中存在用户名时迁入。
     * 不回写旧键。
     */
    fun migrateLegacy(state: State, legacyUsername: String?): State {
        if (!state.selected.isNullOrBlank()) return state
        val name = legacyUsername?.trim()?.takeIf { it.isNotEmpty() } ?: return state
        return addAndSelect(state, name)
    }

    fun sessionFor(username: String): AccountSession = AccountSession.offline(username)

    fun addAccountText(username: String, state: State): Pair<State, String> {
        val name = username.trim()
        if (name.isEmpty()) {
            return state to Messages.EMPTY_USERNAME
        }
        val next = addAndSelect(state, name)
        val session = sessionFor(name)
        val text = buildString {
            appendLine("${Messages.ADDED} ${session.username}")
            appendLine("uuid=${session.uuid} id=${session.id}")
            appendLine(Messages.SAVED)
            appendLine("会话共计 ${next.accounts.size} 个：")
            next.accounts.forEach { item ->
                val mark = if (item == next.selected) "◀" else "·"
                appendLine("$mark $item")
            }
        }.trimEnd()
        return next to text
    }

    fun sessionsText(state: State): String {
        val selected = state.selected?.trim()?.takeIf { it.isNotEmpty() }
        val uuid = selected?.let { OfflineUuid.fromUsername(it) } ?: "-"
        return buildString {
            appendLine("离线账户")
            appendLine("当前=${selected ?: "未选择"} uuid=$uuid")
            if (state.accounts.isEmpty()) {
                appendLine("（空）")
            } else {
                state.accounts.forEach { item ->
                    val mark = if (item == selected) "◀" else "·"
                    appendLine("$mark $item")
                }
            }
        }.trimEnd()
    }
}
