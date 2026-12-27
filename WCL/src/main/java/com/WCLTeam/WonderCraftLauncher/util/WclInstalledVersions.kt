package com.WCLTeam.WonderCraftLauncher.util

import android.content.Context
import android.util.Log
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclCoreBridge
import com.WCL.launcher.core.path.DefaultPathLayoutFactory
import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.version.InstalledVersionIndex
import com.WCL.launcher.core.version.InstalledVersionInfo
import java.io.File

/**
 * 壳侧已安装版本门面：列出与组包仅面向安卓现网布局
 * `/storage/emulated/0/WCL/.minecraft`。
 *
 * 刷新列表或启动前，若旧落点（filesDir/launcher + DefaultPathLayout）仍有完整的已安装版本，
 * 会尝试迁移到新布局；迁移失败的版本不会进入可启动列表，并给出明确提示。
 */
object WclInstalledVersions {
    private const val TAG = "WclInstalledVersions"

    data class RefreshResult(
        val launchable: List<InstalledVersionInfo>,
        val failures: List<WclInstalledLayoutMigrator.Outcome.Failed>,
        val migrated: List<WclInstalledLayoutMigrator.Outcome.Migrated> = emptyList(),
        val alreadyOnNew: List<WclInstalledLayoutMigrator.Outcome.AlreadyOnNew> = emptyList(),
    )

    @Volatile
    var lastResult: RefreshResult? = null
        private set

    fun androidLayout(): PathLayout = WclPaths.androidLayout()

    fun legacyLayout(context: Context): PathLayout =
        DefaultPathLayoutFactory().create(WclPaths.filesDirLayoutRoot(context).absolutePath)

    fun index(): InstalledVersionIndex =
        WclCoreBridge.coreOrNull()?.installedVersions() ?: InstalledVersionIndex()

    fun ensureAndroidDirs() {
        val layout = androidLayout()
        File(layout.gameDir).mkdirs()
        File(layout.versions).mkdirs()
        File(layout.assets).mkdirs()
        File(layout.libraries).mkdirs()
        File(layout.logDir).mkdirs()
    }

    /**
     * 尝试将旧落点中完整的已安装版本迁移到新布局，然后仅按新布局 [InstalledVersionIndex.listInstalled] 列出可启动项。
     */
    fun refresh(context: Context): RefreshResult {
        val app = context.applicationContext
        runCatching { WclCoreBridge.ensure(app) }
        ensureAndroidDirs()
        val newLayout = androidLayout()
        val oldLayout = legacyLayout(app)
        val migrator = WclInstalledLayoutMigrator()
        val batch = try {
            migrator.migrateAll(oldLayout, newLayout)
        } catch (t: Throwable) {
            Log.e(TAG, "migrateAll failed", t)
            WclInstalledLayoutMigrator.BatchResult(
                failures = listOf(
                    WclInstalledLayoutMigrator.Outcome.Failed(
                        versionId = "*",
                        userMessage = WclInstallMessages.migrateFailed("*", "迁移过程中发生错误"),
                        reason = t.message ?: t.javaClass.simpleName,
                    ),
                ),
            )
        }
        for (item in batch.migrated) {
            Log.i(
                TAG,
                "migrated ${item.versionId} libs=${item.librariesCopied} " +
                    "assets=${item.assetsCopied} jsonParsed=${item.jsonParsed}",
            )
        }
        for (item in batch.failures) {
            Log.w(TAG, "migrate fail ${item.versionId}: ${item.reason}")
        }
        val launchable = index().listInstalled(newLayout)
        val launchableIds = launchable.map { it.id }.toSet()
        val failures = batch.failures.filter { it.versionId !in launchableIds }
        val result = RefreshResult(
            launchable = launchable,
            failures = failures,
            migrated = batch.migrated,
            alreadyOnNew = batch.alreadyOnNew,
        )
        lastResult = result
        return result
    }

    fun listLaunchableIds(context: Context): List<String> {
        val layout = androidLayout()
        return refresh(context).launchable
            .sortedByDescending { File(layout.clientJar(it.id)).lastModified() }
            .map { it.id }
    }

    fun failureMessageFor(versionId: String): String? {
        val id = versionId.trim()
        return lastResult?.failures?.firstOrNull { it.versionId == id }?.userMessage
    }

    fun combinedFailureMessage(): String? {
        val failures = lastResult?.failures.orEmpty()
        if (failures.isEmpty()) return null
        return failures.joinToString("\n") { it.userMessage }
    }

    /**
     * 列表为空时：若有旧落点迁移失败，返回明确的失败文案；否则返回 null（由 UI 显示尚无已安装游戏版本的提示）。
     */
    fun emptyListNotice(): String? {
        val result = lastResult ?: return null
        if (result.launchable.isNotEmpty()) return null
        return combinedFailureMessage()
    }

    fun inspectLaunchable(versionId: String) =
        index().inspect(versionId.trim(), androidLayout())
}
