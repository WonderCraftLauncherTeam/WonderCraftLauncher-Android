/**
 * 本地离线账户收敛验证（不依赖真机，不生成 APK）。
 *
 * 覆盖范围：
 * 1) 创建或选中后可列出；重新读取一份「新门面」后，选中名与 uuid 保持一致
 * 2) 使用该会话组包，LaunchConfig.username/uuid 正确，accessToken 在 toString 中已脱敏
 * 3) 用户名为空时失败，且不以成功提示呈现
 * 4) 仅存在于 fcl_fordebug_offline 的旧用户名可迁移至 wcl_shell_offline
 * 5) 提示不含 FCL
 */
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclOfflineAccountLogic
import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.launch.LaunchConfigExtras
import com.WCL.launcher.core.launch.LaunchConfigFactory
import com.WCL.launcher.core.launch.LaunchKind
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.session.OfflineUuid
import java.io.File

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

    runCase("create-select-survives-new-store") { caseCreateSelectSurvives() }
    runCase("pack-session-redacts-token") { casePackAndRedact() }
    runCase("empty-username-fails") { caseEmptyUsernameFails() }
    runCase("legacy-prefs-migrates") { caseLegacyMigrates() }
    runCase("copy-has-no-fcl") { caseCopyHasNoFcl() }

    if (failed > 0) {
        error("$failed case(s) failed")
    }
    println("ALL CASES OK")
}

private fun caseCreateSelectSurvives() {
    val created = WclOfflineAccountLogic.addAndSelect(WclOfflineAccountLogic.State(), "Steve")
    check(created.selected == "Steve") { "selected=${created.selected}" }
    check("Steve" in created.accounts) { "accounts=${created.accounts}" }
    val session = WclOfflineAccountLogic.sessionFor(created.selected!!)
    val expectedUuid = OfflineUuid.fromUsername("Steve")
    check(session.uuid == expectedUuid) { "uuid=${session.uuid} expected=$expectedUuid" }
    check(session.id == "offline-$expectedUuid")
    check(session.accessToken == "0")
    check(session.username == "Steve")

    val snapshot = WclOfflineAccountLogic.State(
        accounts = created.accounts.toList(),
        selected = created.selected,
    )
    check(snapshot.selected == "Steve")
    check(snapshot.accounts == listOf("Steve"))
    val again = WclOfflineAccountLogic.sessionFor(snapshot.selected!!)
    check(again.uuid == expectedUuid)
    check(again.id == session.id)
}

private fun casePackAndRedact() {
    val username = "Steve"
    val state = WclOfflineAccountLogic.addAndSelect(WclOfflineAccountLogic.State(), username)
    val session = WclOfflineAccountLogic.sessionFor(state.selected!!)
    val expectedUuid = OfflineUuid.fromUsername(username)

    val root = File.createTempFile("wcl-block5-verify", "").apply {
        delete()
        mkdirs()
        deleteOnExit()
    }
    val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)
    val versionId = "1.21.1"
    writeMinimalVersionJson(File(layout.versionJson(versionId)))
    File(layout.clientJar(versionId)).writeText("fake-jar")

    val extras = LaunchConfigExtras(
        javaPath = "/opt/jdk/bin/java",
        rendererId = "gl4es",
        logDir = null,
        scaleFactor = 1.0f,
        controller = "builtin",
        extraJvmArgs = emptyList(),
        extraGameArgs = emptyList(),
        kind = LaunchKind.MINECRAFT,
    )
    val config = LaunchConfigFactory().buildFromInstalled(versionId, layout, session, extras)
    check(config.username == username) { "username=${config.username}" }
    check(config.uuid == expectedUuid) { "uuid=${config.uuid}" }
    val logged = config.toString()
    check("<redacted>" in logged) { "toString missing redaction: $logged" }
    val redactedGame = LaunchConfig.redactArgs(config.spec.gameArgs)
    check(session.accessToken !in redactedGame) { "token still in redacted gameArgs: $redactedGame" }
    val tokenIndex = config.spec.gameArgs.indexOfFirst { it.equals("--accessToken", ignoreCase = true) }
    check(tokenIndex >= 0) { "gameArgs missing --accessToken: ${config.spec.gameArgs}" }
    val rawToken = config.spec.gameArgs[tokenIndex + 1]
    check(rawToken == session.accessToken)
    val redactedIdx = redactedGame.indexOfFirst { it.equals("--accessToken", ignoreCase = true) }
    check(redactedIdx >= 0 && redactedGame[redactedIdx + 1] == "<redacted>") {
        "expected <redacted> after --accessToken, got $redactedGame"
    }
    check(Regex("--accessToken,\\s*" + Regex.escape(rawToken)).containsMatchIn(logged).not()) {
        "accessToken leaked in toString: $logged"
    }
}

private fun caseEmptyUsernameFails() {
    val empty = WclOfflineAccountLogic.addAccountText("", WclOfflineAccountLogic.State())
    check(empty.first == WclOfflineAccountLogic.State()) { "state changed on empty: ${empty.first}" }
    check(empty.second == WclOfflineAccountLogic.Messages.EMPTY_USERNAME)
    check(!empty.second.startsWith("✅"))
    check(WclOfflineAccountLogic.Messages.ADDED !in empty.second)
    check("成功" !in empty.second)
    val blank = WclOfflineAccountLogic.addAccountText("   ", WclOfflineAccountLogic.State())
    check(blank.second == WclOfflineAccountLogic.Messages.EMPTY_USERNAME)
    val thrown = runCatching { WclOfflineAccountLogic.addAndSelect(WclOfflineAccountLogic.State(), "") }
        .exceptionOrNull()
    check(thrown is IllegalArgumentException) { "expected IllegalArgumentException, got $thrown" }
    check("username empty" in thrown.message.orEmpty())
}

private fun caseLegacyMigrates() {
    val emptyStore = WclOfflineAccountLogic.State()
    val migrated = WclOfflineAccountLogic.migrateLegacy(emptyStore, "LegacyPlayer")
    check(migrated.selected == "LegacyPlayer") { "selected=${migrated.selected}" }
    check("LegacyPlayer" in migrated.accounts)
    val uuid = OfflineUuid.fromUsername("LegacyPlayer")
    check(WclOfflineAccountLogic.sessionFor(migrated.selected!!).uuid == uuid)

    val already = WclOfflineAccountLogic.State(accounts = listOf("Steve"), selected = "Steve")
    val kept = WclOfflineAccountLogic.migrateLegacy(already, "LegacyPlayer")
    check(kept.selected == "Steve") { "must not override existing selected" }
    check("LegacyPlayer" !in kept.accounts)

    val noLegacy = WclOfflineAccountLogic.migrateLegacy(emptyStore, "  ")
    check(noLegacy.selected == null)
    check(noLegacy.accounts.isEmpty())
}

private fun caseCopyHasNoFcl() {
    val (_, added) = WclOfflineAccountLogic.addAccountText("Steve", WclOfflineAccountLogic.State())
    val empty = WclOfflineAccountLogic.addAccountText("", WclOfflineAccountLogic.State()).second
    val listed = WclOfflineAccountLogic.sessionsText(
        WclOfflineAccountLogic.State(accounts = listOf("Steve"), selected = "Steve"),
    )
    val noSelected = WclOfflineAccountLogic.Messages.NO_SELECTED
    val dumped = listOf(
        added,
        empty,
        listed,
        noSelected,
        WclOfflineAccountLogic.Messages.EMPTY_USERNAME,
        WclOfflineAccountLogic.Messages.ADDED,
        WclOfflineAccountLogic.Messages.SAVED,
        WclOfflineAccountLogic.Messages.MISSING_CONTEXT,
        "没有离线账号，无法组包",
    ).joinToString("\n")
    check("FCL" !in dumped.uppercase()) { "user-visible copy leaked FCL:\n$dumped" }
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
