package com.WCL.launcher.core

import com.WCL.launcher.core.download.Checksum
import com.WCL.launcher.core.download.DownloadProgress
import com.WCL.launcher.core.download.DownloadRequest
import com.WCL.launcher.core.download.DownloadResult
import com.WCL.launcher.core.download.Downloader
import com.WCL.launcher.core.download.ProgressCallback
import com.WCL.launcher.core.install.GameInstaller
import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.path.PathLayoutFactory
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.version.GameVersion
import com.WCL.launcher.core.version.InstalledVersionIndex
import com.WCL.launcher.core.version.ManifestSource
import com.WCL.launcher.core.version.VersionCatalog
import com.WCL.launcher.core.version.VersionType
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toPath
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 离线夹具安装测试：内存中的 [VersionCatalog] 配合会实际写入 dest 的本地 [Downloader]。
 * 不发起 HTTP 请求；不改变 [com.WCL.launcher.core.download.StubDownloader] 的全局语义。
 */
class GameInstallerTest {

    @Test
    fun install_wclAndroid_writesJsonAndJarUnderDotMinecraft_andLists() = runTest {
        val env = InstallEnv()
        val root = tempRoot("wcl-install-android")
        val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)

        val result = env.installer().install(VANILLA_ID, layout)

        assertEquals(VANILLA_ID, result.versionId)
        assertEquals(layout.versionJson(VANILLA_ID), result.versionJsonPath)
        assertEquals(layout.clientJar(VANILLA_ID), result.clientJarPath)
        assertTrue(File(result.versionJsonPath).isFile, result.versionJsonPath)
        assertTrue(File(result.clientJarPath).isFile, result.clientJarPath)
        assertTrue(
            File(root, ".minecraft/versions/$VANILLA_ID/$VANILLA_ID.json").isFile,
        )
        assertTrue(
            File(root, ".minecraft/versions/$VANILLA_ID/$VANILLA_ID.jar").isFile,
        )
        assertFalse(File(root, "game/versions/$VANILLA_ID/$VANILLA_ID.json").exists())
        assertFalse(File(root, "versions/$VANILLA_ID/$VANILLA_ID.json").exists())
        assertTrue(layout.versions.endsWith("/.minecraft/versions"), layout.versions)
        assertFalse("/game/" in layout.versions, layout.versions)

        val listed = InstalledVersionIndex().listInstalled(layout)
        assertEquals(listOf(VANILLA_ID), listed.map { it.id })
        assertTrue(listed.single().isComplete)
    }

    @Test
    fun install_defaultLayout_writesJsonAndJarUnderRootVersions_andLists() = runTest {
        val env = InstallEnv()
        val root = tempRoot("wcl-install-default")
        val layout = DefaultPathLayoutFactory().create(root.absolutePath)

        val result = env.installer().install(VANILLA_ID, layout)

        assertEquals(layout.versionJson(VANILLA_ID), result.versionJsonPath)
        assertEquals(layout.clientJar(VANILLA_ID), result.clientJarPath)
        assertTrue(File(root, "versions/$VANILLA_ID/$VANILLA_ID.json").isFile)
        assertTrue(File(root, "versions/$VANILLA_ID/$VANILLA_ID.jar").isFile)
        assertFalse(File(root, ".minecraft/versions/$VANILLA_ID/$VANILLA_ID.json").exists())
        assertTrue(layout.gameDir.endsWith("/game"), layout.gameDir)
        assertTrue(
            layout.versions.endsWith("/versions") && "/game/" !in layout.versions,
            layout.versions,
        )

        val listed = InstalledVersionIndex().listInstalled(layout)
        assertEquals(listOf(VANILLA_ID), listed.map { it.id })
        assertTrue(listed.single().isComplete)
    }

    @Test
    fun install_isolatesDefaultAndWclAndroidLayouts() = runTest {
        val index = InstalledVersionIndex()

        val rootAndroid = tempRoot("wcl-install-iso-android")
        val androidLayout = WclAndroidPathLayoutFactory().create(rootAndroid.absolutePath)
        val defaultAgainstAndroid = DefaultPathLayoutFactory().create(rootAndroid.absolutePath)
        InstallEnv().installer().install(VANILLA_ID, androidLayout)
        assertEquals(listOf(VANILLA_ID), index.listInstalled(androidLayout).map { it.id })
        assertTrue(index.listInstalled(defaultAgainstAndroid).isEmpty())

        val rootDefault = tempRoot("wcl-install-iso-default")
        val defaultLayout = DefaultPathLayoutFactory().create(rootDefault.absolutePath)
        val androidAgainstDefault = WclAndroidPathLayoutFactory().create(rootDefault.absolutePath)
        InstallEnv().installer().install(VANILLA_ID, defaultLayout)
        assertEquals(listOf(VANILLA_ID), index.listInstalled(defaultLayout).map { it.id })
        assertTrue(index.listInstalled(androidAgainstDefault).isEmpty())
    }

    @Test
    fun install_missingVersionJson_throwsIllegalArgumentExceptionWithId() = runTest {
        val env = InstallEnv(jsonById = emptyMap())
        val layout = tempLayout(WclAndroidPathLayoutFactory(), "wcl-install-missing-json")
        val error = assertFailsWith<IllegalArgumentException> {
            env.installer().install("no-such-1.21.1", layout)
        }
        val msg = error.message.orEmpty()
        assertTrue("no-such-1.21.1" in msg, msg)
        assertTrue("version json missing" in msg, msg)
        assertTrue(InstalledVersionIndex().listInstalled(layout).isEmpty())
    }

    @Test
    fun install_invalidVersionJson_throwsIllegalArgumentExceptionWithId() = runTest {
        val env = InstallEnv(jsonById = mapOf("bad-json" to "this is not json"))
        val layout = tempLayout(DefaultPathLayoutFactory(), "wcl-install-bad-json")
        val error = assertFailsWith<IllegalArgumentException> {
            env.installer().install("bad-json", layout)
        }
        val msg = error.message.orEmpty()
        assertTrue("bad-json" in msg, msg)
        assertTrue("parse" in msg, msg)
    }

    @Test
    fun install_libraryFails_versionKeepsInstallingMarkerAndIsNotListed_thenRetryClearsIt() = runTest {
        val libJson = """
            {"id":"$VANILLA_ID","type":"release","mainClass":"net.minecraft.client.main.Main",
             "downloads":{"client":{"url":"https://example.invalid/client/$VANILLA_ID.jar"}},
             "libraries":[{"name":"a:b:1","downloads":{"artifact":{"path":"a/b/1/b-1.jar","url":"https://example.invalid/lib/b-1.jar"}}}]}
        """.trimIndent()
        val layout = tempLayout(WclAndroidPathLayoutFactory(), "wcl-install-marker")
        val marker = File(layout.versionDir(VANILLA_ID), ".wcl-installing")

        val broken = InstallEnv(jsonById = mapOf(VANILLA_ID to libJson), failUrlSubstrings = listOf("/lib/b-1.jar"))
        val first = broken.installer().install(VANILLA_ID, layout)
        assertTrue(first.failures.isNotEmpty())
        assertTrue(marker.isFile, "安装未完成时应保留标记")
        assertTrue(InstalledVersionIndex().listInstalled(layout).none { it.id == VANILLA_ID })

        val ok = InstallEnv(jsonById = mapOf(VANILLA_ID to libJson))
        val second = ok.installer().install(VANILLA_ID, layout)
        assertTrue(second.failures.isEmpty())
        assertFalse(marker.exists(), "补全成功后应删除标记")
        assertEquals(listOf(VANILLA_ID), InstalledVersionIndex().listInstalled(layout).map { it.id })
    }

    @Test
    fun install_missingClient_throwsAndIsNotListedAsInstalled() = runTest {
        val env = InstallEnv(failUrlSubstrings = listOf("/client/1.21.1.jar"))
        val layout = tempLayout(WclAndroidPathLayoutFactory(), "wcl-install-missing-client")
        val error = assertFailsWith<Exception> {
            env.installer().install(VANILLA_ID, layout)
        }
        assertFalse(error is IllegalArgumentException && "version json missing" in error.message.orEmpty())
        val msg = error.message.orEmpty()
        assertTrue(VANILLA_ID in msg, msg)
        assertTrue("client" in msg.lowercase(), msg)
        assertFalse(File(layout.clientJar(VANILLA_ID)).isFile)
        assertTrue(InstalledVersionIndex().listInstalled(layout).none { it.id == VANILLA_ID })
    }

    @Test
    fun install_clientDownloaderWritesNothing_throwsAndIsNotListed() = runTest {
        val env = InstallEnv(silentFailUrlSubstrings = listOf("/client/1.21.1.jar"))
        val layout = tempLayout(DefaultPathLayoutFactory(), "wcl-install-client-nowrite")
        val error = assertFailsWith<Exception> {
            env.installer().install(VANILLA_ID, layout)
        }
        val msg = error.message.orEmpty()
        assertTrue(VANILLA_ID in msg, msg)
        assertTrue(InstalledVersionIndex().listInstalled(layout).none { it.id == VANILLA_ID })
    }

    @Test
    fun install_inheritsFrom_installsParentThenChild_andListsBoth() = runTest {
        val env = InstallEnv(
            jsonById = mapOf(
                VANILLA_ID to vanillaJson(VANILLA_ID),
                CHILD_ID to childJson(CHILD_ID, VANILLA_ID),
            ),
        )
        val layout = tempLayout(WclAndroidPathLayoutFactory(), "wcl-install-inherits")
        val result = env.installer().install(CHILD_ID, layout)

        assertEquals(CHILD_ID, result.versionId)
        assertEquals(layout.versionJson(CHILD_ID), result.versionJsonPath)
        assertEquals(layout.clientJar(CHILD_ID), result.clientJarPath)
        assertTrue(File(layout.versionJson(VANILLA_ID)).isFile)
        assertTrue(File(layout.clientJar(VANILLA_ID)).isFile)
        assertTrue(File(layout.versionJson(CHILD_ID)).isFile)
        assertTrue(File(layout.clientJar(CHILD_ID)).isFile)
        assertTrue(
            File(layout.clientJar(CHILD_ID)).readBytes().contentEquals(
                File(layout.clientJar(VANILLA_ID)).readBytes(),
            ),
        )
        assertEquals(
            listOf(VANILLA_ID, CHILD_ID).sorted(),
            InstalledVersionIndex().listInstalled(layout).map { it.id },
        )
    }

    @Test
    fun install_inheritsFrom_parentFailure_failsWithBothIds() = runTest {
        val env = InstallEnv(jsonById = mapOf(CHILD_ID to childJson(CHILD_ID, VANILLA_ID)))
        val layout = tempLayout(DefaultPathLayoutFactory(), "wcl-install-parent-fail")
        val error = assertFailsWith<IllegalArgumentException> {
            env.installer().install(CHILD_ID, layout)
        }
        val msg = error.message.orEmpty()
        assertTrue(CHILD_ID in msg, msg)
        assertTrue(VANILLA_ID in msg, msg)
        assertTrue("parent" in msg.lowercase(), msg)
        assertTrue(InstalledVersionIndex().listInstalled(layout).isEmpty())
    }

    @Test
    fun install_circularInheritsFrom_failsClearly() = runTest {
        val env = InstallEnv(
            jsonById = mapOf(
                "loop-a" to childJson("loop-a", "loop-b"),
                "loop-b" to childJson("loop-b", "loop-a"),
            ),
        )
        val layout = tempLayout(WclAndroidPathLayoutFactory(), "wcl-install-circular")
        val error = assertFailsWith<IllegalArgumentException> {
            env.installer().install("loop-a", layout)
        }
        val msg = error.message.orEmpty()
        assertTrue("circular" in msg.lowercase(), msg)
        assertTrue("loop-a" in msg, msg)
        assertTrue("loop-b" in msg, msg)
        assertTrue(InstalledVersionIndex().listInstalled(layout).isEmpty())
    }

    @Test
    fun install_unwritableDirectory_failsClearly() = runTest {
        val env = InstallEnv()
        val root = tempRoot("wcl-install-unwritable")
        val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)
        File(root, ".minecraft").mkdirs()
        File(root, ".minecraft/versions").writeText("not-a-directory")

        val error = assertFailsWith<Exception> {
            env.installer().install(VANILLA_ID, layout)
        }
        val msg = error.message.orEmpty()
        assertTrue(VANILLA_ID in msg, msg)
        assertTrue(
            "write" in msg.lowercase() || "directory" in msg.lowercase() || "json" in msg.lowercase(),
            msg,
        )
        assertTrue(InstalledVersionIndex().listInstalled(layout).isEmpty())
    }

    @Test
    fun launcherCore_gameInstaller_installsThroughFrozenApi() = runTest {
        val env = InstallEnv()
        val root = tempRoot("wcl-install-core-api")
        val core = LauncherCore(
            versions = env.catalog,
            downloader = env.downloader,
            launchSpecs = com.WCL.launcher.core.launch.DefaultLaunchSpecFactory(),
            paths = WclAndroidPathLayoutFactory(),
            sessions = com.WCL.launcher.core.session.InMemorySessionStore(),
        )
        val layout = core.paths.create(root.absolutePath)
        val result = core.gameInstaller(downloadAssetObjects = false).install(VANILLA_ID, layout)
        assertEquals(layout.clientJar(VANILLA_ID), result.clientJarPath)
        assertEquals(listOf(VANILLA_ID), core.installedVersions().listInstalled(layout).map { it.id })
    }

    private fun tempRoot(prefix: String): File =
        File.createTempFile(prefix, "").apply {
            delete()
            mkdirs()
            deleteOnExit()
        }

    private fun tempLayout(factory: PathLayoutFactory, prefix: String): PathLayout =
        factory.create(tempRoot(prefix).absolutePath)

    private class MemoryVersionCatalog(
        private val jsonById: Map<String, String>,
    ) : VersionCatalog {
        private fun versions(): List<GameVersion> =
            jsonById.keys.map { GameVersion(it, VersionType.RELEASE) }

        override suspend fun listVersions(): List<GameVersion> = versions()

        override suspend fun resolveManifest(source: ManifestSource): List<GameVersion> = versions()

        override suspend fun findById(id: String): GameVersion? = versions().find { it.id == id }

        override suspend fun fetchVersionJson(id: String): String? = jsonById[id]
    }

    /**
     * 测试专用的本地下载器：按 URL 将内容写入 dest；可配置为失败或不写入磁盘。
     * 与 [com.WCL.launcher.core.download.StubDownloader] 相互独立，避免改变 stubs() 及夹具语义。
     */
    private class LocalWritingDownloader(
        private val fileSystem: FileSystem = FileSystem.SYSTEM,
        private val payloadByUrl: Map<String, ByteArray> = emptyMap(),
        private val failUrlSubstrings: List<String> = emptyList(),
        private val silentFailUrlSubstrings: List<String> = emptyList(),
        private val defaultPayload: ByteArray = FAKE_JAR,
    ) : Downloader {
        override suspend fun download(
            request: DownloadRequest,
            onProgress: ProgressCallback?,
        ): DownloadResult {
            if (failUrlSubstrings.any { it in request.url || it in request.destPath }) {
                return DownloadResult.Failed("configured fail for ${request.url}")
            }
            if (silentFailUrlSubstrings.any { it in request.url || it in request.destPath }) {
                onProgress?.onProgress(DownloadProgress(1, 1))
                return DownloadResult.Success(request.destPath, verified = true)
            }
            val dest = request.destPath.toPath()
            dest.parent?.let { parent ->
                if (!fileSystem.exists(parent)) fileSystem.createDirectories(parent)
            }
            val bytes = payloadByUrl[request.url] ?: defaultPayload
            fileSystem.write(dest) { write(bytes) }
            onProgress?.onProgress(DownloadProgress(bytes.size.toLong(), bytes.size.toLong()))
            return DownloadResult.Success(request.destPath, verified = true)
        }

        override suspend fun verify(path: String, checksum: Checksum): Boolean =
            fileSystem.exists(path.toPath())
    }

    private class InstallEnv(
        jsonById: Map<String, String> = mapOf(VANILLA_ID to vanillaJson(VANILLA_ID)),
        failUrlSubstrings: List<String> = emptyList(),
        silentFailUrlSubstrings: List<String> = emptyList(),
    ) {
        val catalog: VersionCatalog = MemoryVersionCatalog(jsonById)
        val downloader: Downloader = LocalWritingDownloader(
            failUrlSubstrings = failUrlSubstrings,
            silentFailUrlSubstrings = silentFailUrlSubstrings,
        )

        fun installer(): GameInstaller = GameInstaller(
            catalog = catalog,
            downloader = downloader,
            downloadAssetObjects = false,
        )
    }

    companion object {
        private const val VANILLA_ID = "1.21.1"
        private const val CHILD_ID = "1.21.1-custom"
        private val FAKE_JAR = "fake-client-bytes".toByteArray()

        private fun vanillaJson(id: String): String =
            """
            {
              "id": "$id",
              "type": "release",
              "mainClass": "net.minecraft.client.main.Main",
              "downloads": {
                "client": { "url": "https://example.invalid/client/$id.jar" }
              }
            }
            """.trimIndent()

        private fun childJson(id: String, parentId: String): String =
            """
            {
              "id": "$id",
              "type": "release",
              "mainClass": "net.minecraft.client.main.Main",
              "inheritsFrom": "$parentId"
            }
            """.trimIndent()
    }
}
