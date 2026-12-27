package com.WCL.launcher.core.version

/**
 * 版本清单：列出可安装的游戏版本，并解析官方/镜像清单。
 *
 * 产品思路（非代码）参考 PCL2 的「版本列表」体验；实现为自主完成。
 * 若后续对照 ZL2 的清单解析思路，请在变更处予以标注，并保持与 GPL 兼容。
 */
data class GameVersion(
    val id: String,
    val type: VersionType,
    val releaseTime: String? = null,
    val url: String? = null,
    val sha1: String? = null,
)

enum class VersionType {
    RELEASE,
    SNAPSHOT,
    OLD_BETA,
    OLD_ALPHA,
    UNKNOWN,
}

enum class ManifestSource {
    OFFICIAL,
    MIRROR,
    /** 本地夹具目录（见 [FileVersionCatalog]），不访问网络。 */
    FILE,
}

interface VersionCatalog {
    /** 列出当前已解析的版本（可能来自缓存或模拟实现）。 */
    suspend fun listVersions(): List<GameVersion>

    /** 从官方或镜像清单解析版本列表。 */
    suspend fun resolveManifest(source: ManifestSource): List<GameVersion>

    /** 按 id 查找单个版本，找不到返回 null。 */
    suspend fun findById(id: String): GameVersion?

    /**
     * 获取并返回指定版本的完整 version JSON 文本（Mojang 协议）。
     * 默认实现：通过 [findById] 返回的 url 下载；模拟实现可返回 null。
     */
    suspend fun fetchVersionJson(id: String): String? = null
}

/**
 * 模拟数据实现：不访问网络，返回固定的官方版本列表，供应用层联调。
 */
class StubVersionCatalog : VersionCatalog {
    private val stub = listOf(
        GameVersion("1.21.1", VersionType.RELEASE, "2024-08-08T12:00:00Z"),
        GameVersion("1.20.4", VersionType.RELEASE, "2023-12-07T12:00:00Z"),
        GameVersion("24w40a", VersionType.SNAPSHOT, "2024-10-02T12:00:00Z"),
    )

    override suspend fun listVersions(): List<GameVersion> = stub

    override suspend fun resolveManifest(source: ManifestSource): List<GameVersion> =
        when (source) {
            ManifestSource.OFFICIAL -> stub
            ManifestSource.MIRROR -> stub.map { it.copy(url = "https://mirror.example/${it.id}.json") }
            ManifestSource.FILE -> stub.map { it.copy(url = "file:///fixtures/${it.id}.json") }
        }

    override suspend fun findById(id: String): GameVersion? = stub.find { it.id == id }

    override suspend fun fetchVersionJson(id: String): String? = null
}

internal fun parseVersionType(raw: String?): VersionType = when (raw?.lowercase()) {
    "release" -> VersionType.RELEASE
    "snapshot" -> VersionType.SNAPSHOT
    "old_beta" -> VersionType.OLD_BETA
    "old_alpha" -> VersionType.OLD_ALPHA
    else -> VersionType.UNKNOWN
}
