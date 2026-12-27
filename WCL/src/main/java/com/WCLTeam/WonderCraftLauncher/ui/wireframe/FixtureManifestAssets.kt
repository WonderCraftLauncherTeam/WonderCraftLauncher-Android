package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * fordebug：将打入 APK 的清单夹具从 assets 复制到可读目录，供后续步骤
 * `LauncherCore.fromFixtureManifest(rootDir)` 使用（核心 API 就绪后）。
 *
 * assets 来源：`fixtures/manifest/version_manifest_v2.json`、`1.21.1.json`
 * 目标：`context.filesDir/fixtures/manifest/`
 */
object FixtureManifestAssets {
    private const val TAG = "FixtureManifest"
    const val ASSET_DIR = "fixtures/manifest"
    private const val MANIFEST_NAME = "version_manifest_v2.json"
    private const val VERSION_JSON_NAME = "1.21.1.json"

    /** 夹具文件名列表（与 qa/fixtures/manifest 保持一致，不得修改内容）。 */
    val FIXTURE_FILES: List<String> = listOf(MANIFEST_NAME, VERSION_JSON_NAME)

    /**
     * 幂等：目标已存在且大小合理（>0）时跳过；否则从 assets 覆盖复制。
     * @return 夹具根目录绝对路径（含 version_manifest_v2.json / 1.21.1.json）
     */
    fun ensureCopied(context: Context): File {
        val root = File(context.applicationContext.filesDir, ASSET_DIR)
        if (!root.exists() && !root.mkdirs()) {
            throw IOException("无法创建夹具目录：${root.absolutePath}")
        }
        val am = context.applicationContext.assets
        for (name in FIXTURE_FILES) {
            val dest = File(root, name)
            if (dest.isFile && dest.length() > 0L) {
                Log.d(TAG, "skip existing $name size=${dest.length()}")
                continue
            }
            val assetPath = "$ASSET_DIR/$name"
            am.open(assetPath).use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            Log.i(TAG, "copied asset $assetPath → ${dest.absolutePath} (${dest.length()}B)")
        }
        return root
    }

    /** 仅返回目标根目录（不保证已复制）。 */
    fun rootDir(context: Context): File =
        File(context.applicationContext.filesDir, ASSET_DIR)
}
