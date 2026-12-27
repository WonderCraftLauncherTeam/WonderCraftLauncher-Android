package com.WCL.launcher.core

import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.version.InstalledVersionIndex
import com.WCL.launcher.core.version.VersionType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InstalledVersionIndexTest {

    private fun tempRoot(prefix: String): File =
        File.createTempFile(prefix, "").apply {
            delete()
            mkdirs()
            deleteOnExit()
        }

    private fun writeJson(file: File, content: String) {
        file.parentFile.mkdirs()
        file.writeText(content)
    }

    private fun writeJar(file: File) {
        file.parentFile.mkdirs()
        file.writeText("fake-jar")
    }

    private fun minimalJson(
        id: String,
        inheritsFrom: String? = null,
        type: String = "release",
    ): String = buildString {
        append("""{"id":"$id","type":"$type","mainClass":"net.minecraft.client.main.Main"""")
        if (inheritsFrom != null) {
            append(""","inheritsFrom":"$inheritsFrom"""")
        }
        append("}")
    }

    @Test
    fun wclAndroid_listsCompleteVersionUnderDotMinecraft() {
        val root = tempRoot("wcl-installed-android")
        val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)
        val id = "1.21.1"
        writeJson(File(layout.versionJson(id)), minimalJson(id))
        writeJar(File(layout.clientJar(id)))

        val index = InstalledVersionIndex()
        val listed = index.listInstalled(layout)
        assertEquals(1, listed.size)
        assertEquals(id, listed.single().id)
        assertEquals(id, listed.single().gameVersion)
        assertEquals(VersionType.RELEASE, listed.single().type)
        assertTrue(listed.single().isComplete)
        assertTrue(layout.versions.endsWith("/.minecraft/versions"), layout.versions)
        assertFalse("/game/" in layout.versions, layout.versions)
        assertTrue(File(root, ".minecraft/versions/$id/$id.json").isFile)
        assertFalse(File(root, "game/versions/$id/$id.json").exists())
        assertFalse(File(root, "versions/$id/$id.json").exists())

        val inspected = index.inspect(id, layout)
        assertTrue(inspected.isComplete)
        assertEquals(id, inspected.gameVersion)
        assertTrue(inspected.jsonPresent && inspected.jarPresent)
    }

    @Test
    fun defaultLayout_listsCompleteVersionUnderRootVersions() {
        val root = tempRoot("wcl-installed-default")
        val layout = DefaultPathLayoutFactory().create(root.absolutePath)
        writeJson(File(layout.versionJson("1.20.4")), minimalJson("1.20.4"))
        writeJar(File(layout.clientJar("1.20.4")))
        writeJson(File(layout.versionJson("1.21.1")), minimalJson("1.21.1"))
        writeJar(File(layout.clientJar("1.21.1")))

        val listed = InstalledVersionIndex().listInstalled(layout)
        assertEquals(listOf("1.20.4", "1.21.1"), listed.map { it.id })
        assertTrue(File(root, "versions/1.21.1/1.21.1.json").isFile)
        assertFalse(File(root, ".minecraft/versions/1.21.1/1.21.1.json").exists())
        assertTrue(layout.gameDir.endsWith("/game"), layout.gameDir)
        assertTrue(layout.versions.endsWith("/versions") && "/game/" !in layout.versions, layout.versions)
    }

    @Test
    fun listInstalled_isolatesDefaultAndWclAndroidLayouts() {
        val index = InstalledVersionIndex()

        val rootDefaultOnly = tempRoot("wcl-installed-iso-default")
        val defaultOnly = DefaultPathLayoutFactory().create(rootDefaultOnly.absolutePath)
        val androidAgainstDefault = WclAndroidPathLayoutFactory().create(rootDefaultOnly.absolutePath)
        writeJson(File(defaultOnly.versionJson("only-default")), minimalJson("only-default"))
        writeJar(File(defaultOnly.clientJar("only-default")))
        assertEquals(listOf("only-default"), index.listInstalled(defaultOnly).map { it.id })
        assertTrue(index.listInstalled(androidAgainstDefault).isEmpty())

        val rootAndroidOnly = tempRoot("wcl-installed-iso-android")
        val defaultAgainstAndroid = DefaultPathLayoutFactory().create(rootAndroidOnly.absolutePath)
        val androidOnly = WclAndroidPathLayoutFactory().create(rootAndroidOnly.absolutePath)
        writeJson(File(androidOnly.versionJson("only-android")), minimalJson("only-android"))
        writeJar(File(androidOnly.clientJar("only-android")))
        assertEquals(listOf("only-android"), index.listInstalled(androidOnly).map { it.id })
        assertTrue(index.listInstalled(defaultAgainstAndroid).isEmpty())
    }

    @Test
    fun incompleteVersions_omittedFromList_visibleInInspect() {
        val root = tempRoot("wcl-installed-incomplete")
        val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)
        val index = InstalledVersionIndex()

        writeJson(File(layout.versionJson("json-only")), minimalJson("json-only"))
        writeJar(File(layout.clientJar("jar-only")))
        File(layout.versions, "not-a-dir.txt").writeText("skip me")

        assertTrue(index.listInstalled(layout).isEmpty())

        val jsonOnly = index.inspect("json-only", layout)
        assertTrue(jsonOnly.jsonPresent)
        assertFalse(jsonOnly.jarPresent)
        assertFalse(jsonOnly.isComplete)
        assertEquals("json-only", jsonOnly.gameVersion)

        val jarOnly = index.inspect("jar-only", layout)
        assertFalse(jarOnly.jsonPresent)
        assertTrue(jarOnly.jarPresent)
        assertFalse(jarOnly.isComplete)
        assertNull(jarOnly.gameVersion)
    }

    @Test
    fun inspect_missingVersion_failsWithPath() {
        val root = tempRoot("wcl-installed-missing")
        val layout = DefaultPathLayoutFactory().create(root.absolutePath)
        val error = assertFailsWith<IllegalArgumentException> {
            InstalledVersionIndex().inspect("no-such", layout)
        }
        val msg = error.message.orEmpty()
        assertTrue("no-such" in msg, msg)
        assertTrue(
            layout.versionDir("no-such") in msg ||
                layout.versionJson("no-such") in msg ||
                layout.clientJar("no-such") in msg,
            msg,
        )

        // 目录存在但 json 与 jar 均缺失，同样应明确返回失败
        File(layout.versionDir("empty-dir")).mkdirs()
        val emptyErr = assertFailsWith<IllegalArgumentException> {
            InstalledVersionIndex().inspect("empty-dir", layout)
        }
        assertTrue("empty-dir" in emptyErr.message.orEmpty(), emptyErr.message)
    }

    @Test
    fun inspect_usesInheritsFromAsGameVersion() {
        val root = tempRoot("wcl-installed-inherits")
        val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)
        val id = "1.21.1-forge"
        writeJson(File(layout.versionJson(id)), minimalJson(id, inheritsFrom = "1.21.1"))
        writeJar(File(layout.clientJar(id)))

        val index = InstalledVersionIndex()
        val info = index.inspect(id, layout)
        assertEquals("1.21.1", info.gameVersion)
        assertEquals(id, info.id)
        assertTrue(info.isComplete)
        assertEquals("1.21.1", index.listInstalled(layout).single().gameVersion)
    }

    @Test
    fun inspect_invalidJson_failsClearly() {
        val root = tempRoot("wcl-installed-badjson")
        val layout = DefaultPathLayoutFactory().create(root.absolutePath)
        val index = InstalledVersionIndex()

        writeJson(File(layout.versionJson("not-json")), "this is not json")
        writeJar(File(layout.clientJar("not-json")))
        val notJson = assertFailsWith<IllegalArgumentException> {
            index.inspect("not-json", layout)
        }
        assertTrue(notJson.message.orEmpty().isNotBlank(), notJson.message)

        writeJson(File(layout.versionJson("no-id")), """{"type":"release","mainClass":"x"}""")
        writeJar(File(layout.clientJar("no-id")))
        val noId = assertFailsWith<IllegalArgumentException> {
            index.inspect("no-id", layout)
        }
        val msg = noId.message.orEmpty()
        assertTrue("no-id" in msg || "missing id" in msg || "parse" in msg, msg)
    }

    @Test
    fun listInstalled_emptyOrMissingVersionsDir_isEmpty() {
        val root = tempRoot("wcl-installed-empty")
        val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)
        val index = InstalledVersionIndex()
        assertTrue(index.listInstalled(layout).isEmpty())
        File(layout.versions).mkdirs()
        assertTrue(index.listInstalled(layout).isEmpty())
    }

    @Test
    fun launcherCore_wiresInstalledVersions() {
        val root = tempRoot("wcl-installed-core")
        val core = LauncherCore.fromFixtureManifest(
            "/workspace/mc-projects/qa/fixtures/manifest",
        )
        val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)
        writeJson(File(layout.versionJson("1.21.1")), minimalJson("1.21.1"))
        writeJar(File(layout.clientJar("1.21.1")))
        val listed = core.installedVersions().listInstalled(layout)
        assertEquals(listOf("1.21.1"), listed.map { it.id })
        assertTrue(listed.single().isComplete)
    }
}
