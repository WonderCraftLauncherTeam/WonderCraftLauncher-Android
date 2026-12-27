package com.WCL.launcher.core.version

import com.WCL.launcher.core.path.PathLayout
import okio.FileSystem
import okio.Path.Companion.toPath

/** 删除已安装版本：仅删除 versions/<id>/，库与资源由各版本共用，不予删除。 */
class VersionRemoval(private val fileSystem: FileSystem = FileSystem.SYSTEM) {

    /** 依赖 [versionId] 的版本（删除后将无法打开）。 */
    fun dependents(versionId: String, layout: PathLayout): List<String> {
        val root = layout.versions.toPath()
        if (!fileSystem.exists(root)) return emptyList()
        return fileSystem.list(root).map { it.name }.filter { id ->
            val json = "${layout.versions}/$id/$id.json".toPath()
            id != versionId && fileSystem.exists(json) &&
                runCatching { VersionJson.parse(fileSystem.read(json) { readUtf8() }).inheritsFrom }.getOrNull() == versionId
        }.sorted()
    }

    /** 该版本目录中单独存放的存档数量。 */
    fun worldCount(versionId: String, layout: PathLayout): Int {
        val saves = "${layout.versionDir(versionId)}/saves".toPath()
        if (!fileSystem.exists(saves)) return 0
        return fileSystem.list(saves).count { fileSystem.metadata(it).isDirectory }
    }

    fun delete(versionId: String, layout: PathLayout) {
        val needed = dependents(versionId, layout)
        check(needed.isEmpty()) { "以下版本依赖该版本，请先将其删除：${needed.joinToString("、")}" }
        fileSystem.deleteRecursively(layout.versionDir(versionId).toPath(), mustExist = false)
    }
}
