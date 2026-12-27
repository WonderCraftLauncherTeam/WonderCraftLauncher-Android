package com.WCL.launcher.core

import com.WCL.launcher.core.loader.FabricMeta
import com.WCL.launcher.core.download.Checksum
import com.WCL.launcher.core.download.DownloadProgress
import com.WCL.launcher.core.download.DownloadRequest
import com.WCL.launcher.core.download.DownloadResult
import com.WCL.launcher.core.download.Downloader
import com.WCL.launcher.core.download.ProgressCallback
import com.WCL.launcher.core.install.GameInstaller
import com.WCL.launcher.core.launch.JsonLaunchSpecFactory
import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.version.GameVersion
import com.WCL.launcher.core.version.LibraryRules
import com.WCL.launcher.core.version.ManifestSource
import com.WCL.launcher.core.version.VersionCatalog
import com.WCL.launcher.core.version.VersionJson
import com.WCL.launcher.core.version.VersionType
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okio.Path.Companion.toPath
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * inheritsFrom（Fabric/Forge 等子版本）的合并、启动参数、架构匹配，
 * 以及安装时子版本继承父版本 natives 与失败处理的回归测试。
 */
class InheritsFromTest {

    // ---------- VersionJson.resolve ----------

    @Test
    fun resolve_mergesLibrariesAndArgs_childWinsOnSameArtifact() {
        val parsed = VersionJson.resolve(CHILD) { id -> if (id == PARENT_ID) PARENT else null }

        assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient", parsed.mainClass)
        // 子版本的库在前；asm 仅保留子版本的 9.6，不保留父版本的 9.3
        assertEquals(
            listOf("org.ow2.asm:asm:9.6", "net.fabricmc:fabric-loader:0.15.0", "com.mojang:logging:1.0"),
            parsed.libraries.map { it.name },
        )
        // 继承父版本的资源索引和 client
        assertEquals("8", parsed.assetIndex?.id)
        assertTrue(parsed.client != null)
        // jvm / game 参数：父版本在前、子版本在后
        assertEquals(
            listOf("-Dparent=1", "-Dchild=1"),
            parsed.jvmArgumentElements!!.map { it.jsonPrimitive.content },
        )
        assertEquals(
            listOf("--username", "${D}{auth_player_name}", "--assetIndex", "${D}{assets_index_name}", "--fabric"),
            parsed.gameArgumentElements!!.map { it.jsonPrimitive.content },
        )
    }

    @Test
    fun resolve_childWithoutMainClass_inheritsParentMainClass() {
        val child = """{"id":"child","inheritsFrom":"$PARENT_ID"}"""
        val parsed = VersionJson.resolve(child) { id -> if (id == PARENT_ID) PARENT else null }
        assertEquals("net.minecraft.client.main.Main", parsed.mainClass)
    }

    @Test
    fun resolve_versionWithoutInheritsFrom_isUnchanged() {
        val parsed = VersionJson.resolve(PARENT) { error("must not load a parent") }
        assertEquals(PARENT_ID, parsed.id)
        assertEquals(2, parsed.libraries.size)
    }

    @Test
    fun resolve_missingParent_throwsWithBothIds() {
        val e = assertFailsWith<IllegalArgumentException> {
            VersionJson.resolve(CHILD) { null }
        }
        assertTrue(PARENT_ID in e.message.orEmpty(), e.message)
        assertTrue(CHILD_ID in e.message.orEmpty(), e.message)
    }

    @Test
    fun resolve_circularInheritsFrom_throws() {
        val a = """{"id":"a","inheritsFrom":"b"}"""
        val b = """{"id":"b","inheritsFrom":"a"}"""
        val e = assertFailsWith<IllegalArgumentException> {
            VersionJson.resolve(a) { id -> if (id == "b") b else if (id == "a") a else null }
        }
        assertTrue("circular" in e.message.orEmpty(), e.message)
    }

    @Test
    fun parse_mavenOnlyLibrary_getsArtifactFromRepositoryUrl() {
        val lib = VersionJson.parse(
            """{"id":"f","libraries":[{"name":"net.fabricmc:sponge-mixin:0.15.4+mixin.0.8.7",
               "url":"https://maven.fabricmc.net/","sha1":"abc"}]}""",
        ).libraries.single()
        val path = "net/fabricmc/sponge-mixin/0.15.4+mixin.0.8.7/sponge-mixin-0.15.4+mixin.0.8.7.jar"
        assertEquals(path, lib.artifact?.path)
        assertEquals("https://maven.fabricmc.net/$path", lib.artifact?.url)
        assertEquals("abc", lib.artifact?.sha1)
    }

    @Test
    fun rename_keepsContentAndRemembersGameVersion() {
        val renamed = VersionJson.parse(VersionJson.rename(CHILD, "我的生存", PARENT_ID))
        assertEquals("我的生存", renamed.id)
        assertEquals(PARENT_ID, renamed.clientVersion)
        assertEquals(VersionJson.parse(CHILD).libraries, renamed.libraries)
    }

    @Test
    fun fabricLoaderList_parsesVersionsInOrder() {
        val list = FabricMeta.parseLoaderList(
            """[{"loader":{"version":"0.17.0","stable":true}},{"loader":{"version":"0.16.9","stable":false}}]""",
        )
        assertEquals(listOf("0.17.0", "0.16.9"), list.map { it.version })
        assertEquals(listOf(true, false), list.map { it.stable })
    }

    // ---------- JsonLaunchSpecFactory ----------

    @Test
    fun buildFromInstalled_inheritedChild_usesParentLibrariesAssetsAndArgs() {
        val layout = tempLayout()
        writeVersion(layout, PARENT_ID, PARENT)
        writeVersion(layout, CHILD_ID, CHILD)

        val spec = JsonLaunchSpecFactory().buildFromInstalled(
            versionId = CHILD_ID,
            layout = layout,
            session = AccountSession.offline("Steve"),
        )

        assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient", spec.mainClass)
        val cp = spec.classpath
        assertTrue(layout.libraryFile("org/ow2/asm/asm/9.6/asm-9.6.jar") in cp, cp.toString())
        assertFalse(layout.libraryFile("org/ow2/asm/asm/9.3/asm-9.3.jar") in cp, cp.toString())
        assertTrue(layout.libraryFile("com/mojang/logging/1.0/logging-1.0.jar") in cp, cp.toString())
        assertTrue(layout.libraryFile("net/fabricmc/fabric-loader/0.15.0/fabric-loader-0.15.0.jar") in cp)
        assertEquals(layout.clientJar(CHILD_ID), cp.last())

        val game = spec.gameArgs
        assertEquals("Steve", game[game.indexOf("--username") + 1])
        // 资源索引来自父版本，而非回退为版本号
        assertEquals("8", game[game.indexOf("--assetIndex") + 1])
        assertTrue("--fabric" in game, game.toString())
        assertTrue("-Dparent=1" in spec.jvmArgs && "-Dchild=1" in spec.jvmArgs, spec.jvmArgs.toString())
    }

    @Test
    fun buildFromInstalled_legacyParentWithModernChild_keepsBothArgSets() {
        val parent = """
            {"id":"old","mainClass":"net.minecraft.client.main.Main",
             "minecraftArguments":"--username ${D}{auth_player_name} --version ${D}{version_name}"}
        """.trimIndent()
        val child = """
            {"id":"old-loader","inheritsFrom":"old",
             "arguments":{"game":["--extra"]}}
        """.trimIndent()
        val layout = tempLayout()
        writeVersion(layout, "old", parent)
        writeVersion(layout, "old-loader", child)

        val game = JsonLaunchSpecFactory().buildFromInstalled(
            versionId = "old-loader",
            layout = layout,
            session = AccountSession.offline("Steve"),
        ).gameArgs

        assertEquals(listOf("--username", "Steve", "--version", "old-loader", "--extra"), game)
    }

    @Test
    fun buildFromInstalled_parentJsonMissing_failsClearly() {
        val layout = tempLayout()
        writeVersion(layout, CHILD_ID, CHILD)
        val e = assertFailsWith<IllegalArgumentException> {
            JsonLaunchSpecFactory().buildFromInstalled(CHILD_ID, layout, AccountSession.offline("Steve"))
        }
        assertTrue(PARENT_ID in e.message.orEmpty(), e.message)
    }

    // ---------- LibraryRules 架构 ----------

    @Test
    fun libraryRules_archIsNormalised() {
        fun rules(arch: String) = VersionJson.json.parseToJsonElement(
            """[{"action":"allow","os":{"name":"linux","arch":"$arch"}}]""",
        ).jsonArray

        // 在 Android arm64 设备上，aarch64 / arm64 / arm64-v8a 写法等价
        for (have in listOf("arm64", "aarch64", "arm64-v8a")) {
            assertTrue(LibraryRules.allows(rules("arm64"), "linux", have), have)
            assertFalse(LibraryRules.allows(rules("x86_64"), "linux", have), have)
        }
        assertTrue(LibraryRules.allows(rules("x86_64"), "linux", "amd64"))
        assertFalse(LibraryRules.allows(rules("arm64"), "linux", "x86_64"))
        // x86 规则仅匹配 32 位 x86，不匹配 x86_64
        assertTrue(LibraryRules.allows(rules("x86"), "linux", "i686"))
        assertFalse(LibraryRules.allows(rules("x86"), "linux", "x86_64"))
        // 32 位 ARM
        assertTrue(LibraryRules.allows(rules("arm32"), "linux", "armeabi-v7a"))
        assertFalse(LibraryRules.allows(rules("arm32"), "linux", "arm64"))
    }

    // ---------- GameInstaller ----------

    @Test
    fun install_child_extractsParentNativesIntoChildNativesDir() = runTest {
        val layout = tempLayout()
        val env = InstallEnv(
            jsonById = mapOf(PARENT_ID to PARENT_WITH_NATIVES, "child" to CHILD_NO_LIBS),
        )
        val result = env.installer().install("child", layout)

        assertTrue(result.failures.isEmpty(), result.failures.toString())
        assertTrue(File(layout.nativesDir("child"), "liblwjgl.so").isFile, "child natives dir")
        assertTrue(File(layout.nativesDir(PARENT_ID), "liblwjgl.so").isFile, "parent natives dir")
    }

    @Test
    fun install_child_reportsParentFailures() = runTest {
        val layout = tempLayout()
        val env = InstallEnv(
            jsonById = mapOf(PARENT_ID to PARENT_WITH_NATIVES, "child" to CHILD_NO_LIBS),
            failUrlSubstrings = listOf("natives.jar"),
        )
        val result = env.installer().install("child", layout)

        assertTrue(
            result.failures.any { it.startsWith("parent $PARENT_ID") && "natives" in it },
            result.failures.toString(),
        )
    }

    // ---------- helpers ----------

    private fun tempLayout(): PathLayout {
        val root = File.createTempFile("wcl-inherit", "").apply {
            delete()
            mkdirs()
            deleteOnExit()
        }
        return DefaultPathLayoutFactory().create(root.absolutePath)
    }

    private fun writeVersion(layout: PathLayout, id: String, json: String) {
        val f = File(layout.versionJson(id))
        f.parentFile.mkdirs()
        f.writeText(json)
    }

    private class MemoryCatalog(private val jsonById: Map<String, String>) : VersionCatalog {
        private fun versions() = jsonById.keys.map { GameVersion(it, VersionType.RELEASE) }
        override suspend fun listVersions() = versions()
        override suspend fun resolveManifest(source: ManifestSource) = versions()
        override suspend fun findById(id: String) = versions().find { it.id == id }
        override suspend fun fetchVersionJson(id: String): String? = jsonById[id]
    }

    /** 按 URL 写入内容；natives.jar 返回包含 liblwjgl.so 的真实 zip。 */
    private class WritingDownloader(private val failUrlSubstrings: List<String>) : Downloader {
        override suspend fun download(request: DownloadRequest, onProgress: ProgressCallback?): DownloadResult {
            if (failUrlSubstrings.any { it in request.url }) {
                return DownloadResult.Failed("configured fail for ${request.url}")
            }
            val dest = request.destPath.toPath()
            okio.FileSystem.SYSTEM.createDirectories(dest.parent!!)
            val bytes = if (request.url.endsWith("natives.jar")) NATIVES_ZIP else "fake".toByteArray()
            okio.FileSystem.SYSTEM.write(dest) { write(bytes) }
            onProgress?.onProgress(DownloadProgress(bytes.size.toLong(), bytes.size.toLong()))
            return DownloadResult.Success(request.destPath, verified = true)
        }

        override suspend fun verify(path: String, checksum: Checksum): Boolean =
            okio.FileSystem.SYSTEM.exists(path.toPath())
    }

    private class InstallEnv(
        jsonById: Map<String, String>,
        failUrlSubstrings: List<String> = emptyList(),
    ) {
        private val catalog = MemoryCatalog(jsonById)
        private val downloader = WritingDownloader(failUrlSubstrings)
        fun installer() = GameInstaller(catalog, downloader, downloadAssetObjects = false)
    }

    companion object {
        private const val D = "$"
        private const val PARENT_ID = "1.20.1"
        private const val CHILD_ID = "fabric-loader-0.15.0-1.20.1"

        private val NATIVES_ZIP: ByteArray = ByteArrayOutputStream().also { bos ->
            ZipOutputStream(bos).use { z ->
                z.putNextEntry(ZipEntry("linux/arm64/liblwjgl.so"))
                z.write(byteArrayOf(1, 2, 3))
                z.closeEntry()
            }
        }.toByteArray()

        private val PARENT = """
            {
              "id": "$PARENT_ID", "type": "release",
              "mainClass": "net.minecraft.client.main.Main",
              "assets": "8",
              "assetIndex": {"id": "8", "url": "https://example.invalid/8.json"},
              "downloads": {"client": {"url": "https://example.invalid/client.jar"}},
              "arguments": {
                "game": ["--username", "${D}{auth_player_name}", "--assetIndex", "${D}{assets_index_name}"],
                "jvm": ["-Dparent=1"]
              },
              "libraries": [
                {"name": "org.ow2.asm:asm:9.3", "downloads": {"artifact": {
                  "path": "org/ow2/asm/asm/9.3/asm-9.3.jar", "url": "https://example.invalid/asm93.jar"}}},
                {"name": "com.mojang:logging:1.0", "downloads": {"artifact": {
                  "path": "com/mojang/logging/1.0/logging-1.0.jar", "url": "https://example.invalid/log.jar"}}}
              ]
            }
        """.trimIndent()

        private val CHILD = """
            {
              "id": "$CHILD_ID", "inheritsFrom": "$PARENT_ID", "type": "release",
              "mainClass": "net.fabricmc.loader.impl.launch.knot.KnotClient",
              "arguments": {"game": ["--fabric"], "jvm": ["-Dchild=1"]},
              "libraries": [
                {"name": "org.ow2.asm:asm:9.6", "downloads": {"artifact": {
                  "path": "org/ow2/asm/asm/9.6/asm-9.6.jar", "url": "https://example.invalid/asm96.jar"}}},
                {"name": "net.fabricmc:fabric-loader:0.15.0", "downloads": {"artifact": {
                  "path": "net/fabricmc/fabric-loader/0.15.0/fabric-loader-0.15.0.jar",
                  "url": "https://example.invalid/loader.jar"}}}
              ]
            }
        """.trimIndent()

        private val PARENT_WITH_NATIVES = """
            {
              "id": "$PARENT_ID", "type": "release",
              "mainClass": "net.minecraft.client.main.Main",
              "downloads": {"client": {"url": "https://example.invalid/client.jar"}},
              "libraries": [
                {"name": "org.lwjgl:lwjgl-platform:2.9.4",
                 "natives": {"linux": "natives-linux"},
                 "downloads": {"classifiers": {"natives-linux": {
                   "path": "org/lwjgl/lwjgl-platform/2.9.4/lwjgl-platform-2.9.4-natives-linux.jar",
                   "url": "https://example.invalid/natives.jar"}}}}
              ]
            }
        """.trimIndent()

        private val CHILD_NO_LIBS = """{"id":"child","inheritsFrom":"$PARENT_ID","type":"release"}"""
    }
}
