package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.WCLTeam.WonderCraftLauncher.util.WclLaunchAssembler
import com.WCLTeam.WonderCraftLauncher.util.WclInstallMessages
import com.WCLTeam.WonderCraftLauncher.util.WclInstallSteps
import com.WCLTeam.WonderCraftLauncher.util.WclOfficialInstall
import com.WCLTeam.WonderCraftLauncher.util.WclInstalledVersions
import com.WCLTeam.WonderCraftLauncher.util.WclPaths
import com.WCLTeam.WonderCraftLauncher.util.WclStorageAccess
import com.WCL.launcher.core.LauncherCore
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.launch.JoinServer
import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.version.GameVersion
import com.WCL.launcher.core.version.HttpVersionCatalog
import com.WCL.launcher.core.version.ManifestEndpoints
import com.WCL.launcher.core.version.VersionType
import com.WCLTeam.WonderCraftLauncher.engine.DeviceArch
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * fordebug 壳侧 → launcher-core 桥接。
 *
 * 默认 [LauncherCore.fromFixtureManifest]（无网络环境下的 listVersions + fetchVersionJson）。
 * 可切换到 [LauncherCore.default]（Official 优先）以进行真实联网安装；默认同时下载资源对象（声音、语言文件）。
 */
object WclCoreBridge {
    private const val TAG = "WclCoreBridge"
    const val DEFAULT_VERSION = "1.21.1"
    /** 是否下载 asset objects。关闭后游戏将缺少声音和语言文件。 */
    const val DOWNLOAD_ASSET_OBJECTS = true
    private const val RELEASE_LIST_LIMIT = 12

    private const val JSON_SNIPPET_CHARS = 480
    private const val PREFS_OFFLINE = "fcl_fordebug_offline"
    private const val KEY_SELECTED_VERSION = "selected_version_id"
    private const val KEY_JOIN_HOST = "join_server_host"
    private const val KEY_JOIN_PORT = "join_server_port"

    @Volatile
    private var core: LauncherCore? = null

    @Volatile
    private var layout: PathLayout? = null

    @Volatile
    private var selectedVersionId: String = DEFAULT_VERSION

    @Volatile
    private var lastInstalledId: String? = null

    private val progressSink = AtomicReference<((String) -> Unit)?>(null)

    @Volatile
    private var fixtureRoot: File? = null

    @Volatile
    private var appContext: Context? = null

    /** 当前是否使用本地夹具（fromFixtureManifest）。默认 true。 */
    @Volatile
    var usingFixture: Boolean = true
        private set

    /** 构造时请求的端点标签（夹具模式下为 夹具/Stub）。 */
    fun endpointsLabel(): String =
        if (usingFixture) {
            "夹具/StubDownloader"
        } else {
            core?.endpoints?.label ?: ManifestEndpoints.Official.label
        }

    /** 会话实际生效的端点：回退后可能为 Bmcl；夹具模式为「夹具」。 */
    fun activeEndpointsLabel(): String =
        if (usingFixture) {
            "夹具"
        } else {
            val c = core
            val cached = (c?.versions as? HttpVersionCatalog)?.cachedSourceLabel()
            cached ?: c?.activeEndpoints?.label ?: ManifestEndpoints.Official.label
        }

    /** 真网：请求端与生效端（A8 用于判断是否发生回退）；夹具：夹具。 */
    fun endpointsSummary(): String =
        if (usingFixture) {
            "夹具 active=夹具"
        } else {
            val req = endpointsLabel()
            val act = activeEndpointsLabel()
            if (req == act) "真网 endpoints=$req active=$act"
            else "真网 $req→active=$act"
        }

    fun modeLabel(): String =
        if (usingFixture) {
            "夹具"
        } else {
            val req = shortEndpointName(endpointsLabel())
            val act = shortEndpointName(activeEndpointsLabel())
            if (req == act) "真网($act)" else "真网($req→$act)"
        }

    /** UI 短名：official/piston-meta → Official；mirror/bmclapi2 → Bmcl */
    fun shortEndpointName(label: String): String = when {
        label.contains("bmcl", ignoreCase = true) || label.contains("mirror", ignoreCase = true) -> "Bmcl"
        label.contains("official", ignoreCase = true) || label.contains("piston", ignoreCase = true) -> "Official"
        label == "夹具" || label.startsWith("夹具") -> "夹具"
        else -> label
    }

    fun setProgressSink(sink: ((String) -> Unit)?) {
        progressSink.set(sink)
    }

    fun fixtureRootDir(): File? = fixtureRoot

    fun fixtureRootDirPath(): String? = fixtureRoot?.absolutePath

    fun ensure(context: Context): LauncherCore {
        appContext = context.applicationContext
        core?.let { return it }
        synchronized(this) {
            core?.let { return it }
            return openCoreLocked(preferFixture = true)
        }
    }

    /**
     * 切换夹具 / 真网模式。返回切换后的模式文案。
     * 真网：Official 优先；夹具：fromFixtureManifest。
     */
    fun switchMode(context: Context, useFixture: Boolean): String {
        appContext = context.applicationContext
        synchronized(this) {
            if (core != null && usingFixture == useFixture) {
                return "当前已是${modeLabel()}模式，无需切换"
            }
            closeLocked()
            openCoreLocked(preferFixture = useFixture)
            return "已切换到 ${modeLabel()}"
        }
    }

    fun toggleMode(context: Context): String =
        switchMode(context, useFixture = !usingFixture)

    fun coreOrNull(): LauncherCore? = core

    fun layoutOrNull(): PathLayout? = layout

    fun selectedVersion(): String = selectedVersionId

    fun setSelectedVersion(id: String) {
        selectedVersionId = id.trim().ifEmpty { DEFAULT_VERSION }
        prefs()?.edit()?.putString(KEY_SELECTED_VERSION, selectedVersionId)?.apply()
        Log.i(TAG, "selectedVersion=$selectedVersionId (persisted)")
    }

    /** 自动进入服务器的 host；空或空白表示不进入服务器。 */
    fun joinServerHost(): String =
        prefs()?.getString(KEY_JOIN_HOST, null)?.trim().orEmpty()

    /** 自动进入服务器的 port；未设置或不合法时使用 [JoinServer.DEFAULT_PORT]。 */
    fun joinServerPort(): Int {
        val raw = prefs()?.getInt(KEY_JOIN_PORT, JoinServer.DEFAULT_PORT)
            ?: JoinServer.DEFAULT_PORT
        return if (raw in 1..65535) raw else JoinServer.DEFAULT_PORT
    }

    /**
     * 写入自动进入的服务器地址并持久化。host 为空白则清空（不进入服务器）；port 不合法则使用默认值。
     * @return 摘要文案：目标地址或「未设置自动进入服务器」
     */
    fun setJoinServer(host: String?, port: Int? = null): String {
        val h = host?.trim().orEmpty()
        val p = when {
            port == null -> JoinServer.DEFAULT_PORT
            port in 1..65535 -> port
            else -> JoinServer.DEFAULT_PORT
        }
        val ed = prefs()?.edit() ?: return joinServerSummary()
        if (h.isEmpty()) {
            ed.remove(KEY_JOIN_HOST)
            ed.remove(KEY_JOIN_PORT)
        } else {
            ed.putString(KEY_JOIN_HOST, h)
            ed.putInt(KEY_JOIN_PORT, p)
        }
        ed.apply()
        Log.i(TAG, "joinServer host=${h.ifEmpty { "(cleared)" }} port=$p")
        return joinServerSummary()
    }

    /** UI / 启动摘要：`服务器 host:port` 或「未设置自动进入服务器」。 */
    fun joinServerSummary(): String {
        val h = joinServerHost()
        return if (h.isEmpty()) "未设置自动进入服务器" else "服务器 $h:${joinServerPort()}"
    }

    fun joinServerExtraArgs(): List<String> =
        JoinServer.args(joinServerHost().ifEmpty { null }, joinServerPort())

    fun close() {
        synchronized(this) {
            closeLocked()
        }
    }

    private fun closeLocked() {
        try {
            core?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "core.close() error", t)
        }
        core = null
        layout = null
        // 保留 fixtureRoot / selectedVersion / lastInstalledId，以便切回夹具模式
        usingFixture = true
        progressSink.get() // keep sink
        Log.i(TAG, "core closed")
    }

    private fun sourceEndpoints(ctx: Context): ManifestEndpoints =
        // 自动 = 镜像优先（国内直连官方源通常慢得多），镜像出现问题时下载层会回退到官方源
        if (WclShellSettings.fileDownloadSource(ctx) == WclShellSettings.SRC_OFFICIAL) {
            ManifestEndpoints.Official
        } else {
            ManifestEndpoints.BmclApi
        }

    private fun sourceFallback(ctx: Context): Boolean =
        WclShellSettings.fileDownloadSource(ctx) != WclShellSettings.SRC_OFFICIAL

    private fun openCoreLocked(preferFixture: Boolean): LauncherCore {
        val ctx = appContext ?: error("尚未调用 WclCoreBridge.ensure(context)")
        val fr = try {
            FixtureManifestAssets.ensureCopied(ctx).also {
                fixtureRoot = it
                Log.i(
                    TAG,
                    "fixtureRoot ready path=${it.absolutePath} " +
                        "files=${it.list()?.joinToString().orEmpty()}",
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "fixture copy failed", t)
            fixtureRoot = null
            null
        }

        val created: LauncherCore = if (preferFixture && fr != null) {
            try {
                LauncherCore.fromFixtureManifest(
                    rootDir = fr.absolutePath,
                    osName = "linux",
                    osArch = DeviceArch.current().shortName,
                ).also {
                    usingFixture = true
                    Log.i(
                        TAG,
                        "LauncherCore.fromFixtureManifest(${fr.absolutePath}) ready",
                    )
                }
            } catch (t: Throwable) {
                Log.e(TAG, "fromFixtureManifest failed, fallback Official default()", t)
                usingFixture = false
                LauncherCore.default(
                    osName = "linux",
                    osArch = DeviceArch.current().shortName,
                    endpoints = sourceEndpoints(ctx),
                    fallbackToMirror = sourceFallback(ctx),
                )
            }
        } else {
            usingFixture = false
            try {
                LauncherCore.default(
                    osName = "linux",
                    osArch = DeviceArch.current().shortName,
                    endpoints = sourceEndpoints(ctx),
                    fallbackToMirror = sourceFallback(ctx),
                ).also {
                    Log.i(TAG, "LauncherCore.default Official ready endpoints=${it.endpoints.label} active=${it.activeEndpoints.label}")
                }
            } catch (t: Throwable) {
                Log.e(TAG, "default Official failed, stubs()", t)
                LauncherCore.stubs()
            }
        }

        val androidLayout = WclAndroidPathLayoutFactory().create(WclPaths.EXTERNAL_ROOT)
        runCatching {
            File(androidLayout.gameDir).mkdirs()
            File(androidLayout.versions).mkdirs()
            File(androidLayout.assets).mkdirs()
            File(androidLayout.libraries).mkdirs()
            File(androidLayout.logDir).mkdirs()
        }.onFailure { Log.w(TAG, "mkdir android layout", it) }
        layout = androidLayout
        Log.i(
            TAG,
            "PathLayout root=${androidLayout.root} gameDir=${androidLayout.gameDir} " +
                "logDir=${androidLayout.logDir} usingFixture=$usingFixture " +
                "endpoints=${created.endpoints.label} " +
                "active=${created.activeEndpoints.label} " +
                "versions=${created.versions::class.java.simpleName}",
        )
        core = created
        restoreOfflineFromPrefsLocked()
        restoreSelectedVersionFromPrefsLocked()
        Log.i(TAG, "joinServer ${joinServerSummary()}")
        return created
    }

    private fun prefs(): SharedPreferences? =
        appContext?.getSharedPreferences(PREFS_OFFLINE, Context.MODE_PRIVATE)

    /** 壳侧当前离线用户名；来自 WclOfflineAccountStore（含旧键冷启动迁移）。 */
    fun persistedOfflineUsername(): String? {
        val ctx = appContext ?: return null
        return WclOfflineAccountStore.selectedUsername(ctx)
    }

    /** core 新建后：将旧 fcl_fordebug_offline 中的用户名迁入唯一存储，不再写入旧键。 */
    private fun restoreOfflineFromPrefsLocked() {
        val ctx = appContext ?: return
        val name = WclOfflineAccountStore.migrateLegacyIfNeeded(ctx)
        if (name != null) {
            Log.i(TAG, "offline account ready name=$name")
        }
    }

    /** 壳侧持久化的选中版本；prefs 为空则返回 null（调用方使用 DEFAULT_VERSION）。 */
    fun persistedSelectedVersion(): String? =
        prefs()?.getString(KEY_SELECTED_VERSION, null)?.trim()?.takeIf { it.isNotEmpty() }

    /** core 新建或切换模式后，从 prefs 恢复选中版本（列表中没有该 id 时仍保留，供下载 / 启动使用）。 */
    private fun restoreSelectedVersionFromPrefsLocked() {
        val id = persistedSelectedVersion()
        if (id != null) {
            selectedVersionId = id
            Log.i(TAG, "restored selectedVersion=$id")
        } else if (selectedVersionId.isBlank()) {
            selectedVersionId = DEFAULT_VERSION
        }
        // prefs 为空且内存中已有值（含 DEFAULT）时保持不变；首次写入在用户选择或调用 setSelectedVersion 时进行
        Log.i(TAG, "selectedVersion active=$selectedVersionId prefs=${id ?: "-"}")
    }

    /**
     * 可选择的版本行：优先正式版，否则取全部；截取前 [limit] 条。
     * 不因「列表中无当前 id」而改写 selectedVersionId（保留 prefs，便于下载 / 启动）。
     */
    suspend fun listSelectableVersions(limit: Int = RELEASE_LIST_LIMIT): List<Pair<String, String>> {
        val c = requireCore()
        val listed = c.versionManifest().listVersions()
        val releases = listed.filter { it.type == VersionType.RELEASE }
        val pool = if (releases.isNotEmpty()) releases else listed
        if (pool.none { it.id == selectedVersionId } && listed.none { it.id == selectedVersionId }) {
            Log.w(
                TAG,
                "selectedVersion=$selectedVersionId not in list; keeping for download/launch",
            )
        }
        return pool.take(limit).map { it.id to it.type.name }
    }

    /**
     * 用于原版下载页：解析清单后参照 PCLCE 的思路分组。
     * Mojang version_manifest 按由新到旧排列，各类的 firstOrNull 即为 latest。
     * 文案「快照版」对应 PCL 的「预览版」；愚人节 / 远古版本以已知 id、4/1 及 old_* 为准。
     */
    data class VanillaCatalog(
        val latestRelease: GameVersion?,
        val latestSnapshot: GameVersion?,
        val releases: List<GameVersion>,
        val snapshots: List<GameVersion>,
        val fools: List<GameVersion>,
        val ancients: List<GameVersion>,
        val totalListed: Int,
    )

    private enum class VanillaBucket { RELEASE, SNAPSHOT, FOOL, ANCIENT }

    /** 已知愚人节版本 id（小写）；包括 20w14infinite / 20w14∞ 等。 */
    private val APRIL_FOOL_IDS: Set<String> = setOf(
        "20w14infinite",
        "20w14∞",
        "3d shareware v1.34",
        "1.rv-pre1",
        "15w14a",
        "2.0",
        "22w13oneblockatatime",
        "23w13a_or_b",
        "24w14potato",
        "25w14craftmine",
        "26w14a",
    )

    /**
     * 分类：release→正式；snapshot→快照（纠正误标为正式的版本，并剔除愚人节版本）；
     * old_alpha/old_beta/其余→远古；已知愚人节 id 或 releaseTime 为 4/1→愚人节。
     */
    private fun classifyVanilla(gv: GameVersion): VanillaBucket {
        val idLower = gv.id.lowercase()
        when (gv.type) {
            VersionType.RELEASE -> return VanillaBucket.RELEASE
            VersionType.SNAPSHOT -> {
                // Mojang 误标为 snapshot 但 id 符合正式版格式 → 纠正为正式
                if (looksLikeMislabelledRelease(gv.id)) {
                    return VanillaBucket.RELEASE
                }
                if (isAprilFoolId(idLower) || isAprilFirstRelease(gv.releaseTime)) {
                    return VanillaBucket.FOOL
                }
                return VanillaBucket.SNAPSHOT
            }
            VersionType.OLD_ALPHA, VersionType.OLD_BETA -> return VanillaBucket.ANCIENT
            VersionType.UNKNOWN -> {
                if (isAprilFoolId(idLower) || isAprilFirstRelease(gv.releaseTime)) {
                    return VanillaBucket.FOOL
                }
                return VanillaBucket.ANCIENT
            }
        }
    }

    /** id 以 1. 开头且不含 combat/rc/experimental/pre → 视为误标的正式版（与 PCLCE 保持一致）。 */
    private fun looksLikeMislabelledRelease(id: String): Boolean {
        if (!id.startsWith("1.")) return false
        val lower = id.lowercase()
        return !lower.contains("combat") &&
            !lower.contains("rc") &&
            !lower.contains("experimental") &&
            !lower.contains("pre")
    }

    private fun isAprilFoolId(idLower: String): Boolean = idLower in APRIL_FOOL_IDS

    /**
     * PCLCE：releaseTime 转换为 UTC 后加 2 小时，月=4 且日=1 视为愚人节。
     * 此处使用 Instant + ZoneOffset(+2) 做等价判断。
     */
    private fun isAprilFirstRelease(iso: String?): Boolean {
        if (iso.isNullOrBlank()) return false
        return try {
            val instant = java.time.Instant.parse(iso)
            val zdt = instant.atOffset(java.time.ZoneOffset.ofHours(2))
            zdt.monthValue == 4 && zdt.dayOfMonth == 1
        } catch (_: Throwable) {
            // 宽松匹配：直接查找 "04-01" / "-04-01T"
            val m = Regex("""-04-01[Tt ]""").containsMatchIn(iso) ||
                Regex("""^\d{4}-04-01""").containsMatchIn(iso)
            m
        }
    }

    suspend fun loadVanillaCatalog(): VanillaCatalog {
        val c = requireCore()
        val listed = c.versionManifest().listVersions()
        val releases = ArrayList<GameVersion>()
        val snapshots = ArrayList<GameVersion>()
        val fools = ArrayList<GameVersion>()
        val ancients = ArrayList<GameVersion>()
        for (gv in listed) {
            when (classifyVanilla(gv)) {
                VanillaBucket.RELEASE -> releases.add(gv)
                VanillaBucket.SNAPSHOT -> snapshots.add(gv)
                VanillaBucket.FOOL -> fools.add(gv)
                VanillaBucket.ANCIENT -> ancients.add(gv)
            }
        }
        val latestRelease = releases.firstOrNull()
        val latestSnapshot = snapshots.firstOrNull()
        Log.i(
            TAG,
            "loadVanillaCatalog listed=${listed.size} releases=${releases.size} " +
                "snapshots=${snapshots.size} fools=${fools.size} ancients=${ancients.size} " +
                "latestRelease=${latestRelease?.id ?: "-"} latestSnapshot=${latestSnapshot?.id ?: "-"} " +
                "mode=${modeLabel()} active=${activeEndpointsLabel()}",
        )
        return VanillaCatalog(
            latestRelease = latestRelease,
            latestSnapshot = latestSnapshot,
            releases = releases,
            snapshots = snapshots,
            fools = fools,
            ancients = ancients,
            totalListed = listed.size,
        )
    }

    suspend fun listReleases(): List<GameVersion> = loadVanillaCatalog().releases

    private fun requireCore(): LauncherCore =
        core ?: error("尚未调用 WclCoreBridge.ensure(context)")

    private fun requireLayout(): PathLayout =
        layout ?: error("PathLayout 未初始化")

    private fun emitProgress(line: String) {
        Log.i(TAG, line)
        progressSink.get()?.invoke(line)
    }

    /** 版本选择：listVersions，并对选中 / 默认版本调用 fetchVersionJson 生成摘要。 */
    suspend fun refreshVersionsText(): String {
        val c = requireCore()
        val listed = c.versionManifest().listVersions()
        val all = listed
        val releases = listed.filter { it.type == VersionType.RELEASE }
        if (releases.none { it.id == selectedVersionId } && listed.none { it.id == selectedVersionId }) {
            Log.w(
                TAG,
                "refreshVersionsText: selected=$selectedVersionId not in list; keeping",
            )
        }
        val jsonId = selectedVersionId.ifBlank { DEFAULT_VERSION }
        val jsonText = try {
            c.versions.fetchVersionJson(jsonId)
        } catch (t: Throwable) {
            Log.w(TAG, "fetchVersionJson($jsonId): ${t.message}")
            null
        }
        val activeLbl = c.activeEndpoints.label
        val cachedLbl = (c.versions as? HttpVersionCatalog)?.cachedSourceLabel()
        Log.i(
            TAG,
            "listVersions endpoints=${c.endpoints.label} active=$activeLbl " +
                "cached=${cachedLbl ?: "-"} via=versionManifest",
        )
        return buildString {
            if (usingFixture) {
                appendLine("[夹具] fromFixtureManifest active=夹具")
            } else {
                appendLine("[真网] endpoints=${c.endpoints.label}")
                appendLine(
                    "active=$activeLbl" +
                        if (cachedLbl != null) " cachedSource=$cachedLbl" else "",
                )
            }
            appendLine("source=versionManifest()  mode=${modeLabel()}")
            appendLine("fixtureRoot=${fixtureRoot?.absolutePath ?: "-"}")
            appendLine("清单 ${all.size} 项 / list ${listed.size} 项 / release ${releases.size}")
            appendLine("当前选中=$selectedVersionId")
            appendLine("—— 前 ${RELEASE_LIST_LIMIT} 个正式版 ——")
            releases.take(RELEASE_LIST_LIMIT).forEach {
                val mark = if (it.id == selectedVersionId) "◀" else "·"
                appendLine("$mark ${it.id}  (${it.type})")
            }
            if (releases.isEmpty()) {
                listed.take(RELEASE_LIST_LIMIT).forEach {
                    val mark = if (it.id == selectedVersionId) "◀" else "·"
                    appendLine("$mark ${it.id}  (${it.type})")
                }
            }
            appendLine("——")
            appendLine("fetchVersionJson($jsonId):")
            if (jsonText == null) {
                appendLine("（无本地 JSON / 失败）")
            } else {
                appendLine("len=${jsonText.length}")
                val snippet = jsonText.take(JSON_SNIPPET_CHARS)
                    .replace('\n', ' ')
                    .replace(Regex("\\s+"), " ")
                appendLine(snippet)
                if (jsonText.length > JSON_SNIPPET_CHARS) appendLine("…")
                val hasMain = jsonText.contains("mainClass")
                appendLine("含 mainClass=$hasMain")
            }
            if (usingFixture) {
                appendLine("下载/安装：需网络（长按「下载」或「设置」切真网）")
            } else {
                appendLine("下载/安装：真网 endpoints=${c.endpoints.label} active=$activeLbl assets=${DOWNLOAD_ASSET_OBJECTS}")
            }
        }.trimEnd()
    }

    suspend fun listVersionsText(): String = refreshVersionsText()

    suspend fun resolveOfficialText(): String = refreshVersionsText()

    /**
     * 夹具：明确报需网络。
     * 真网：gameInstaller(downloadAssetObjects=false).install + 进度回调。
     */
    suspend fun installOfficialText(versionId: String? = null): String {
        val id = (versionId ?: selectedVersionId).ifBlank { DEFAULT_VERSION }
        setSelectedVersion(id)
        if (usingFixture) {
            emitProgress("安装 $id 被拒绝：当前为离线夹具模式，需联网才能下载官方版本")
            return buildString {
                appendLine("安装失败：当前为离线夹具模式，需联网才能下载官方版本。")
                appendLine("版本=$id")
                appendLine("请先切换到真网后再安装。")
            }.trimEnd()
        }

        val c = requireCore()
        val lay = requireLayout()
        val installCtx = appContext
        if (installCtx != null && !WclStorageAccess.hasAccess(installCtx)) {
            WclStorageAccess.requestAccess(installCtx)
            val msg = WclStorageAccess.missingAccessMessage()
            emitProgress(msg)
            Log.w(TAG, "install needs all-files access id=$id")
            return msg
        }
        val storageGranted = androidStorageGranted()
        emitProgress("正在检查安装目录…")
        val precheck = WclOfficialInstall.precheckLayout(lay, storageGranted)
        if (precheck != null) {
            emitProgress(precheck)
            Log.w(TAG, "install precheck failed id=$id: $precheck")
            return precheck
        }

        emitProgress("开始安装 $id…")
        return try {
            val tracker = WclInstallSteps()
            val result = c.gameInstaller(downloadAssetObjects = DOWNLOAD_ASSET_OBJECTS)
                .install(id, lay) { p ->
                    tracker.onInstall(p)
                    emitProgress(WclOfficialInstall.formatProgress(p))
                }
            val listed = isListedAfterInstall(id)
            val outcome = WclOfficialInstall.evaluate(
                versionId = id,
                layout = lay,
                result = result,
                downloadAssetObjects = DOWNLOAD_ASSET_OBJECTS,
                listed = listed,
            )
            if (outcome.success) {
                lastInstalledId = id
                Log.i(
                    TAG,
                    "install OK id=$id listed=$listed natives=${result.nativesExtractedCount} " +
                        "failures=${result.failures.size} assets=${result.assetsDownloaded}",
                )
            } else {
                Log.w(
                    TAG,
                    "install not successful id=$id listed=$listed " +
                        "json=${File(lay.versionJson(id)).isFile} " +
                        "jar=${File(lay.clientJar(id)).isFile} " +
                        "failures=${result.failures.size}",
                )
                result.failures.take(8).forEach { Log.w(TAG, "install failure: $it") }
            }
            outcome.userMessage
        } catch (t: Throwable) {
            Log.e(TAG, "install failed: $id", t)
            val msg = WclOfficialInstall.messageForThrowable(
                versionId = id,
                error = t,
                layout = lay,
                storagePermissionGranted = storageGranted,
            )
            emitProgress(msg.lineSequence().first())
            msg
        }
    }

    private fun androidStorageGranted(): Boolean? {
        val ctx = appContext ?: return null
        return try {
            WclPaths.hasAndroidStorageAccess(ctx)
        } catch (t: Throwable) {
            Log.w(TAG, "hasAndroidStorageAccess failed", t)
            null
        }
    }

    /** 安装完成后通过已安装门面 listInstalled 获取，不再使用 WclCoreVersionBridge.syncInstalledVersion。 */
    private fun isListedAfterInstall(versionId: String): Boolean {
        val id = versionId.trim()
        val ctx = appContext
        if (ctx != null) {
            val refresh = WclInstalledVersions.refresh(ctx)
            val listed = refresh.launchable.any { it.id == id }
            Log.i(
                TAG,
                "listInstalled after install id=$id listed=$listed " +
                    "count=${refresh.launchable.size}",
            )
            return listed
        }
        val lay = layout ?: WclPaths.androidLayout()
        val listed = requireCore().installedVersions().listInstalled(lay).any { it.id == id }
        Log.i(TAG, "listInstalled after install (no context) id=$id listed=$listed")
        return listed
    }

    suspend fun downloadAndInstallText(): String {
        val refresh = try {
            refreshVersionsText()
        } catch (t: Throwable) {
            Log.e(TAG, "refresh before download", t)
            "清单刷新失败：${t.message}"
        }
        val install = installOfficialText(selectedVersionId)
        return "$refresh\n\n$install"
    }

    /**
     * 磁盘级的已安装检测：versions/<id>/<id>.json 与 client jar 均存在。
     * 不依赖内存中的 lastInstalledId（应用重启后仍可识别）。
     */
    fun isVersionInstalled(versionId: String? = null): Boolean {
        val id = (versionId ?: selectedVersionId).ifBlank { DEFAULT_VERSION }
        val ctx = appContext
        if (ctx != null) {
            val launchable = WclInstalledVersions.refresh(ctx).launchable.any { it.id == id }
            val lay = WclPaths.androidLayout()
            Log.i(
                TAG,
                "isVersionInstalled id=$id launchable=$launchable " +
                    "jsonPath=${lay.versionJson(id)} jarPath=${lay.clientJar(id)}",
            )
            return launchable
        }
        val lay = layout ?: WclPaths.androidLayout()
        val jsonOk = File(lay.versionJson(id)).isFile
        val jarOk = File(lay.clientJar(id)).isFile
        Log.i(
            TAG,
            "isVersionInstalled id=$id json=$jsonOk jar=$jarOk " +
                "jsonPath=${lay.versionJson(id)} jarPath=${lay.clientJar(id)}",
        )
        return jsonOk && jarOk
    }

    /**
     * 一键启动 MVP：已安装则通过 buildFromInstalled 展示规格（不启动 JVM）；
     * 未安装则明确提示「未安装/不可启动」，夹具模式可附带 fetchVersionJson 提示。
     */
    suspend fun launchSpecText(versionId: String? = null): String {
        val id = (versionId ?: selectedVersionId).ifBlank { DEFAULT_VERSION }
        val c = requireCore()
        val lay = requireLayout()
        val session = currentOfflineSession()
            ?: return WclOfflineAccountLogic.Messages.NO_SELECTED
        val nativesPath = lay.nativesDir(id)
        val jsonPath = lay.versionJson(id)
        val jarPath = lay.clientJar(id)

        if (!isVersionInstalled(id)) {
            val migrateMsg = WclInstalledVersions.failureMessageFor(id)
                ?: WclInstalledVersions.combinedFailureMessage()
            val jsonHint = if (usingFixture) {
                try {
                    c.versions.fetchVersionJson(id)
                } catch (t: Throwable) {
                    Log.w(TAG, "fixture fetchVersionJson($id): ${t.message}")
                    null
                }
            } else {
                null
            }
            return buildString {
                if (!migrateMsg.isNullOrEmpty()) {
                    appendLine(migrateMsg)
                } else {
                    appendLine("未安装/不可启动")
                    appendLine("请先下载或通过真网安装后，再点击「启动游戏」。")
                }
                appendLine("版本=$id  mode=${modeLabel()}")
                appendLine("检测：json=${File(jsonPath).isFile}  clientJar=${File(jarPath).isFile}")
                appendLine("jsonPath=$jsonPath")
                appendLine("jarPath=$jarPath")
                appendLine("natives路径=$nativesPath")
                appendLine("account=${session.username} uuid=${session.uuid}")
                appendLine(joinServerSummary())
                val extra = joinServerExtraArgs()
                if (extra.isNotEmpty()) {
                    appendLine("extraGameArgs=${extra.joinToString(" ")}")
                }
                if (usingFixture) {
                    appendLine("—— 夹具 fetchVersionJson($id) 提示（不代表已启动）——")
                    if (jsonHint == null) {
                        appendLine("（无本地 JSON）")
                    } else {
                        val main = Regex("\"mainClass\"\\s*:\\s*\"([^\"]+)\"").find(jsonHint)?.groupValues?.get(1)
                        appendLine("提示 mainClass=${main ?: "?"}")
                        appendLine("len=${jsonHint.length}")
                    }
                    appendLine("请长按「下载」或「设置」切换到真网后再安装。")
                }
            }.trimEnd()
        }

        // 已安装：同步 lastInstalledId，便于界面对照
        lastInstalledId = id
        try {
            c.installedVersions().inspect(id, lay)
        } catch (t: IllegalArgumentException) {
            Log.e(TAG, "inspect failed: $id", t)
            return WclInstallMessages.inspectFailed(id, t.message)
        }
        val factory = c.jsonLaunchSpecs()
            ?: return buildString {
                appendLine("未安装/不可启动")
                appendLine("❌ launchSpecs 非 JsonLaunchSpecFactory")
            }.trimEnd()

        return try {
            val extra = joinServerExtraArgs()
            val spec = factory.buildFromInstalled(
                id,
                lay,
                session,
                extraGameArgs = extra,
            )
            buildString {
                appendLine("一键启动 OK / 规格就绪（不启 JVM）")
                appendLine("[jsonLaunchSpecs.buildFromInstalled] $id")
                appendLine("mode=${modeLabel()}")
                appendLine("mainClass=${spec.mainClass}")
                appendLine("classpath=${spec.classpath.size} 条")
                appendLine("natives路径=$nativesPath")
                appendLine("gameArgs前几项=${LaunchConfig.redactArgs(spec.gameArgs).take(8).joinToString(" ")}")
                appendLine("jvmArgs(${spec.jvmArgs.size})=${spec.jvmArgs.take(4).joinToString(" ")}")
                appendLine("workingDir=${spec.workingDir}")
                appendLine("account=${session.username} uuid=${session.uuid}")
                appendLine(joinServerSummary())
                if (extra.isNotEmpty()) {
                    appendLine("extraGameArgs=${extra.joinToString(" ")}")
                }
                appendLine("jsonPath=$jsonPath")
                appendLine("jarPath=$jarPath")
            }.trimEnd().also {
                Log.i(
                    TAG,
                    "launch OK id=$id mainClass=${spec.mainClass} cp=${spec.classpath.size} " +
                        "natives=$nativesPath ${joinServerSummary()} extra=${extra.joinToString(" ")}",
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "buildFromInstalled failed: $id", t)
            buildString {
                appendLine("未安装/不可启动")
                appendLine("❌ LaunchSpec 失败 $id")
                appendLine("${t.javaClass.simpleName}: ${t.message}")
                appendLine("jsonPath=$jsonPath exists=${File(jsonPath).isFile}")
                appendLine("jarPath=$jarPath exists=${File(jarPath).isFile}")
                appendLine("natives路径=$nativesPath")
                appendLine(joinServerSummary())
                appendLine("需先完成真网 install（当前 mode=${modeLabel()}）")
            }.trimEnd()
        }
    }

    /** 当前离线账户的显示名；没有则为 null。 */
    suspend fun activeUsername(): String? {
        val ctx = appContext ?: return null
        return WclOfflineAccountStore.selectedUsername(ctx)
    }

    suspend fun sessionsText(createIfEmpty: Boolean = false): String {
        val ctx = appContext ?: return WclOfflineAccountLogic.Messages.MISSING_CONTEXT
        // 不再默认创建仅存在于内存、不写入存储的账户
        val state = WclOfflineAccountLogic.State(
            accounts = WclOfflineAccountStore.listUsernames(ctx),
            selected = WclOfflineAccountStore.selectedUsername(ctx),
        )
        if (createIfEmpty && state.selected.isNullOrBlank()) {
            return WclOfflineAccountLogic.Messages.NO_SELECTED
        }
        return WclOfflineAccountLogic.sessionsText(state)
    }

    /**
     * 添加 / 切换离线账户：写入 WclOfflineAccountStore 并设为当前。
     * 用户名为空时视为失败，不显示成功文案。不再默认创建 Alex。
     */
    suspend fun addOfflineAccountText(username: String = ""): String {
        val ctx = appContext ?: return WclOfflineAccountLogic.Messages.MISSING_CONTEXT
        WclOfflineAccountStore.migrateLegacyIfNeeded(ctx)
        val current = WclOfflineAccountLogic.State(
            accounts = WclOfflineAccountStore.listUsernames(ctx),
            selected = WclOfflineAccountStore.selectedUsername(ctx),
        )
        val (next, text) = WclOfflineAccountLogic.addAccountText(username, current)
        if (text == WclOfflineAccountLogic.Messages.EMPTY_USERNAME) {
            return text
        }
        WclOfflineAccountStore.addAndSelect(ctx, next.selected!!)
        Log.i(TAG, "addOffline ${next.selected} into ${WclOfflineAccountStore.PREFS_NAME}")
        return text
    }

    /**
     * 当前离线 Session：仅读取唯一存储中的选中名。
     * 无选中账户时返回 null，不再默认创建 Alex。
     */
    private fun currentOfflineSession(): AccountSession? {
        val ctx = appContext ?: return null
        return WclLaunchAssembler.sessionFromStore(ctx)
    }
}
