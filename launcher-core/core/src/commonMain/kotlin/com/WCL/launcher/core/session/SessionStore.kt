package com.WCL.launcher.core.session

/**
 * 账户与会话存取。第一批为内存模拟实现，不含真实的微软登录与外置登录。
 *
 * 自主实现；登录产品流程可在注释中借鉴 PCL2 的思路，不得复制其代码或命名。
 * 参考 ZL2 的会话模型时请予以标注，并保持与 GPL 兼容。
 */
data class AccountSession(
    val id: String,
    val username: String,
    val uuid: String,
    val accessToken: String,
    val type: AccountType = AccountType.OFFLINE,
) {
    /** 不输出 [accessToken]，避免令牌写入日志。 */
    override fun toString(): String =
        "AccountSession(id=$id, username=$username, uuid=$uuid, type=$type)"

    companion object {
        /**
         * 离线账户的统一构造入口：去除空白后使用 [OfflineUuid.fromUsername] 填充 username/uuid。
         * id 为 `offline-$uuid`，accessToken 为 `0`，type 为 [AccountType.OFFLINE]。
         * 名称为空（去除空白后为空）时抛出 [IllegalArgumentException]，消息中包含 `username`。
         */
        fun offline(username: String): AccountSession {
            val name = username.trim()
            if (name.isEmpty()) {
                throw IllegalArgumentException("username must not be blank: '$username'")
            }
            val uuid = OfflineUuid.fromUsername(name)
            return AccountSession(
                id = "offline-$uuid",
                username = name,
                uuid = uuid,
                accessToken = "0",
                type = AccountType.OFFLINE,
            )
        }
    }
}

enum class AccountType {
    OFFLINE,
    MICROSOFT,
    /** 外置登录（authlib-injector）。 */
    AUTHLIB,
}

interface SessionStore {
    suspend fun listSessions(): List<AccountSession>
    suspend fun getActive(): AccountSession?
    suspend fun setActive(id: String): Boolean
    suspend fun save(session: AccountSession)
    suspend fun remove(id: String): Boolean
}

/** 进程内模拟存储，重启后数据丢失。 */
class InMemorySessionStore : SessionStore {
    private val sessions = linkedMapOf<String, AccountSession>()
    private var activeId: String? = null

    init {
        val demo = AccountSession(
            id = "offline-demo",
            username = "Steve",
            uuid = "00000000-0000-0000-0000-000000000000",
            accessToken = "0",
            type = AccountType.OFFLINE,
        )
        sessions[demo.id] = demo
        activeId = demo.id
    }

    override suspend fun listSessions(): List<AccountSession> = sessions.values.toList()

    override suspend fun getActive(): AccountSession? = activeId?.let { sessions[it] }

    override suspend fun setActive(id: String): Boolean {
        if (id !in sessions) return false
        activeId = id
        return true
    }

    override suspend fun save(session: AccountSession) {
        sessions[session.id] = session
        if (activeId == null) activeId = session.id
    }

    override suspend fun remove(id: String): Boolean {
        val removed = sessions.remove(id) != null
        if (activeId == id) activeId = sessions.keys.firstOrNull()
        return removed
    }
}
