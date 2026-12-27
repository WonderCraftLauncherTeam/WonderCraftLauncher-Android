package com.WCL.launcher.core

import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.session.AccountType
import com.WCL.launcher.core.session.OfflineSessionStore
import com.WCL.launcher.core.session.OfflineUuid
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineSessionStoreTest {

    @Test
    fun offlineFactory_fillsCanonicalFields() {
        val session = AccountSession.offline("Alex")
        val uuid = OfflineUuid.fromUsername("Alex")
        assertEquals("offline-$uuid", session.id)
        assertEquals("Alex", session.username)
        assertEquals(uuid, session.uuid)
        assertEquals("0", session.accessToken)
        assertEquals(AccountType.OFFLINE, session.type)
        assertEquals(
            UUID.nameUUIDFromBytes("OfflinePlayer:Alex".toByteArray(StandardCharsets.UTF_8)).toString(),
            session.uuid,
        )
    }

    @Test
    fun offlineFactory_trimsUsernameBeforeUuid() {
        val trimmed = AccountSession.offline("  Alex  ")
        val expected = AccountSession.offline("Alex")
        assertEquals(expected, trimmed)
        assertEquals("Alex", trimmed.username)
    }

    @Test
    fun offlineFactory_blankUsername_throwsIllegalArgumentExceptionContainingUsername() {
        for (name in listOf("", "   ", "\t\n")) {
            val error = assertFailsWith<IllegalArgumentException> { AccountSession.offline(name) }
            assertTrue(
                error.message?.contains("username") == true,
                "expected message to contain username, got: ${error.message}",
            )
        }
    }

    @Test
    fun createOffline_usesFactory_andListsAndActivates() = runTest {
        val store = OfflineSessionStore(seedDemo = false)
        val created = store.createOffline("Alex")
        assertEquals(AccountSession.offline("Alex"), created)
        assertEquals(listOf(created), store.listSessions())
        assertEquals(created, store.getActive())
    }

    @Test
    fun createOffline_sameName_sameUuid_andUpdates() = runTest {
        val store = OfflineSessionStore(seedDemo = false)
        val first = store.createOffline("Alex")
        val second = store.createOffline("Alex")
        assertEquals(first.uuid, second.uuid)
        assertEquals(first.id, second.id)
        assertEquals(1, store.listSessions().size)
        assertEquals(second, store.getActive())
    }

    @Test
    fun setActive_switchesBetweenAccounts() = runTest {
        val store = OfflineSessionStore(seedDemo = false)
        val alex = store.createOffline("Alex")
        val steve = store.createOffline("Steve")
        assertEquals(steve, store.getActive())
        assertTrue(store.setActive(alex.id))
        assertEquals(alex, store.getActive())
        assertEquals(listOf(alex, steve), store.listSessions())
        assertFalse(store.setActive("missing-id"))
        assertEquals(alex, store.getActive())
    }

    @Test
    fun remove_deletesAccount_andClearsOrReassignsActive() = runTest {
        val store = OfflineSessionStore(seedDemo = false)
        val alex = store.createOffline("Alex")
        val steve = store.createOffline("Steve")
        assertTrue(store.remove(steve.id))
        assertEquals(listOf(alex), store.listSessions())
        assertEquals(alex, store.getActive())
        assertTrue(store.remove(alex.id))
        assertEquals(emptyList(), store.listSessions())
        assertNull(store.getActive())
        assertFalse(store.remove(alex.id))
    }

    @Test
    fun createOffline_blankUsername_throwsIllegalArgumentExceptionContainingUsername() = runTest {
        val store = OfflineSessionStore(seedDemo = false)
        val error = assertFailsWith<IllegalArgumentException> { store.createOffline("  ") }
        assertTrue(
            error.message?.contains("username") == true,
            "expected message to contain username, got: ${error.message}",
        )
        assertEquals(emptyList(), store.listSessions())
    }

    @Test
    fun createOffline_setActiveFalse_doesNotStealActive() = runTest {
        val store = OfflineSessionStore(seedDemo = false)
        val alex = store.createOffline("Alex")
        val steve = store.createOffline("Steve", setActive = false)
        assertEquals(alex, store.getActive())
        assertEquals(setOf(alex, steve), store.listSessions().toSet())
    }
}
