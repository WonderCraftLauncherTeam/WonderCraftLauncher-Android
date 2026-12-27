package com.WCL.launcher.core

import com.WCL.launcher.core.install.NativesExtractor
import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.assertEquals

/**
 * 无网络：使用 sandbox 中已有的 natives-linux.jar 或自行构造的 zip，验证解压行为及 zip-slip 防护。
 */
class NativesExtractorTest {
    private val sandboxJar =
        "/workspace/mc-projects/qa/install-sandbox/libraries/org/lwjgl/lwjgl/3.3.3/lwjgl-3.3.3-natives-linux.jar"

    @Test
    fun extract_sandbox_linux_natives_jar_produces_so() {
        val jar = File(sandboxJar)
        if (!jar.isFile) {
            println("SKIP: sandbox natives jar missing at $sandboxJar")
            return
        }
        val dest = File("/tmp/launcher-core-natives-test-${System.nanoTime()}")
        try {
            val n = NativesExtractor.extractJar(jar.absolutePath, dest.absolutePath)
            assertTrue(n > 0, "expected extracted files > 0, got $n")
            val sos = dest.walkTopDown().filter { it.isFile && it.extension == "so" }.toList()
            assertTrue(sos.isNotEmpty(), "expected .so under ${dest.absolutePath}")
            // 展平：liblwjgl.so 应位于根目录
            assertTrue(File(dest, "liblwjgl.so").isFile, "liblwjgl.so should be flattened to natives root")
        } finally {
            dest.deleteRecursively()
        }
    }

    @Test
    fun extract_all_on_install_sandbox_version_natives_dir() {
        val jar = File(sandboxJar)
        if (!jar.isFile) {
            println("SKIP: sandbox natives jar missing")
            return
        }
        val layout = DefaultPathLayoutFactory().create("/workspace/mc-projects/qa/install-sandbox")
        val nativesDir = layout.nativesDir("1.21.1")
        val jars = File("/workspace/mc-projects/qa/install-sandbox/libraries")
            .walkTopDown()
            .filter { it.isFile && it.name.contains("natives-linux") && it.extension == "jar" }
            .map { it.absolutePath }
            .toList()
        assertTrue(jars.isNotEmpty(), "expected natives-linux jars in sandbox")
        val count = NativesExtractor.extractAll(jars, nativesDir)
        assertTrue(count > 0, "extracted count should be > 0")
        val dir = File(nativesDir)
        assertTrue(dir.isDirectory && dir.list()?.isNotEmpty() == true, "nativesDir should be non-empty")
        assertTrue(
            dir.walkTopDown().any { it.isFile && it.extension == "so" },
            "nativesDir should contain .so",
        )
        println("extracted=$count nativesDir=$nativesDir files=${dir.list()?.size}")
    }

    @Test
    fun zip_slip_is_rejected() {
        val tmp = File("/tmp/launcher-core-zipslip-${System.nanoTime()}")
        tmp.mkdirs()
        val evilZip = File(tmp, "evil.jar")
        ZipOutputStream(evilZip.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("../escape.so"))
            zos.write(byteArrayOf(1, 2, 3))
            zos.closeEntry()
        }
        val dest = File(tmp, "out")
        dest.mkdirs()
        assertFailsWith<IllegalArgumentException> {
            NativesExtractor.extractJar(evilZip.absolutePath, dest.absolutePath)
        }
        assertEquals(0, dest.list()?.size ?: 0, "dest should stay empty on zip slip")
        tmp.deleteRecursively()
    }
}
