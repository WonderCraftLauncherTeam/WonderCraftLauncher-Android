package com.WCL.launcher.core.session

/**
 * 离线账户 SessionStore：支持创建、列出与切换；UUID 使用 [OfflineUuid]。
 * 进程内存储（与 InMemory 生命周期相同）；后续可替换为磁盘实现。
 */
class OfflineSessionStore(
    seedDemo: Boolean = false,
) : SessionStore {
    private val sessions = linkedMapOf<String, AccountSession>()
    private var activeId: String? = null

    init {
        if (seedDemo) {
            createOffline("Steve")
        }
    }

    /** 创建或更新离线账户，并可选择设为当前账户。通过 [AccountSession.offline] 构造，避免与应用层重复组装。 */
    fun createOffline(username: String, setActive: Boolean = true): AccountSession {
        val session = AccountSession.offline(username)
        sessions[session.id] = session
        if (setActive || activeId == null) activeId = session.id
        return session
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
