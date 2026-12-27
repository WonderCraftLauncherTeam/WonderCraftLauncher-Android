/**
 * 执行层夹具验证（独立 JVM，不依赖真机，不生成 APK）：
 * 由 LaunchConfig 得到执行计划，gameLogFile 以 wcl-game.log 结尾且 accessToken 已脱敏；
 * 缺少 Java 或主类时失败，且提示不含 FCL；
 * Manifest 中 WclGameActivity 位于默认进程，壳仍为 :shell；
 * 组包成功后转入启动 WclGameActivity，不再出现「游戏执行尚未接线」；
 * 捆绑 JRE 的版本选择，以及解压后 javaPath 指向可执行文件；通过源码检查确认桥接就绪与授权接线。
 */
import com.WCLTeam.WonderCraftLauncher.game.WclJreSupport
import com.WCLTeam.WonderCraftLauncher.game.WclLaunchArgs
import com.WCLTeam.WonderCraftLauncher.game.WclLaunchMessages
import com.WCLTeam.WonderCraftLauncher.game.WclLaunchPlanner
import com.WCLTeam.WonderCraftLauncher.game.WclLaunchPreflight
import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.launch.LaunchConfigExtras
import com.WCL.launcher.core.launch.LaunchConfigFactory
import com.WCL.launcher.core.launch.LaunchKind
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.session.AccountType
import com.WCL.launcher.core.session.OfflineUuid
import java.io.File

fun main() {
    val repoRoot = File(System.getenv("WCL_REPO_ROOT") ?: error("WCL_REPO_ROOT"))
    verifyPlanFromFixture()
    verifyMissingJavaAndMainClass()
    verifyManifestProcessSplit(repoRoot)
    verifyHandoffStartsGameActivity(repoRoot)
    verifyJreSupportAndExtract()
    verifyLaunchArgsRebase()
    verifyBridgeAndStorageSources(repoRoot)
    println("OK wcl-game-exec")
}

private fun verifyPlanFromFixture() {
    val root = File.createTempFile("wcl-block6-verify", "").apply {
        delete()
        mkdirs()
        deleteOnExit()
    }
    val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)
    val versionId = "1.21.1"
    writeMinimalVersionJson(File(layout.versionJson(versionId)))
    File(layout.clientJar(versionId)).writeText("fake-jar")

    val username = "Alex"
    val uuid = OfflineUuid.fromUsername(username)
    val token = "secret-token-do-not-log"
    val session = AccountSession(
        id = "offline-$uuid",
        username = username,
        uuid = uuid,
        accessToken = token,
        type = AccountType.OFFLINE,
    )
    val extras = LaunchConfigExtras(
        javaPath = "/opt/jdk/bin/java",
        rendererId = "gl4es",
        logDir = null,
        scaleFactor = 2.0f,
        controller = "builtin",
        extraJvmArgs = listOf("-Xmx1G"),
        extraGameArgs = listOf("--server", "play.example.com", "--port", "25565"),
        kind = LaunchKind.MINECRAFT,
    )
    val config = LaunchConfigFactory().buildFromInstalled(versionId, layout, session, extras)
    val plan = WclLaunchPlanner.from(config)
    val logged = plan.toString()

    check(plan.gameLogFile.endsWith("wcl-game.log")) { "gameLogFile=${plan.gameLogFile}" }
    check(plan.gameLogFile == layout.logDir.trimEnd('/') + "/wcl-game.log") { plan.gameLogFile }
    check(plan.workingDir == layout.gameDir) { plan.workingDir }
    check(plan.nativesDir == layout.nativesDir(versionId)) { plan.nativesDir }
    check(plan.logDir == layout.logDir) { plan.logDir }
    check(plan.javaPath == "/opt/jdk/bin/java")
    check(plan.rendererId == "gl4es")
    check(plan.mainClass == "net.minecraft.client.main.Main")
    check(plan.classpath.isNotEmpty())
    check(token !in logged) { "accessToken leaked in $logged" }
    check(session.accessToken !in logged)
    check("<redacted>" in logged) { logged }
    check(token !in LaunchConfig.redactArgs(plan.gameArgs))
    check("FCL" !in logged)
    println("OK plan gameLogFile=${plan.gameLogFile}")
    println("OK plan toString=$logged")

    val ok = WclLaunchPreflight.check(
        plan,
        WclLaunchPreflight.Env(
            javaAvailable = { !it.isNullOrBlank() },
            rendererLibAvailable = { it == "gl4es" },
        ),
    )
    check(ok is WclLaunchPreflight.Result.Ok) { "expected Ok, got $ok" }
}

private fun verifyMissingJavaAndMainClass() {
    val base = WclLaunchPlanner.from(
        LaunchConfigFactory().buildFromInstalled(
            "1.21.1",
            run {
                val root = File.createTempFile("wcl-block6-miss", "").apply {
                    delete()
                    mkdirs()
                    deleteOnExit()
                }
                val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)
                writeMinimalVersionJson(File(layout.versionJson("1.21.1")))
                File(layout.clientJar("1.21.1")).writeText("fake-jar")
                layout
            },
            AccountSession(
                id = "offline-x",
                username = "Alex",
                uuid = OfflineUuid.fromUsername("Alex"),
                accessToken = "secret-token-do-not-log",
                type = AccountType.OFFLINE,
            ),
            LaunchConfigExtras(
                javaPath = "/missing/java",
                rendererId = "gl4es",
                kind = LaunchKind.MINECRAFT,
            ),
        ),
    )

    val missingJava = WclLaunchPreflight.check(
        base,
        WclLaunchPreflight.Env(
            javaAvailable = { false },
            rendererLibAvailable = { true },
        ),
    )
    check(missingJava is WclLaunchPreflight.Result.Err) { "expected java err" }
    val javaMsg = missingJava.message
    check(javaMsg == WclLaunchMessages.MISSING_JAVA) { javaMsg }
    check("FCL" !in javaMsg && "fcl" !in javaMsg.lowercase()) { javaMsg }
    println("OK missing-java: $javaMsg")

    val missingMain = WclLaunchPreflight.check(
        base.copy(mainClass = "", classpath = emptyList()),
        WclLaunchPreflight.Env(
            javaAvailable = { true },
            rendererLibAvailable = { true },
        ),
    )
    check(missingMain is WclLaunchPreflight.Result.Err) { "expected main/cp err" }
    val mainMsg = missingMain.message
    check(mainMsg == WclLaunchMessages.MISSING_MAIN_OR_CP) { mainMsg }
    check("FCL" !in mainMsg && "fcl" !in mainMsg.lowercase()) { mainMsg }
    println("OK missing-main-class: $mainMsg")

    val missingRenderer = WclLaunchPreflight.check(
        base,
        WclLaunchPreflight.Env(
            javaAvailable = { true },
            rendererLibAvailable = { false },
        ),
    )
    check(missingRenderer is WclLaunchPreflight.Result.Err)
    val rendererMsg = missingRenderer.message
    check(rendererMsg == WclLaunchMessages.MISSING_RENDERER) { rendererMsg }
    check("FCL" !in rendererMsg && "fcl" !in rendererMsg.lowercase()) { rendererMsg }
    println("OK missing-renderer: $rendererMsg")
}

private fun verifyManifestProcessSplit(repoRoot: File) {
    val manifest = File(repoRoot, "WCL/src/main/AndroidManifest.xml").readText()
    val game = activityBlock(manifest, ".activity.WclGameActivity")
    val shell = activityBlock(manifest, ".activity.WireframePreviewActivity")
    check(game.isNotBlank()) { "WclGameActivity not declared" }
    check(shell.isNotBlank()) { "WireframePreviewActivity not declared" }
    check("""android:process=":shell"""" !in game) { "WclGameActivity must stay in the default process: $game" }
    check("""android:process=":shell"""" in shell) { "shell activity must stay on :shell" }
    println("OK manifest process split")
}

private fun verifyHandoffStartsGameActivity(repoRoot: File) {
    val files = listOf(
        "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/ui/wireframe/WclDirectLaunch.kt",
        "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/util/WireframeLaunchHandoff.kt",
        "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/game/WclGameLaunch.kt",
        "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/activity/WclGameActivity.kt",
    ).map { File(repoRoot, it) }
    files.forEach { check(it.isFile) { "missing ${it.path}" } }

    val direct = stripComments(files[0].readText())
    val handoff = stripComments(files[1].readText())
    val launch = stripComments(files[2].readText())
    val activity = stripComments(files[3].readText())
    val combined = listOf(direct, handoff, launch, activity).joinToString("\n")

    check("WclGameLaunch.start" in direct) { "DirectLaunch must start WclGameActivity" }
    check("WclGameLaunch.start" in handoff) { "Handoff must start WclGameActivity" }
    check("WclGameActivity" in launch) { "WclGameLaunch must target WclGameActivity" }
    check("startActivity" in launch) { "WclGameLaunch must call startActivity" }
    check(WclLaunchMessages.NOT_YET_WIRED !in combined) {
        "successful pack path still mentions ${WclLaunchMessages.NOT_YET_WIRED}"
    }
    println("OK handoff starts WclGameActivity")
}

private fun activityBlock(manifest: String, name: String): String {
    val marker = """android:name="$name""""
    val idx = manifest.indexOf(marker)
    if (idx < 0) return ""
    val start = manifest.lastIndexOf("<activity", idx)
    if (start < 0) return ""
    val selfClose = manifest.indexOf("/>", idx)
    val endTag = manifest.indexOf("</activity>", idx)
    val end = when {
        endTag >= 0 && (selfClose < 0 || endTag < selfClose) -> endTag + "</activity>".length
        selfClose >= 0 -> selfClose + 2
        else -> return ""
    }
    return manifest.substring(start, end)
}

private fun stripComments(source: String): String {
    val noBlock = source.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), " ")
    return noBlock.lineSequence().joinToString("\n") { line ->
        val cut = line.indexOf("//")
        if (cut >= 0) line.substring(0, cut) else line
    }
}

private fun writeMinimalVersionJson(file: File) {
    file.parentFile.mkdirs()
    file.writeText(
        """
        {
          "id": "1.21.1",
          "type": "release",
          "mainClass": "net.minecraft.client.main.Main",
          "assets": "17",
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
        """.trimIndent(),
    )
}


private fun verifyJreSupportAndExtract() {
    check(WclJreSupport.chooseBundledJreId("1.21.1", null) == "jre21")
    check(WclJreSupport.chooseBundledJreId("1.20.4", null) == "jre17")
    check(WclJreSupport.chooseBundledJreId("1.16.5", null) == "jre8")
    check(WclJreSupport.chooseBundledJreId("1.20.5", "jre8") == "jre8")
    check(WclJreSupport.binArchiveName("arm64-v8a") == "bin-arm64.tar.xz")
    check(WclJreSupport.binArchiveName("x86_64") == "bin-x86_64.tar.xz")

    val root = File.createTempFile("wcl-jre-verify", "").apply {
        delete()
        mkdirs()
        deleteOnExit()
    }
    val home = File(root, "jre21")
    File(home, "bin").mkdirs()
    val exe = File(home, "bin/java")
    exe.writeText("#!/bin/sh\n")
    exe.setExecutable(true, false)
    File(home, "release").writeText("JAVA_VERSION=\"21\"\n")
    check(WclJreSupport.javaExecutable(home).canonicalFile == exe.canonicalFile)
    check(WclJreSupport.javaHomeOfExecutable(exe.absolutePath).canonicalFile == home.canonicalFile)
    check(WclJreSupport.needsInstall(home, "1")) { "missing version file should need install" }
    WclJreSupport.markVersion(home, "1")
    check(!WclJreSupport.needsInstall(home, "1"))
    check(WclJreSupport.needsInstall(home, "2"))

    val dest = File(root, "unpacked")
    val packSrc = File(root, "pack-src")
    File(packSrc, "bin").mkdirs()
    val packedJava = File(packSrc, "bin/java")
    packedJava.writeText("unpacked-java\n")
    packedJava.setExecutable(true, false)
    val xz = File(root, "tiny.tar.xz")
    writeTinyTarXz(packSrc, xz)
    xz.inputStream().use { WclJreSupport.uncompressTarXZ(it, dest) }
    val unpacked = WclJreSupport.javaExecutable(dest)
    check(unpacked.isFile) { "uncompress did not produce bin/java under $dest" }
    check(unpacked.canExecute()) { "bin/java is not executable after uncompress" }
    check(unpacked.readText().contains("unpacked-java"))
    println("OK jre-support extract javaPath=${unpacked.absolutePath}")
}

private fun writeTinyTarXz(srcDir: File, dest: File) {
    dest.parentFile.mkdirs()
    dest.outputStream().use { fileOut ->
        org.tukaani.xz.XZOutputStream(fileOut, org.tukaani.xz.LZMA2Options()).use { xzOut ->
            org.apache.commons.compress.archivers.tar.TarArchiveOutputStream(xzOut).use { tar ->
                tar.setLongFileMode(org.apache.commons.compress.archivers.tar.TarArchiveOutputStream.LONGFILE_POSIX)
                writeTarTree(tar, srcDir, "")
                tar.finish()
            }
        }
    }
}

private fun writeTarTree(
    tar: org.apache.commons.compress.archivers.tar.TarArchiveOutputStream,
    dir: File,
    prefix: String,
) {
    val children = dir.listFiles()?.sortedBy { it.name } ?: return
    for (child in children) {
        val name = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
        if (child.isDirectory) {
            val entry = org.apache.commons.compress.archivers.tar.TarArchiveEntry("$name/")
            entry.mode = 0b111101101 // 0755
            tar.putArchiveEntry(entry)
            tar.closeArchiveEntry()
            writeTarTree(tar, child, name)
        } else {
            val entry = org.apache.commons.compress.archivers.tar.TarArchiveEntry(child, name)
            entry.mode = if (child.canExecute()) 0b111101101 else 0b110100100
            entry.size = child.length()
            tar.putArchiveEntry(entry)
            child.inputStream().use { it.copyTo(tar) }
            tar.closeArchiveEntry()
        }
    }
}

private fun verifyLaunchArgsRebase() {
    val plan = com.WCL.launcher.core.launch.LaunchPlan(
        kind = LaunchKind.MINECRAFT,
        versionId = "1.21.1",
        workingDir = "/tmp/game",
        javaPath = "/data/user/0/app/files/runtime/java/jre21/bin/java",
        mainClass = "net.minecraft.client.main.Main",
        jvmArgs = listOf("-Xmx1G", "-Djava.library.path=old"),
        gameArgs = listOf("--username", "Steve", "--accessToken", "secret-token"),
        classpath = listOf("/tmp/game/client.jar", "/tmp/game/lib.jar"),
        nativesDir = "/tmp/natives",
        assetsDir = "/tmp/assets",
        logDir = "/tmp/log",
        gameLogFile = "/tmp/log/wcl-game.log",
        rendererId = "gl4es",
        username = "Steve",
        uuid = "00000000-0000-0000-0000-000000000000",
    )
    val args = WclLaunchArgs.rebase(plan, "/updated/natives")
    check(args.first() == plan.javaPath) { args.toString() }
    check("-Xmx1G" in args)
    check("-Djava.library.path=/updated/natives" in args)
    check("-cp" in args)
    check(plan.mainClass in args)
    val redacted = com.WCL.launcher.core.launch.LaunchConfig.redactArgs(args)
    check(redacted.none { it.contains("secret-token") }) { redacted.toString() }
    println("OK launch-args rebase size=${args.size}")
}

private fun verifyBridgeAndStorageSources(repoRoot: File) {
    val runtime = File(repoRoot, "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/game/WclRuntimeSupport.kt").readText()
    val runtimeCode = stripComments(runtime)
    check(Regex("""fun isAvailable\(\)[^{]*\{\s*return false\s*\}""").find(runtimeCode) == null) {
        "WclJvmBridge.isAvailable() must not stay hardcoded false"
    }
    check("System.loadLibrary" in runtimeCode) { "bridge must try loadLibrary" }
    check("WclNativeLauncher.prepare" in runtimeCode || "WclJvmBridge.start" in runtimeCode)

    val activity = stripComments(File(repoRoot, "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/activity/WclGameActivity.kt").readText())
    check("WclJreInstaller.ensureJava" in activity) { "GameActivity must extract JRE" }
    check("WclJvmBridge.start" in activity) { "GameActivity must start the JVM when the bridge is ready" }
    check("TextureView" in activity)
    check(WclLaunchMessages.NOT_YET_WIRED !in activity)
    check("游戏执行桥尚未就绪" in File(repoRoot, "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/game/WclLaunchPlan.kt").readText())

    val cmake = File(repoRoot, "WCL/src/main/jni/CMakeLists.txt")
    check(cmake.isFile) { "missing WCL/src/main/jni/CMakeLists.txt" }
    check("pojavexec" in cmake.readText())
    check(File(repoRoot, "WCL/src/main/jni/jre_launcher.c").isFile) { "missing jre_launcher.c" }
    check(File(repoRoot, "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/engine/WclBridge.java").isFile)
    check(File(repoRoot, "WCL/src/main/java/com/oracle/dalvik/VMLauncher.java").isFile)
    check(File(repoRoot, "WCL/src/main/java/org/lwjgl/glfw/CallbackBridge.java").isFile)

    val storage = File(repoRoot, "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/util/WclStorageAccess.kt").readText()
    check("ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION" in storage)
    val storageMsg = Regex("""需要授予全部文件访问权限才能写入""").find(storage)
    check(storageMsg != null)

    val install = File(repoRoot, "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/ui/wireframe/WclCoreBridge.kt").readText()
    check("WclStorageAccess.requestAccess" in stripComments(install)) { "install path must wire the grant page" }

    val gradle = File(repoRoot, "WCL/build.gradle.kts").readText()
    check("lwjgl-*-natives-release.aar" in gradle) { "lwjgl natives AARs must be excluded from implementation" }
    check("externalNativeBuild" in gradle)
    check("versionName = \"a1.0.0\"" in gradle)
    check("versionCode = 10000" in gradle)

    val visibleFiles = listOf(
        "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/game/WclLaunchPlan.kt",
        "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/util/WclStorageAccess.kt",
        "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/util/WclInstalledLayoutMigrator.kt",
        "WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/activity/WclGameActivity.kt",
    ).map { File(repoRoot, it).readText() }
    visibleFiles.forEach { text ->
        val strings = Regex(""""([^"\\]|\\.)*"""").findAll(text).map { it.value }
        strings.forEach { s ->
            if ("FCL" in s || "fcl" in s.lowercase()) {
                // 允许包名/类名出现在非用户提示文案的代码中；仅拦截中文提示字符串
                val decoded = s.trim('"')
                val isUserCopy = decoded.any { it.code > 127 }
                check(!isUserCopy) { "user-visible copy contains FCL: $decoded" }
            }
        }
    }
    println("OK bridge/storage source checks")
}
