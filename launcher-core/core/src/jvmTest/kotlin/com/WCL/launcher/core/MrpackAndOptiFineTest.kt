package com.WCL.launcher.core

import com.WCL.launcher.core.loader.OptiFineMeta
import com.WCL.launcher.core.modpack.Mrpack
import com.WCL.launcher.core.mods.ContentType
import com.WCL.launcher.core.mods.Modrinth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class MrpackAndOptiFineTest {
    private fun index(path: String, url: String) = """
        {"game":"minecraft","name":"P","dependencies":{"minecraft":"1.21.1","fabric-loader":"0.16.0"},
         "files":[{"path":"$path","hashes":{"sha1":"ab"},"downloads":["$url"]},
                  {"path":"mods/server.jar","env":{"client":"unsupported"},"downloads":[]}]}
    """

    @Test
    fun parsesClientFilesAndLoader() {
        val pack = Mrpack.parse(index("mods/a.jar", "https://cdn.modrinth.com/a.jar"))
        assertEquals("fabric" to "0.16.0", pack.loader to pack.loaderVersion)
        assertEquals(listOf("mods/a.jar"), pack.files.map { it.path })
    }

    @Test
    fun rejectsEscapingPathsAndUnknownHosts() {
        assertFalse(Mrpack.isSafePath("mods/../../x"))
        assertFalse(Mrpack.isSafePath("/sdcard/x"))
        assertFailsWith<IllegalArgumentException> { Mrpack.parse(index("../x.jar", "https://cdn.modrinth.com/a.jar")) }
        assertFailsWith<IllegalStateException> { Mrpack.parse(index("mods/a.jar", "https://evil.example/a.jar")) }
        assertFailsWith<IllegalStateException> { Mrpack.parse(index("mods/a.jar", "http://github.com/a.jar")) }
    }

    @Test
    fun sortsOptiFineReleasesFirst() {
        val list = OptiFineMeta.parse(
            """[{"mcversion":"1.21.1","type":"HD_U_J1","patch":"pre9"},
                {"mcversion":"1.21.1","type":"HD_U_J1","patch":"pre10"},
                {"mcversion":"1.21.1","type":"HD_U","patch":"J1"}]""",
        )
        assertEquals(listOf("HD_U_J1", "HD_U_J1_pre10", "HD_U_J1_pre9"), list.map { it.label })
    }

    @Test
    fun skipsFilesOfOtherTypes() {
        val json = """[{"project_id":"p","version_number":"1","files":[{"filename":"a.zip","url":"u","primary":true}]}]"""
        assertEquals(1, Modrinth.parseVersions(json, ContentType.ResourcePack).size)
        assertEquals(0, Modrinth.parseVersions(json, ContentType.Mod).size)
    }
}
