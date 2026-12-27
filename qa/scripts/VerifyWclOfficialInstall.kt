/**
 * 本地官方版安装门面验证（不依赖真机，不生成 APK）。
 *
 * 覆盖范围：
 * 1) 使用夹具与写盘桩安装至临时 WclAndroid 布局：json 与 jar 齐全，可 listInstalled，可组包，
 *    成功提示说明未下载资源对象，且不含「进入游戏」
 * 2) InstallResult.failures 非空，或 json 与 jar 不完整时，不显示成功（不以 ✅ 开头）
 * 3) 存储权限不足或磁盘不可写时给出明确提示
 * 4) 无法获取清单时提示网络或清单失败
 */
import com.WCLTeam.WonderCraftLauncher.util.WclInstallMessages
import com.WCLTeam.WonderCraftLauncher.util.WclOfficialInstall
import com.WCL.launcher.core.LauncherCore
import com.WCL.launcher.core.download.DownloadProgress
import com.WCL.launcher.core.download.DownloadRequest
import com.WCL.launcher.core.download.DownloadResult
import com.WCL.launcher.core.download.Downloader
import com.WCL.launcher.core.download.ProgressCallback
import com.WCL.launcher.core.install.GameInstaller
import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.launch.LaunchConfigExtras
import com.WCL.launcher.core.launch.LaunchConfigFactory
import com.WCL.launcher.core.launch.LaunchKind
import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.session.AccountType
import com.WCL.launcher.core.session.OfflineUuid
import com.WCL.launcher.core.version.FileVersionCatalog
import com.WCL.launcher.core.version.ManifestEndpoints
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

private const val VERSION = "1.21.1"

fun main() {
    val fixtureRoot = System.getenv("WCL_FIXTURE_MANIFEST")
        ?: error("WCL_FIXTURE_MANIFEST is required")
    check(File(fixtureRoot, "version_manifest_v2.json").isFile) {
        "missing manifest in $fixtureRoot"
    }
    check(File(fixtureRoot, "$VERSION.json").isFile) { "missing $VERSION.json in $fixtureRoot" }

    var failed = 0
    fun runCase(name: String, block: () -> Unit) {
        try {
            block()
            println("OK $name")
        } catch (t: Throwable) {
            failed++
            println("FAIL $name: ${t.javaClass.simpleName}: ${t.message}")
            t.printStackTrace(System.out)
        }
    }

    runCase("fixture-install-lists-and-packs") { caseSuccessInstall(fixtureRoot) }
    runCase("failures-not-success") { caseFailuresNotSuccess(fixtureRoot) }
    runCase("incomplete-client-not-success") { caseIncompleteClient(fixtureRoot) }
    runCase("disk-not-writable") { caseDiskNotWritable() }
    runCase("storage-permission-message") { caseStoragePermissionMessage() }
    runCase("network-or-manifest-failed") { caseNetworkOrManifest(fixtureRoot) }

    if (failed > 0) {
        error("$failed case(s) failed")
    }
    println("ALL CASES OK")
}

private fun caseSuccessInstall(fixtureRoot: String) = runBlocking {
    val env = TestEnv()
    val catalog = FileVersionCatalog.fromRoot(fixtureRoot)
    val installer = GameInstaller(
        catalog = catalog,
        downloader = WritingDownloader(),
        endpoints = ManifestEndpoints.Official,
        osName = "linux",
        downloadAssetObjects = false,
    )
    val progressLines = mutableListOf<String>()
    val result = installer.install(VERSION, env.layout) { p ->
        progressLines += WclOfficialInstall.formatProgress(p)
    }
    check(File(env.layout.versionJson(VERSION)).isFile) { "version json missing" }
    check(File(env.layout.clientJar(VERSION)).isFile) { "client jar missing" }
    val assetIndex = result.assetIndexPath
    check(!assetIndex.isNullOrBlank() && File(assetIndex).isFile) { "asset index missing: $assetIndex" }
    check(result.failures.isEmpty()) { "unexpected failures: ${result.failures}" }
    check(result.assetsDownloaded == 0) { "assetsDownloaded=${result.assetsDownloaded}" }

    val core = LauncherCore.fromFixtureManifest(fixtureRoot, osName = "linux")
    val listed = core.installedVersions().listInstalled(env.layout)
    check(listed.any { it.id == VERSION && it.isComplete }) { "listInstalled=$listed" }

    val config = pack(env.layout, core)
    check(config.versionId == VERSION)
    check(config.spec.workingDir == env.layout.gameDir)
    check(config.assetsDir == env.layout.assets)
    check(config.nativesDir == env.layout.nativesDir(VERSION))
    check(config.logDir == env.layout.logDir)
    check(env.layout.gameDir.endsWith("/.minecraft") || env.layout.gameDir.endsWith(".minecraft"))

    val outcome = WclOfficialInstall.evaluate(
        versionId = VERSION,
        layout = env.layout,
        result = result,
        downloadAssetObjects = false,
        listed = true,
    )
    check(outcome.success) { outcome.userMessage }
    assertSuccessCopy(outcome.userMessage, env.layout.gameDir)
    check(progressLines.any { it.startsWith("正在下载") || it.startsWith("正在完成") }) {
        "progress lines=$progressLines"
    }
    println("  listed=${listed.map { it.id }} natives=${result.nativesExtractedCount}")
    println("  success message:\n${outcome.userMessage.prependIndent("    ")}")
    env.cleanup()
}

private fun caseFailuresNotSuccess(fixtureRoot: String) = runBlocking {
    val env = TestEnv()
    val installer = GameInstaller(
        catalog = FileVersionCatalog.fromRoot(fixtureRoot),
        downloader = WritingDownloader(failMatching = { req ->
            // 核心对 client jar 视为硬性失败（抛出异常）；本例仅令依赖库失败，验证 failures 非空时不显示成功。
            if (req.destPath.contains("/libraries/") && req.destPath.endsWith(".jar")) {
                "simulated library failure"
            } else {
                null
            }
        }),
        endpoints = ManifestEndpoints.Official,
        osName = "linux",
        downloadAssetObjects = false,
    )
    val result = installer.install(VERSION, env.layout)
    check(result.failures.isNotEmpty()) { "expected failures" }
    // json 会先由安装器写出，但一批 jar 失败 → 不得显示成功
    val listed = LauncherCore.fromFixtureManifest(fixtureRoot)
        .installedVersions()
        .listInstalled(env.layout)
        .any { it.id == VERSION }
    val outcome = WclOfficialInstall.evaluate(
        versionId = VERSION,
        layout = env.layout,
        result = result,
        downloadAssetObjects = false,
        listed = listed,
    )
    check(!outcome.success) { outcome.userMessage }
    assertFailureCopy(outcome.userMessage)
    check("未能安装" in outcome.userMessage || "不完整" in outcome.userMessage) {
        outcome.userMessage
    }
    println("  failures=${result.failures.size} listed=$listed")
    println("  failure message: ${outcome.userMessage}")
    env.cleanup()
}

private fun caseIncompleteClient(fixtureRoot: String) = runBlocking {
    val env = TestEnv()
    val installer = GameInstaller(
        catalog = FileVersionCatalog.fromRoot(fixtureRoot),
        downloader = WritingDownloader(writeFiles = false),
        endpoints = ManifestEndpoints.Official,
        osName = "linux",
        downloadAssetObjects = false,
    )
    // 更新后的核心：client jar 未落盘时会硬性失败并抛出异常，而不是返回空的 failures。
    val err = runCatching { installer.install(VERSION, env.layout) }.exceptionOrNull()
    check(err != null) { "missing client jar should hard-fail" }
    check(!File(env.layout.clientJar(VERSION)).isFile) { "stub must not write client jar" }
    val listed = LauncherCore.fromFixtureManifest(fixtureRoot)
        .installedVersions()
        .listInstalled(env.layout)
        .any { it.id == VERSION }
    check(!listed) { "incomplete install must not be listed" }
    val msg = WclOfficialInstall.messageForThrowable(
        versionId = VERSION,
        error = err,
        layout = env.layout,
    )
    assertFailureCopy(msg)
    check("游戏主文件未能安装" in msg) { msg }
    println("  raw=${err.javaClass.simpleName}: ${err.message}")
    println("  failure message: $msg")
    env.cleanup()
}

private fun caseDiskNotWritable() {
    val env = TestEnv()
    val dir = File(env.layout.gameDir)
    check(dir.isDirectory)
    val previous = dir.canWrite()
    check(dir.setWritable(false, false)) { "failed to chmod gameDir" }
    try {
        val pre = WclOfficialInstall.precheckLayout(env.layout, storagePermissionGranted = null)
        check(pre != null) { "expected precheck failure on read-only dir" }
        assertFailureCopy(pre)
        check("磁盘不可写" in pre) { pre }
        check(env.layout.gameDir in pre) { pre }
        val fromThrowable = WclOfficialInstall.messageForThrowable(
            versionId = VERSION,
            error = IOException("Read-only file system"),
            layout = env.layout,
        )
        assertFailureCopy(fromThrowable)
        check("磁盘不可写" in fromThrowable) { fromThrowable }
        println("  precheck: $pre")
        println("  throwable: $fromThrowable")
    } finally {
        dir.setWritable(previous, false)
        dir.setWritable(true, true)
        env.cleanup()
    }
}

private fun caseStoragePermissionMessage() {
    val env = TestEnv()
    val pre = WclOfficialInstall.messageForWriteFailure(
        layout = env.layout,
        error = SecurityException("Permission denied"),
        storagePermissionGranted = false,
    )
    assertFailureCopy(pre)
    check("存储权限不足" in pre) { pre }
    check(env.layout.gameDir in pre) { pre }
    val viaThrowable = WclOfficialInstall.messageForThrowable(
        versionId = VERSION,
        error = SecurityException("Permission denied"),
        layout = env.layout,
        storagePermissionGranted = false,
    )
    assertFailureCopy(viaThrowable)
    check("存储权限不足" in viaThrowable) { viaThrowable }
    println("  permission message: $pre")
    env.cleanup()
}

private fun caseNetworkOrManifest(fixtureRoot: String) = runBlocking {
    val env = TestEnv()
    val installer = GameInstaller(
        catalog = FileVersionCatalog.fromRoot(fixtureRoot),
        downloader = WritingDownloader(),
        endpoints = ManifestEndpoints.Official,
        osName = "linux",
        downloadAssetObjects = false,
    )
    val err = runCatching { installer.install("no-such-version", env.layout) }.exceptionOrNull()
    check(err != null) { "missing version json should fail" }
    val msg = WclOfficialInstall.messageForThrowable(
        versionId = "no-such-version",
        error = err,
        layout = env.layout,
    )
    assertFailureCopy(msg)
    check("无法获取版本" in msg || "清单" in msg) { msg }
    check("请检查网络" in msg) { msg }
    println("  raw=${err.javaClass.simpleName}: ${err.message}")
    println("  user message: $msg")
    env.cleanup()
}

private class TestEnv {
    val root: File = createTempDirectory("wcl-block4-").toFile()
    val layout: PathLayout = WclAndroidPathLayoutFactory().create(root.absolutePath)

    init {
        File(layout.gameDir).mkdirs()
        File(layout.versions).mkdirs()
        File(layout.libraries).mkdirs()
        File(layout.assets).mkdirs()
        File(layout.logDir).mkdirs()
    }

    fun cleanup() {
        root.deleteRecursively()
    }
}

private class WritingDownloader(
    private val failMatching: (DownloadRequest) -> String? = { null },
    private val writeFiles: Boolean = true,
) : Downloader {
    override suspend fun download(
        request: DownloadRequest,
        onProgress: ProgressCallback?,
    ): DownloadResult {
        failMatching(request)?.let { return DownloadResult.Failed(it) }
        onProgress?.onProgress(DownloadProgress(bytesReceived = 1, totalBytes = 1))
        if (writeFiles) writeDest(request.destPath)
        return DownloadResult.Success(path = request.destPath, verified = true)
    }

    override suspend fun verify(path: String, checksum: com.WCL.launcher.core.download.Checksum): Boolean = true
}

private fun writeDest(path: String) {
    val file = File(path)
    file.parentFile?.mkdirs()
    when {
        path.endsWith(".json", ignoreCase = true) -> file.writeText("""{"objects":{}}""")
        path.endsWith(".jar", ignoreCase = true) || path.endsWith(".zip", ignoreCase = true) -> {
            ZipOutputStream(file.outputStream()).use { }
        }
        else -> file.writeBytes(byteArrayOf(1, 2, 3, 4))
    }
}

private fun pack(layout: PathLayout, core: LauncherCore): LaunchConfig {
    val username = "Alex"
    val uuid = OfflineUuid.fromUsername(username)
    val session = AccountSession(
        id = "offline-$uuid",
        username = username,
        uuid = uuid,
        accessToken = "secret-token-do-not-log",
        type = AccountType.OFFLINE,
    )
    val extras = LaunchConfigExtras(
        javaPath = "/opt/jdk/bin/java",
        rendererId = "gl4es",
        logDir = null,
        scaleFactor = 1.0f,
        controller = "builtin",
        kind = LaunchKind.MINECRAFT,
    )
    val config = core.launchConfigFactory().buildFromInstalled(VERSION, layout, session, extras)
    val logged = config.toString()
    check(session.accessToken !in logged) { "accessToken leaked in toString: $logged" }
    return config
}

private fun assertUserCopy(message: String) {
    check("FCL" !in message) { "leaked FCL: $message" }
    check("fcl" !in message.lowercase()) { "leaked fcl: $message" }
    check("piston-meta" !in message.lowercase()) { message }
    check("bmclapi" !in message.lowercase()) { message }
    check("进入游戏" !in message) { message }
    check("不解压" !in message) { message }
}

private fun assertSuccessCopy(message: String, gameDir: String) {
    assertUserCopy(message)
    check(message.startsWith("✅")) { message }
    check("已安装" in message) { message }
    check(gameDir in message) { message }
    check("未下载游戏资源对象" in message) { message }
    check("游戏资源尚不完整" in message) { message }
    check("即可启动" in message) { message }
}

private fun assertFailureCopy(message: String) {
    assertUserCopy(message)
    check(!message.startsWith("✅")) { "failure must not look like success: $message" }
    check(message.startsWith("安装失败")) { message }
}
