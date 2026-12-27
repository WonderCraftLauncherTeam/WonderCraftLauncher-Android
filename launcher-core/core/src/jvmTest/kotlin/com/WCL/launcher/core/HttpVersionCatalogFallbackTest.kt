package com.WCL.launcher.core

import com.WCL.launcher.core.version.HttpVersionCatalog
import com.WCL.launcher.core.version.ManifestEndpoints
import com.WCL.launcher.core.version.ManifestFetchException
import com.WCL.launcher.core.version.ManifestSource
import com.WCL.launcher.core.version.formatManifestFetchUserMessage
import com.WCL.launcher.core.version.isRetryableManifestFailure
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.errors.IOException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 无网络：使用 MockEngine 模拟 Official 失败 → 自动切换至 Bmcl。
 */
class HttpVersionCatalogFallbackTest {
    private val fixtureJson = """
        {
          "latest": {"release": "1.21.1", "snapshot": "1.21.1"},
          "versions": [
            {
              "id": "1.21.1",
              "type": "release",
              "url": "https://piston-meta.mojang.com/v1/packages/deadbeef/1.21.1.json",
              "time": "2024-08-08T12:26:35+00:00",
              "releaseTime": "2024-08-08T12:26:35+00:00",
              "sha1": "deadbeef",
              "complianceLevel": 1
            }
          ]
        }
    """.trimIndent()

    private fun client(
        official: suspend () -> Unit = {},
        bmclBody: String = fixtureJson,
        bmclStatus: HttpStatusCode = HttpStatusCode.OK,
    ): HttpClient = HttpClient(MockEngine) {
        expectSuccess = false
        engine {
            addHandler { request ->
                val host = request.url.host
                when {
                    host.contains("piston-meta") || host.contains("mojang") -> {
                        official()
                        respondError(HttpStatusCode.ServiceUnavailable)
                    }
                    host.contains("bmclapi") -> {
                        respond(
                            bmclBody,
                            bmclStatus,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                    else -> error("unexpected url ${request.url}")
                }
            }
        }
    }

    @Test
    fun official_5xx_falls_back_to_bmcl_on_listVersions() = runBlocking {
        val hits = mutableListOf<String>()
        val http = HttpClient(MockEngine) {
            expectSuccess = false
            engine {
                addHandler { request ->
                    val host = request.url.host
                    hits += host
                    when {
                        host.contains("piston-meta") ->
                            respondError(HttpStatusCode.ServiceUnavailable)
                        host.contains("bmclapi") ->
                            respond(
                                fixtureJson,
                                HttpStatusCode.OK,
                                headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        else -> error("unexpected ${request.url}")
                    }
                }
            }
        }
        try {
            val catalog = HttpVersionCatalog(http, ManifestEndpoints.Official)
            val list = catalog.listVersions()
            assertTrue(list.any { it.id == "1.21.1" }, "expected 1.21.1 after Bmcl fallback")
            assertEquals(ManifestEndpoints.BmclApi.label, catalog.cachedSourceLabel())
            assertEquals(ManifestEndpoints.BmclApi, catalog.activeEndpoints)
            // version url rewritten to bmcl
            val v = list.first { it.id == "1.21.1" }
            assertTrue(v.url!!.contains("bmclapi2"), "url should be rewritten: ${v.url}")
            assertTrue(hits.any { it.contains("piston-meta") })
            assertTrue(hits.any { it.contains("bmclapi") })

            val core = LauncherCore.default(endpoints = ManifestEndpoints.Official, http = http)
            // force same fallback path via catalog already done; new core has own catalog
            core.close()
        } finally {
            http.close()
        }
    }

    @Test
    fun launcherCore_activeEndpoints_follows_catalog_fallback() = runBlocking {
        val http = client()
        try {
            val core = LauncherCore.default(endpoints = ManifestEndpoints.Official, http = http)
            assertEquals(ManifestEndpoints.Official, core.endpoints)
            core.versions.listVersions()
            assertEquals(ManifestEndpoints.BmclApi, core.activeEndpoints)
            assertEquals(ManifestEndpoints.BmclApi.label, (core.versions as HttpVersionCatalog).cachedSourceLabel())
        } finally {
            http.close()
        }
    }

    @Test
    fun official_success_keeps_official_no_bmcl_hit() = runBlocking {
        val hits = mutableListOf<String>()
        val http = HttpClient(MockEngine) {
            expectSuccess = false
            engine {
                addHandler { request ->
                    hits += request.url.host
                    when {
                        request.url.host.contains("piston-meta") ->
                            respond(
                                fixtureJson,
                                HttpStatusCode.OK,
                                headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        else -> error("should not hit ${request.url}")
                    }
                }
            }
        }
        try {
            val catalog = HttpVersionCatalog(http, ManifestEndpoints.Official)
            val list = catalog.listVersions()
            assertTrue(list.any { it.id == "1.21.1" })
            assertEquals(ManifestEndpoints.Official.label, catalog.cachedSourceLabel())
            assertEquals(ManifestEndpoints.Official, catalog.activeEndpoints)
            assertTrue(hits.all { it.contains("piston-meta") })
            assertFalse(hits.any { it.contains("bmclapi") })
        } finally {
            http.close()
        }
    }

    @Test
    fun official_4xx_does_not_fallback() = runBlocking {
        val http = HttpClient(MockEngine) {
            expectSuccess = false
            engine {
                addHandler { request ->
                    when {
                        request.url.host.contains("piston-meta") ->
                            respondError(HttpStatusCode.NotFound)
                        else -> error("should not fallback to ${request.url}")
                    }
                }
            }
        }
        try {
            val catalog = HttpVersionCatalog(http, ManifestEndpoints.Official)
            val ex = assertFailsWith<ManifestFetchException> { catalog.listVersions() }
            assertEquals(404, ex.httpStatus)
            assertEquals(ManifestEndpoints.Official, catalog.activeEndpoints)
            assertEquals(null, catalog.cachedSourceLabel())
        } finally {
            http.close()
        }
    }

    @Test
    fun official_timeout_falls_back_to_bmcl() = runBlocking {
        val http = HttpClient(MockEngine) {
            expectSuccess = false
            engine {
                addHandler { request ->
                    when {
                        request.url.host.contains("piston-meta") ->
                            throw IOException("Connect timed out to piston-meta.mojang.com")
                        request.url.host.contains("bmclapi") ->
                            respond(
                                fixtureJson,
                                HttpStatusCode.OK,
                                headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        else -> error("unexpected ${request.url}")
                    }
                }
            }
        }
        try {
            val catalog = HttpVersionCatalog(http, ManifestEndpoints.Official)
            val list = catalog.listVersions()
            assertTrue(list.any { it.id == "1.21.1" })
            assertEquals(ManifestEndpoints.BmclApi.label, catalog.cachedSourceLabel())
        } finally {
            http.close()
        }
    }

    @Test
    fun default_bmcl_does_not_try_official() = runBlocking {
        val http = HttpClient(MockEngine) {
            expectSuccess = false
            engine {
                addHandler { request ->
                    when {
                        request.url.host.contains("bmclapi") ->
                            respond(
                                fixtureJson,
                                HttpStatusCode.OK,
                                headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        else -> error("default Bmcl must not hit ${request.url}")
                    }
                }
            }
        }
        try {
            val catalog = HttpVersionCatalog(http, ManifestEndpoints.BmclApi)
            val list = catalog.listVersions()
            assertTrue(list.any { it.id == "1.21.1" })
            assertEquals(ManifestEndpoints.BmclApi.label, catalog.cachedSourceLabel())
        } finally {
            http.close()
        }
    }

    @Test
    fun resolveManifest_mirror_sets_active_bmcl() = runBlocking {
        val http = HttpClient(MockEngine) {
            expectSuccess = false
            engine {
                addHandler { request ->
                    when {
                        request.url.host.contains("bmclapi") ->
                            respond(
                                fixtureJson,
                                HttpStatusCode.OK,
                                headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        else -> error("unexpected ${request.url}")
                    }
                }
            }
        }
        try {
            val catalog = HttpVersionCatalog(http, ManifestEndpoints.Official)
            catalog.resolveManifest(ManifestSource.MIRROR)
            assertEquals(ManifestEndpoints.BmclApi, catalog.activeEndpoints)
            assertEquals(ManifestEndpoints.BmclApi.label, catalog.cachedSourceLabel())
        } finally {
            http.close()
        }
    }

    @Test
    fun official_and_bmcl_fail_user_message_lists_both_endpoints() = runBlocking {
        val http = HttpClient(MockEngine) {
            expectSuccess = false
            engine {
                addHandler { request ->
                    when {
                        request.url.host.contains("piston-meta") ->
                            throw IOException("Connect timed out to piston-meta.mojang.com")
                        request.url.host.contains("bmclapi") ->
                            throw IOException("SSL handshake failed")
                        else -> error("unexpected ${request.url}")
                    }
                }
            }
        }
        try {
            val catalog = HttpVersionCatalog(http, ManifestEndpoints.Official)
            val ex = assertFailsWith<ManifestFetchException> { catalog.listVersions() }
            assertEquals(ManifestEndpoints.BmclApi.label, ex.endpointLabel)
            val officialSuppressed = ex.suppressed.filterIsInstance<ManifestFetchException>()
            assertTrue(
                officialSuppressed.any { it.endpointLabel == ManifestEndpoints.Official.label },
                "official failure should be suppressed: ${ex.suppressed.toList()}",
            )
            val msg = formatManifestFetchUserMessage(ex)
            assertTrue(msg.contains("official/piston-meta"), msg)
            assertTrue(msg.contains("mirror/bmclapi2"), msg)
            assertTrue(msg.contains("Connect timed out"), msg)
            assertTrue(msg.contains("SSL handshake failed"), msg)
            assertTrue(msg.indexOf("official/piston-meta") < msg.indexOf("mirror/bmclapi2"), msg)
            assertFalse(msg.contains("version_manifest request failed from"), msg)
            assertFalse(msg.contains("ManifestFetchException"), msg)
            assertTrue(msg.length <= 180, "user message too long for Toast: len=${msg.length} $msg")
        } finally {
            http.close()
        }
    }

    @Test
    fun official_4xx_user_message_includes_endpoint_and_status() = runBlocking {
        val http = HttpClient(MockEngine) {
            expectSuccess = false
            engine {
                addHandler { request ->
                    when {
                        request.url.host.contains("piston-meta") ->
                            respondError(HttpStatusCode.NotFound)
                        else -> error("should not fallback to ${request.url}")
                    }
                }
            }
        }
        try {
            val catalog = HttpVersionCatalog(http, ManifestEndpoints.Official)
            val ex = assertFailsWith<ManifestFetchException> { catalog.listVersions() }
            val msg = formatManifestFetchUserMessage(ex)
            assertTrue(msg.contains("official/piston-meta"), msg)
            assertTrue(msg.contains("HTTP 404"), msg)
            assertFalse(msg.contains("mirror/bmclapi2"), msg)
            assertFalse(msg.contains("version_manifest request failed from"), msg)
        } finally {
            http.close()
        }
    }

    private val truncatedJson get() = fixtureJson.substring(0, fixtureJson.length / 2)

    private fun truncatedHttp(
        officialBodies: List<String>,
        bmclBody: String?,
        hits: MutableList<String>,
    ): HttpClient {
        var officialCalls = 0
        return HttpClient(MockEngine) {
            expectSuccess = false
            engine {
                addHandler { request ->
                    val json = headersOf(HttpHeaders.ContentType, "application/json")
                    when {
                        request.url.host.contains("piston-meta") -> {
                            hits += "official"
                            val body = officialBodies[minOf(officialCalls++, officialBodies.lastIndex)]
                            respond(body, HttpStatusCode.OK, json)
                        }
                        request.url.host.contains("bmclapi") -> {
                            hits += "bmcl"
                            respond(bmclBody ?: truncatedJson, HttpStatusCode.OK, json)
                        }
                        else -> error("unexpected ${request.url}")
                    }
                }
            }
        }
    }

    @Test
    fun truncated_body_retries_same_endpoint_once() = runBlocking {
        val hits = mutableListOf<String>()
        val http = truncatedHttp(listOf(truncatedJson, fixtureJson), fixtureJson, hits)
        try {
            val catalog = HttpVersionCatalog(http, ManifestEndpoints.Official)
            assertTrue(catalog.listVersions().any { it.id == "1.21.1" })
            assertEquals(listOf("official", "official"), hits)
            assertEquals(ManifestEndpoints.Official.label, catalog.cachedSourceLabel())
        } finally {
            http.close()
        }
    }

    @Test
    fun truncated_body_repeatedly_falls_back_to_bmcl() = runBlocking {
        val hits = mutableListOf<String>()
        val http = truncatedHttp(listOf(truncatedJson), fixtureJson, hits)
        try {
            val catalog = HttpVersionCatalog(http, ManifestEndpoints.Official)
            assertTrue(catalog.listVersions().any { it.id == "1.21.1" })
            assertEquals(listOf("official", "official", "bmcl"), hits)
            assertEquals(ManifestEndpoints.BmclApi.label, catalog.cachedSourceLabel())
        } finally {
            http.close()
        }
    }

    @Test
    fun truncated_body_on_both_endpoints_gives_formal_message() = runBlocking {
        val hits = mutableListOf<String>()
        val http = truncatedHttp(listOf(truncatedJson), null, hits)
        try {
            val catalog = HttpVersionCatalog(http, ManifestEndpoints.Official)
            val ex = assertFailsWith<ManifestFetchException> { catalog.listVersions() }
            val msg = formatManifestFetchUserMessage(ex)
            assertTrue(msg.contains("清单数据不完整"), msg)
            assertFalse(msg.contains("JsonDecodingException"), msg)
            assertFalse(msg.contains("offset"), msg)
        } finally {
            http.close()
        }
    }

    @Test
    fun content_length_mismatch_is_detected_as_incomplete() = runBlocking {
        val hits = mutableListOf<String>()
        val http = HttpClient(MockEngine) {
            expectSuccess = false
            engine {
                addHandler { request ->
                    hits += request.url.host
                    // 声明长度大于实际内容：模拟连接提前关闭，但截断处恰好仍是合法 JSON 的情形
                    respond(
                        fixtureJson,
                        HttpStatusCode.OK,
                        headersOf(
                            HttpHeaders.ContentType to listOf("application/json"),
                            HttpHeaders.ContentLength to listOf((fixtureJson.length + 50).toString()),
                        ),
                    )
                }
            }
        }
        try {
            val catalog = HttpVersionCatalog(http, ManifestEndpoints.Official, fallbackToMirror = false)
            val ex = assertFailsWith<ManifestFetchException> { catalog.listVersions() }
            assertTrue(ex.bodyIncomplete)
            assertEquals(2, hits.size)
        } finally {
            http.close()
        }
    }

    @Test
    fun isRetryable_helpers() {
        assertTrue(isRetryableManifestFailure(ManifestFetchException("x", httpStatus = 503)))
        assertTrue(isRetryableManifestFailure(ManifestFetchException("x", httpStatus = 500)))
        assertFalse(isRetryableManifestFailure(ManifestFetchException("x", httpStatus = 404)))
        assertFalse(isRetryableManifestFailure(ManifestFetchException("x", httpStatus = 403)))
        assertTrue(
            isRetryableManifestFailure(
                ManifestFetchException("req failed", cause = IOException("connection refused")),
            ),
        )
        assertTrue(isRetryableManifestFailure(IOException("SSL handshake failed")))
    }
}
