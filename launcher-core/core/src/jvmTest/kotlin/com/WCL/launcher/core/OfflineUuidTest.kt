package com.WCL.launcher.core

import com.WCL.launcher.core.session.OfflineUuid
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

class OfflineUuidTest {

    @Test
    fun fromUsername_steve_matchesKnownJvmValue() {
        assertEquals("5627dd98-e6be-3c21-b8a8-e92344183641", OfflineUuid.fromUsername("Steve"))
        assertEquals(jvmOfflineUuid("Steve"), OfflineUuid.fromUsername("Steve"))
    }

    @Test
    fun fromUsername_fixedCases_matchJvmNameUuidFromBytes() {
        val names = listOf("Steve", "Alex", "SmokePlayer", "Player", "steve", "中文玩家")
        for (name in names) {
            val actual = OfflineUuid.fromUsername(name)
            val expected = jvmOfflineUuid(name)
            assertEquals(expected, actual, "OfflineUuid must match JVM nameUUIDFromBytes for $name")
        }
    }

    @Test
    fun fromUsername_sameName_sameUuid() {
        assertEquals(OfflineUuid.fromUsername("Alex"), OfflineUuid.fromUsername("Alex"))
    }

    @Test
    fun fromUsername_isVersion3Hyphenated() {
        val uuid = OfflineUuid.fromUsername("Steve")
        assertEquals(36, uuid.length)
        assertEquals('-', uuid[8])
        assertEquals('-', uuid[13])
        assertEquals('3', uuid[14])
        assertEquals('-', uuid[18])
        assertEquals('-', uuid[23])
    }

    private fun jvmOfflineUuid(name: String): String =
        UUID.nameUUIDFromBytes(("OfflinePlayer:$name").toByteArray(StandardCharsets.UTF_8)).toString()
}
