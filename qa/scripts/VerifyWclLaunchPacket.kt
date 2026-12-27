/**
 * 本地组包验证（不依赖 Android 设备）：
 * 使用 WclAndroidPathLayoutFactory 与 LaunchConfigFactory.buildFromInstalled，
 * 按与壳侧 WclLaunchPacket.from(LaunchConfig) 相同的字段提取摘要。
 */
import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.launch.LaunchConfigExtras
import com.WCL.launcher.core.launch.LaunchConfigFactory
import com.WCL.launcher.core.launch.LaunchKind
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.session.AccountType
import com.WCL.launcher.core.session.OfflineUuid
import java.io.File

private data class PacketSummary(
    val kind: String,
    val versionId: String,
    val nativesDir: String,
    val assetsDir: String,
    val javaPath: String?,
    val rendererId: String?,
    val logDir: String,
    val scaleFactor: Float?,
    val controller: String?,
    val username: String,
    val uuid: String,
    val mainClass: String,
    val workingDir: String,
    val classpathSize: Int,
    val redactedJvmArgs: List<String>,
    val redactedGameArgs: List<String>,
) {
    companion object {
        fun from(config: LaunchConfig): PacketSummary = PacketSummary(
            kind = config.kind.name,
            versionId = config.versionId,
            nativesDir = config.nativesDir,
            assetsDir = config.assetsDir,
            javaPath = config.javaPath,
            rendererId = config.rendererId,
            logDir = config.logDir,
            scaleFactor = config.scaleFactor,
            controller = config.controller,
            username = config.username,
            uuid = config.uuid,
            mainClass = config.spec.mainClass,
            workingDir = config.spec.workingDir,
            classpathSize = config.spec.classpath.size,
            redactedJvmArgs = LaunchConfig.redactArgs(config.spec.jvmArgs),
            redactedGameArgs = LaunchConfig.redactArgs(config.spec.gameArgs),
        )
    }
}

fun main() {
    val root = File.createTempFile("wcl-block2-verify", "").apply {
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
        scaleFactor = 2.0f,
        controller = "builtin",
        extraJvmArgs = listOf("-Xmx1G"),
        extraGameArgs = listOf("--server", "play.example.com", "--port", "25565"),
        kind = LaunchKind.MINECRAFT,
    )

    val config = LaunchConfigFactory().buildFromInstalled(versionId, layout, session, extras)
    val packet = PacketSummary.from(config)
    val logged = config.toString()

    check(packet.kind == "MINECRAFT")
    check(packet.versionId == versionId)
    check(packet.username == username)
    check(packet.uuid == uuid)
    check(packet.nativesDir == layout.nativesDir(versionId))
    check(packet.assetsDir == layout.assets)
    check(packet.javaPath == "/opt/jdk/bin/java")
    check(packet.rendererId == "gl4es")
    check(packet.logDir == layout.logDir)
    check(packet.logDir.endsWith("/log"))
    check(!packet.logDir.contains("/.minecraft/log"))
    check(layout.gameDir.endsWith("/.minecraft"))
    check(packet.workingDir == layout.gameDir)
    check(packet.scaleFactor == 2.0f)
    check(packet.controller == "builtin")
    check(packet.mainClass == "net.minecraft.client.main.Main")
    check("secret-token-do-not-log" !in logged)
    check(session.accessToken !in logged)
    check("<redacted>" in logged)
    check(session.accessToken !in packet.redactedGameArgs)
    // 类型检查：本脚本仅使用 core 的 LaunchConfig / PathLayout / AccountSession，不涉及上游启动类型
    val fclTypeNames = listOf(
        "FCLConfig", "FCLauncher", "FCLBridge", "MenuType",
        "com.mio.data.Renderer", "Profiles", "Accounts",
    )
    val dumped = packet.toString() + logged
    fclTypeNames.forEach { name -> check(name !in dumped) { "leaked $name" } }

    println("OK packet")
    println("layout.root=${layout.root}")
    println("layout.gameDir=${layout.gameDir}")
    println("layout.logDir=${layout.logDir}")
    println("packet.kind=${packet.kind}")
    println("packet.versionId=${packet.versionId}")
    println("packet.username=${packet.username}")
    println("packet.uuid=${packet.uuid}")
    println("packet.nativesDir=${packet.nativesDir}")
    println("packet.assetsDir=${packet.assetsDir}")
    println("packet.javaPath=${packet.javaPath}")
    println("packet.rendererId=${packet.rendererId}")
    println("packet.logDir=${packet.logDir}")
    println("packet.scaleFactor=${packet.scaleFactor}")
    println("packet.controller=${packet.controller}")
    println("packet.mainClass=${packet.mainClass}")
    println("packet.workingDir=${packet.workingDir}")
    println("packet.classpathSize=${packet.classpathSize}")
    println("packet.jvmArgs=${packet.redactedJvmArgs}")
    println("packet.gameArgs=${packet.redactedGameArgs}")
    println("config.toString=$logged")

    val missing = runCatching {
        LaunchConfigFactory().buildFromInstalled("no-such", layout, session)
    }.exceptionOrNull()
    check(missing is IllegalArgumentException) { "expected IllegalArgumentException, got $missing" }
    val msg = missing.message.orEmpty()
    check("version json missing" in msg) { msg }
    println("OK missing-json error: $msg")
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
