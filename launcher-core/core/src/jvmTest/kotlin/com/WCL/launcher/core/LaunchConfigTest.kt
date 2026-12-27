package com.WCL.launcher.core

import com.WCL.launcher.core.launch.JoinServer
import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.launch.LaunchConfigExtras
import com.WCL.launcher.core.launch.LaunchConfigFactory
import com.WCL.launcher.core.launch.LaunchKind
import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.session.AccountType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LaunchConfigTest {

    private val session = AccountSession(
        id = "offline-alex",
        username = "Alex",
        uuid = "11111111-2222-3333-4444-555555555555",
        accessToken = "secret-token-do-not-log",
        type = AccountType.OFFLINE,
    )

    @Test
    fun buildFromInstalled_fillsSpecAndExtras() {
        val root = File.createTempFile("wcl-launch-config", "").apply {
            delete()
            mkdirs()
            deleteOnExit()
        }
        val layout = DefaultPathLayoutFactory().create(root.absolutePath)
        val versionId = "1.21.1"
        writeMinimalVersionJson(File(layout.versionJson(versionId)))
        File(layout.clientJar(versionId)).writeText("fake-jar")

        val extras = LaunchConfigExtras(
            javaPath = "/opt/jdk/bin/java",
            rendererId = "gl4es",
            logDir = "${layout.root}/custom-log",
            scaleFactor = 2.0f,
            controller = "builtin",
            extraJvmArgs = listOf("-Xmx1G"),
            extraGameArgs = JoinServer.args("play.example.com", 25565),
            kind = LaunchKind.MINECRAFT,
        )
        val config = LaunchConfigFactory().buildFromInstalled(versionId, layout, session, extras)

        assertEquals(versionId, config.versionId)
        assertEquals("Alex", config.username)
        assertEquals(session.uuid, config.uuid)
        assertEquals(layout.nativesDir(versionId), config.nativesDir)
        assertEquals(layout.assets, config.assetsDir)
        assertEquals("/opt/jdk/bin/java", config.javaPath)
        assertEquals("gl4es", config.rendererId)
        assertEquals("${layout.root}/custom-log", config.logDir)
        assertEquals(2.0f, config.scaleFactor)
        assertEquals("builtin", config.controller)
        assertEquals(LaunchKind.MINECRAFT, config.kind)
        assertEquals("net.minecraft.client.main.Main", config.spec.mainClass)
        assertEquals(layout.gameDir, config.spec.workingDir)

        val game = config.spec.gameArgs
        assertTrue("--version" in game && versionId in game, "gameArgs should contain version")
        assertTrue("--gameDir" in game && layout.gameDir in game, "gameArgs should contain gameDir")
        assertTrue("--username" in game && "Alex" in game, "gameArgs should contain username")
        assertEquals(listOf("--server", "play.example.com", "--port", "25565"), game.takeLast(4))

        assertTrue(
            config.spec.classpath.any { it == layout.clientJar(versionId) },
            "classpath should contain client jar: ${config.spec.classpath}",
        )
        assertTrue(
            config.spec.jvmArgs.any { it.contains(layout.nativesDir(versionId)) },
            "jvmArgs should mention natives dir: ${config.spec.jvmArgs}",
        )
        assertTrue("-Xmx1G" in config.spec.jvmArgs)
    }

    @Test
    fun buildFromInstalled_missingVersionJson_failsClearly() {
        val root = File.createTempFile("wcl-launch-missing", "").apply {
            delete()
            mkdirs()
            deleteOnExit()
        }
        val layout = DefaultPathLayoutFactory().create(root.absolutePath)
        val error = assertFailsWith<IllegalArgumentException> {
            LaunchConfigFactory().buildFromInstalled("no-such", layout, session)
        }
        val msg = error.message.orEmpty()
        assertTrue("version json missing" in msg, msg)
        assertTrue("no-such" in msg || layout.versionJson("no-such") in msg, msg)
    }

    @Test
    fun toString_redactsAccessToken() {
        val root = File.createTempFile("wcl-launch-redact", "").apply {
            delete()
            mkdirs()
            deleteOnExit()
        }
        val layout = DefaultPathLayoutFactory().create(root.absolutePath)
        writeMinimalVersionJson(File(layout.versionJson("1.21.1")))
        val config = LaunchConfigFactory().buildFromInstalled("1.21.1", layout, session)
        val text = config.toString()
        assertFalse("secret-token-do-not-log" in text, "toString leaked token: $text")
        assertFalse(session.accessToken in text)
        assertContains(text, "<redacted>")
        assertEquals(
            listOf("--accessToken", "<redacted>"),
            LaunchConfig.redactArgs(listOf("--accessToken", session.accessToken)).takeLast(2),
        )
    }

    @Test
    fun defaultLogDir_comesFromLayout_whenExtrasOmitIt() {
        val root = File.createTempFile("wcl-launch-logdir", "").apply {
            delete()
            mkdirs()
            deleteOnExit()
        }
        val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)
        writeMinimalVersionJson(File(layout.versionJson("1.21.1")))
        val config = LaunchConfigFactory().buildFromInstalled(
            "1.21.1",
            layout,
            session,
            LaunchConfigExtras(kind = LaunchKind.JAR_EXECUTOR),
        )
        assertEquals(layout.logDir, config.logDir)
        assertTrue(config.logDir.endsWith("/log"))
        assertFalse(config.logDir.contains("/.minecraft/log"), config.logDir)
        assertEquals(LaunchKind.JAR_EXECUTOR, config.kind)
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
}
