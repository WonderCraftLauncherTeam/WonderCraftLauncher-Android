package com.WCL.launcher.core

import com.WCL.launcher.core.version.FileVersionCatalog
import com.WCL.launcher.core.version.ManifestSource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 指向共享工作区 qa 夹具（绝对路径），不依赖网络。
 */
class FileVersionCatalogTest {
    private val fixtureRoot =
        "/workspace/mc-projects/qa/fixtures/manifest"

    @Test
    fun listVersions_contains_1_21_1() = runTest {
        val catalog = FileVersionCatalog.fromRoot(fixtureRoot)
        val versions = catalog.listVersions()
        assertTrue(versions.isNotEmpty(), "listVersions should be non-empty")
        assertTrue(versions.any { it.id == "1.21.1" }, "should contain 1.21.1")
    }

    @Test
    fun resolveManifest_file_ok_other_sources_throw() = runTest {
        val catalog = FileVersionCatalog.fromRoot(fixtureRoot)
        val listed = catalog.resolveManifest(ManifestSource.FILE)
        assertTrue(listed.any { it.id == "1.21.1" })
        assertFailsWith<IllegalArgumentException> {
            catalog.resolveManifest(ManifestSource.OFFICIAL)
        }
        assertFailsWith<IllegalArgumentException> {
            catalog.resolveManifest(ManifestSource.MIRROR)
        }
    }

    @Test
    fun fetchVersionJson_1_21_1_has_mainClass() = runTest {
        val catalog = FileVersionCatalog.fromRoot(fixtureRoot)
        val text = catalog.fetchVersionJson("1.21.1")
        assertNotNull(text)
        assertContains(text, "mainClass")
        assertContains(text, "\"id\": \"1.21.1\"")
    }

    @Test
    fun fromFixtureManifest_wires_catalog() = runTest {
        val core = LauncherCore.fromFixtureManifest(fixtureRoot)
        val versions = core.versions.listVersions()
        assertTrue(versions.any { it.id == "1.21.1" })
        val json = core.versions.fetchVersionJson("1.21.1")
        assertNotNull(json)
        assertContains(json, "mainClass")
    }
}
