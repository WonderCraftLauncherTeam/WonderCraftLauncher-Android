package com.WCLTeam.WonderCraftLauncher.util

import android.content.Context
import android.util.Log

/**
 * 已安装检查：仅将安卓现网布局 /storage/emulated/0/WCL/.minecraft 视为可启动。
 * 刷新或启动前会尝试将旧落点中完整的已安装版本迁移过来；迁移失败时给出明确提示，不将旧落点视为可启动的已安装版本。
 */
object WclCoreVersionBridge {
    private const val TAG = "CoreVersionSync"
    const val CORE_ROOT_REL = "launcher"

    data class SyncResult(
        val versionId: String,
        val coreReady: Boolean,
        val targetsOk: List<String>,
        val targetsFail: List<String>,
        val libsCopied: Int,
        val assetsCopied: Int,
        val message: String,
        val libsWarnings: List<String> = emptyList(),
    ) {
        val success: Boolean get() = coreReady && targetsOk.isNotEmpty()
    }

    fun coreRoot(context: Context): java.io.File = WclPaths.filesDirLayoutRoot(context)

    fun isCoreInstalled(context: Context, versionId: String): Boolean {
        val id = versionId.trim()
        if (id.isEmpty()) return false
        val refresh = WclInstalledVersions.refresh(context)
        return refresh.launchable.any { it.id == id }
    }

    /**
     * 先尝试迁移，再按新布局检查。旧落点即使仍有文件，也不再单独视为可启动。
     */
    fun syncInstalledVersion(context: Context, versionId: String): SyncResult {
        val id = versionId.trim().ifEmpty { "1.21.1" }
        val refresh = WclInstalledVersions.refresh(context)
        val androidLayout = WclPaths.androidLayout()
        val onNew = refresh.launchable.any { it.id == id }
        val migrated = refresh.migrated.firstOrNull { it.versionId == id }
        val already = refresh.alreadyOnNew.firstOrNull { it.versionId == id }
        val failed = refresh.failures.firstOrNull { it.versionId == id }

        val ok = mutableListOf<String>()
        val fail = mutableListOf<String>()
        if (onNew) {
            ok += "android:${androidLayout.versionJson(id)}"
        } else {
            fail += "android:${androidLayout.versionJson(id)}"
        }

        val msg = when {
            onNew && migrated != null ->
                "已将 $id 迁移到 ${WclInstallMessages.ANDROID_GAME_DIR}"
            onNew ->
                "已在 ${WclInstallMessages.ANDROID_GAME_DIR} 检测到 $id"
            failed != null -> failed.userMessage
            else ->
                "未找到已安装版本 $id（${androidLayout.versionJson(id)}）"
        }
        Log.i(TAG, msg)
        return SyncResult(
            versionId = id,
            coreReady = onNew,
            targetsOk = ok,
            targetsFail = fail,
            libsCopied = migrated?.librariesCopied ?: already?.librariesCopied ?: 0,
            assetsCopied = migrated?.assetsCopied ?: already?.assetsCopied ?: 0,
            message = msg,
        )
    }

    fun refreshProfilesAndHasVersion(versionId: String): Boolean {
        val id = versionId.trim()
        if (id.isEmpty()) return false
        return WclPaths.isInstalled(WclPaths.androidLayout(), id)
    }

    fun syncAndPrepareForLaunch(context: Context, versionId: String): SyncResult =
        syncInstalledVersion(context, versionId)
}
