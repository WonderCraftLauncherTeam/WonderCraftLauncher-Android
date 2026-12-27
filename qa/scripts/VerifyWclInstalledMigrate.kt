/**
 * 本地双落点迁移与组包验证（不依赖真机，不生成 APK）。
 *
 * 覆盖范围：
 * 1) 新布局已有完整的 1.21.1 → listInstalled 仅返回新落点，组包成功
 * 2) 仅旧落点存在完整的已安装版本 → 迁移后新布局包含 json、jar 及对应的 libraries/assets，
 *    列表仅包含新落点，组包使用新路径
 * 3) 旧落点不完整或迁移失败 → 不出现在可启动列表中，并给出不含 FCL 的明确失败提示
 * 4) json 与 jar 均存在但 json 已损坏：inspect / buildFromInstalled 失败时给出可读提示
 */
import com.WCLTeam.WonderCraftLauncher.util.WclInstallMessages
import com.WCLTeam.WonderCraftLauncher.util.WclInstalledLayoutMigrator
import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.launch.LaunchConfigExtras
import com.WCL.launcher.core.launch.LaunchConfigFactory
import com.WCL.launcher.core.launch.LaunchKind
import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.session.AccountType
import com.WCL.launcher.core.session.OfflineUuid
import com.WCL.launcher.core.version.InstalledVersionIndex
import java.io.File
import kotlin.io.path.createTempDirectory

private const val VERSION = "1.21.1"
private const val LIB_REL = "com/example/lib/1.0/lib-1.0.jar"
private const val ASSET_HASH = "abcdefghijklmnopqrstuvwxyz0123456789abcd"
private const val INDEX_ID = "17"

fun main() {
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

    runCase("new-layout-complete-pack") { caseNewLayoutComplete() }
    runCase("legacy-complete-migrates-and-packs") { caseLegacyMigrates() }
    runCase("legacy-incomplete-not-listed") { caseLegacyIncomplete() }
    runCase("migrate-copy-failure-not-listed") { caseMigrateCopyFailure() }
    runCase("corrupt-json-readable-error") { caseCorruptJson() }

    if (failed > 0) {
        error("$failed case(s) failed")
    }
    println("ALL CASES OK")
}

private fun caseNewLayoutComplete() {
    val env = TestEnv()
    writeCompleteInstall(env.newLayout, includeDeps = true)
    // 旧落点再放置一个无关的残缺项，确认其不会混入可启动列表
    File(env.oldLayout.versionJson("leftover")).apply {
        parentFile.mkdirs()
        writeText("{")
    }

    val migrator = WclInstalledLayoutMigrator()
    val batch = migrator.migrateAll(env.oldLayout, env.newLayout)
    check(batch.migrated.none { it.versionId == VERSION }) { "should not re-copy complete new install" }
    val listed = migrator.listComplete(env.newLayout)
    check(listed.map { it.id } == listOf(VERSION)) { "list=$listed" }
    val oldComplete = migrator.listComplete(env.oldLayout)
    check(oldComplete.isEmpty()) { "old should not be treated as the launchable source: $oldComplete" }
    check(listed.all { it.isComplete })

    val config = pack(env.newLayout)
    check(config.versionId == VERSION)
    check(config.spec.workingDir == env.newLayout.gameDir)
    check(config.assetsDir == env.newLayout.assets)
    check(config.nativesDir == env.newLayout.nativesDir(VERSION))
    check(config.logDir == env.newLayout.logDir)
    check(config.spec.workingDir.contains("/.minecraft"))
    check(!config.spec.workingDir.endsWith("/game"))
    env.cleanup()
}

private fun caseLegacyMigrates() {
    val env = TestEnv()
    writeCompleteInstall(env.oldLayout, includeDeps = true)
    val markerLib = "old-lib-bytes"
    val markerAsset = "old-asset-bytes"
    File(env.oldLayout.libraryFile(LIB_REL)).writeText(markerLib)
    File(env.oldLayout.assetObjectFile(ASSET_HASH)).writeText(markerAsset)

    val migrator = WclInstalledLayoutMigrator()
    val outcome = migrator.migrateVersion(VERSION, env.oldLayout, env.newLayout)
    check(outcome is WclInstalledLayoutMigrator.Outcome.Migrated) { "outcome=$outcome" }
    check(outcome.jsonParsed) { "json should parse so deps can be copied" }
    check(outcome.librariesCopied >= 1) { "libsCopied=${outcome.librariesCopied}" }
    check(outcome.assetsCopied >= 1) { "assetsCopied=${outcome.assetsCopied}" }
    check(outcome.assetIndexCopied) { "asset index should be copied" }

    check(File(env.newLayout.versionJson(VERSION)).isFile)
    check(File(env.newLayout.clientJar(VERSION)).isFile)
    check(File(env.newLayout.libraryFile(LIB_REL)).isFile) { "library missing on new layout" }
    check(File(env.newLayout.libraryFile(LIB_REL)).readText() == markerLib)
    check(File(env.newLayout.assetIndexFile(INDEX_ID)).isFile) { "asset index missing" }
    check(File(env.newLayout.assetObjectFile(ASSET_HASH)).isFile) { "asset object missing" }
    check(File(env.newLayout.assetObjectFile(ASSET_HASH)).readText() == markerAsset)

    val listedNew = migrator.listComplete(env.newLayout).map { it.id }
    check(listedNew == listOf(VERSION)) { "new list=$listedNew" }

    // 可启动列表仅依据新布局；旧文件仍保留，但不并入
    check(migrator.isComplete(env.oldLayout, VERSION))
    val launchable = InstalledVersionIndex().listInstalled(env.newLayout).map { it.id }
    check(launchable == listOf(VERSION))
    val oldIds = InstalledVersionIndex().listInstalled(env.oldLayout).map { it.id }
    check(VERSION in oldIds)
    // 壳侧口径：不将旧落点并入可启动列表
    val shellLaunchable = launchable // only new
    check(shellLaunchable == listedNew)

    val config = pack(env.newLayout)
    check(config.spec.workingDir == env.newLayout.gameDir)
    check(config.spec.workingDir.endsWith("/.minecraft") || config.spec.workingDir.endsWith(".minecraft"))
    check(config.assetsDir == env.newLayout.assets)
    check(LIB_REL.replace("\\", "/") in config.spec.classpath.joinToString("\n") ||
        config.spec.classpath.any { it.endsWith("lib-1.0.jar") }) {
        "classpath should use new-layout library: ${config.spec.classpath}"
    }
    check(config.spec.classpath.none { it.startsWith(env.oldRoot.absolutePath) }) {
        "classpath leaked old layout: ${config.spec.classpath}"
    }

    // 再次迁移：已位于新布局，不覆盖
    File(env.newLayout.versionJson(VERSION)).writeText(goodVersionJson())
    val again = migrator.migrateVersion(VERSION, env.oldLayout, env.newLayout)
    check(again is WclInstalledLayoutMigrator.Outcome.AlreadyOnNew) { "again=$again" }
    env.cleanup()
}

private fun caseLegacyIncomplete() {
    val env = TestEnv()
    File(env.oldLayout.versionJson(VERSION)).apply {
        parentFile.mkdirs()
        writeText(goodVersionJson())
    }
    // 有意不写入 jar
    val migrator = WclInstalledLayoutMigrator()
    val outcome = migrator.migrateVersion(VERSION, env.oldLayout, env.newLayout)
    check(outcome is WclInstalledLayoutMigrator.Outcome.Failed) { "outcome=$outcome" }
    assertUserMessage(outcome.userMessage)
    check("应用私有目录" in outcome.userMessage)
    check(WclInstallMessages.ANDROID_GAME_DIR in outcome.userMessage)
    check("无法组包" in outcome.userMessage)
    check("不完整" in outcome.userMessage)

    val batch = migrator.migrateAll(env.oldLayout, env.newLayout)
    check(batch.failures.any { it.versionId == VERSION })
    val launchable = InstalledVersionIndex().listInstalled(env.newLayout)
    check(launchable.none { it.id == VERSION }) { "incomplete legacy must not be launchable: $launchable" }
    check(!File(env.newLayout.clientJar(VERSION)).isFile)
    env.cleanup()
}

private fun caseMigrateCopyFailure() {
    val env = TestEnv()
    writeCompleteInstall(env.oldLayout, includeDeps = false)
    // 令新落点的目标 json 路径为目录，使拷贝失败
    val destJson = File(env.newLayout.versionJson(VERSION))
    destJson.mkdirs()
    check(destJson.isDirectory)

    val migrator = WclInstalledLayoutMigrator()
    val outcome = migrator.migrateVersion(VERSION, env.oldLayout, env.newLayout)
    check(outcome is WclInstalledLayoutMigrator.Outcome.Failed) { "outcome=$outcome" }
    assertUserMessage(outcome.userMessage)
    check("应用私有目录" in outcome.userMessage)
    check(WclInstallMessages.ANDROID_GAME_DIR in outcome.userMessage)
    check("无法组包" in outcome.userMessage)

    val launchable = InstalledVersionIndex().listInstalled(env.newLayout)
    check(launchable.none { it.id == VERSION }) { "failed migrate must not be launchable: $launchable" }
    env.cleanup()
}

private fun caseCorruptJson() {
    val env = TestEnv()
    val jsonFile = File(env.newLayout.versionJson(VERSION))
    jsonFile.parentFile.mkdirs()
    jsonFile.writeText("{ this is not valid version json")
    File(env.newLayout.clientJar(VERSION)).writeText("fake-jar")

    val index = InstalledVersionIndex()
    val listed = index.listInstalled(env.newLayout)
    check(listed.any { it.id == VERSION && it.isComplete && it.gameVersion == null }) {
        "core listInstalled should still include unreadable json: $listed"
    }

    val inspectErr = runCatching { index.inspect(VERSION, env.newLayout) }.exceptionOrNull()
    check(inspectErr is IllegalArgumentException) { "inspect err=$inspectErr" }
    val inspectRaw = inspectErr.message.orEmpty()
    check("failed to parse version json" in inspectRaw || "failed to read version json" in inspectRaw) {
        inspectRaw
    }
    val user = WclInstallMessages.inspectFailed(VERSION, inspectRaw)
    assertUserMessage(user)
    check("无法读取或解析" in user)
    check("无法组包" in user)
    println("  inspect user message: $user")

    val packErr = runCatching { pack(env.newLayout) }.exceptionOrNull()
    check(packErr != null) { "corrupt json should not pack successfully" }
    val packMsg = packErr.message.orEmpty()
    println("  pack raw: ${packErr.javaClass.simpleName}: $packMsg")
    // 壳侧组包前会先执行 inspect，并将解析失败整理为用户可读的提示
    val wrapped = WclInstallMessages.inspectFailed(VERSION, packMsg)
    assertUserMessage(wrapped)
    check("无法组包" in wrapped) { wrapped }
    check("无法读取或解析" in wrapped) { wrapped }
    println("  pack user message: $wrapped")
    env.cleanup()
}

private class TestEnv {
    val root: File = createTempDirectory("wcl-block3-").toFile()
    val oldRoot = File(root, "legacy-launcher")
    val newRoot = File(root, "WCL")
    val oldLayout: PathLayout = DefaultPathLayoutFactory().create(oldRoot.absolutePath)
    val newLayout: PathLayout = WclAndroidPathLayoutFactory().create(newRoot.absolutePath)

    init {
        File(oldLayout.versions).mkdirs()
        File(oldLayout.libraries).mkdirs()
        File(oldLayout.assets).mkdirs()
        File(newLayout.versions).mkdirs()
        File(newLayout.libraries).mkdirs()
        File(newLayout.assets).mkdirs()
        File(newLayout.logDir).mkdirs()
    }

    fun cleanup() {
        root.deleteRecursively()
    }
}

private fun writeCompleteInstall(layout: PathLayout, includeDeps: Boolean) {
    File(layout.versionJson(VERSION)).apply {
        parentFile.mkdirs()
        writeText(goodVersionJson())
    }
    File(layout.clientJar(VERSION)).writeText("fake-jar-1.21.1")
    if (includeDeps) {
        File(layout.libraryFile(LIB_REL)).apply {
            parentFile.mkdirs()
            writeText("lib-bytes")
        }
        File(layout.assetIndexFile(INDEX_ID)).apply {
            parentFile.mkdirs()
            writeText(assetIndexJson())
        }
        File(layout.assetObjectFile(ASSET_HASH)).apply {
            parentFile.mkdirs()
            writeText("asset-bytes")
        }
    }
}

private fun pack(layout: PathLayout): LaunchConfig {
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
    val config = LaunchConfigFactory().buildFromInstalled(VERSION, layout, session, extras)
    val logged = config.toString()
    check(session.accessToken !in logged) { "accessToken leaked in toString: $logged" }
    check("<redacted>" in logged || "secret-token-do-not-log" !in logged)
    return config
}

private fun assertUserMessage(message: String) {
    check("FCL" !in message) { "user message leaked FCL: $message" }
    check("fcl" !in message.lowercase() || "FCL" !in message)
    check("filesDir" !in message) { "user message leaked filesDir: $message" }
    check("filesDir" !in message.lowercase())
}

private fun goodVersionJson(): String = """
{
  "id": "1.21.1",
  "type": "release",
  "mainClass": "net.minecraft.client.main.Main",
  "assets": "17",
  "assetIndex": { "id": "17" },
  "libraries": [
    {
      "name": "com.example:lib:1.0",
      "downloads": {
        "artifact": { "path": "com/example/lib/1.0/lib-1.0.jar" }
      }
    }
  ],
  "arguments": {
    "jvm": ["-Djava.library.path=${'$'}{natives_directory}"],
    "game": [
      "--username", "${'$'}{auth_player_name}",
      "--version", "${'$'}{version_name}",
      "--gameDir", "${'$'}{game_directory}",
      "--assetsDir", "${'$'}{assets_root}",
      "--uuid", "${'$'}{auth_uuid}",
      "--accessToken", "${'$'}{auth_access_token}"
    ]
  }
}
""".trimIndent()

private fun assetIndexJson(): String = """
{
  "objects": {
    "minecraft/lang/en_us.json": { "hash": "$ASSET_HASH", "size": 12 }
  }
}
""".trimIndent()
