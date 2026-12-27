package com.WCLTeam.WonderCraftLauncher.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory
import java.io.File

/**
 * 安卓现网路径：外部根目录 /storage/emulated/0/WCL，
 * 游戏目录 <root>/.minecraft，日志 <root>/log。
 * 必须通过 [WclAndroidPathLayoutFactory] 创建 [PathLayout]，不得按旧参数手动构造。
 *
 * 列出与组包仅使用 [androidLayout]。旧落点 [filesDirLayout] 仅供迁移读取。
 */
object WclPaths {
    const val EXTERNAL_ROOT = "/storage/emulated/0/WCL"

    fun androidLayout(): PathLayout =
        WclAndroidPathLayoutFactory().create(EXTERNAL_ROOT)

    /** 历史 filesDir/launcher 安装落点，仅作为迁移源，不再视为可启动落点。 */
    fun filesDirLayoutRoot(context: Context): File =
        File(context.applicationContext.filesDir, "launcher")

    fun filesDirLayout(context: Context): PathLayout =
        DefaultPathLayoutFactory().create(filesDirLayoutRoot(context).absolutePath)

    /**
     * 外部目录 /storage/emulated/0/WCL 写入权限的粗略检查。
     * Android 11+ 看全部文件访问；更早看 WRITE_EXTERNAL_STORAGE。
     * 仅用于失败分类；写入探测成功时，不应仅凭此项阻止安装。
     */
    fun hasAndroidStorageAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun isInstalled(layout: PathLayout, versionId: String): Boolean {
        val id = versionId.trim()
        if (id.isEmpty()) return false
        return File(layout.versionJson(id)).isFile && File(layout.clientJar(id)).isFile
    }

    fun listInstalled(layout: PathLayout): List<String> {
        val dir = File(layout.versions)
        val found = mutableListOf<Pair<String, Long>>()
        dir.listFiles()?.forEach { child ->
            if (!child.isDirectory) return@forEach
            val id = child.name
            if (isInstalled(layout, id)) {
                found += id to File(layout.clientJar(id)).lastModified()
            }
        }
        return found.sortedByDescending { it.second }.map { it.first }
    }
}
