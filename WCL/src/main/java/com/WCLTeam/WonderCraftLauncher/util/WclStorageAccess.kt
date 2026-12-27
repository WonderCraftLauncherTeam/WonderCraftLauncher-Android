package com.WCLTeam.WonderCraftLauncher.util

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Android 11+ 全部文件访问（MANAGE_EXTERNAL_STORAGE）接线。
 * 安装游戏或写入 /storage/emulated/0/WCL 需要时，调起系统授权页。失败文案面向用户。
 */
object WclStorageAccess {
    const val REQUEST_WRITE_STORAGE = 0x5743 // 'WC'

    fun hasAccess(context: Context): Boolean = WclPaths.hasAndroidStorageAccess(context)

    fun missingAccessMessage(path: String = WclPaths.EXTERNAL_ROOT): String =
        WclLaunchStorageMessages.required(path)

    /**
     * 若尚未授权，调起系统授权页（或旧版运行时存储权限申请）。
     * @return true 表示已具备权限；false 表示已发起授权请求，调用方应提示用户授权后重试。
     */
    fun ensureAccess(context: Context): Boolean {
        if (hasAccess(context)) return true
        requestAccess(context)
        return false
    }

    fun requestAccess(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            try {
                start(context, intent)
                return
            } catch (_: Throwable) {
                val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                try {
                    start(context, fallback)
                    return
                } catch (_: Throwable) {
                }
            }
        }
        if (context is Activity) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    context,
                    arrayOf(
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                    ),
                    REQUEST_WRITE_STORAGE,
                )
            }
        }
    }

    private fun start(context: Context, intent: Intent) {
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

object WclLaunchStorageMessages {
    fun required(path: String): String =
        "需要授予全部文件访问权限才能写入 $path。请在系统设置中允许后重试。"
}
