package com.WCL.launcher.core.version

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString.Companion.toByteString

/**
 * 真实版本清单：获取 Mojang `version_manifest_v2.json`（或镜像）。
 *
 * 协议来源：Mojang 公开 launcher meta（piston-meta）。自主实现解析逻辑，未复制 ZL2/PCL2。
 *
 * 回退策略（仅当 [defaultEndpoints] 为 [ManifestEndpoints.Official]）：
 * 首次请求 Official 遇到超时、连接失败、5xx 或可识别的 TLS 失败时，自动切换至
 * [ManifestEndpoints.BmclApi] 重试，并将会话 [activeEndpoints] 固定为 Bmcl，
 * 供后续下载 URL 改写使用。显式指定 [ManifestSource.MIRROR] 或默认为 Bmcl 时不回退至 Official。
 * 4xx 通常不回退。
 */
class HttpVersionCatalog(
    private val http: HttpClient,
    private val defaultEndpoints: ManifestEndpoints = ManifestEndpoints.Official,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
    /** false 表示仅使用官方源，无法连接时直接报错。 */
    private val fallbackToMirror: Boolean = true,
) : VersionCatalog {
    private var cache: List<GameVersion> = emptyList()
    private var cacheSourceLabel: String? = null

    /** 构造时指定的默认端点。 */
    val endpoints: ManifestEndpoints get() = defaultEndpoints

    /**
     * 当前生效的端点。Official 失败回退后为 Bmcl；显式获取镜像时也会切换为 Bmcl。
     * [com.WCL.launcher.core.LauncherCore.gameInstaller] 应使用此值进行 URL 改写。
     */
    var activeEndpoints: ManifestEndpoints = defaultEndpoints
        private set

    override suspend fun listVersions(): List<GameVersion> {
        if (cache.isEmpty()) {
            if (defaultEndpoints == ManifestEndpoints.BmclApi) {
                resolveManifestWithMirrorFirst()
            } else {
                resolveManifestWithOfficialFallback()
            }
        }
        return cache
    }

    override suspend fun resolveManifest(source: ManifestSource): List<GameVersion> {
        return when (source) {
            ManifestSource.OFFICIAL -> {
                if (defaultEndpoints == ManifestEndpoints.Official) {
                    resolveManifestWithOfficialFallback()
                } else {
                    // 默认已是镜像：仍允许显式获取官方清单，但不自动回退
                    fetchAndCache(ManifestEndpoints.Official)
                }
            }
            ManifestSource.MIRROR -> fetchAndCache(ManifestEndpoints.BmclApi)
            ManifestSource.FILE -> throw IllegalArgumentException(
                "ManifestSource.FILE 请使用 FileVersionCatalog / LauncherCore.fromFixtureManifest",
            )
        }
    }

    /**
     * 优先使用 Official；出现可重试的失败时切换至 Bmcl，并在会话级别回退。
     */
    private suspend fun resolveManifestWithOfficialFallback(): List<GameVersion> {
        return try {
            fetchAndCache(ManifestEndpoints.Official)
        } catch (first: CancellationException) {
            throw first
        } catch (first: Exception) {
            if (!fallbackToMirror || !isRetryableManifestFailure(first)) throw first
            println(
                "[HttpVersionCatalog] official failed (${first.message}); " +
                    "falling back to ${ManifestEndpoints.BmclApi.label}",
            )
            try {
                fetchAndCache(ManifestEndpoints.BmclApi)
            } catch (second: Exception) {
                second.addSuppressed(first)
                throw second
            }
        }
    }

    /** 优先使用镜像；镜像无法连接（含证书校验失败）时回退至官方源。 */
    private suspend fun resolveManifestWithMirrorFirst(): List<GameVersion> {
        return try {
            fetchAndCache(ManifestEndpoints.BmclApi)
        } catch (first: CancellationException) {
            throw first
        } catch (first: Exception) {
            if (!fallbackToMirror || !isRetryableManifestFailure(first)) throw first
            println(
                "[HttpVersionCatalog] mirror failed (${first.message}); " +
                    "falling back to ${ManifestEndpoints.Official.label}",
            )
            try {
                fetchAndCache(ManifestEndpoints.Official)
            } catch (second: Exception) {
                second.addSuppressed(first)
                throw second
            }
        }
    }

    /**
     * 获取并缓存清单。响应体不完整或无法解析（多为网络中途中断所致）属于瞬时故障，
     * 在同一端点先重试一次；仍失败则抛出 [ManifestFetchException]，由上层决定是否回退镜像。
     */
    private suspend fun fetchAndCache(endpoints: ManifestEndpoints): List<GameVersion> {
        var lastBodyFailure: ManifestFetchException? = null
        repeat(BODY_ATTEMPTS) {
            try {
                return fetchAndCacheOnce(endpoints)
            } catch (e: ManifestFetchException) {
                if (!e.bodyIncomplete) throw e
                lastBodyFailure = e
            }
        }
        throw lastBodyFailure!!
    }

    private suspend fun fetchAndCacheOnce(endpoints: ManifestEndpoints): List<GameVersion> {
        val response = try {
            http.get(endpoints.versionManifestUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ManifestFetchException(
                "version_manifest request failed from ${endpoints.label}: ${e.message ?: e::class.simpleName}",
                endpointLabel = endpoints.label,
                cause = e,
            )
        }
        if (!response.status.isSuccess()) {
            throw ManifestFetchException(
                "version_manifest HTTP ${response.status.value} from ${endpoints.label}",
                httpStatus = response.status.value,
                endpointLabel = endpoints.label,
            )
        }
        val versions = try {
            val bytes: ByteArray = response.body()
            val expected = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            val encoded = response.headers[HttpHeaders.ContentEncoding]
            // 存在内容编码（如 gzip）时，Content-Length 对应压缩后长度，不能与解码后的字节数比较。
            if (expected != null && encoded.isNullOrBlank() && bytes.size.toLong() != expected) {
                throw IllegalStateException("响应长度 ${bytes.size} 与声明长度 $expected 不一致")
            }
            parseVersions(bytes.decodeToString(), endpoints)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ManifestFetchException(
                "version_manifest body invalid from ${endpoints.label}: ${e.message ?: e::class.simpleName}",
                endpointLabel = endpoints.label,
                cause = e,
                bodyIncomplete = true,
            )
        }
        cache = versions
        cacheSourceLabel = endpoints.label
        activeEndpoints = endpoints
        return versions
    }

    private fun parseVersions(text: String, endpoints: ManifestEndpoints): List<GameVersion> {
        val root = json.parseToJsonElement(text).jsonObject
        return root["versions"]?.jsonArray.orEmpty().mapNotNull { el ->
            val o = el.jsonObject
            val id = o["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            GameVersion(
                id = id,
                type = parseVersionType(o["type"]?.jsonPrimitive?.content),
                releaseTime = o["releaseTime"]?.jsonPrimitive?.content,
                url = o["url"]?.jsonPrimitive?.content?.let { endpoints.rewriteDownloadUrl(it) },
                sha1 = o["sha1"]?.jsonPrimitive?.content,
            )
        }
    }

    override suspend fun findById(id: String): GameVersion? {
        if (cache.isEmpty()) listVersions()
        return cache.find { it.id == id }
    }

    override suspend fun fetchVersionJson(id: String): String? {
        val meta = findById(id) ?: return null
        val url = meta.url ?: return null
        val response = http.get(url)
        if (!response.status.isSuccess()) {
            throw IllegalStateException("version json HTTP ${response.status.value} for $id")
        }
        val bytes: ByteArray = response.body()
        val expected = meta.sha1
        if (expected != null && !bytes.toByteString().sha1().hex().equals(expected, ignoreCase = true)) {
            throw IllegalStateException("version json checksum mismatch for $id from $url")
        }
        return bytes.decodeToString()
    }

    fun cachedSourceLabel(): String? = cacheSourceLabel
}

/** HTTP 状态或传输层失败，用于回退判定。 */
class ManifestFetchException(
    message: String,
    val httpStatus: Int? = null,
    val endpointLabel: String? = null,
    cause: Throwable? = null,
    /** 响应体不完整或无法解析（多为传输中断）；属于瞬时故障，可重试。 */
    val bodyIncomplete: Boolean = false,
) : IllegalStateException(message, cause)

/** 同一端点读取响应体的最大尝试次数（含首次）。 */
private const val BODY_ATTEMPTS = 2

/**
 * 供 UI / Toast 使用的简短文案：列出本次失败的端点 label 与原因。
 * 官方源失败且回退镜像也失败时，会附带 suppressed 中的官方失败信息，官方在前。
 * 不包含 "version_manifest request failed from" 这类会使 Toast 在 from 处被截断的前缀。
 */
fun formatManifestFetchUserMessage(t: Throwable): String {
    val items = LinkedHashMap<String, String>()
    val seen = HashSet<Throwable>()
    fun walk(node: Throwable?) {
        var cur = node
        while (cur != null && seen.add(cur)) {
            cur.suppressed.forEach { walk(it) }
            if (cur is ManifestFetchException) {
                val label = cur.endpointLabel?.takeIf { it.isNotBlank() } ?: "unknown"
                items.putIfAbsent(label, shortManifestReason(cur))
            }
            cur = cur.cause
        }
    }
    walk(t)
    if (items.isEmpty()) {
        val name = t::class.simpleName ?: "Error"
        val msg = (t.message ?: "清单获取失败").replace(Regex("\\s+"), " ").take(96)
        return "$name：$msg"
    }
    return items.entries.joinToString("；") { (label, reason) -> "$label：$reason" }
}

internal fun shortManifestReason(ex: ManifestFetchException): String {
    if (ex.httpStatus != null) return "HTTP ${ex.httpStatus}"
    if (ex.bodyIncomplete) return "清单数据不完整或格式无效，网络可能在传输中断开，请稍后重试"
    val fromCause = generateSequence(ex.cause) { it.cause }
        .mapNotNull { it.message?.trim()?.takeIf { m -> m.isNotEmpty() } }
        .firstOrNull()
        ?: ex.cause?.let { it::class.simpleName }
    val raw = fromCause
        ?: ex.message
            ?.substringAfterLast(':')
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.startsWith("version_manifest") }
        ?: "请求失败"
    return raw.replace(Regex("\\s+"), " ").take(80)
}

/**
 * 可重试（应切换镜像）的判定：5xx、超时、连接被拒绝或重置、常见的 TLS/handshake 失败。
 * 4xx 与其他业务错误不回退。
 */
internal fun isRetryableManifestFailure(t: Throwable): Boolean {
    var cur: Throwable? = t
    while (cur != null) {
        if (cur is ManifestFetchException) {
            val code = cur.httpStatus
            if (code != null) return code in 500..599
            // 无状态码：多为传输层错误（见 cause / message）
        }
        val name = cur::class.simpleName.orEmpty()
        val msg = (cur.message ?: "").lowercase()
        if (
            name.contains("Cert", ignoreCase = true) ||
            msg.contains("trust anchor") ||
            msg.contains("certification path") ||
            msg.contains("certificate") ||
            name.contains("Timeout", ignoreCase = true) ||
            name.contains("Connect", ignoreCase = true) ||
            name.contains("SSL", ignoreCase = true) ||
            name.contains("TLS", ignoreCase = true) ||
            msg.contains("timed out") ||
            msg.contains("timeout") ||
            msg.contains("connection refused") ||
            msg.contains("connection reset") ||
            msg.contains("failed to connect") ||
            msg.contains("connect timed out") ||
            msg.contains("connection abort") ||
            msg.contains("unreachable") ||
            msg.contains("ssl") ||
            msg.contains("tls") ||
            msg.contains("handshake") ||
            msg.contains("certificate") ||
            msg.contains("pkix")
        ) {
            return true
        }
        cur = cur.cause
    }
    // ManifestFetchException 无 httpStatus 且 message 未命中时：仍视为传输失败，可重试
    return t is ManifestFetchException && t.httpStatus == null
}
