package com.WCLTeam.WonderCraftLauncher.game

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files

/**
 * 内置 JRE 的版本选择、解压与可执行路径，不依赖 Android SDK，便于夹具验证。
 */
object WclJreSupport {
    val BUNDLED_JRE_IDS = listOf("jre8", "jre17", "jre21", "jre25")

    fun javaExecutable(javaHome: File): File {
        val direct = File(javaHome, "bin/java")
        if (direct.isFile) return direct
        val jre = File(javaHome, "jre/bin/java")
        return if (jre.isFile) jre else direct
    }

    fun javaHomeOfExecutable(javaPath: String): File {
        val file = File(javaPath)
        if (file.isFile) {
            val bin = file.parentFile
            val home = bin?.parentFile
            if (home != null && (File(home, "release").isFile || File(home, "lib").isDirectory || File(home, "jre").isDirectory)) {
                return home
            }
            if (bin != null && bin.name == "bin") {
                val maybeJre = bin.parentFile
                val outer = maybeJre?.parentFile
                if (maybeJre?.name == "jre" && outer != null) return outer
                if (maybeJre != null) return maybeJre
            }
        }
        return file
    }


    data class McVersion(val major: Int, val minor: Int, val patch: Int)

    fun archAssetSuffix(archName: String): String {
        return when (archName) {
            "arm64-v8a", "aarch64", "arm64" -> "arm64"
            "armeabi-v7a", "armeabi", "arm" -> "arm"
            "x86_64", "amd64" -> "x86_64"
            "x86", "i386", "i686" -> "x86"
            else -> archName
        }
    }

    fun binArchiveName(archName: String): String = "bin-${archAssetSuffix(archName)}.tar.xz"

    /**
     * 该游戏版本是否在启动时创建 AWT 窗口（Frame）。
     * 远古版（Alpha、Beta、Classic 及 Indev/Infdev）与 1.0–1.5.2 的主类会创建 Frame，
     * 需要 AWT 的软件实现才能启动；1.6 起的版本不使用 AWT 窗口。
     */
    fun usesAwtWindow(gameVersion: String): Boolean {
        val id = gameVersion.trim().lowercase()
        if (Regex("""^(rd|inf|in)-\d+""").containsMatchIn(id)) return true
        if (Regex("""^[abc]\d+\.\d""").containsMatchIn(id)) return true
        val v = parseMcVersion(id) ?: return false
        return v.major == 1 && v.minor <= 5 && Regex("""^1\.\d+(\.\d+)?$""").matches(id)
    }

    fun parseMcVersion(versionId: String): McVersion? {
        val raw = versionId.trim()
        if (raw.isEmpty()) return null
        // 26w / 25w 等快照的周编号
        val weekly = Regex("""^(\d{2})w\d{2}[a-z]?$""").matchEntire(raw)
        if (weekly != null) {
            val year = weekly.groupValues[1].toInt()
            return McVersion(if (year >= 24) 1 else 1, if (year >= 24) 21 else 20, 0)
        }
        val dotted = Regex("""^(\d+)\.(\d+)(?:\.(\d+))?""").find(raw) ?: return null
        return McVersion(
            dotted.groupValues[1].toInt(),
            dotted.groupValues[2].toInt(),
            dotted.groupValues[3].ifEmpty { "0" }.toInt(),
        )
    }

    /**
     * 根据已安装版本与用户 Java 偏好选择内置 JRE 编号。
     * 偏好为 jre8/17/21/25 时遵循用户设置；否则按版本大致对应：
     * 26+ → jre25；1.20.5+ / 1.21+ → jre21；1.18+ → jre17；更早 → jre8。
     */
    fun chooseBundledJreId(versionId: String, javaPref: String?): String {
        val pref = javaPref?.trim().orEmpty()
        if (pref in BUNDLED_JRE_IDS) return pref
        // 模组加载器的版本名形如 fabric-loader-0.16.9-1.21.1，取末尾的游戏版本
        val v = parseMcVersion(versionId)?.takeIf { it.major == 1 || it.major >= 26 }
            ?: Regex("""(?<![\d.])1\.\d+(\.\d+)?(?![\d.])""").findAll(versionId).lastOrNull()
                ?.let { parseMcVersion(it.value) }
            ?: return "jre17"
        return when {
            v.major >= 26 -> "jre25"
            v.major == 1 && v.minor >= 21 -> "jre21"
            v.major == 1 && v.minor == 20 && v.patch >= 5 -> "jre21"
            v.major == 1 && v.minor >= 18 -> "jre17"
            v.major == 1 -> "jre8"
            else -> "jre21"
        }
    }

    fun needsInstall(targetDir: File, assetVersion: String): Boolean {
        val versionFile = File(targetDir, "version")
        if (!versionFile.isFile) return true
        val installed = versionFile.readText().trim()
        if (installed.isEmpty() || installed != assetVersion.trim()) return true
        val exe = javaExecutable(targetDir)
        return !exe.isFile
    }

    fun markVersion(targetDir: File, assetVersion: String) {
        targetDir.mkdirs()
        File(targetDir, "version").writeText(assetVersion.trim())
    }

    /**
     * 解压 tar.xz 到目标目录，并尽量恢复可执行权限位（尤其是 bin/java）。
     */
    fun uncompressTarXZ(input: InputStream, dest: File) {
        dest.mkdirs()
        TarArchiveInputStream(XZCompressorInputStream(input)).use { tarIn ->
            var entry: TarArchiveEntry? = tarIn.nextTarEntry
            while (entry != null) {
                val current = entry
                val destPath = File(dest, current.name)
                when {
                    current.isSymbolicLink -> {
                        destPath.parentFile?.mkdirs()
                        try {
                            if (destPath.exists()) destPath.delete()
                            Files.createSymbolicLink(destPath.toPath(), File(current.linkName).toPath())
                        } catch (t: Throwable) {
                            // 部分设备不支持 symlink，予以忽略，后续以实体文件为准
                        }
                    }
                    current.isDirectory -> {
                        destPath.mkdirs()
                        destPath.setExecutable(true, false)
                    }
                    else -> {
                        destPath.parentFile?.mkdirs()
                        FileOutputStream(destPath).use { os ->
                            tarIn.copyTo(os)
                        }
                        val mode = current.mode
                        val exec = current.name.contains("/bin/") ||
                            current.name.endsWith("/java") ||
                            current.name.endsWith(".so") ||
                            (mode and 0b001_001_001) != 0
                        if (exec) {
                            destPath.setExecutable(true, false)
                        }
                    }
                }
                entry = tarIn.nextTarEntry
            }
        }
        // 此处不检查 bin/java：JRE 分为 universal 与按架构划分的两个包分别解压，单个包不一定包含该文件
    }
}
