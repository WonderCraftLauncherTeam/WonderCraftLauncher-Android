package com.WCL.launcher.core

import com.WCL.launcher.core.loader.FabricUpgrade
import com.WCL.launcher.core.version.VersionJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FabricUpgradeTest {
    private fun profile(loader: String, asm: String, extraLib: String? = null, jvmExtra: String? = null) = """
        {"id":"fabric-loader-$loader-1.21.1","inheritsFrom":"1.21.1","mainClass":"net.fabricmc.loader.impl.launch.knot.KnotClient",
         "arguments":{"game":[],"jvm":["-DFabricMcEmu= net.minecraft.client.main.Main "${jvmExtra?.let { ",\"$it\"" } ?: ""}]},
         "libraries":[
          {"name":"org.ow2.asm:asm:$asm","url":"https://maven.fabricmc.net/"},
          ${extraLib?.let { """{"name":"$it","url":"https://maven.fabricmc.net/"},""" } ?: ""}
          {"name":"net.fabricmc:intermediary:1.21.1","url":"https://maven.fabricmc.net/"},
          {"name":"net.fabricmc:fabric-loader:$loader","url":"https://maven.fabricmc.net/"}]}
    """.trimIndent()

    /** WCL 安装产物的典型形态：Fabric 配置已重命名并添加 clientVersion，且混入用户自有的库与参数。 */
    private val current = """
        {"id":"我的Fabric","clientVersion":"1.21.1","inheritsFrom":"1.21.1","mainClass":"net.fabricmc.loader.impl.launch.knot.KnotClient",
         "arguments":{"game":["--demo"],"jvm":["-Xss1M","-DFabricMcEmu= net.minecraft.client.main.Main ","-Dold.only=1"]},
         "libraries":[
          {"name":"org.ow2.asm:asm:9.6","url":"https://maven.fabricmc.net/"},
          {"name":"net.fabricmc:tiny-remapper:0.8.2","url":"https://maven.fabricmc.net/"},
          {"name":"com.example:mine:1.0"},
          {"name":"net.fabricmc:intermediary:1.21.1","url":"https://maven.fabricmc.net/"},
          {"name":"net.fabricmc:fabric-loader:0.15.0","url":"https://maven.fabricmc.net/"}]}
    """.trimIndent()

    private val oldProfile = """
        {"id":"x","inheritsFrom":"1.21.1","mainClass":"net.fabricmc.loader.impl.launch.knot.KnotClient",
         "arguments":{"game":[],"jvm":["-DFabricMcEmu= net.minecraft.client.main.Main ","-Dold.only=1"]},
         "libraries":[{"name":"org.ow2.asm:asm:9.6"},{"name":"net.fabricmc:tiny-remapper:0.8.2"},
          {"name":"net.fabricmc:intermediary:1.21.1"},{"name":"net.fabricmc:fabric-loader:0.15.0"}]}
    """.trimIndent()

    @Test
    fun detectReadsLoaderAndGameVersion() {
        val d = assertNotNull(FabricUpgrade.detect(current))
        assertEquals("0.15.0", d.loaderVersion)
        assertEquals("1.21.1", d.gameVersion)
        assertNull(FabricUpgrade.detect("""{"id":"1.21.1","libraries":[{"name":"org.lwjgl:lwjgl:3.3.3"}]}"""))
        assertNull(FabricUpgrade.detect("不是 json"))
    }

    @Test
    fun detectFallsBackToIntermediaryForGameVersion() {
        val text = """{"id":"x","libraries":[{"name":"net.fabricmc:intermediary:1.20.4"},{"name":"net.fabricmc:fabric-loader:0.16.0"}]}"""
        assertEquals("1.20.4", FabricUpgrade.detect(text)?.gameVersion)
    }

    @Test
    fun mergeReplacesOnlyLoaderParts() {
        val merged = FabricUpgrade.merge(current, oldProfile, profile("0.16.9", "9.7", extraLib = "net.fabricmc:sponge-mixin:0.15.3"))
        val p = VersionJson.parse(merged)
        assertEquals("我的Fabric", p.id)
        assertEquals("1.21.1", p.clientVersion)
        assertEquals("1.21.1", p.inheritsFrom)
        val libs = p.libraries.map { it.name }
        assertTrue("net.fabricmc:fabric-loader:0.16.9" in libs)
        assertTrue("org.ow2.asm:asm:9.7" in libs)
        assertTrue("net.fabricmc:sponge-mixin:0.15.3" in libs)
        assertTrue("com.example:mine:1.0" in libs, "应保留用户自有的库")
        assertFalse(libs.any { it.startsWith("net.fabricmc:tiny-remapper") }, "应移除旧加载器独有的库")
        assertEquals(1, libs.count { it.startsWith("net.fabricmc:fabric-loader") })
        val jvm = p.jvmArgumentElements!!.map { it.toString().trim('"') }
        assertTrue("-Xss1M" in jvm)
        assertFalse("-Dold.only=1" in jvm)
        assertEquals(1, jvm.count { it.startsWith("-DFabricMcEmu=") })
        assertEquals(listOf("--demo"), p.gameArgumentElements!!.map { it.toString().trim('"') })
        assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient", p.mainClass)
        assertEquals("0.16.9", FabricUpgrade.detect(merged)?.loaderVersion)
    }

    @Test
    fun mergeWithoutOldProfileUsesPrefixCleanup() {
        val merged = FabricUpgrade.merge(current, null, profile("0.16.9", "9.7"))
        val libs = VersionJson.parse(merged).libraries.map { it.name }
        assertFalse(libs.any { it.startsWith("net.fabricmc:tiny-remapper") })
        assertTrue("com.example:mine:1.0" in libs)
        assertTrue("net.fabricmc:fabric-loader:0.16.9" in libs)
    }

    @Test
    fun mergeKeepsCustomMainClass() {
        val custom = current.replace("net.fabricmc.loader.impl.launch.knot.KnotClient", "com.example.Main")
        val merged = FabricUpgrade.merge(custom, oldProfile, profile("0.16.9", "9.7"))
        assertEquals("com.example.Main", VersionJson.parse(merged).mainClass)
    }

    @Test
    fun mergeIsIdempotentForSameProfile() {
        val once = FabricUpgrade.merge(current, oldProfile, profile("0.16.9", "9.7"))
        val twice = FabricUpgrade.merge(once, profile("0.16.9", "9.7"), profile("0.16.9", "9.7"))
        assertEquals(VersionJson.parse(once).libraries.map { it.name }.sorted(), VersionJson.parse(twice).libraries.map { it.name }.sorted())
    }
}
