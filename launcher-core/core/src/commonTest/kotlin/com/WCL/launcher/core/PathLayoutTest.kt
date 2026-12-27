package com.WCL.launcher.core

import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PathLayoutTest {
    @Test
    fun create_layout_under_root() {
        val layout = DefaultPathLayoutFactory().create("/data/launcher")
        assertEquals("/data/launcher/game", layout.gameDir)
        assertEquals("/data/launcher/assets", layout.assets)
        assertEquals("/data/launcher/libraries", layout.libraries)
        assertEquals("/data/launcher/instances", layout.instances)
        assertEquals("/data/launcher/versions", layout.versions)
        assertEquals("/data/launcher/log", layout.logDir)
        assertTrue(layout.instanceDir("a").endsWith("/instances/a"))
    }

    @Test
    fun wclAndroid_usesDotMinecraft_andRootLog() {
        val layout = WclAndroidPathLayoutFactory().create("/storage/emulated/0/WCL")
        assertEquals("/storage/emulated/0/WCL", layout.root)
        assertEquals("/storage/emulated/0/WCL/.minecraft", layout.gameDir)
        assertEquals("/storage/emulated/0/WCL/.minecraft/assets", layout.assets)
        assertEquals("/storage/emulated/0/WCL/.minecraft/libraries", layout.libraries)
        assertEquals("/storage/emulated/0/WCL/.minecraft/versions", layout.versions)
        assertEquals("/storage/emulated/0/WCL/.minecraft/instances", layout.instances)
        assertEquals("/storage/emulated/0/WCL/log", layout.logDir)
        assertEquals(
            "/storage/emulated/0/WCL/.minecraft/versions/1.21.1/1.21.1.json",
            layout.versionJson("1.21.1"),
        )
        assertEquals(
            "/storage/emulated/0/WCL/.minecraft/versions/1.21.1/natives",
            layout.nativesDir("1.21.1"),
        )
    }
}
