package com.WCL.launcher.core

import com.WCL.launcher.core.loader.ForgeMeta
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ForgeMetaTest {
    @Test
    fun forgeVersionsAreFilteredAndSortedByNumber() {
        val xml = """
            <versions>
              <version>1.21.1-52.0.9</version>
              <version>1.21.1-52.0.40</version>
              <version>1.21-51.0.33</version>
            </versions>
        """.trimIndent()
        assertEquals(listOf("52.0.40", "52.0.9"), ForgeMeta.parseForgeVersions(xml, "1.21.1"))
        assertEquals(listOf("51.0.33"), ForgeMeta.parseForgeVersions(xml, "1.21"))
        assertEquals(emptyList(), ForgeMeta.parseForgeVersions(xml, "1.7.10"))
    }

    @Test
    fun neoForgeVersionScheme() {
        assertEquals("21.1.", ForgeMeta.neoForgePrefix("1.21.1"))
        assertEquals("21.0.", ForgeMeta.neoForgePrefix("1.21"))
        assertEquals("26.1.0.", ForgeMeta.neoForgePrefix("26.1"))
        assertNull(ForgeMeta.neoForgePrefix("1.20.1"))
        val json = """{"isSnapshot":false,"versions":["21.1.9","21.1.200-beta","21.1.200","21.11.1"]}"""
        assertEquals(listOf("21.1.200", "21.1.200-beta", "21.1.9"), ForgeMeta.parseNeoForgeVersions(json, "21.1."))
    }
}
