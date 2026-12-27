package com.WCL.launcher.core.version

/**
 * 官方 / 夹具版本清单的只读门面：统一封装现有 [VersionCatalog]，不新增下载实现。
 *
 * 缺少清单或 version json 时抛出失败，不将失败吞没为空列表或空成功。
 */
class VersionManifestFacade(
    private val catalog: VersionCatalog,
) {
    /**
     * [source] 为 null 时调用 [VersionCatalog.listVersions]（使用该 catalog 的默认源：
     * Http 使用 Official 及回退机制，File 使用 FILE）。
     * 指定 [source] 时调用 [VersionCatalog.resolveManifest]。
     * 缺少清单时抛出底层异常。
     */
    suspend fun listVersions(source: ManifestSource? = null): List<GameVersion> =
        if (source == null) catalog.listVersions() else catalog.resolveManifest(source)

    /** 包装 [VersionCatalog.findById]，找不到时返回 null。 */
    suspend fun findById(id: String): GameVersion? = catalog.findById(id)

    /** 找不到时抛出 [IllegalArgumentException]（消息中包含 id）。 */
    suspend fun requireById(id: String): GameVersion =
        catalog.findById(id)
            ?: throw IllegalArgumentException("version not found in manifest: $id")

    /**
     * 包装 [VersionCatalog.fetchVersionJson]。
     * 若返回 null 或缺失，则抛出 [IllegalArgumentException]，消息为 `version json missing: $id`。
     */
    suspend fun fetchVersionJson(id: String): String {
        val text = catalog.fetchVersionJson(id)
        if (text.isNullOrEmpty()) {
            throw IllegalArgumentException("version json missing: $id")
        }
        return text
    }
}
