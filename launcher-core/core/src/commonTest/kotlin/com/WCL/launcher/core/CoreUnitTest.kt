package com.WCL.launcher.core

import com.WCL.launcher.core.launch.ArgumentInterpolator
import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import com.WCL.launcher.core.session.OfflineUuid
import com.WCL.launcher.core.version.LibraryRules
import com.WCL.launcher.core.version.VersionJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoreUnitTest {
    @Test
    fun path_helpers() {
        val layout = DefaultPathLayoutFactory().create("/data/launcher")
        assertEquals("/data/launcher/versions/1.21.1/1.21.1.json", layout.versionJson("1.21.1"))
        assertEquals("/data/launcher/versions/1.21.1/1.21.1.jar", layout.clientJar("1.21.1"))
        assertEquals("/data/launcher/assets/indexes/17.json", layout.assetIndexFile("17"))
        assertEquals(
            "/data/launcher/assets/objects/ab/abcdef",
            layout.assetObjectFile("abcdef"),
        )
    }

    @Test
    fun offline_uuid_stable_and_version3() {
        val a = OfflineUuid.fromUsername("Steve")
        val b = OfflineUuid.fromUsername("Steve")
        assertEquals(a, b)
        // version nibble = 3
        assertEquals('3', a[14])
        // hyphenated 8-4-4-4-12
        assertEquals(36, a.length)
        assertEquals('-', a[8])
        // known value matching JVM UUID.nameUUIDFromBytes("OfflinePlayer:Steve".utf8)
        assertEquals("5627dd98-e6be-3c21-b8a8-e92344183641", a)
    }

    @Test
    fun argument_interpolator() {
        val out = ArgumentInterpolator.replace(
            "--username ${'$'}{auth_player_name} --gameDir ${'$'}{game_directory}",
            mapOf("auth_player_name" to "Alex", "game_directory" to "/g"),
        )
        assertEquals("--username Alex --gameDir /g", out)
    }

    @Test
    fun library_rules_os() {
        val allowLinux = buildJsonArray {
            add(
                buildJsonObject {
                    put("action", "allow")
                    put("os", buildJsonObject { put("name", "linux") })
                },
            )
        }
        assertTrue(LibraryRules.allows(allowLinux, "linux"))
        assertFalse(LibraryRules.allows(allowLinux, "windows"))
        assertTrue(LibraryRules.allows(null, "linux"))
    }

    @Test
    fun version_json_parses_minimal() {
        val text = """
            {
              "id": "1.21.1",
              "mainClass": "net.minecraft.client.main.Main",
              "type": "release",
              "assets": "17",
              "assetIndex": {"id":"17","sha1":"abc","size":1,"url":"https://example/17.json","totalSize":2},
              "downloads": {"client":{"sha1":"dead","size":3,"url":"https://example/client.jar"}},
              "libraries": [
                {"name":"com.example:lib:1.0","downloads":{"artifact":{"path":"com/example/lib/1.0/lib-1.0.jar","sha1":"aa","size":1,"url":"https://example/lib.jar"}}}
              ],
              "arguments": {
                "jvm": ["-Xmx1G", {"rules":[{"action":"allow","features":{"is_demo_user":true}}],"value":"--demo"}],
                "game": ["--username", "${'$'}{auth_player_name}"]
              }
            }
        """.trimIndent()
        val p = VersionJson.parse(text)
        assertEquals("1.21.1", p.id)
        assertEquals("net.minecraft.client.main.Main", p.mainClass)
        assertEquals(1, p.libraries.size)
        assertEquals("https://example/client.jar", p.client?.url)
        assertEquals("17", p.assetIndex?.id)
    }
}
