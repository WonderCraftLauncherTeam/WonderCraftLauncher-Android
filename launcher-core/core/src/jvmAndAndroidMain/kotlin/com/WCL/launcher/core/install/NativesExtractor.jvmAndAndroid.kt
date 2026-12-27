package com.WCL.launcher.core.install

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

actual object NativesExtractor {
    actual fun extractJar(jarPath: String, destDir: String): Int {
        val jar = File(jarPath)
        if (!jar.isFile) return 0
        val destRoot = File(destDir).canonicalFile
        if (!destRoot.exists()) {
            if (!destRoot.mkdirs()) {
                error("cannot create natives dir: $destDir")
            }
        }
        var count = 0
        ZipInputStream(BufferedInputStream(jar.inputStream())).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                try {
                    if (entry.isDirectory) continue
                    val name = entry.name.replace('\\', '/')
                    if (name.isBlank()) continue
                    if (isMetaInf(name)) continue

                    val outFile = resolveOutputFile(destRoot, name)
                    outFile.parentFile?.let { parent ->
                        if (!parent.exists()) parent.mkdirs()
                    }
                    FileOutputStream(outFile).use { fos ->
                        zis.copyTo(fos)
                    }
                    count++
                } finally {
                    zis.closeEntry()
                }
            }
        }
        return count
    }

    actual fun extractAll(jarPaths: List<String>, destDir: String): Int {
        var total = 0
        for (path in jarPaths) {
            total += extractJar(path, destDir)
        }
        return total
    }

    private fun isMetaInf(name: String): Boolean {
        val n = name.trimStart('/')
        return n.equals("META-INF", ignoreCase = true) ||
            n.startsWith("META-INF/", ignoreCase = true)
    }

    /**
     * 原生库平铺至 dest 根目录；其他文件保留相对路径。均校验不会越出 destRoot。
     */
    private fun resolveOutputFile(destRoot: File, entryName: String): File {
        val normalized = entryName.trimStart('/').trimEnd('/')
        require(normalized.isNotEmpty()) { "empty zip entry" }
        require(!normalized.split('/').any { it == ".." }) {
            "zip slip rejected: $entryName"
        }

        val lower = normalized.lowercase()
        val isNativeLib = lower.endsWith(".so") || lower.endsWith(".dll") || lower.endsWith(".dylib")
        val relative = if (isNativeLib) {
            val base = normalized.substringAfterLast('/')
            require(base.isNotEmpty() && base != "." && base != "..") {
                "zip slip rejected (bad basename): $entryName"
            }
            require('/' !in base && '\\' !in base) { "zip slip rejected: $entryName" }
            base
        } else {
            normalized
        }

        val out = File(destRoot, relative).canonicalFile
        val rootPath = destRoot.path
        val outPath = out.path
        require(outPath == rootPath || outPath.startsWith(rootPath + File.separator)) {
            "zip slip rejected: $entryName -> $outPath"
        }
        return out
    }
}
