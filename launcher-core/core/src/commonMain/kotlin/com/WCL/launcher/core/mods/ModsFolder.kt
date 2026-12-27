package com.WCL.launcher.core.mods

import com.WCL.launcher.core.download.Checksum
import com.WCL.launcher.core.download.DownloadRequest
import com.WCL.launcher.core.download.DownloadResult
import com.WCL.launcher.core.download.Downloader
import com.WCL.launcher.core.download.HashAlgo
import okio.FileSystem
import okio.Path.Companion.toPath

/**
 * 存放 mod 的文件夹（通常为某个版本的 mods 目录）。记录通过下载页安装过的项目，升级时删除旧 jar（同一个 mod 存在两份会导致游戏无法启动）。
 * 手动放入的 jar 不在记录中，不会被改动。
 */
class ModsFolder(
    private val dir: String,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    private val index = "$dir/.wcl-mods.txt".toPath()

    /** project id -> 文件名，仅包含文件仍然存在的项。 */
    fun installed(): Map<String, String> {
        if (!fileSystem.exists(index)) return emptyMap()
        return fileSystem.read(index) { readUtf8() }.lines()
            .mapNotNull { line -> line.split('\t', limit = 2).takeIf { it.size == 2 } }
            .filter { fileSystem.exists("$dir/${it[1]}".toPath()) }
            .associate { it[0] to it[1] }
    }

    suspend fun install(
        files: List<ModFile>,
        downloader: Downloader,
        onProgress: (String) -> Unit = {},
        onFraction: (Float) -> Unit = {},
    ) {
        fileSystem.createDirectories(dir.toPath())
        files.forEachIndexed { i, file ->
            onProgress("下载 ${i + 1}/${files.size}：${file.fileName}")
            val result = downloader.download(
                DownloadRequest(
                    url = file.url,
                    destPath = "$dir/${file.fileName}",
                    checksum = file.sha1?.let { Checksum(HashAlgo.SHA1, it) },
                ),
            ) { p -> p.fraction?.let { onFraction((i + it) / files.size) } }
            onFraction((i + 1f) / files.size)
            if (result is DownloadResult.Failed) error("${file.fileName} 下载失败：${result.message}")
            val now = installed().toMutableMap()
            val old = now.put(file.projectId, file.fileName)
            if (old != null && old != file.fileName) fileSystem.delete("$dir/$old".toPath(), mustExist = false)
            fileSystem.write(index) { writeUtf8(now.entries.joinToString("") { "${it.key}\t${it.value}\n" }) }
        }
    }
}
