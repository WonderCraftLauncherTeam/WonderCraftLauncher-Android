package com.WCL.launcher.core

import com.WCL.launcher.core.mods.Modrinth
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import com.WCL.launcher.core.loader.FabricMeta
import com.WCL.launcher.core.loader.ForgeMeta
import com.WCL.launcher.core.download.Downloader
import com.WCL.launcher.core.download.HttpDownloader
import com.WCL.launcher.core.download.StubDownloader
import com.WCL.launcher.core.install.GameInstaller
import com.WCL.launcher.core.launch.DefaultLaunchSpecFactory
import com.WCL.launcher.core.launch.JsonLaunchSpecFactory
import com.WCL.launcher.core.launch.LaunchConfigFactory
import com.WCL.launcher.core.launch.LaunchPlanner
import com.WCL.launcher.core.launch.LaunchSpecFactory
import com.WCL.launcher.core.net.createLauncherHttpClient
import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import com.WCL.launcher.core.path.PathLayoutFactory
import com.WCL.launcher.core.session.InMemorySessionStore
import com.WCL.launcher.core.session.OfflineSessionStore
import com.WCL.launcher.core.session.SessionStore
import com.WCL.launcher.core.version.FileVersionCatalog
import com.WCL.launcher.core.version.HttpVersionCatalog
import com.WCL.launcher.core.version.InstalledVersionIndex
import com.WCL.launcher.core.version.ManifestEndpoints
import com.WCL.launcher.core.version.StubVersionCatalog
import com.WCL.launcher.core.version.VersionCatalog
import com.WCL.launcher.core.version.VersionManifestFacade
import io.ktor.client.HttpClient

/**
 * 启动器核心公共入口。
 *
 * - [stubs]：不依赖网络的模拟数据，用于界面联调
 * - [default] / [real]：真实的版本清单、下载、启动规格与离线会话
 * - [fromFixtureManifest]：本地夹具清单加模拟下载（AVD 无外网出口时用于验证业务流程）
 *
 * 本仓库代码为自主实现，未复制 ZL2、PCL2 的任何源码。
 * - 参考 ZL2 的设计思路时须予以标注，整体设计兼容 GPL。
 * - 对 PCL2 仅可借鉴产品思路并写入注释，不得复制其代码或命名。
 */
data class LauncherCore(
    val versions: VersionCatalog,
    val downloader: Downloader,
    val launchSpecs: LaunchSpecFactory,
    val paths: PathLayoutFactory,
    val sessions: SessionStore,
    /** 构造时指定的清单与下载端点（官方或镜像）；模拟实现下为 Official。实际生效值见 [activeEndpoints]。 */
    val endpoints: ManifestEndpoints = ManifestEndpoints.Official,
    /** 真实实现所持有的 HttpClient；模拟实现为 null。调用方在进程退出前可调用 [close]。 */
    val httpClient: HttpClient? = null,
    /** 库规则使用的操作系统名称（安卓建议使用 linux）。 */
    val osName: String = "linux",
    /** 库与参数规则使用的 CPU 架构（如 arm64、x86_64；规范写法见 [com.WCL.launcher.core.version.LibraryRules.canonicalArch]）。 */
    val osArch: String = "x86_64",
) {
    /**
     * 当前生效的端点：若 [versions] 为 [HttpVersionCatalog] 且 Official 已回退到 Bmcl，
     * 则反映会话级的实际端点；否则为构造时指定的 [endpoints]。
     */
    val activeEndpoints: ManifestEndpoints
        get() = (versions as? HttpVersionCatalog)?.activeEndpoints ?: endpoints

    /** Fabric 版本查询；模拟实现不访问网络，返回 null。 */
    fun fabricMeta(): FabricMeta? = httpClient?.let { FabricMeta(it, activeEndpoints) }

    /** Forge / NeoForge 版本查询。 */
    fun forgeMeta(): ForgeMeta? = httpClient?.let { ForgeMeta(it, activeEndpoints) }

    fun optiFineMeta(): com.WCL.launcher.core.loader.OptiFineMeta? =
        httpClient?.let { com.WCL.launcher.core.loader.OptiFineMeta(it) }

    /** Mod 搜索与下载计划；模拟实现不访问网络，返回 null。 */
    fun modrinth(): Modrinth? = httpClient?.let { http ->
        Modrinth { url ->
            val response = http.get(url)
            check(response.status.isSuccess()) { "Modrinth HTTP ${response.status.value}" }
            response.bodyAsText()
        }
    }

    /** 安装器：负责 client、libraries 与 asset index/objects（URL 改写使用 [activeEndpoints]）。 */
    fun gameInstaller(downloadAssetObjects: Boolean = true): GameInstaller =
        GameInstaller(
            catalog = versions,
            downloader = downloader,
            endpoints = activeEndpoints,
            osName = osName,
            osArch = osArch,
            downloadAssetObjects = downloadAssetObjects,
        )

    /** 若 [launchSpecs] 为 [JsonLaunchSpecFactory] 则返回该实例，否则为 null。 */
    fun jsonLaunchSpecs(): JsonLaunchSpecFactory? = launchSpecs as? JsonLaunchSpecFactory

    /**
     * 启动配置门面：包装 [JsonLaunchSpecFactory.buildFromInstalled]。
     * 安卓应用层通过此入口获取 [com.WCL.launcher.core.launch.LaunchConfig]（不启动 JVM）。
     */
    fun launchConfigFactory(): LaunchConfigFactory =
        LaunchConfigFactory(jsonLaunchSpecs() ?: JsonLaunchSpecFactory(osName = osName, osArch = osArch))

    /**
     * 启动计划门面：由 [LaunchConfig] 生成可由应用层执行的 [com.WCL.launcher.core.launch.LaunchPlan]。
     * 本库不启动 JVM，也不隐式填充 Java 路径。
     */
    fun launchPlanner(): LaunchPlanner = LaunchPlanner()

    /** 按调用方传入的 PathLayout 列出并检查已安装版本（不硬编码安卓路径）。 */
    fun installedVersions(): InstalledVersionIndex = InstalledVersionIndex()

    /** 官方与夹具版本清单的只读门面，统一封装现有 [versions]。 */
    fun versionManifest(): VersionManifestFacade = VersionManifestFacade(versions)

    fun close() {
        httpClient?.close()
    }

    companion object {
        fun stubs(): LauncherCore = LauncherCore(
            versions = StubVersionCatalog(),
            downloader = StubDownloader(),
            launchSpecs = DefaultLaunchSpecFactory(),
            paths = DefaultPathLayoutFactory(),
            sessions = InMemorySessionStore(),
        )

        /**
         * 真实实现的组合。默认使用官方 piston-meta；使用镜像时传入 [ManifestEndpoints.BmclApi]。
         * 默认 Official 时，清单首次请求遇到超时、连接失败、5xx 或 TLS 失败将自动回退至 Bmcl，
         * 并将会话 [activeEndpoints] 切换为镜像，供下载 URL 改写使用（见 README）。
         *
         * @param osName library/argument OS 规则（安卓暂使用 linux）
         */
        fun default(
            endpoints: ManifestEndpoints = ManifestEndpoints.Official,
            osName: String = "linux",
            http: HttpClient = createLauncherHttpClient(),
            osArch: String = "x86_64",
            fallbackToMirror: Boolean = true,
        ): LauncherCore {
            val catalog = HttpVersionCatalog(http, endpoints, fallbackToMirror = fallbackToMirror)
            return LauncherCore(
                versions = catalog,
                // fallbackToMirror 即“自动”下载源：单个文件失败时也切换到另一个源
                downloader = HttpDownloader(
                    http,
                    alternate = { if (fallbackToMirror) ManifestEndpoints.alternateDownloadUrl(it) else null },
                ),
                launchSpecs = JsonLaunchSpecFactory(osName = osName, osArch = osArch),
                paths = DefaultPathLayoutFactory(),
                sessions = OfflineSessionStore(seedDemo = false),
                endpoints = endpoints,
                httpClient = http,
                osName = osName,
                osArch = osArch,
            )
        }

        /** [default] 的别名，使应用层的切换语义更清晰。 */
        fun real(
            endpoints: ManifestEndpoints = ManifestEndpoints.Official,
            osName: String = "linux",
            http: HttpClient = createLauncherHttpClient(),
            osArch: String = "x86_64",
        ): LauncherCore = default(endpoints, osName, http, osArch)

        /**
         * 本地夹具清单：catalog 读取磁盘上的 fixtures，下载仍为模拟实现（真实网络下载另行处理）。
         *
         * @param rootDir 包含 `version_manifest_v2.json` 与 `{id}.json` 的目录
         */
        fun fromFixtureManifest(
            rootDir: String,
            osName: String = "linux",
            osArch: String = "x86_64",
        ): LauncherCore = LauncherCore(
            versions = FileVersionCatalog.fromRoot(rootDir),
            downloader = StubDownloader(),
            launchSpecs = JsonLaunchSpecFactory(osName = osName, osArch = osArch),
            paths = DefaultPathLayoutFactory(),
            sessions = OfflineSessionStore(seedDemo = false),
            endpoints = ManifestEndpoints.Official,
            httpClient = null,
            osName = osName,
            osArch = osArch,
        )
    }
}
