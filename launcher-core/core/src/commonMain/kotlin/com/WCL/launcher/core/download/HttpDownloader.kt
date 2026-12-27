package com.WCL.launcher.core.download

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okio.Buffer
import okio.FileSystem
import okio.HashingSink
import okio.Path
import okio.Path.Companion.toPath
import okio.blackholeSink
import okio.buffer
import okio.use

/**
 * 真实 HTTP 下载：文件写入与 SHA1/SHA256 校验（okio）。
 * 自主实现，未复制 ZL2/PCL2。
 */
class HttpDownloader(
    private val http: HttpClient,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val maxAttempts: Int = 3,
    private val retryDelayMillis: Long = 500,
    /** 同一文件的备用地址；没有时返回 null。 */
    private val alternate: (String) -> String? = { null },
) : Downloader {

    /** 首选地址连续失败的次数；次数过多时，后续文件优先使用备用地址。 */
    private val primaryFailures = MutableStateFlow(0)

    override suspend fun download(
        request: DownloadRequest,
        onProgress: ProgressCallback?,
    ): DownloadResult {
        val urls = listOfNotNull(request.url, alternate(request.url)).distinct().let {
            if (it.size > 1 && primaryFailures.value >= SWITCH_AFTER) it.reversed() else it
        }
        var attempt = 1
        while (true) {
            val url = urls[(attempt - 1) % urls.size]
            val outcome = try {
                attemptDownload(request.copy(url = url), onProgress)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Outcome(DownloadResult.Failed(t.message ?: "download failed", t), retryable = true)
            }
            val success = outcome.result is DownloadResult.Success
            if (url == request.url) primaryFailures.update { if (success) 0 else it + 1 }
            // 切换源之前，无论出现何种错误都先重试一次（例如某一源缺少该文件）
            val more = outcome.retryable || (!success && attempt < urls.size)
            if (!more || attempt >= maxAttempts) return outcome.result
            if (attempt >= urls.size) delay(retryDelayMillis * attempt)
            attempt++
        }
    }

    private class Outcome(
        val result: DownloadResult,
        val retryable: Boolean = false,
        /** 非 null 表示文件较大且支持分段，改用多个连接下载。 */
        val splitSize: Long? = null,
    )

    private suspend fun attemptDownload(
        request: DownloadRequest,
        onProgress: ProgressCallback?,
    ): Outcome {
        val dest = request.destPath.toPath()
        dest.parent?.let { parent ->
            if (!fileSystem.exists(parent)) {
                fileSystem.createDirectories(parent)
            }
        }
        if (request.checksum != null && fileSystem.exists(dest)) {
            if (verify(request.destPath, request.checksum)) {
                onProgress?.onProgress(DownloadProgress(1, 1))
                return Outcome(DownloadResult.Success(request.destPath, verified = true))
            }
        }

        // 先写入临时文件，完整且校验通过后再重命名：中断不会在目标位置留下不完整的文件
        val part = "${request.destPath}.part".toPath()
        try {
            val outcome = stream(request, part, onProgress, allowSplit = true)
            val size = outcome.splitSize ?: return outcome
            return try {
                split(request, part, size, onProgress)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // 分段失败（服务器不支持 Range 等）时改用单连接下载
                stream(request, part, onProgress, allowSplit = false)
            }
        } finally {
            runCatching { fileSystem.delete(part, mustExist = false) }
        }
    }

    private suspend fun stream(
        request: DownloadRequest,
        part: Path,
        onProgress: ProgressCallback?,
        allowSplit: Boolean,
    ): Outcome = http.prepareGet(request.url) { limitStall() }.execute { response ->
        if (!response.status.isSuccess()) {
            val code = response.status.value
            return@execute Outcome(
                DownloadResult.Failed("HTTP $code for ${request.url}"),
                retryable = code >= 500 || code == 408 || code == 429,
            )
        }
        // 存在 Content-Encoding 时，长度指压缩后的数据，不能用于核对
        val total = response.contentLength()
            ?.takeIf { response.headers[HttpHeaders.ContentEncoding] == null }
        if (allowSplit && total != null && total >= SPLIT_FROM &&
            response.headers[HttpHeaders.AcceptRanges] == "bytes"
        ) {
            return@execute Outcome(DownloadResult.Failed("split"), splitSize = total)
        }
        val channel: ByteReadChannel = response.bodyAsChannel()
        var received = 0L
        val buf = ByteArray(64 * 1024)
        fileSystem.write(part) {
            while (!channel.isClosedForRead) {
                currentCoroutineContext().ensureActive()
                val n = channel.readAvailable(buf, 0, buf.size)
                if (n < 0) break
                if (n == 0) continue
                write(buf, 0, n)
                received += n
                DownloadMeter.add(n)
                onProgress?.onProgress(DownloadProgress(received, total))
            }
        }
        if (total != null && received != total) {
            return@execute Outcome(
                DownloadResult.Failed("incomplete download ($received of $total bytes) for ${request.url}"),
                retryable = true,
            )
        }
        finish(request, part)
    }

    /** 将大文件切分为多个小段，使用多个连接并行下载。任何一段失败即抛出异常。 */
    private suspend fun split(
        request: DownloadRequest,
        part: Path,
        size: Long,
        onProgress: ProgressCallback?,
    ): Outcome {
        val received = MutableStateFlow(0L)
        fileSystem.openReadWrite(part).use { file ->
            val connections = Semaphore(SPLIT_CONNECTIONS)
            coroutineScope {
                (0L until size step CHUNK).map { start ->
                    async {
                        connections.withPermit {
                            val end = minOf(start + CHUNK, size) - 1
                            var offset = start
                            var failures = 0
                            // 中途中断时从断点处继续下载
                            while (offset <= end) {
                                try {
                                    http.prepareGet(request.url) {
                                        header(HttpHeaders.Range, "bytes=$offset-$end")
                                        limitStall()
                                    }.execute { response ->
                                        check(response.status == HttpStatusCode.PartialContent) { "no range support" }
                                        check(response.headers[HttpHeaders.ContentRange]?.startsWith("bytes $offset-") == true) {
                                            "wrong range"
                                        }
                                        val channel = response.bodyAsChannel()
                                        val buf = ByteArray(64 * 1024)
                                        while (!channel.isClosedForRead && offset <= end) {
                                            currentCoroutineContext().ensureActive()
                                            val read = channel.readAvailable(buf, 0, buf.size)
                                            if (read < 0) break
                                            val n = minOf(read.toLong(), end - offset + 1).toInt()
                                            if (n == 0) continue
                                            file.write(offset, buf, 0, n)
                                            offset += n
                                            DownloadMeter.add(n)
                                            onProgress?.onProgress(
                                                DownloadProgress(received.updateAndGet { it + n }, size),
                                            )
                                        }
                                    }
                                    check(offset > end) { "short range" }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (t: Throwable) {
                                    if (++failures >= maxAttempts) throw t
                                    delay(retryDelayMillis * failures)
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        }
        return finish(request, part)
    }

    private fun HttpRequestBuilder.limitStall() {
        // 调用方的客户端未安装超时插件时，不能单独设置超时
        if (http.pluginOrNull(HttpTimeout) != null) timeout { socketTimeoutMillis = STALL_MILLIS }
    }

    private suspend fun finish(request: DownloadRequest, part: Path): Outcome {
        if (request.checksum != null && !verify(part.toString(), request.checksum)) {
            return Outcome(
                DownloadResult.Failed("checksum mismatch for ${request.destPath}"),
                retryable = true,
            )
        }
        fileSystem.atomicMove(part, request.destPath.toPath())
        return Outcome(DownloadResult.Success(request.destPath, verified = true))
    }

    override suspend fun verify(path: String, checksum: Checksum): Boolean {
        val p = path.toPath()
        if (!fileSystem.exists(p)) return false
        val hashing = when (checksum.algo) {
            HashAlgo.SHA1 -> HashingSink.sha1(blackholeSink())
            HashAlgo.SHA256 -> HashingSink.sha256(blackholeSink())
        }
        return try {
            fileSystem.source(p).use { raw ->
                val buffered = raw.buffer()
                val out = hashing.buffer()
                out.use { sink ->
                    val tmp = Buffer()
                    while (true) {
                        val read = buffered.read(tmp, 8192)
                        if (read == -1L) break
                        sink.write(tmp, read)
                    }
                }
            }
            hashing.hash.hex().equals(checksum.hex, ignoreCase = true)
        } catch (_: Throwable) {
            false
        }
    }

    private companion object {
        /** 超过该时长未收到数据即放弃本次连接。 */
        const val STALL_MILLIS = 15_000L
        const val SPLIT_FROM = 4L * 1024 * 1024
        const val CHUNK = 2L * 1024 * 1024
        const val SPLIT_CONNECTIONS = 6
        const val SWITCH_AFTER = 6
    }
}
