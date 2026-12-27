package com.WCLTeam.WonderCraftLauncher.util

import com.WCL.launcher.core.install.GameInstaller
import com.WCL.launcher.core.path.PathLayout
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * 官方版安装结果判定与用户文案（不含端点/异常类名）。
 * 不依赖 Activity，可在 JVM 上使用任意 [PathLayout] 单独验证。
 *
 * 核心 [GameInstaller.install] 即使 [GameInstaller.InstallResult.failures] 非空也会返回结果，
 * 本类负责将「存在失败项 / json+jar 不完整」判定为明确的安装失败，不得显示安装成功。
 */
object WclOfficialInstall {
    data class Outcome(
        val success: Boolean,
        val userMessage: String,
    )

    fun formatProgress(progress: GameInstaller.InstallProgress): String {
        val phase = when (progress.phase.lowercase(Locale.ROOT)) {
            "download" -> "下载"
            "assets" -> "下载资源对象"
            "natives" -> "解压原生库"
            "done" -> "完成"
            else -> progress.phase
        }
        val file = progress.currentFile?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        val bytes = formatBytes(progress.bytesReceived, progress.totalBytes)
        return buildString {
            append("正在")
            append(phase)
            if (progress.total > 0) {
                append("（${progress.completed}/${progress.total}）")
            }
            if (!file.isNullOrEmpty() && progress.phase != "done") {
                append(" ")
                append(file)
            }
            if (bytes != null) {
                append(" ")
                append(bytes)
            }
        }
    }

    /**
     * 先尝试写入目标布局。可写入时返回 null；否则返回面向用户的失败文案（不以「✅」开头）。
     *
     * [storagePermissionGranted] 为 false 且写入失败时，优先提示存储权限不足；
     * 其余写入失败（只读、磁盘已满、无法创建目录）提示磁盘不可写。
     */
    fun precheckLayout(layout: PathLayout, storagePermissionGranted: Boolean? = null): String? {
        val error = probeWrite(layout) ?: return null
        return messageForWriteFailure(layout, error, storagePermissionGranted)
    }

    fun probeWrite(layout: PathLayout): Throwable? {
        return try {
            val dir = File(layout.gameDir)
            if (!dir.exists() && !dir.mkdirs()) {
                return IOException("cannot create ${layout.gameDir}")
            }
            if (!dir.isDirectory) {
                return IOException("not a directory: ${layout.gameDir}")
            }
            val probe = File(dir, ".wcl-write-probe")
            try {
                probe.writeText("ok")
            } finally {
                probe.delete()
            }
            File(layout.versions).mkdirs()
            File(layout.libraries).mkdirs()
            File(layout.assets).mkdirs()
            File(layout.logDir).mkdirs()
            null
        } catch (t: Throwable) {
            t
        }
    }

    fun evaluate(
        versionId: String,
        layout: PathLayout,
        result: GameInstaller.InstallResult,
        downloadAssetObjects: Boolean,
        listed: Boolean,
    ): Outcome {
        val id = versionId.trim().ifEmpty { versionId }
        val jsonOk = File(layout.versionJson(id)).isFile
        val jarOk = File(layout.clientJar(id)).isFile
        val failures = result.failures
        val assetIndexMissing = result.assetIndexPath?.let { !File(it).isFile } == true
        val clientMentioned = failures.any { looksLikeClientFailure(it, layout, id, result.clientJarPath) }

        val failureMessage = when {
            !jarOk || clientMentioned -> WclInstallMessages.installClientMissing(id)
            failures.isNotEmpty() && failuresAreNetwork(failures) ->
                WclInstallMessages.installNetworkOrManifestFailed(id)
            failures.isNotEmpty() ->
                WclInstallMessages.installFailuresPresent(id, failures.size)
            !jsonOk || assetIndexMissing -> WclInstallMessages.installIncomplete(id)
            !listed -> WclInstallMessages.installIncomplete(id, "安装后未能出现在已安装列表中")
            else -> null
        }
        if (failureMessage != null) {
            return Outcome(success = false, userMessage = assertFailureCopy(failureMessage))
        }
        val success = WclInstallMessages.installSuccess(
            versionId = id,
            gameDir = layout.gameDir,
            nativesExtractedCount = result.nativesExtractedCount,
            downloadAssetObjects = downloadAssetObjects,
            assetsDownloaded = result.assetsDownloaded,
        )
        return Outcome(success = true, userMessage = assertSuccessCopy(success))
    }

    fun messageForThrowable(
        versionId: String,
        error: Throwable,
        layout: PathLayout? = null,
        storagePermissionGranted: Boolean? = null,
    ): String {
        val id = versionId.trim().ifEmpty { versionId }
        val kind = classify(error)
        val gameDir = layout?.gameDir ?: WclInstallMessages.ANDROID_GAME_DIR
        val message = when {
            storagePermissionGranted == false &&
                (kind == FailKind.STORAGE_PERMISSION || kind == FailKind.DISK_NOT_WRITABLE || looksLikePermission(error)) ->
                WclInstallMessages.installStoragePermissionFailed(gameDir)
            kind == FailKind.DISK_NOT_WRITABLE || kind == FailKind.STORAGE_PERMISSION ->
                WclInstallMessages.installDiskNotWritable(gameDir)
            kind == FailKind.NETWORK_OR_MANIFEST ->
                WclInstallMessages.installNetworkOrManifestFailed(id)
            kind == FailKind.CLIENT_MISSING ->
                WclInstallMessages.installClientMissing(id)
            kind == FailKind.INCOMPLETE ->
                WclInstallMessages.installIncomplete(id)
            else -> WclInstallMessages.installFailedGeneric(id)
        }
        return assertFailureCopy(message)
    }

    fun messageForWriteFailure(
        layout: PathLayout,
        error: Throwable,
        storagePermissionGranted: Boolean? = null,
    ): String {
        val kind = classify(error)
        val message = when {
            storagePermissionGranted == false ->
                WclInstallMessages.installStoragePermissionFailed(layout.gameDir)
            kind == FailKind.STORAGE_PERMISSION && storagePermissionGranted == false ->
                WclInstallMessages.installStoragePermissionFailed(layout.gameDir)
            else -> WclInstallMessages.installDiskNotWritable(layout.gameDir)
        }
        return assertFailureCopy(message)
    }

    private enum class FailKind {
        STORAGE_PERMISSION,
        DISK_NOT_WRITABLE,
        NETWORK_OR_MANIFEST,
        CLIENT_MISSING,
        INCOMPLETE,
        OTHER,
    }

    private fun classify(error: Throwable): FailKind {
        val chain = generateSequence(error) { it.cause }.toList()
        val blob = chain.joinToString("\n") { t ->
            (t.javaClass.name + " " + (t.message ?: "")).lowercase(Locale.ROOT)
        }
        if (looksLikeClientMissing(blob)) return FailKind.CLIENT_MISSING
        if (looksLikeNetworkOrManifest(blob)) return FailKind.NETWORK_OR_MANIFEST
        if (looksLikeNotWritable(blob)) return FailKind.DISK_NOT_WRITABLE
        if (looksLikePermission(error)) return FailKind.STORAGE_PERMISSION
        if (looksLikeIncomplete(blob)) return FailKind.INCOMPLETE
        return FailKind.OTHER
    }

    private fun looksLikePermission(error: Throwable): Boolean {
        val chain = generateSequence(error) { it.cause }.toList()
        if (chain.any { it is SecurityException }) return true
        val blob = chain.joinToString("\n") { t ->
            (t.javaClass.name + " " + (t.message ?: "")).lowercase(Locale.ROOT)
        }
        return "permission denied" in blob ||
            "eacces" in blob ||
            "errno=13" in blob ||
            "errno 13" in blob ||
            "operation not permitted" in blob
    }

    private fun looksLikeNotWritable(blob: String): Boolean {
        return "read-only file system" in blob ||
            "erofs" in blob ||
            "no space left" in blob ||
            "enospc" in blob ||
            "not a directory" in blob ||
            "cannot create" in blob ||
            "cannot write version json" in blob ||
            "disk is full" in blob ||
            "space left on device" in blob
    }

    private fun looksLikeNetworkOrManifest(blob: String): Boolean {
        return "cannot fetch version json" in blob ||
            "version json missing" in blob ||
            "unknownhost" in blob ||
            "sockettimeout" in blob ||
            "connectexception" in blob ||
            "sslexception" in blob ||
            "javax.net.ssl" in blob ||
            "sslhandshake" in blob ||
            "httprequesttimeout" in blob ||
            "unresolvedaddress" in blob ||
            "failed to connect" in blob ||
            "unable to resolve host" in blob ||
            "connection refused" in blob ||
            "connection reset" in blob ||
            "timed out" in blob ||
            "timeout" in blob && ("http" in blob || "socket" in blob || "connect" in blob)
    }

    private fun looksLikeClientMissing(blob: String): Boolean {
        return "missing client download" in blob ||
            "client.url missing" in blob ||
            "client jar failed" in blob ||
            "client jar missing" in blob ||
            "client jar checksum" in blob ||
            "parent client jar" in blob
    }

    private fun looksLikeIncomplete(blob: String): Boolean {
        return "version json missing after install" in blob ||
            "circular inheritsfrom" in blob
    }

    private fun failuresAreNetwork(failures: List<String>): Boolean {
        val blob = failures.joinToString("\n").lowercase(Locale.ROOT)
        return looksLikeNetworkOrManifest(blob) ||
            "unknown host" in blob ||
            "failed to connect" in blob ||
            "timeout" in blob ||
            "connection refused" in blob
    }

    private fun looksLikeClientFailure(
        failure: String,
        layout: PathLayout,
        versionId: String,
        clientJarPath: String,
    ): Boolean {
        val lower = failure.lowercase(Locale.ROOT)
        val jar = layout.clientJar(versionId)
        return jar in failure ||
            clientJarPath in failure ||
            lower.contains("client.jar") ||
            looksLikeClientMissing(lower)
    }

    private fun assertFailureCopy(message: String): String = message

    private fun assertSuccessCopy(message: String): String = message

    private fun formatBytes(received: Long, total: Long?): String? {
        if (received <= 0 && (total == null || total <= 0)) return null
        return if (total != null && total > 0) {
            "${humanBytes(received)}/${humanBytes(total)}"
        } else {
            humanBytes(received)
        }
    }

    private fun humanBytes(value: Long): String {
        if (value < 1024) return "${value}B"
        val units = arrayOf("KB", "MB", "GB")
        var size = value.toDouble() / 1024.0
        var idx = 0
        while (size >= 1024 && idx < units.lastIndex) {
            size /= 1024.0
            idx++
        }
        return if (size >= 10) {
            "${size.toInt()}${units[idx]}"
        } else {
            String.format(Locale.US, "%.1f%s", size, units[idx])
        }
    }
}
