package com.WCL.launcher.core

import com.WCL.launcher.core.render.RendererCompat
import com.WCL.launcher.core.render.RendererCompat.Era
import com.WCL.launcher.core.render.RendererDeviceCaps
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RendererCompatTest {
    private val full = RendererDeviceCaps(gles3 = true, vulkan = true)
    private val noVulkan = RendererDeviceCaps(gles3 = true, vulkan = false)
    private val oldGpu = RendererDeviceCaps(gles3 = false, vulkan = false)

    @Test
    fun era_classification() {
        assertEquals(Era.LEGACY, RendererCompat.eraOf("b1.7.3"))
        assertEquals(Era.LEGACY, RendererCompat.eraOf("a1.2.6"))
        assertEquals(Era.LEGACY, RendererCompat.eraOf("rd-132211"))
        assertEquals(Era.LEGACY, RendererCompat.eraOf("1.12.2"))
        assertEquals(Era.LEGACY, RendererCompat.eraOf("1.16.5"))
        assertEquals(Era.MODERN, RendererCompat.eraOf("1.17"))
        assertEquals(Era.MODERN, RendererCompat.eraOf("1.21.1"))
        assertEquals(Era.MODERN, RendererCompat.eraOf("26.4.1"))
        assertEquals(Era.MODERN, RendererCompat.eraOf("26.4.1-rc-1"))
        assertEquals(Era.MODERN, RendererCompat.eraOf("24w14a"))
        assertEquals(Era.LEGACY, RendererCompat.eraOf("20w30a"))
        assertEquals(Era.UNKNOWN, RendererCompat.eraOf("3D Shareware v1.34"))
        assertEquals(Era.UNKNOWN, RendererCompat.eraOf(""))
    }

    @Test
    fun gl4es_on_modern_version_is_rejected_with_recommendation() {
        val v = RendererCompat.check("gl4es", "1.21.1", full)
        assertFalse(v.ok)
        assertEquals("mobileglues", v.recommendedId)
        assertTrue(v.reason.contains("OpenGL 3.2"), v.reason)
    }

    @Test
    fun gl4es_on_modern_without_gles3_has_no_recommendation() {
        val v = RendererCompat.check("gl4es", "1.21.1", oldGpu)
        assertFalse(v.ok)
        assertNull(v.recommendedId)
    }

    @Test
    fun mobileglues_on_legacy_is_rejected_and_modern_is_fine() {
        val legacy = RendererCompat.check("mobileglues", "1.12.2", full)
        assertFalse(legacy.ok)
        assertEquals("gl4es", legacy.recommendedId)
        assertTrue(RendererCompat.check("mobileglues", "1.21.1", full).ok)
        assertTrue(RendererCompat.check("gl4es", "b1.7.3", full).ok)
    }

    @Test
    fun mobileglues_without_gles3_is_rejected() {
        val v = RendererCompat.check("mobileglues", "1.21.1", oldGpu)
        assertFalse(v.ok)
        assertTrue(v.reason.contains("OpenGL ES 3.0"), v.reason)
        assertNull(v.recommendedId)
    }

    @Test
    fun zink_requires_vulkan() {
        assertTrue(RendererCompat.check("zink", "1.21.1", full).ok)
        val v = RendererCompat.check("zink", "1.21.1", noVulkan)
        assertFalse(v.ok)
        assertEquals("mobileglues", v.recommendedId)
        assertEquals("gl4es", RendererCompat.check("zink", "1.12.2", noVulkan).recommendedId)
    }

    @Test
    fun plugin_range() {
        assertTrue(RendererCompat.check("plugin:x", "1.21.1", full, "1.17", "").ok)
        assertTrue(RendererCompat.check("plugin:x", "1.21.1", full).ok)
        val below = RendererCompat.check("plugin:x", "1.16.5", full, "1.17", "")
        assertFalse(below.ok)
        assertTrue(below.reason.contains("1.17 及以上"), below.reason)
        assertFalse(RendererCompat.check("plugin:x", "1.21.1", full, "1.17", "1.20.4").ok)
        // 无法解析的版本号不阻止启动
        assertTrue(RendererCompat.check("plugin:x", "b1.7.3", full, "1.17", "").ok)
    }

    @Test
    fun compare_versions() {
        assertEquals(0, RendererCompat.compareVersions("1.20", "1.20.0"))
        assertTrue(RendererCompat.compareVersions("1.21.1", "1.20.6")!! > 0)
        assertNull(RendererCompat.compareVersions("b1.7.3", "1.17"))
    }
}
