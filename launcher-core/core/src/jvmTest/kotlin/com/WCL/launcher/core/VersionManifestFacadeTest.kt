package com.WCL.launcher.core

import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.version.FileVersionCatalog
import com.WCL.launcher.core.version.ManifestSource
import com.WCL.launcher.core.version.VersionManifestFacade
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VersionManifestFacadeTest {
    private val fixtureRoot = "/workspace/mc-projects/qa/fixtures/manifest"

    @Test
    fun listVersions_contains_1_21_1() = runTest {
        val facade = VersionManifestFacade(FileVersionCatalog.fromRoot(fixtureRoot))
        val versions = facade.listVersions()
        assertTrue(versions.any { it.id == "1.21.1" }, "listVersions should contain 1.21.1")
        val viaSource = facade.listVersions(ManifestSource.FILE)
        assertTrue(viaSource.any { it.id == "1.21.1" })
    }

    @Test
    fun fetchVersionJson_containsMainClass() = runTest {
        val facade = VersionManifestFacade(FileVersionCatalog.fromRoot(fixtureRoot))
        val text = facade.fetchVersionJson("1.21.1")
        assertContains(text, "mainClass")
    }

    @Test
    fun requireById_missing_fails() = runTest {
        val facade = VersionManifestFacade(FileVersionCatalog.fromRoot(fixtureRoot))
        val err = assertFailsWith<IllegalArgumentException> {
            facade.requireById("no-such-version")
        }
        assertTrue("no-such-version" in err.message.orEmpty(), err.message)
    }

    @Test
    fun fetchVersionJson_missing_fails() = runTest {
        val facade = VersionManifestFacade(FileVersionCatalog.fromRoot(fixtureRoot))
        val err = assertFailsWith<IllegalArgumentException> {
            facade.fetchVersionJson("no-such-version")
        }
        assertEquals("version json missing: no-such-version", err.message)
    }

    @Test
    fun listVersions_missingFixtureDir_failsClearly() = runTest {
        val empty = File.createTempFile("wcl-manifest-empty", "").apply {
            delete()
            mkdirs()
            deleteOnExit()
        }
        val facade = VersionManifestFacade(FileVersionCatalog.fromRoot(empty.absolutePath))
        assertFailsWith<IllegalStateException> { facade.listVersions() }
        assertFailsWith<IllegalStateException> { facade.listVersions(ManifestSource.FILE) }
    }

    @Test
    fun launcherCore_wiresVersionManifestAndInstalledVersions() = runTest {
        val core = LauncherCore.fromFixtureManifest(fixtureRoot)
        val facade = core.versionManifest()
        assertTrue(facade.listVersions().any { it.id == "1.21.1" })
        assertEquals("1.21.1", facade.requireById("1.21.1").id)
        assertNull(facade.findById("nope"))
        assertContains(facade.fetchVersionJson("1.21.1"), "mainClass")
        val index = core.installedVersions()
        val emptyRoot = File.createTempFile("wcl-manifest-core-idx", "").apply {
            delete()
            mkdirs()
            deleteOnExit()
        }
        val layout = WclAndroidPathLayoutFactory().create(emptyRoot.absolutePath)
        assertTrue(index.listInstalled(layout).isEmpty())
    }
}
