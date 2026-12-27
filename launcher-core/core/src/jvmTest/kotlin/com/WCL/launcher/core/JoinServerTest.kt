package com.WCL.launcher.core

import com.WCL.launcher.core.launch.DefaultLaunchSpecFactory
import com.WCL.launcher.core.launch.JoinServer
import com.WCL.launcher.core.launch.JsonLaunchSpecFactory
import com.WCL.launcher.core.launch.LaunchRequest
import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import com.WCL.launcher.core.session.OfflineSessionStore
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JoinServerTest {

    @Test
    fun args_defaultPort() {
        assertEquals(
            listOf("--server", "play.example.com", "--port", "25565"),
            JoinServer.args("play.example.com"),
        )
        assertEquals(
            listOf("--server", "play.example.com", "--port", "25565"),
            JoinServer.serverGameArgs("play.example.com"),
        )
    }

    @Test
    fun args_customPort() {
        assertEquals(
            listOf("--server", "10.0.0.2", "--port", "25566"),
            JoinServer.args("10.0.0.2", 25566),
        )
    }

    @Test
    fun args_blankHost_empty() {
        assertEquals(emptyList(), JoinServer.args(null))
        assertEquals(emptyList(), JoinServer.args(""))
        assertEquals(emptyList(), JoinServer.args("   "))
        assertEquals(emptyList(), JoinServer.serverGameArgs("\t"))
    }

    @Test
    fun defaultLaunchSpec_appendsJoinServerAtEnd() {
        val extra = JoinServer.args("mc.local", 25565)
        val spec = DefaultLaunchSpecFactory().build(
            LaunchRequest(
                versionId = "1.21.1",
                gameDir = "/tmp/g",
                assetsDir = "/tmp/a",
                libraries = listOf("/tmp/lib.jar"),
                extraGameArgs = extra,
            ),
        )
        val tail = spec.gameArgs.takeLast(4)
        assertEquals(listOf("--server", "mc.local", "--port", "25565"), tail)
    }

    @Test
    fun buildFromInstalled_appendsJoinServerAtEnd() {
        val sandbox = File("/workspace/mc-projects/qa/install-sandbox")
        val json = File(sandbox, "versions/1.21.1/1.21.1.json")
        assertTrue(json.isFile, "need install-sandbox 1.21.1.json")

        val layout = DefaultPathLayoutFactory().create(sandbox.absolutePath)
        val account = OfflineSessionStore(seedDemo = false).createOffline("Alex")
        val spec = JsonLaunchSpecFactory(osName = "linux").buildFromInstalled(
            versionId = "1.21.1",
            layout = layout,
            session = account,
            extraGameArgs = JoinServer.args("play.example.com", 25565),
        )
        val tail = spec.gameArgs.takeLast(4)
        assertEquals(listOf("--server", "play.example.com", "--port", "25565"), tail)
        assertFalse(spec.gameArgs.dropLast(4).contains("--server"))
        assertTrue(spec.mainClass.isNotBlank())
    }
}
