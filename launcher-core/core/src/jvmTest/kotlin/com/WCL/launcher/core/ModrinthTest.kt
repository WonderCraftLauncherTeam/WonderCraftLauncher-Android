package com.WCL.launcher.core

import com.WCL.launcher.core.mods.Modrinth
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ModrinthTest {
    private fun version(project: String, type: String, file: String, deps: String = "") =
        """{"project_id":"$project","version_type":"$type","version_number":"1",
           "files":[{"filename":"$file","url":"https://x/$file","primary":true,"hashes":{"sha1":"a"}}],
           "dependencies":[$deps]}"""

    private val api = Modrinth { url ->
        when {
            "/project/sodium/" in url -> "[" + version("sodium", "beta", "s-beta.jar") + "," +
                version(
                    "sodium", "release", "s.jar",
                    """{"project_id":"api","dependency_type":"required"},
                       {"project_id":null,"version_id":"v9","dependency_type":"required"},
                       {"project_id":"extra","dependency_type":"optional"}""",
                ) + "]"
            "/project/api/" in url -> "[" + version("api", "release", "api.jar") + "]"
            "/version/v9" in url -> """{"project_id":"lib"}"""
            "/project/lib/" in url -> "[" + version("lib", "beta", "lib.jar") + "]"
            else -> "[]"
        }
    }

    private suspend fun root() = api.versions("sodium").first { it.type == "release" }

    @Test
    fun plan_prefersReleaseAndFollowsRequiredDependencies() = runBlocking {
        assertEquals(listOf("s.jar", "api.jar", "lib.jar"), api.plan(root(), "1.21.1").map { it.fileName })
    }

    @Test
    fun plan_skipsInstalledDependencies() = runBlocking {
        assertEquals(listOf("s.jar", "lib.jar"), api.plan(root(), "1.21.1", setOf("api")).map { it.fileName })
    }

    @Test
    fun plan_failsWhenDependencyHasNoCompatibleVersion() {
        val file = Modrinth.parseVersions(
            "[" + version("x", "release", "x.jar", """{"project_id":"none","dependency_type":"required"}""") + "]",
        ).single()
        assertFailsWith<IllegalStateException> { runBlocking { api.plan(file, "1.21.1") } }
    }

    @Test
    fun parseVersions_rejectsPathInFileName() {
        assertFailsWith<IllegalArgumentException> {
            Modrinth.parseVersions("[" + version("p", "release", "../evil.jar") + "]")
        }
    }
}
