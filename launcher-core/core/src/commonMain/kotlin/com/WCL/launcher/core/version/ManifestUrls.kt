package com.WCL.launcher.core.version

/**
 * Mojang 公开协议端点与可选镜像。
 *
 * 默认使用官方 piston-meta；镜像默认使用 BMCLAPI2（国内常用，非官方）。
 * 切换：构造 [HttpVersionCatalog] / [LauncherCore.default] 时传入 [ManifestEndpoints]。
 */
data class ManifestEndpoints(
    val versionManifestUrl: String,
    val label: String,
) {
    companion object {
        /** “自动”下载源中同一文件的备用地址；没有时返回 null。 */
        fun alternateDownloadUrl(url: String): String? {
            val other = when {
                url.startsWith("https://bmclapi2.bangbang93.com/assets/") ->
                    url.replace("https://bmclapi2.bangbang93.com/assets/", "https://resources.download.minecraft.net/")
                // 资源索引与版本 json 位于 piston-meta；客户端、库等文件位于 piston-data
                url.startsWith("https://bmclapi2.bangbang93.com/v1/packages/") ->
                    url.replace("https://bmclapi2.bangbang93.com/v1/", "https://piston-meta.mojang.com/v1/")
                url.startsWith("https://bmclapi2.bangbang93.com/v1/") ->
                    url.replace("https://bmclapi2.bangbang93.com/v1/", "https://piston-data.mojang.com/v1/")
                url.startsWith("https://bmclapi2.bangbang93.com/maven/") ->
                    url.replace("https://bmclapi2.bangbang93.com/maven/", "https://libraries.minecraft.net/")
                url.startsWith("https://bmclapi2.bangbang93.com/fabric-meta/") ->
                    url.replace("https://bmclapi2.bangbang93.com/fabric-meta/", "https://meta.fabricmc.net/")
                else -> BmclApi.rewriteDownloadUrl(url)
            }
            return other.takeIf { it != url }
        }

        const val OFFICIAL_VERSION_MANIFEST =
            "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"

        /** BMCLAPI2 镜像清单（与官方路径结构相同）。 */
        const val BMCLAPI_VERSION_MANIFEST =
            "https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json"

        val Official = ManifestEndpoints(
            versionManifestUrl = OFFICIAL_VERSION_MANIFEST,
            label = "official/piston-meta",
        )

        val BmclApi = ManifestEndpoints(
            versionManifestUrl = BMCLAPI_VERSION_MANIFEST,
            label = "mirror/bmclapi2",
        )

        fun forSource(source: ManifestSource): ManifestEndpoints = when (source) {
            ManifestSource.OFFICIAL -> Official
            ManifestSource.MIRROR -> BmclApi
            ManifestSource.FILE -> throw IllegalArgumentException(
                "ManifestSource.FILE 没有 HTTP 端点；请使用 FileVersionCatalog / LauncherCore.fromFixtureManifest",
            )
        }
    }

    /**
     * 将官方资源 URL 改写到镜像（若当前为镜像端点）。
     * BMCLAPI：libraries.minecraft.net → bmclapi2.../maven；
     * piston-data / resources → bmclapi 对应路径。
     */
    fun rewriteDownloadUrl(url: String): String {
        if (this == Official) return url
        // BMCLAPI 的常见改写方式；自主实现，未复制任何启动器的实现。
        return url
            .replace("https://piston-meta.mojang.com", "https://bmclapi2.bangbang93.com")
            .replace("https://piston-data.mojang.com", "https://bmclapi2.bangbang93.com")
            .replace("https://launchermeta.mojang.com", "https://bmclapi2.bangbang93.com")
            .replace("https://launcher.mojang.com", "https://bmclapi2.bangbang93.com")
            .replace("https://libraries.minecraft.net", "https://bmclapi2.bangbang93.com/maven")
            .replace("https://resources.download.minecraft.net", "https://bmclapi2.bangbang93.com/assets")
            .replace("https://meta.fabricmc.net", "https://bmclapi2.bangbang93.com/fabric-meta")
            .replace("https://maven.fabricmc.net", "https://bmclapi2.bangbang93.com/maven")
            .replace("https://maven.minecraftforge.net", "https://bmclapi2.bangbang93.com/maven")
            .replace("https://maven.neoforged.net/releases", "https://bmclapi2.bangbang93.com/maven")
    }
}
