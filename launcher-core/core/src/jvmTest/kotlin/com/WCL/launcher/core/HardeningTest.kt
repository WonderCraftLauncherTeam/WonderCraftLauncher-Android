package com.WCL.launcher.core

import com.WCL.launcher.core.download.Checksum
import com.WCL.launcher.core.download.DownloadRequest
import com.WCL.launcher.core.download.DownloadResult
import com.WCL.launcher.core.download.HashAlgo
import com.WCL.launcher.core.download.HttpDownloader
import com.WCL.launcher.core.launch.ArgumentInterpolator
import com.WCL.launcher.core.launch.JoinServer
import com.WCL.launcher.core.launch.JsonLaunchSpecFactory
import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.version.LibraryRules
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HardeningTest {
    private val body = "hello world".encodeToByteArray()
    private val sha1 = "2aae6c35c94fcfb415dbe95f408b9ce91ee846ed"

    private fun tempDir(): File = Files.createTempDirectory("wcl").toFile()

    private fun downloader(engine: MockEngine) =
        HttpDownloader(HttpClient(engine) { expectSuccess = false }, retryDelayMillis = 1)

    @Test
    fun retries_server_error_then_succeeds() = runBlocking {
        var calls = 0
        val engine = MockEngine {
            if (++calls < 3) respond("busy", HttpStatusCode.ServiceUnavailable) else respond(body)
        }
        val dest = File(tempDir(), "a.bin")
        val result = downloader(engine).download(DownloadRequest("http://x/a", dest.path, Checksum(HashAlgo.SHA1, sha1)))
        assertIs<DownloadResult.Success>(result)
        assertEquals(3, calls)
        assertContentEquals(body, dest.readBytes())
    }

    @Test
    fun does_not_retry_not_found() = runBlocking {
        var calls = 0
        val engine = MockEngine { calls++; respond("no", HttpStatusCode.NotFound) }
        val result = downloader(engine).download(DownloadRequest("http://x/a", File(tempDir(), "a").path))
        assertIs<DownloadResult.Failed>(result)
        assertEquals(1, calls)
    }

    @Test
    fun truncated_body_leaves_no_file() = runBlocking {
        val engine = MockEngine {
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "999"))
        }
        val dir = tempDir()
        val result = downloader(engine).download(DownloadRequest("http://x/a", File(dir, "a.bin").path))
        assertIs<DownloadResult.Failed>(result)
        assertTrue(dir.list()!!.isEmpty(), dir.list()!!.joinToString())
    }

    @Test
    fun bad_checksum_keeps_existing_file_untouched() = runBlocking {
        val engine = MockEngine { respond("tampered") }
        val dir = tempDir()
        val dest = File(dir, "a.bin").apply { writeText("previous") }
        val result = downloader(engine).download(DownloadRequest("http://x/a", dest.path, Checksum(HashAlgo.SHA1, sha1)))
        assertIs<DownloadResult.Failed>(result)
        assertEquals("previous", dest.readText())
        assertEquals(listOf("a.bin"), dir.list()!!.toList())
    }

    @Test
    fun cancellation_is_not_reported_as_failure() {
        val engine = MockEngine { throw CancellationException("stop") }
        assertFailsWith<CancellationException> {
            runBlocking { downloader(engine).download(DownloadRequest("http://x/a", File(tempDir(), "a").path)) }
        }
    }

    @Test
    fun paths_cannot_escape_data_dir() {
        val layout = DefaultPathLayoutFactory().create("/r")
        assertEquals("/r/libraries/a/b/c.jar", layout.libraryFile("a/b/c.jar"))
        for (bad in listOf("../x", "a/../../x", "/etc/passwd", "a\\..\\x", "")) {
            assertFailsWith<IllegalArgumentException>(bad) { layout.libraryFile(bad) }
        }
        assertFailsWith<IllegalArgumentException> { layout.versionJson("../evil") }
        assertFailsWith<IllegalArgumentException> { layout.versionDir("..") }
        assertFailsWith<IllegalArgumentException> { layout.assetObjectFile("..") }
        assertFailsWith<IllegalArgumentException> { layout.assetIndexFile("a/b") }
        assertEquals("/r/versions/1.21.1-Fabric 0.16", layout.versionDir("1.21.1-Fabric 0.16"))
    }

    @Test
    fun rules_combine_os_and_features() {
        fun rules(text: String) = Json.parseToJsonElement(text).jsonArray
        // 全部允许、仅 Windows 禁止：在 Linux 上应予保留
        val allButWindows = rules("""[{"action":"allow"},{"action":"disallow","os":{"name":"windows"}}]""")
        assertTrue(LibraryRules.evaluate(allButWindows, "linux", "arm64", emptyMap()))
        assertFalse(LibraryRules.evaluate(allButWindows, "windows", "x86_64", emptyMap()))
        val demo = rules("""[{"action":"allow","features":{"is_demo_user":true}}]""")
        assertFalse(LibraryRules.evaluate(demo, "linux", "arm64", mapOf("is_demo_user" to false)))
        assertTrue(LibraryRules.evaluate(demo, "linux", "arm64", mapOf("is_demo_user" to true)))
    }

    @Test
    fun placeholders_are_substituted_once() {
        val vars = mapOf("auth_player_name" to "\${auth_access_token}", "auth_access_token" to "secret")
        assertEquals("\${auth_access_token}", ArgumentInterpolator.replace("\${auth_player_name}", vars))
        assertEquals("\${unknown}", ArgumentInterpolator.replace("\${unknown}", vars))
    }

    @Test
    fun session_string_hides_token_and_port_is_checked() {
        val session = AccountSession("id", "name", "uuid", "very-secret")
        assertFalse("very-secret" in session.toString())
        assertFailsWith<IllegalArgumentException> { JoinServer.args("host", 70000) }
    }

    @Test
    fun join_server_uses_quick_play_when_version_supports_it() {
        fun gameArgs(arguments: String): List<String> {
            val layout = DefaultPathLayoutFactory().create(tempDir().path)
            File(layout.versionDir("v")).mkdirs()
            File(layout.versionJson("v")).writeText(
                """{"id":"v","mainClass":"M","libraries":[],"arguments":{"game":$arguments}}""",
            )
            return JsonLaunchSpecFactory().buildFromInstalled(
                "v", layout, AccountSession.offline("p"), extraGameArgs = JoinServer.args("mc.example.com", 1234),
            ).gameArgs
        }
        val quick = """[{"rules":[{"action":"allow","features":{"is_quick_play_multiplayer":true}}],
            "value":["--quickPlayMultiplayer","x"]}]"""
        assertEquals(listOf("--quickPlayMultiplayer", "mc.example.com:1234"), gameArgs(quick))
        assertEquals(listOf("--server", "mc.example.com", "--port", "1234"), gameArgs("[]"))
    }
}
