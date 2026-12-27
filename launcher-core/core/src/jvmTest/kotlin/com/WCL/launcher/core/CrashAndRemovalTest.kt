package com.WCL.launcher.core

import com.WCL.launcher.core.diagnostics.CrashAnalyzer
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import com.WCL.launcher.core.version.VersionRemoval
import okio.Path.Companion.toPath
import okio.FileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrashAndRemovalTest {
    @Test
    fun recognisesMissingDependencyAndHidesArguments() {
        val report = CrashAnalyzer.analyze(
            "argument: --accessToken secret\nMod resolution failed\nIncompatible mods found!\n - Mod 'JEI' requires any version of mezz_config",
        )
        assertTrue("前置" in report.advice)
        assertEquals("Incompatible mods found!", report.excerpt.first())
        assertFalse(report.excerpt.any { "secret" in it })
    }

    @Test
    fun unknownCrashKeepsErrorLines() {
        val report = CrashAnalyzer.analyze("[main/INFO] hi\n[main/ERROR] boom\n[main/INFO] bye")
        assertEquals(listOf("[main/ERROR] boom"), report.excerpt)
    }

    @Test
    fun parentVersionCannotBeRemovedWhileInUse() {
        val fs = FileSystem.SYSTEM
        val root = kotlin.io.path.createTempDirectory("wcl-removal").toFile()
        val layout = WclAndroidPathLayoutFactory().create(root.absolutePath)
        fun add(id: String, json: String) {
            fs.createDirectories(layout.versionDir(id).toPath())
            fs.write(layout.versionJson(id).toPath()) { writeUtf8(json) }
        }
        add("1.21.1", """{"id":"1.21.1"}""")
        add("pack", """{"id":"pack","inheritsFrom":"1.21.1"}""")
        fs.createDirectories("${layout.versionDir("pack")}/saves/world".toPath())
        val removal = VersionRemoval(fs)

        assertEquals(1, removal.worldCount("pack", layout))
        assertFailsWith<IllegalStateException> { removal.delete("1.21.1", layout) }
        removal.delete("pack", layout)
        removal.delete("1.21.1", layout)
        assertFalse(fs.exists(layout.versionDir("1.21.1").toPath()))
        root.deleteRecursively()
    }
}
