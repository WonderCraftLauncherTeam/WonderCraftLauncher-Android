package com.WCL.launcher.core

import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.launch.LaunchConfigExtras
import com.WCL.launcher.core.launch.LaunchConfigFactory
import com.WCL.launcher.core.launch.LaunchKind
import com.WCL.launcher.core.launch.LaunchPlan
import com.WCL.launcher.core.launch.LaunchPlanner
import com.WCL.launcher.core.launch.LaunchSpec
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.session.AccountType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LaunchPlanTest {

    private val session = AccountSession(
        id = "offline-alex",
        username = "Alex",
        uuid = "11111111-2222-3333-4444-555555555555",
        accessToken = "secret-token-do-not-log",
        type = AccountType.OFFLINE,
    )

    @Test
    fun fromConfig_fillsPlanFields_andGameLogEndsWithWclGameLog() {
        val env = installedFixture()
        val java = File(env.root, "java-bin").apply { writeText("#!/bin/sh") }
        val extras = LaunchConfigExtras(
            javaPath = java.absolutePath,
            rendererId = "gl4es",
            kind = LaunchKind.MINECRAFT,
        )
        val config = LaunchConfigFactory().buildFromInstalled("1.21.1", env.layout, session, extras)
        val plan = LaunchPlanner.from(config)

        assertEquals(LaunchKind.MINECRAFT, plan.kind)
        assertEquals("1.21.1", plan.versionId)
        assertEquals(config.spec.workingDir, plan.workingDir)
        assertEquals(java.absolutePath, plan.javaPath)
        assertEquals("net.minecraft.client.main.Main", plan.mainClass)
        assertEquals(config.spec.jvmArgs, plan.jvmArgs)
        assertEquals(config.spec.gameArgs, plan.gameArgs)
        assertEquals(config.spec.classpath, plan.classpath)
        assertEquals(config.nativesDir, plan.nativesDir)
        assertEquals(config.assetsDir, plan.assetsDir)
        assertEquals(config.logDir, plan.logDir)
        assertEquals(env.layout.logDir, plan.logDir)
        assertTrue(plan.gameLogFile.endsWith("wcl-game.log"), plan.gameLogFile)
        assertEquals("${plan.logDir.trimEnd('/', '\\')}/wcl-game.log", plan.gameLogFile)
        assertEquals("gl4es", plan.rendererId)
        assertEquals("Alex", plan.username)
        assertEquals(session.uuid, plan.uuid)
        assertTrue("--accessToken" in plan.gameArgs)
        assertTrue(session.accessToken in plan.gameArgs)
    }

    @Test
    fun toString_redactsAccessToken_viaRedactArgs() {
        val env = installedFixture()
        val config = LaunchConfigFactory().buildFromInstalled("1.21.1", env.layout, session)
        val plan = LaunchPlanner.from(config)
        val text = plan.toString()
        assertFalse("secret-token-do-not-log" in text, "toString leaked token: $text")
        assertFalse(session.accessToken in text)
        assertContains(text, "<redacted>")
        assertContains(text, "gameArgs=${LaunchConfig.redactArgs(plan.gameArgs)}")
        assertContains(text, "jvmArgs=${LaunchConfig.redactArgs(plan.jvmArgs)}")
    }

    @Test
    fun precheck_succeedsWhenJavaAndRequiredPathsExist() {
        val env = installedFixture(createNatives = true)
        val java = File(env.root, "java-bin").apply { writeText("#!/bin/sh") }
        val config = LaunchConfigFactory().buildFromInstalled(
            "1.21.1",
            env.layout,
            session,
            LaunchConfigExtras(javaPath = java.absolutePath),
        )
        val plan = LaunchPlanner.from(config)
        LaunchPlanner().precheck(plan)
    }

    @Test
    fun precheck_missingJavaPath_throwsIllegalStateException() {
        val env = installedFixture(createNatives = true)
        val config = LaunchConfigFactory().buildFromInstalled("1.21.1", env.layout, session)
        val plan = LaunchPlanner.from(config)
        assertNull(plan.javaPath)
        val error = assertFailsWith<IllegalStateException> { LaunchPlanner().precheck(plan) }
        assertTrue("javaPath" in error.message.orEmpty(), error.message)
    }

    @Test
    fun precheck_javaFileMissing_throwsIllegalStateException() {
        val env = installedFixture(createNatives = true)
        val missingJava = File(env.root, "no-such-java").absolutePath
        val config = LaunchConfigFactory().buildFromInstalled(
            "1.21.1",
            env.layout,
            session,
            LaunchConfigExtras(javaPath = missingJava),
        )
        val error = assertFailsWith<IllegalStateException> {
            LaunchPlanner().precheck(LaunchPlanner.from(config))
        }
        val msg = error.message.orEmpty()
        assertTrue("javaPath" in msg, msg)
        assertTrue(missingJava in msg, msg)
    }

    @Test
    fun precheck_missingMainClass_throwsIllegalStateException() {
        val plan = planFromDirs(mainClass = "")
        val error = assertFailsWith<IllegalStateException> { LaunchPlanner().precheck(plan) }
        assertTrue("mainClass" in error.message.orEmpty(), error.message)
    }

    @Test
    fun precheck_missingClasspath_throwsIllegalStateException() {
        val plan = planFromDirs(classpath = emptyList())
        val error = assertFailsWith<IllegalStateException> { LaunchPlanner().precheck(plan) }
        assertTrue("classpath" in error.message.orEmpty(), error.message)
    }

    @Test
    fun precheck_missingWorkingDir_throwsIllegalStateException() {
        val plan = planFromDirs(workingDir = File(newTempRoot(), "missing-work").absolutePath)
        val error = assertFailsWith<IllegalStateException> { LaunchPlanner().precheck(plan) }
        assertTrue("workingDir" in error.message.orEmpty(), error.message)
    }

    @Test
    fun gameLogFile_alwaysEndsWithWclGameLog() {
        assertTrue(LaunchPlanner.gameLogFile("/tmp/log").endsWith("wcl-game.log"))
        assertEquals("/tmp/log/wcl-game.log", LaunchPlanner.gameLogFile("/tmp/log/"))
        assertTrue(LaunchPlanner.gameLogFile("").endsWith("wcl-game.log"))
    }

    @Test
    fun launcherCore_launchPlanner_fromFrozenConfig() {
        val env = installedFixture()
        val core = LauncherCore.stubs()
        val config = core.launchConfigFactory().buildFromInstalled("1.21.1", env.layout, session)
        val plan = core.launchPlanner().from(config)
        assertEquals("1.21.1", plan.versionId)
        assertTrue(plan.gameLogFile.endsWith("wcl-game.log"))
        core.close()
    }

    private data class Fixture(val root: File, val layout: com.WCL.launcher.core.path.PathLayout)

    private fun newTempRoot(): File = File.createTempFile("wcl-launch-plan", "").apply {
        delete()
        mkdirs()
        deleteOnExit()
    }

    private fun installedFixture(createNatives: Boolean = false): Fixture {
        val root = newTempRoot()
        val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)
        writeMinimalVersionJson(File(layout.versionJson("1.21.1")))
        File(layout.clientJar("1.21.1")).apply {
            parentFile.mkdirs()
            writeText("fake-jar")
        }
        File(layout.gameDir).mkdirs()
        File(layout.assets).mkdirs()
        if (createNatives) File(layout.nativesDir("1.21.1")).mkdirs()
        return Fixture(root, layout)
    }

    private fun planFromDirs(
        mainClass: String = "net.minecraft.client.main.Main",
        classpath: List<String> = listOf("client.jar"),
        workingDir: String? = null,
    ): LaunchPlan {
        val root = newTempRoot()
        val work = workingDir ?: File(root, "work").apply { mkdirs() }.absolutePath
        val natives = File(root, "natives").apply { mkdirs() }.absolutePath
        val java = File(root, "java-bin").apply { writeText("#!/bin/sh") }.absolutePath
        val logDir = File(root, "log").apply { mkdirs() }.absolutePath
        return LaunchPlan(
            kind = LaunchKind.MINECRAFT,
            versionId = "1.21.1",
            workingDir = work,
            javaPath = java,
            mainClass = mainClass,
            jvmArgs = emptyList(),
            gameArgs = listOf("--accessToken", "secret-token-do-not-log"),
            classpath = classpath,
            nativesDir = natives,
            assetsDir = File(root, "assets").apply { mkdirs() }.absolutePath,
            logDir = logDir,
            gameLogFile = LaunchPlanner.gameLogFile(logDir),
            rendererId = null,
            username = "Alex",
            uuid = session.uuid,
        )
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
