package com.WCL.launcher.core.download

/**
 * 下载任务、进度回调与校验（sha1/sha256）。
 *
 * 自主设计的接口；下载队列、断点等产品思路可参考 PCL2 的注释说明，不得复制其代码或命名。
 * 对照 ZL2 的校验流程时请标注出处，整体保持与 GPL 兼容。
 */
enum class HashAlgo {
    SHA1,
    SHA256,
}

data class Checksum(
    val algo: HashAlgo,
    val hex: String,
)

data class DownloadRequest(
    val url: String,
    val destPath: String,
    val checksum: Checksum? = null,
)

data class DownloadProgress(
    val bytesReceived: Long,
    val totalBytes: Long?,
) {
    val fraction: Float?
        get() = totalBytes?.takeIf { it > 0 }?.let { bytesReceived.toFloat() / it }
}

sealed class DownloadResult {
    data class Success(val path: String, val verified: Boolean) : DownloadResult()
    data class Failed(val message: String, val cause: Throwable? = null) : DownloadResult()
}

fun interface ProgressCallback {
    fun onProgress(progress: DownloadProgress)
}

interface Downloader {
    /** 执行一次下载；可选校验。 */
    suspend fun download(
        request: DownloadRequest,
        onProgress: ProgressCallback? = null,
    ): DownloadResult

    /** 对本地文件进行 sha1/sha256 校验。 */
    suspend fun verify(path: String, checksum: Checksum): Boolean
}

/**
 * 模拟实现：直接视为下载成功并校验通过，进度仅回调一次 100%。
 */
class StubDownloader : Downloader {
    override suspend fun download(
        request: DownloadRequest,
        onProgress: ProgressCallback?,
    ): DownloadResult {
        onProgress?.onProgress(DownloadProgress(bytesReceived = 1, totalBytes = 1))
        return DownloadResult.Success(path = request.destPath, verified = request.checksum == null)
    }

    override suspend fun verify(path: String, checksum: Checksum): Boolean = true
}
