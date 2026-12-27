package com.WCL.launcher.core

import com.WCL.launcher.core.install.GameInstaller
import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.session.OfflineSessionStore
import com.WCL.launcher.core.version.HttpVersionCatalog
import com.WCL.launcher.core.version.ManifestEndpoints
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 宿主联网真实下载冒烟测试：默认跳过；设置 LAUNCHER_CORE_LIVE_INSTALL=1 后才会运行。
 * 优先使用 Official 源（库内失败时回退至 Bmcl）；list/install 仍失败时可再显式尝试 Bmcl。
 * natives 将解压至 nativesDir；不下载 assets objects；已存在且校验通过的文件将被跳过。
 */
class LiveInstallSmokeTest {
    private val sandbox = "/workspace/mc-projects/qa/install-sandbox"
    private val reportPath = "$sandbox/SMOKE_REPORT.txt"

    @Test
    fun install_1_21_1_then_buildLaunchSpec() = runBlocking {
        if (System.getenv("LAUNCHER_CORE_LIVE_INSTALL") != "1") {
            println("SKIP LiveInstallSmokeTest (set LAUNCHER_CORE_LIVE_INSTALL=1)")
            return@runBlocking
        }

        val fs = FileSystem.SYSTEM
        val root = sandbox.toPath()
        // 不清空目录：便于 Official 失败回退至 Bmcl 后续传；首次运行时可由外部执行 mkdir -p 或清空
        if (!fs.exists(root)) fs.createDirectories(root)

        val log = StringBuilder()
        fun logln(s: String) {
            println(s)
            log.appendLine(s)
        }

        val started = System.nanoTime()
        var endpointUsed = "Official"
        var core: LauncherCore? = null
        try {
            // 默认使用 Official；库内遇到可重试失败时，会话内回退至 Bmcl
            core = LauncherCore.default(endpoints = ManifestEndpoints.Official, osName = "linux")
            val layout = core.paths.create(sandbox)
            val sessions = core.sessions as OfflineSessionStore
            val account = sessions.createOffline("SmokePlayer")

            try {
                val list = core.versions.listVersions()
                val label = (core.versions as? HttpVersionCatalog)?.cachedSourceLabel()
                    ?: core.activeEndpoints.label
                endpointUsed = label
                logln("listVersions size=${list.size} source=$label active=${core.activeEndpoints.label}")
                assertTrue(list.any { it.id == "1.21.1" }, "missing 1.21.1 from $label")
            } catch (e: Exception) {
                logln("Official(+lib fallback) list failed: ${e.message}; try explicit BmclApi")
                core.close()
                core = LauncherCore.default(endpoints = ManifestEndpoints.BmclApi, osName = "linux")
                endpointUsed = "BmclApi(explicit)"
                val list = core.versions.listVersions()
                logln("BmclApi listVersions size=${list.size}")
                assertTrue(list.any { it.id == "1.21.1" }, "BmclApi missing 1.21.1")
            }

            suspend fun doInstall(c: LauncherCore, label: String) =
                c.gameInstaller(downloadAssetObjects = false).install("1.21.1", layout) { p ->
                    if (p.completed == 0 || p.completed == p.total || p.completed % 20 == 0) {
                        println("progress[$label] ${p.phase} ${p.completed}/${p.total}")
                    }
                }

            // client / 清单的硬性失败会抛出异常；依赖库与 asset 的失败仍可能仅记入 failures。两种情形均须能再次尝试 Bmcl。
            var result: GameInstaller.InstallResult? = null
            var hardFail: Exception? = null
            try {
                result = doInstall(core!!, endpointUsed)
                logln("firstPass endpoint=$endpointUsed active=${core.activeEndpoints.label} failures=${result!!.failures.size}")
                result!!.failures.forEach { logln("fail: $it") }
            } catch (e: Exception) {
                hardFail = e
                logln("firstPass hard-fail endpoint=$endpointUsed: ${e.message}")
            }

            val shouldRetryBmcl =
                (hardFail != null || result?.failures?.isNotEmpty() == true) &&
                    !endpointUsed.contains("Bmcl", ignoreCase = true)
            if (shouldRetryBmcl) {
                val reason = if (hardFail != null) "hard-fail" else "partial"
                logln("install $reason on $endpointUsed; retry explicit BmclApi (skip verified files)")
                core!!.close()
                core = LauncherCore.default(endpoints = ManifestEndpoints.BmclApi, osName = "linux")
                endpointUsed = "BmclApi(after Official $reason)"
                // 先获取清单再安装，确保 rewrite 使用 Bmcl
                core.versions.listVersions()
                hardFail = null
                result = doInstall(core, "BmclApi")
                logln("retry endpoint=BmclApi failures=${result!!.failures.size}")
                result!!.failures.forEach { logln("fail: $it") }
            }

            if (hardFail != null) {
                writeReport(log, started, endpointUsed, "FAIL", null)
                throw hardFail!!
            }
            if (result!!.failures.isNotEmpty()) {
                writeReport(log, started, endpointUsed, "FAIL", null)
                fail("install had ${result!!.failures.size} failures; see $reportPath")
            }

            val client = File(result.clientJarPath)
            assertTrue(client.isFile && client.length() > 1_000_000, "client jar missing/small: ${result.clientJarPath}")
            val libsOnDisk = result.libraryPaths.count { File(it).isFile }
            assertTrue(libsOnDisk > 0, "no libraries on disk")
            logln("client=${result.clientJarPath} size=${client.length()}")
            logln("librariesListed=${result.libraryPaths.size} onDisk=$libsOnDisk")
            logln("nativesDownloaded=${result.nativesDownloaded.size} extracted=${result.nativesExtractedCount} dir=${result.nativesDir}")
            logln("assetIndex=${result.assetIndexPath}")

            val spec = core!!.jsonLaunchSpecs()!!.buildFromInstalled("1.21.1", layout, account)
            logln("mainClass=${spec.mainClass}")
            logln("classpathSize=${spec.classpath.size}")
            logln("jvmArgsHead=${spec.jvmArgs.take(5)}")
            logln("gameArgsHead=${spec.gameArgs.take(8)}")
            logln("workingDir=${spec.workingDir}")

            writeReport(
                log,
                started,
                endpointUsed,
                "PASS",
                SpecSummary(spec.mainClass, spec.classpath.size, spec.jvmArgs.take(5), spec.gameArgs.take(8)),
            )
            assertTrue(spec.classpath.isNotEmpty())
            assertTrue(spec.mainClass.isNotBlank())
        } catch (t: Throwable) {
            if (t is AssertionError && t.message?.contains("failures") == true) throw t
            logln("EXCEPTION: ${t.stackTraceToString()}")
            writeReport(log, started, endpointUsed, "FAIL", null)
            throw t
        } finally {
            core?.close()
        }
    }

    private data class SpecSummary(
        val mainClass: String,
        val classpathSize: Int,
        val jvmArgsHead: List<String>,
        val gameArgsHead: List<String>,
    )

    private fun writeReport(
        log: StringBuilder,
        startedNanos: Long,
        endpoint: String,
        verdict: String,
        spec: SpecSummary?,
    ) {
        val elapsedSec = (System.nanoTime() - startedNanos) / 1_000_000_000.0
        val sb = StringBuilder()
        sb.appendLine("verdict=$verdict")
        sb.appendLine("endpoint=$endpoint")
        sb.appendLine("elapsedSec=${"%.1f".format(elapsedSec)}")
        if (spec != null) {
            sb.appendLine("mainClass=${spec.mainClass}")
            sb.appendLine("classpathSize=${spec.classpathSize}")
            sb.appendLine("jvmArgsHead=${spec.jvmArgsHead}")
            sb.appendLine("gameArgsHead=${spec.gameArgsHead}")
        }
        sb.appendLine("--- log ---")
        sb.append(log)
        File(reportPath).writeText(sb.toString())
        println("REPORT written $reportPath elapsedSec=${"%.1f".format(elapsedSec)} $verdict")
    }
}
