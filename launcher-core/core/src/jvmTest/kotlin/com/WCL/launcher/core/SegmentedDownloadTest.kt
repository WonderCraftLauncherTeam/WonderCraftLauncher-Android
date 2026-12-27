package com.WCL.launcher.core

import com.WCL.launcher.core.download.Checksum
import com.WCL.launcher.core.download.DownloadRequest
import com.WCL.launcher.core.download.DownloadResult
import com.WCL.launcher.core.download.HashAlgo
import com.WCL.launcher.core.download.HttpDownloader
import com.WCL.launcher.core.version.ManifestEndpoints
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString

class SegmentedDownloadTest {
    private val data = ByteArray(9 * 1024 * 1024 + 123) { (it * 31 + it / 977).toByte() }
    private val sha1 = Checksum(HashAlgo.SHA1, data.toByteString().sha1().hex())

    private val dir = java.nio.file.Files.createTempDirectory("wcl-download").toFile()

    private fun run(ranges: Boolean): Pair<List<String?>, ByteArray> {
        val asked = CopyOnWriteArrayList<String?>()
        val engine = MockEngine { request ->
            val range = request.headers[HttpHeaders.Range]
            asked += range
            if (range == null || !ranges) {
                respond(
                    data,
                    HttpStatusCode.OK,
                    headersOf(
                        HttpHeaders.ContentLength to listOf(data.size.toString()),
                        HttpHeaders.AcceptRanges to listOf("bytes"),
                    ),
                )
            } else {
                val (from, to) = range.removePrefix("bytes=").split('-').map(String::toInt)
                respond(
                    data.copyOfRange(from, to + 1),
                    HttpStatusCode.PartialContent,
                    headersOf(HttpHeaders.ContentRange, "bytes $from-$to/${data.size}"),
                )
            }
        }
        val dest = java.io.File(dir, "big.jar")
        val result = runBlocking {
            HttpDownloader(HttpClient(engine), retryDelayMillis = 0)
                .download(DownloadRequest("https://example.invalid/big.jar", dest.path, sha1))
        }
        assertIs<DownloadResult.Success>(result)
        return asked.toList() to dest.readBytes()
    }

    @Test
    fun large_file_is_fetched_in_ranges() {
        val (asked, bytes) = run(ranges = true)
        assertContentEquals(data, bytes)
        assertEquals(5, asked.count { it != null })
    }

    @Test
    fun server_ignoring_range_falls_back_to_single_stream() {
        val (asked, bytes) = run(ranges = false)
        assertContentEquals(data, bytes)
        assertNull(asked.last())
    }

    @Test
    fun alternate_url_is_used_when_primary_fails() {
        val hosts = CopyOnWriteArrayList<String>()
        val engine = MockEngine { request ->
            hosts += request.url.host
            if (request.url.host == "resources.download.minecraft.net") {
                respond("", HttpStatusCode.NotFound)
            } else {
                respond("ok")
            }
        }
        val result = runBlocking {
            HttpDownloader(
                HttpClient(engine),
                alternate = ManifestEndpoints::alternateDownloadUrl,
            ).download(DownloadRequest("https://resources.download.minecraft.net/ab/abc", java.io.File(dir, "abc").path))
        }
        assertIs<DownloadResult.Success>(result)
        assertEquals(listOf("resources.download.minecraft.net", "bmclapi2.bangbang93.com"), hosts.toList())
    }
}
