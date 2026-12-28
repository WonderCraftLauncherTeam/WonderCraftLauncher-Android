package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.DocumentsContract
import android.graphics.Typeface
import android.net.Uri
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import androidx.appcompat.widget.SwitchCompat
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.WCL.launcher.core.diagnostics.LogRedactor
import com.WCL.launcher.core.launch.JoinServer
import com.WCLTeam.WonderCraftLauncher.R
import com.WCLTeam.WonderCraftLauncher.game.WclJreSupport
import com.WCLTeam.WonderCraftLauncher.util.WclStorageAccess
import com.WCLTeam.WonderCraftLauncher.util.WclTasks
import com.WCLTeam.WonderCraftLauncher.util.LegalAgreement
import com.WCLTeam.WonderCraftLauncher.util.WclLocale
import com.WCLTeam.WonderCraftLauncher.util.WclMemory
import com.WCLTeam.WonderCraftLauncher.util.WclInstalledVersions
import com.WCLTeam.WonderCraftLauncher.util.WclPaths
import com.WCLTeam.WonderCraftLauncher.util.WclTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * WCL 壳内的设置 / 更多 / 版本选择整页。
 * 仅借鉴分组列表的视觉风格，不引用外部启动器的名称、资源或源码。
 * 不进入已删除的旧启动页。
 */
object WclShellPages {
    private const val TAG = "WclShellPages"
    const val PREFS_LAUNCHER = "launcher"
    private const val LOG_TAIL = 512 * 1024L

    /** 开发团队的爱发电赞助主页。 */
    const val SPONSOR_URL = "https://afdian.com/a/mcWCL"

    interface Host {
        val ctx: android.app.Activity
        val uiScope: CoroutineScope
        fun dp(value: Int): Int
        fun showAlert(title: String, message: String)
        fun showChoices(title: String, items: List<String>, selected: Int, onPick: (Int) -> Unit)
        fun showLegal(document: LegalAgreement.Document)
        fun aboutText(): String
        fun openRendererPage()
        fun openDownloadPage()
        fun showInput(
            title: String,
            value: String,
            hint: String,
            numeric: Boolean = false,
            multiLine: Boolean = false,
            onSave: (String) -> Unit,
        )
        fun openModManage(versionId: String, dir: java.io.File)
        fun rememberVersion(id: String)
        fun confirmDeleteVersion(id: String)
        fun refreshLaunchBar()
        fun applyLauncherTitle(name: String)
        fun requestAudioPermission()
        fun openVersionSettings(id: String)
        fun openVersionSelect()
        fun confirm(title: String, message: String, positive: String, onYes: () -> Unit)
        fun upgradeLoader(versionId: String, target: String)
    }

    enum class SettingsCategory(val title: String) {
        Launcher("启动器"),
        Game("游戏"),
        Advanced("高级启动参数"),
    }

    /** 设置页左栏当前选中的分类；离开页面后保留。 */
    var settingsCategory = SettingsCategory.Launcher

    /** [body] 是整页的横向容器：左侧为分类列表，右侧为当前分类的设置，两侧各自滚动。 */
    fun fillSettings(host: Host, body: LinearLayout) {
        body.removeAllViews()
        host.uiScope.launch {
            val err = withContext(Dispatchers.IO) {
                WclDirectLaunch.ensureConfigBlocking(host.ctx)
            }
            body.removeAllViews()
            val side = LinearLayout(host.ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(host.dp(10), host.dp(12), host.dp(8), host.dp(12))
            }
            val detail = LinearLayout(host.ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(host.dp(12), host.dp(12), host.dp(12), host.dp(4))
            }
            val detailScroll = ScrollView(host.ctx).apply { addView(detail) }
            body.addView(
                ScrollView(host.ctx).apply {
                    setBackgroundResource(R.drawable.wcl_dl_sidebar_bg)
                    isFillViewport = true
                    addView(side)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.34f),
            )
            body.addView(detailScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.66f))
            if (!err.isNullOrEmpty()) {
                detail.addView(card(host).apply { addView(status(host, err)) })
                return@launch
            }
            renderSettings(host, side, detail, detailScroll)
            WclAnim.staggerIfArmed(detail)
        }
    }

    /** 同步重绘，修改某一项后滚动位置保持不变。 */
    private fun renderSettings(host: Host, side: LinearLayout, detail: LinearLayout, scroll: ScrollView) {
        side.removeAllViews()
        SettingsCategory.entries.forEach { category ->
            val selected = category == settingsCategory
            side.addView(
                label(host, category.title, bold = selected).apply {
                    if (selected) setBackgroundResource(R.drawable.wcl_dl_cat_selected)
                    setPadding(host.dp(12), host.dp(12), host.dp(8), host.dp(12))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        if (settingsCategory == category) return@setOnClickListener
                        settingsCategory = category
                        renderSettings(host, side, detail, scroll)
                        scroll.scrollTo(0, 0)
                        WclAnim.stagger(detail)
                    }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        detail.removeAllViews()
        val refresh = { renderSettings(host, side, detail, scroll) }
        when (settingsCategory) {
            SettingsCategory.Launcher -> addLauncherGroup(host, detail, refresh)
            SettingsCategory.Game -> addGameGroup(host, detail, refresh)
            SettingsCategory.Advanced -> addAdvancedGroup(host, detail, refresh)
        }
    }

    enum class MoreCategory(val title: String) {
        Tools("工具"),
        About("关于"),
    }

    /** 更多页左栏当前选中的分类；离开页面后保留。 */
    var moreCategory = MoreCategory.Tools

    /** [body] 是整页的横向容器：左侧为分类列表，右侧为当前分类的内容，两侧各自滚动。 */
    fun fillMore(host: Host, body: LinearLayout) {
        body.removeAllViews()
        val side = LinearLayout(host.ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.dp(10), host.dp(12), host.dp(8), host.dp(12))
        }
        val detail = LinearLayout(host.ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.dp(12), host.dp(12), host.dp(12), host.dp(4))
        }
        val scroll = ScrollView(host.ctx).apply { addView(detail) }
        body.addView(
            ScrollView(host.ctx).apply {
                setBackgroundResource(R.drawable.wcl_dl_sidebar_bg)
                isFillViewport = true
                addView(side)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.34f),
        )
        body.addView(scroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.66f))
        renderMore(host, side, detail, scroll)
        WclAnim.staggerIfArmed(detail)
    }

    private fun renderMore(host: Host, side: LinearLayout, detail: LinearLayout, scroll: ScrollView) {
        side.removeAllViews()
        MoreCategory.entries.forEach { category ->
            val selected = category == moreCategory
            side.addView(
                label(host, category.title, bold = selected).apply {
                    if (selected) setBackgroundResource(R.drawable.wcl_dl_cat_selected)
                    setPadding(host.dp(12), host.dp(12), host.dp(8), host.dp(12))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        if (moreCategory == category) return@setOnClickListener
                        moreCategory = category
                        renderMore(host, side, detail, scroll)
                        scroll.scrollTo(0, 0)
                        WclAnim.stagger(detail)
                    }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        detail.removeAllViews()
        when (moreCategory) {
            MoreCategory.Tools -> addToolsGroup(host, detail)
            MoreCategory.About -> addAboutGroup(host, detail)
        }
    }

    private fun addToolsGroup(host: Host, body: LinearLayout) {
        val tools = card(host)
        addActionRow(host, tools, "打开游戏目录", "${WclPaths.EXTERNAL_ROOT}（.minecraft 需开启“显示隐藏文件”后才可见）") { openGameDir(host) }
        addDivider(host, tools)
        addActionRow(host, tools, "导出日志", "合并为一个文件，便于发送给他人排查问题；登录令牌会被抹除") { exportLogs(host) }
        addDivider(host, tools)
        addActionRow(host, tools, "清除缓存", "清理临时文件，不影响版本和存档") { clearCache(host) }
        body.addView(tools)
    }

    private fun currentVersionName(host: Host): String =
        runCatching { host.ctx.packageManager.getPackageInfo(host.ctx.packageName, 0).versionName }
            .getOrNull().orEmpty().ifEmpty { "未知" }

    @Volatile
    private var checkingUpdate = false

    /** 从 GitHub 检查更新；发现新版本时提示并可前往发布页下载，不会自动安装。 */
    private fun checkForUpdate(host: Host) {
        if (checkingUpdate) return
        checkingUpdate = true
        val current = currentVersionName(host)
        Toast.makeText(host.ctx, "正在检查更新…", Toast.LENGTH_SHORT).show()
        host.uiScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    com.WCL.launcher.core.update.UpdateChecker.checkWithDefaultClient(current)
                }
            } finally {
                checkingUpdate = false
            }
            when (result) {
                is com.WCL.launcher.core.update.UpdateResult.Available -> {
                    val r = result.release
                    val notes = r.notes.trim().let { if (it.length > 600) it.take(600) + "…" else it }
                    val message = buildString {
                        append("当前版本：").append(current).append('\n')
                        append("最新版本：").append(r.tag)
                        if (r.prerelease) append("（测试版）")
                        if (notes.isNotEmpty()) append("\n\n").append(notes)
                    }
                    host.confirm("发现新版本", message, "前往下载") {
                        com.WCLTeam.WonderCraftLauncher.util.WclIntents.openLink(host.ctx, r.url.ifEmpty {
                            "https://github.com/${com.WCL.launcher.core.update.UpdateChecker.DEFAULT_REPO}/releases"
                        })
                    }
                }
                is com.WCL.launcher.core.update.UpdateResult.UpToDate ->
                    host.showAlert("检查更新", "当前已是最新版本（$current）。")
                is com.WCL.launcher.core.update.UpdateResult.Failed ->
                    host.showAlert("检查更新失败", result.message)
            }
        }
    }

    private fun addAboutGroup(host: Host, body: LinearLayout) {
        val about = card(host)
        about.addView(
            TextView(host.ctx).apply {
                text = host.aboutText()
                textSize = 14f
                setTextColor(0xFF111111.toInt())
                setPadding(host.dp(4), host.dp(8), host.dp(4), host.dp(8))
            },
        )
        addDivider(host, about)
        addActionRow(host, about, "检查更新", "当前版本 ${currentVersionName(host)}，从 GitHub 获取最新版本") {
            checkForUpdate(host)
        }
        addDivider(host, about)
        addActionRow(host, about, "赞助开发者", "通过爱发电支持本项目的持续开发") {
            com.WCLTeam.WonderCraftLauncher.util.WclIntents.openLink(host.ctx, SPONSOR_URL)
        }
        addDivider(host, about)
        addActionRow(host, about, "开源许可", "本软件与所用第三方组件") {
            showTextAsset(host, "开源许可", "legal/licenses.txt")
        }
        addDivider(host, about)
        addActionRow(host, about, "GPL-3.0 全文", "GNU General Public License v3") {
            showTextAsset(host, "GPL-3.0", "legal/GPL-3.0.txt")
        }
        addDivider(host, about)
        addActionRow(host, about, "用户协议", "打开本地用户协议") {
            host.showLegal(LegalAgreement.Document.EULA)
        }
        addDivider(host, about)
        addActionRow(host, about, "隐私政策", "打开本地隐私政策") {
            host.showLegal(LegalAgreement.Document.PRIVACY_POLICY)
        }
        body.addView(about)
    }

    fun fillVersionSelect(host: Host, body: LinearLayout) {
        body.removeAllViews()
        body.addView(pageTitle(host, "版本选择"))
        body.addView(status(host, "正在列出已安装版本…"))
        host.uiScope.launch {
            val err = withContext(Dispatchers.IO) {
                WclDirectLaunch.ensureConfigBlocking(host.ctx)
            }
            val ids = withContext(Dispatchers.IO) {
                WclDirectLaunch.listInstalledVersionIds(host.ctx)
            }
            val selected = withContext(Dispatchers.IO) {
                WclDirectLaunch.resolveInstalledVersionId(host.ctx)
            }
            body.removeAllViews()
            body.addView(pageTitle(host, "版本选择"))
            if (!err.isNullOrEmpty()) {
                body.addView(status(host, err))
            }
            if (ids.isEmpty()) {
                val notice = WclInstalledVersions.emptyListNotice()
                    ?: "暂无已安装的游戏版本。"
                body.addView(status(host, notice))
                body.addView(
                    Button(host.ctx).apply {
                        text = "前往下载"
                        setOnClickListener { host.openDownloadPage() }
                    },
                )
            } else {
                val fail = WclInstalledVersions.combinedFailureMessage()
                val summary = buildString {
                    append("选择后将被记住，启动时使用该版本。当前：${selected ?: "未选择"}")
                    if (!fail.isNullOrEmpty()) {
                        append("\n")
                        append(fail)
                    }
                }
                body.addView(status(host, summary))
                val listCard = card(host)
                ids.forEachIndexed { index, id ->
                    if (index > 0) addDivider(host, listCard)
                    val row = TextView(host.ctx).apply {
                        text = if (id == selected) "●  $id（当前）" else "○  $id"
                        textSize = 16f
                        setTypeface(null, if (id == selected) Typeface.BOLD else Typeface.NORMAL)
                        setTextColor(0xFF111111.toInt())
                        setPadding(host.dp(8), host.dp(14), host.dp(8), host.dp(14))
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            host.rememberVersion(id)
                            host.refreshLaunchBar()
                            fillVersionSelect(host, body)
                        }
                    }
                    val settings = TextView(host.ctx).apply {
                        text = "设置"
                        textSize = 14f
                        setTextColor(0xFF1565C0.toInt())
                        setPadding(host.dp(14), host.dp(14), host.dp(8), host.dp(14))
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { host.openVersionSettings(id) }
                    }
                    val delete = TextView(host.ctx).apply {
                        text = "删除"
                        textSize = 14f
                        setTextColor(0xFFC62828.toInt())
                        setPadding(host.dp(14), host.dp(14), host.dp(8), host.dp(14))
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { host.confirmDeleteVersion(id) }
                    }
                    listCard.addView(
                        LinearLayout(host.ctx).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            addView(row, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                            addView(settings)
                            addView(delete)
                        },
                    )
                }
                body.addView(listCard)
            }
            WclAnim.staggerIfArmed(body)
        }
    }

    /** 版本设置页要显示的版本；null 表示当前选中的版本。离开页面后清除。 */
    var versionSettingsId: String? = null

    enum class VersionCategory(val title: String) {
        Overview("概览"),
        Game("游戏"),
        Modify("修改"),
        Manage("管理"),
    }

    /** 版本设置页左栏当前选中的分类。 */
    var versionCategory = VersionCategory.Overview

    /**
     * 版本设置整页（左右两栏）：左侧为分类，右侧为该版本的设置项。
     * 版本独立的设置未填写时沿用“设置”页中的全局值。[body] 是整页的横向容器。
     */
    fun fillVersionSettings(host: Host, body: LinearLayout) {
        body.removeAllViews()
        host.uiScope.launch {
            val ctx = host.ctx
            val installed = withContext(Dispatchers.IO) {
                WclDirectLaunch.ensureConfigBlocking(ctx)
                WclDirectLaunch.listInstalledVersionIds(ctx)
            }
            val selected = withContext(Dispatchers.IO) { WclDirectLaunch.resolveInstalledVersionId(ctx) }
            val id = versionSettingsId?.takeIf { it in installed } ?: selected
            body.removeAllViews()
            val side = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(host.dp(10), host.dp(12), host.dp(8), host.dp(12))
            }
            val detail = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(host.dp(12), host.dp(12), host.dp(12), host.dp(4))
            }
            val detailScroll = ScrollView(ctx).apply { addView(detail) }
            body.addView(
                ScrollView(ctx).apply {
                    setBackgroundResource(R.drawable.wcl_dl_sidebar_bg)
                    isFillViewport = true
                    addView(side)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.34f),
            )
            body.addView(detailScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.66f))
            if (id.isNullOrEmpty()) {
                side.addView(label(host, "版本设置", bold = true).apply {
                    setPadding(host.dp(12), host.dp(12), host.dp(8), host.dp(12))
                })
                detail.addView(card(host).apply { addView(status(host, "暂无已安装的游戏版本。")) })
                detail.addView(
                    Button(ctx).apply {
                        text = "前往下载"
                        setOnClickListener { host.openDownloadPage() }
                    },
                )
                return@launch
            }
            versionSettingsId = id
            val info = withContext(Dispatchers.IO) { WclLoaderUpgrade.describe(id) }
            val full = { fillVersionSettings(host, body) }
            renderVersionSettings(host, side, detail, detailScroll, id, selected, info, full)
            WclAnim.staggerIfArmed(detail)
        }
    }

    /** 同步重绘两栏，修改某一项后滚动位置保持不变。 */
    private fun renderVersionSettings(
        host: Host,
        side: LinearLayout,
        detail: LinearLayout,
        scroll: ScrollView,
        id: String,
        selected: String?,
        info: WclLoaderUpgrade.Description,
        full: () -> Unit,
    ) {
        val redraw = { renderVersionSettings(host, side, detail, scroll, id, selected, info, full) }
        side.removeAllViews()
        side.addView(label(host, id, bold = true).apply {
            setPadding(host.dp(12), host.dp(4), host.dp(8), host.dp(2))
        })
        side.addView(hint(host, "Minecraft ${info.gameVersion ?: "未知"}  ·  ${info.kind.label}").apply {
            setPadding(host.dp(12), 0, host.dp(8), host.dp(10))
        })
        VersionCategory.entries.forEach { category ->
            val on = category == versionCategory
            side.addView(
                label(host, category.title, bold = on).apply {
                    if (on) setBackgroundResource(R.drawable.wcl_dl_cat_selected)
                    setPadding(host.dp(12), host.dp(12), host.dp(8), host.dp(12))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        if (versionCategory == category) return@setOnClickListener
                        versionCategory = category
                        redraw()
                        scroll.scrollTo(0, 0)
                        WclAnim.stagger(detail)
                    }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        detail.removeAllViews()
        when (versionCategory) {
            VersionCategory.Overview -> addVersionOverview(host, detail, id, selected, info, full)
            VersionCategory.Game -> addVersionGame(host, detail, id, redraw)
            VersionCategory.Modify -> addVersionModify(host, detail, id, info)
            VersionCategory.Manage -> addVersionManage(host, detail, id, redraw)
        }
    }

    private fun addVersionOverview(
        host: Host,
        column: LinearLayout,
        id: String,
        selected: String?,
        info: WclLoaderUpgrade.Description,
        full: () -> Unit,
    ) {
        val ctx = host.ctx
        val card = card(host)
        addInfoRow(host, card, "版本名称", id)
        addInfoRow(host, card, "游戏版本", info.gameVersion ?: "未知")
        addInfoRow(host, card, "加载器", buildString {
            append(info.kind.label)
            if (info.loaderVersion != null) append(" ").append(info.loaderVersion)
        })
        if (id == selected) {
            addInfoRow(host, card, "状态", "当前启动版本", "点击“启动游戏”时使用该版本")
        } else {
            addRow(host, card, "设为当前版本", "选择", "点击“启动游戏”时使用该版本") {
                host.rememberVersion(id)
                host.refreshLaunchBar()
                full()
            }
        }
        val dir = File(WclPaths.EXTERNAL_ROOT, ".minecraft/versions/$id")
        addInfoRow(host, card, "版本目录", dir.path.removePrefix("/storage/emulated/0/"))
        val sizeRow = addInfoRow(host, card, "占用空间", "计算中…")
        host.uiScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)
            }
            sizeRow.text = if (bytes >= 1048576) "%.1f MB".format(bytes / 1048576.0) else "%.0f KB".format(bytes / 1024.0)
        }
        WclModBridge.modsDir(ctx, id)?.let { modsDir ->
            addRow(host, card, "Mod 管理", "打开", "查看和删除该版本已安装的 Mod") { host.openModManage(id, modsDir) }
        }
        addRow(host, card, "打开游戏目录", "打开", "在文件管理器中查看游戏文件") { openGameDir(host) }
        column.addView(card)
    }

    private fun addVersionGame(host: Host, column: LinearLayout, id: String, redraw: () -> Unit) {
        val ctx = host.ctx
        val follow = "跟随全局"
        column.addView(hint(host, "此处的设置仅对该版本生效；显示“$follow”的项使用“设置”页中的值。").apply {
            setPadding(host.dp(4), 0, host.dp(4), host.dp(8))
        })
        val card = card(host)

        val total = WclMemory.getTotalDeviceMemoryMb(ctx)
        val memory = if (WclShellSettings.hasVersionMemory(ctx, id)) "${WclShellSettings.maxMemoryMb(ctx, id)} MB" else follow
        addRow(host, card, "内存", memory, "设备内存约 ${total}MB，建议 ${WclMemory.findBestRamAllocationMb(ctx)}MB；留空则跟随全局") {
            editMemory(host, "版本内存", id, total, redraw)
        }

        val javaValues = listOf("") + listOf("Auto") + WclJreSupport.BUNDLED_JRE_IDS
        val javaLabels = listOf("$follow（${javaName(WclShellSettings.java(ctx))}）", "自动") +
            WclJreSupport.BUNDLED_JRE_IDS.map { "Java ${it.removePrefix("jre")}" }
        val ownJava = WclShellSettings.versionString(ctx, "java", id).orEmpty()
        val javaIdx = javaValues.indexOf(ownJava).coerceAtLeast(0)
        addRow(host, card, "Java 版本", if (ownJava.isEmpty()) follow else javaLabels[javaIdx], "通常选择自动；选择不当可能导致启动失败") {
            host.showChoices("Java 版本", javaLabels, javaIdx) { pos ->
                WclShellSettings.setVersionString(ctx, "java", id, javaValues[pos])
                redraw()
            }
        }

        val rendererItems = listOf<String?>(null) + WclRendererCatalog.list().map { it.id }
        val rendererLabels = listOf("$follow（${WclRendererCatalog.label(WclRendererCatalog.selectedId(ctx)).takeIf { it != "-" } ?: "自动"}）") +
            WclRendererCatalog.list().map { it.des.ifEmpty { it.name } }
        val ownRenderer = WclRendererCatalog.versionRenderer(ctx, id)
        val rendererIdx = rendererItems.indexOf(ownRenderer).coerceAtLeast(0)
        addRow(host, card, "渲染器", if (ownRenderer == null) follow else WclRendererCatalog.label(ownRenderer), "启动时若与游戏版本不匹配会给出提示") {
            host.showChoices("渲染器", rendererLabels, rendererIdx) { pos ->
                WclRendererCatalog.setVersionRenderer(ctx, id, rendererItems[pos])
                redraw()
            }
        }

        val ownServer = WclShellSettings.versionString(ctx, "serverIp", id).orEmpty()
        addRow(host, card, "自动进入服务器", ownServer.ifEmpty { follow }, "启动游戏后直接连接；留空则跟随全局") {
            host.showInput("服务器地址", ownServer, "地址:端口，留空则跟随全局") { text ->
                val address = text.trim()
                if (address.isNotEmpty() && JoinServer.parse(address) == null) {
                    host.showAlert("无法保存", "服务器地址格式不正确，应为“地址”或“地址:端口”")
                } else {
                    WclShellSettings.setVersionString(ctx, "serverIp", id, address)
                    redraw()
                }
            }
        }

        addVersionText(host, card, "JVM 参数", "javaArgs", id, "-XX:+UseG1GC", "追加在全局 JVM 参数之后", redraw)
        addVersionText(host, card, "游戏参数", "minecraftArgs", id, "--demo", "追加在全局游戏参数之后", redraw)
        column.addView(card)
    }

    private fun javaName(value: String): String =
        if (value.equals("Auto", ignoreCase = true) || value.isBlank()) "自动" else "Java ${value.removePrefix("jre")}"

    private fun addVersionText(
        host: Host, parent: LinearLayout, title: String, key: String, id: String,
        example: String, desc: String, redraw: () -> Unit,
    ) {
        val current = WclShellSettings.versionString(host.ctx, key, id).orEmpty()
        val summary = current.replace('\n', ' ').let { if (it.length > 18) it.take(18) + "…" else it }
        addRow(host, parent, title, summary.ifEmpty { "跟随全局" }, desc) {
            host.showInput(title, current, example) {
                WclShellSettings.setVersionString(host.ctx, key, id, it)
                redraw()
            }
        }
    }

    private fun addVersionModify(host: Host, column: LinearLayout, id: String, info: WclLoaderUpgrade.Description) {
        val card = card(host)
        if (info.kind == WclLoaderUpgrade.Kind.Fabric && info.gameVersion != null) {
            addRow(
                host, card, "Fabric Loader", info.loaderVersion ?: "-",
                "升级或降级加载器。仅替换加载器文件和版本配置，Mod、存档和设置不受影响",
            ) { chooseLoader(host, id, info) }
        } else {
            card.addView(
                hint(
                    host,
                    when (info.kind) {
                        WclLoaderUpgrade.Kind.Vanilla -> "原版没有可修改的加载器。如需使用 Fabric，请在“下载”页新安装一个版本。"
                        WclLoaderUpgrade.Kind.Unknown -> "无法读取该版本的信息，因此无法修改。"
                        else -> "目前仅支持修改 Fabric 版本的加载器，${info.kind.label} 版本请重新安装。"
                    },
                ).apply { setPadding(host.dp(4), host.dp(8), host.dp(4), host.dp(8)) },
            )
        }
        column.addView(card)
    }

    private fun addVersionManage(host: Host, column: LinearLayout, id: String, redraw: () -> Unit) {
        val ctx = host.ctx
        val reset = card(host)
        val has = WclShellSettings.hasVersionOverrides(ctx, id)
        addActionRow(
            host, reset, "重置此版本的设置",
            if (has) "清除内存、Java、渲染器、服务器和启动参数，恢复为跟随全局" else "该版本没有独立设置",
        ) {
            if (!has) return@addActionRow
            host.confirm("重置设置", "将清除 $id 的全部独立设置，改为跟随“设置”页中的全局值。游戏文件不受影响。", "重置") {
                WclShellSettings.clearVersionOverrides(ctx, id)
                redraw()
            }
        }
        column.addView(reset)

        val danger = card(host)
        addActionRow(host, danger, "删除这个版本", "版本文件及其独立的 Mod 和存档都会被删除，且无法恢复") {
            host.confirmDeleteVersion(id)
        }
        (danger.getChildAt(0) as? LinearLayout)?.getChildAt(0)?.let { (it as? TextView)?.setTextColor(0xFFC62828.toInt()) }
        column.addView(sectionHeader(host, "危险操作"))
        column.addView(danger)
    }

    private fun chooseLoader(host: Host, versionId: String, info: WclLoaderUpgrade.Description) {
        val game = info.gameVersion ?: return
        if (WclTasks.busy) return host.showAlert("修改", "仍有下载任务未完成，请稍后再试。")
        Toast.makeText(host.ctx, "正在获取可用的 Loader 版本…", Toast.LENGTH_SHORT).show()
        host.uiScope.launch {
            val list = withContext(Dispatchers.IO) {
                runCatching { WclLoaderUpgrade.targets(host.ctx, game) }
            }.getOrElse {
                return@launch host.showAlert("获取版本失败", it.message ?: "网络连接失败，请稍后重试。")
            }
            if (list.isEmpty()) return@launch host.showAlert("修改", "Fabric 暂不支持 Minecraft $game。")
            val shown = list.take(80)
            val labels = shown.mapIndexed { i, v ->
                buildString {
                    append(v.version)
                    if (i == 0) append("（最新）")
                    if (v.version == info.loaderVersion) append("（当前）")
                }
            }
            val current = shown.indexOfFirst { it.version == info.loaderVersion }
            host.showChoices("选择 Fabric Loader 版本", labels, current) { pos ->
                val target = shown[pos].version
                if (target == info.loaderVersion) {
                    host.showAlert("修改", "当前已是 Fabric Loader $target。")
                    return@showChoices
                }
                host.confirm(
                    "修改 $versionId？",
                    "Fabric Loader ${info.loaderVersion} → $target\n\n仅替换加载器文件和版本配置，修改前会备份配置（.json.bak）。Mod 可能需要与加载器版本匹配，修改完成后请先进入游戏测试。",
                    "修改",
                ) { host.upgradeLoader(versionId, target) }
            }
        }
    }

    private fun addLauncherGroup(host: Host, column: LinearLayout, refresh: () -> Unit) {
        val ctx = host.ctx
        val prefs = ctx.getSharedPreferences(PREFS_LAUNCHER, Context.MODE_PRIVATE)
        val card = card(host)

        val langLabels = languageLabels(ctx)
        val langIdx = WclLocale.getLanguage(ctx).coerceIn(0, langLabels.lastIndex)
        addRow(host, card, "语言", langLabels[langIdx]) {
            host.showChoices("语言", langLabels, langIdx) { pos ->
                if (pos != WclLocale.getLanguage(ctx)) {
                    WclLocale.changeLanguage(ctx, pos)
                    ctx.recreate()
                }
            }
        }

        val defaultName = ctx.getString(R.string.app_name)
        val currentName = prefs.getString("custom_launcher_name", defaultName) ?: defaultName
        addRow(host, card, "启动器名称", currentName) {
            host.showInput("启动器名称", currentName, defaultName) { text ->
                val name = text.trim().ifEmpty { defaultName }
                prefs.edit().putString("custom_launcher_name", name).apply()
                host.applyLauncherTitle(name)
                refresh()
            }
        }

        val sourceValues = listOf(
            WclShellSettings.SRC_DEFAULT, WclShellSettings.SRC_OFFICIAL, WclShellSettings.SRC_MIRROR,
        )
        val sourceLabels = listOf("自动", "官方", "BMCLAPI 镜像")
        val sourceIdx = sourceValues.indexOf(WclShellSettings.fileDownloadSource(ctx)).coerceAtLeast(0)
        addRow(host, card, "下载源", sourceLabels[sourceIdx], "自动：优先使用镜像（速度更快），镜像无法连接时使用官方源") {
            if (WclTasks.busy) {
                host.showAlert("下载源", "当前有下载任务正在进行，请在完成后再修改。")
                return@addRow
            }
            host.showChoices("下载源", sourceLabels, sourceIdx) { pos ->
                WclShellSettings.setFileDownloadSource(ctx, sourceValues[pos])
                // 下次使用时按新的下载源重新打开
                WclCoreBridge.close()
                refresh()
            }
        }

        addRow(host, card, "录音权限", "申请", "游戏内语音类 Mod 需要此权限") {
            host.requestAudioPermission()
        }
        column.addView(card)
    }

    private fun addAdvancedGroup(host: Host, column: LinearLayout, refresh: () -> Unit) {
        val ctx = host.ctx
        val advanced = card(host)
        addTextSetting(host, advanced, "JVM 参数", WclShellSettings.javaArgs(ctx), "-XX:+UseG1GC", false, refresh) {
            WclShellSettings.setJavaArgs(ctx, it)
        }
        addTextSetting(host, advanced, "游戏参数", WclShellSettings.minecraftArgs(ctx), "--demo", false, refresh) {
            WclShellSettings.setMinecraftArgs(ctx, it)
        }
        addTextSetting(host, advanced, "环境变量", WclShellSettings.envText(ctx), "每行一条 KEY=VALUE", true, refresh) {
            WclShellSettings.setEnvText(ctx, it)
        }
        column.addView(advanced)
    }

    private fun addGameGroup(host: Host, column: LinearLayout, refresh: () -> Unit) {
        val ctx = host.ctx
        val card = card(host)

        val total = WclMemory.getTotalDeviceMemoryMb(ctx)
        val suggest = WclMemory.findBestRamAllocationMb(ctx)
        val memoryHint = "设备内存约 ${total}MB，建议 ${suggest}MB"
        addRow(host, card, "默认内存", "${WclShellSettings.maxMemoryMb(ctx)} MB", memoryHint) {
            editMemory(host, "默认内存", null, total, refresh)
        }
        addRow(host, card, "当前版本的设置", "打开", "版本内存、修改加载器、Mod 管理、删除") {
            val id = runCatching { WclDirectLaunch.resolveInstalledVersionId(ctx) }.getOrNull()
            if (id.isNullOrEmpty()) host.showAlert("版本设置", "暂无已安装的版本。") else host.openVersionSettings(id)
        }

        val rendererLabel = WclRendererCatalog.label(WclRendererCatalog.selectedId(ctx))
        addRow(host, card, "渲染器", rendererLabel) { host.openRendererPage() }

        val javaValues = listOf("Auto") + WclJreSupport.BUNDLED_JRE_IDS
        val javaLabels = listOf("自动") + WclJreSupport.BUNDLED_JRE_IDS.map { "Java ${it.removePrefix("jre")}" }
        val javaIdx = javaValues.indexOf(WclShellSettings.java(ctx)).coerceAtLeast(0)
        addRow(host, card, "Java 版本", javaLabels[javaIdx], "通常选择自动；选择不当可能导致启动失败") {
            host.showChoices("Java 版本", javaLabels, javaIdx) { pos ->
                WclShellSettings.setJava(ctx, javaValues[pos])
                refresh()
            }
        }

        val server = WclShellSettings.serverIp(ctx)
        addRow(host, card, "自动进入服务器", server.ifEmpty { "不进入" }, "启动游戏后直接连接") {
            host.showInput("服务器地址", server, "地址:端口，留空则不进入") { text ->
                val address = text.trim()
                if (address.isNotEmpty() && JoinServer.parse(address) == null) {
                    host.showAlert("无法保存", "服务器地址格式不正确，应为“地址”或“地址:端口”")
                } else {
                    WclShellSettings.setServerIp(ctx, address)
                    refresh()
                }
            }
        }

        addDivider(host, card)
        addSwitchRow(
            host, card, "版本隔离",
            "每个版本使用独立的存档和设置（加载器版本始终隔离）",
            WclShellSettings.isolateGameDir(ctx),
        ) { checked ->
            WclShellSettings.setIsolateGameDir(ctx, checked)
        }
        addDivider(host, card)
        addSwitchRow(
            host, card, "自动设置游戏中文",
            "首次启动时将游戏语言设为简体中文；已设置过语言的不会被修改",
            WclShellSettings.autoChinese(ctx),
        ) { checked ->
            WclShellSettings.setAutoChinese(ctx, checked)
        }
        addDivider(host, card)

        addSwitchRow(
            host, card, "画面延伸到刘海",
            "游戏画面延伸至挖孔或刘海区域两侧",
            WclTheme.fullscreen(ctx),
        ) { checked ->
            WclTheme.setFullscreen(ctx, checked)
        }
        column.addView(card)
    }

    private fun addTextSetting(
        host: Host,
        parent: LinearLayout,
        title: String,
        current: String,
        hintText: String,
        multiLine: Boolean,
        refresh: () -> Unit,
        save: (String) -> Unit,
    ) {
        val summary = current.replace('\n', ' ').let { if (it.length > 18) it.take(18) + "…" else it }
        addRow(host, parent, title, summary.ifEmpty { "未设置" }) {
            host.showInput(title, current, hintText, multiLine = multiLine) {
                save(it)
                refresh()
            }
        }
    }

    private fun editMemory(host: Host, title: String, versionId: String?, total: Int, refresh: () -> Unit) {
        val ctx = host.ctx
        val hintText = if (versionId == null) "不少于 256 MB" else "不少于 256 MB，留空则沿用默认值"
        val current = if (versionId == null || WclShellSettings.hasVersionMemory(ctx, versionId)) {
            WclShellSettings.maxMemoryMb(ctx, versionId).toString()
        } else {
            ""
        }
        host.showInput("$title（MB）", current, hintText, numeric = true) { text ->
            if (versionId != null && text.isBlank()) {
                WclShellSettings.clearVersionMemory(ctx, versionId)
                refresh()
                return@showInput
            }
            val value = text.trim().toIntOrNull()
            if (value == null || value < 256) {
                host.showAlert("无法保存", "内存必须是不小于 256 的整数（MB）")
                return@showInput
            }
            WclShellSettings.setMaxMemoryMb(ctx, minOf(value, maxOf(256, total)), versionId)
            WclShellSettings.setAutoMemory(ctx, false, versionId)
            refresh()
        }
    }

    private fun openGameDir(host: Host) {
        val path = WclPaths.EXTERNAL_ROOT
        val relative = path.removePrefix("/storage/emulated/0/")
        val uri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents", "primary:$relative",
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
        try {
            host.ctx.startActivity(intent)
        } catch (t: Exception) {
            Log.w(TAG, "open game dir", t)
            host.showAlert("游戏目录", "未找到可打开文件夹的应用，请在文件管理器中进入：\n$path")
        }
    }

    private fun clearCache(host: Host) {
        if (WclTasks.busy) {
            host.showAlert("清除缓存", "当前有下载任务正在进行，请在完成后再清除。")
            return
        }
        host.uiScope.launch {
            val freed = withContext(Dispatchers.IO) {
                var bytes = 0L
                host.ctx.cacheDir.listFiles()?.forEach { entry ->
                    val size = entry.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
                    if (entry.deleteRecursively()) bytes += size
                }
                bytes
            }
            host.showAlert("清除缓存", "已清理 ${"%.1f".format(freed / 1048576.0)} MB 临时文件。版本和存档不受影响。")
        }
    }

    private fun exportLogs(host: Host) {
        host.uiScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                try {
                    val logDir = File(WclPaths.androidLayout().logDir)
                    logDir.mkdirs()
                    val prefix = "wcl-exported-logs-"
                    // 没有“全部文件访问”权限时无法写入公共目录，改用应用自身目录，以保证至少可以导出
                    val outDir = if (logDir.isDirectory && logDir.canWrite()) logDir
                    else File(host.ctx.getExternalFilesDir(null) ?: host.ctx.filesDir, "logs").also { it.mkdirs() }
                    val out = File(
                        outDir,
                        prefix + LocalDateTime.now()
                            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH-mm-ss")) + ".log",
                    )
                    val logs = logDir.listFiles()
                        ?.filter { it.isFile && !it.name.startsWith(prefix) }
                        ?.sortedBy { it.name }.orEmpty()
                    val secrets = WclAuthlibStore.list(host.ctx).flatMap { listOf(it.accessToken, it.clientToken) } +
                        WclMicrosoftStore.list(host.ctx).flatMap { listOf(it.accessToken, it.refreshToken) }
                    out.bufferedWriter().use { writer ->
                        writer.appendLine("WCL ${host.aboutText()}")
                        writer.appendLine("Android ${Build.VERSION.RELEASE} / ${Build.MANUFACTURER} ${Build.MODEL} / ${Build.SUPPORTED_ABIS.firstOrNull()}")
                        if (logs.isEmpty()) writer.appendLine("(暂无日志文件)")
                        logs.forEach { file ->
                            writer.appendLine()
                            writer.appendLine("===== ${file.name} =====")
                            writer.appendLine(LogRedactor.redact(tail(file), secrets))
                        }
                        // 应用自身的 logcat（无需任何权限），即使游戏目录无权限也能查看安装 / 启动的报错
                        writer.appendLine()
                        writer.appendLine("===== logcat（本应用，最近 3000 行）=====")
                        val logcat = runCatching {
                            val proc = ProcessBuilder("logcat", "-d", "-t", "3000").redirectErrorStream(true).start()
                            proc.inputStream.bufferedReader().readText().also { proc.waitFor() }
                        }.getOrElse { "(读取 logcat 失败：${it.message})" }
                        writer.appendLine(LogRedactor.redact(logcat, secrets))
                        writer.appendLine()
                        writer.appendLine("全部文件访问：${WclStorageAccess.hasAccess(host.ctx)}")
                    }
                    if (outDir == logDir) "已导出到：\n${out.absolutePath}"
                    else "未获得“全部文件访问”权限，已导出到应用私有目录：\n${out.absolutePath}\n\n建议先在系统设置中为本应用开启“允许管理所有文件”，否则无法查看游戏日志，也无法安装。"
                } catch (t: Throwable) {
                    Log.e(TAG, "export logs", t)
                    "导出失败：${t.javaClass.simpleName}: ${t.message}"
                }
            }
            host.showAlert("导出日志", outcome)
        }
    }

    /** 日志可能很大，仅取末尾 [LOG_TAIL] 字节。 */
    private fun tail(file: File): String = RandomAccessFile(file, "r").use { raf ->
        val start = (raf.length() - LOG_TAIL).coerceAtLeast(0)
        raf.seek(start)
        val bytes = ByteArray((raf.length() - start).toInt())
        raf.readFully(bytes)
        String(bytes, Charsets.UTF_8)
    }

    private fun showTextAsset(host: Host, title: String, asset: String) {
        host.uiScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { host.ctx.assets.open(asset).bufferedReader().use { it.readText() } }
                    .getOrElse { "读取失败：${it.message}" }
            }
            host.showAlert(title, text)
        }
    }

    fun requestAudio(activity: android.app.Activity, requestCode: Int) {
        val granted = ContextCompat.checkSelfPermission(
            activity, Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            Toast.makeText(activity, "已授予录音权限", Toast.LENGTH_SHORT).show()
            return
        }
        if (ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)) {
            ActivityCompat.requestPermissions(
                activity, arrayOf(Manifest.permission.RECORD_AUDIO), requestCode,
            )
            return
        }
        ActivityCompat.requestPermissions(
            activity, arrayOf(Manifest.permission.RECORD_AUDIO), requestCode,
        )
    }

    fun openAppDetails(activity: android.app.Activity) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            intent.data = Uri.fromParts("package", activity.packageName, null)
            activity.startActivity(intent)
        } catch (t: Throwable) {
            Log.e(TAG, "open app details", t)
            Toast.makeText(activity, "无法打开系统权限页：${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun languageLabels(ctx: Context): List<String> = listOf(
        ctx.getString(R.string.settings_launcher_language_system),
        ctx.getString(R.string.settings_launcher_language_english),
        ctx.getString(R.string.settings_launcher_language_simplified_chinese),
        ctx.getString(R.string.settings_launcher_language_russian),
        ctx.getString(R.string.settings_launcher_language_brazilian_portuguese),
        ctx.getString(R.string.settings_launcher_language_persian),
        ctx.getString(R.string.settings_launcher_language_ukrainian),
        ctx.getString(R.string.settings_launcher_language_german),
        ctx.getString(R.string.settings_launcher_language_traditional_chinese_hk),
        ctx.getString(R.string.settings_launcher_language_japanese),
        ctx.getString(R.string.settings_launcher_language_turkish),
        ctx.getString(R.string.settings_launcher_language_traditional_chinese_tw),
    )

    private fun pageTitle(host: Host, title: String): TextView =
        TextView(host.ctx).apply {
            text = title
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF111111.toInt())
            setPadding(host.dp(4), host.dp(4), host.dp(4), host.dp(10))
        }

    private fun sectionHeader(host: Host, title: String): TextView =
        TextView(host.ctx).apply {
            text = title
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF555555.toInt())
            setPadding(host.dp(6), host.dp(16), host.dp(6), host.dp(8))
        }

    private fun status(host: Host, text: String): TextView =
        TextView(host.ctx).apply {
            this.text = text
            textSize = 14f
            setTextColor(0xFF333333.toInt())
            setPadding(host.dp(4), host.dp(8), host.dp(4), host.dp(8))
        }

    private fun label(host: Host, text: String, bold: Boolean = false): TextView =
        TextView(host.ctx).apply {
            this.text = text
            textSize = 15f
            setTextColor(0xFF111111.toInt())
            if (bold) setTypeface(null, Typeface.BOLD)
        }

    private fun hint(host: Host, text: String): TextView =
        TextView(host.ctx).apply {
            this.text = text
            textSize = 12f
            setTextColor(0xFF666666.toInt())
            setPadding(0, host.dp(2), 0, host.dp(4))
        }

    private fun card(host: Host): LinearLayout =
        LinearLayout(host.ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.wcl_dl_card_bg)
            setPadding(host.dp(12), host.dp(6), host.dp(12), host.dp(6))
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            lp.bottomMargin = host.dp(8)
            layoutParams = lp
        }

    private fun addDivider(host: Host, parent: LinearLayout) {
        parent.addView(
            View(host.ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, host.dp(1),
                ).also { it.setMargins(0, host.dp(2), 0, host.dp(2)) }
                setBackgroundColor(0x22000000)
            },
        )
    }

    private fun addSwitchRow(
        host: Host,
        parent: LinearLayout,
        title: String,
        desc: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ) {
        val row = LinearLayout(host.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(host.dp(4), host.dp(8), host.dp(4), host.dp(8))
        }
        val texts = LinearLayout(host.ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(label(host, title, bold = true))
        texts.addView(hint(host, desc))
        row.addView(texts)
        row.addView(
            SwitchCompat(host.ctx).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
            },
        )
        parent.addView(row)
    }

    private fun addActionRow(
        host: Host,
        parent: LinearLayout,
        title: String,
        desc: String,
        onClick: () -> Unit,
    ) {
        val row = LinearLayout(host.ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.dp(4), host.dp(8), host.dp(4), host.dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        row.addView(label(host, title, bold = true))
        row.addView(hint(host, desc))
        parent.addView(row)
    }

    /** 一行设置：左侧为名称和说明，右侧为当前值；自带与上一行之间的分隔线。 */
    private fun addRow(
        host: Host,
        parent: LinearLayout,
        title: String,
        value: String,
        desc: String? = null,
        onClick: () -> Unit,
    ) {
        if (parent.childCount > 0) addDivider(host, parent)
        val row = LinearLayout(host.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(host.dp(4), host.dp(8), host.dp(4), host.dp(8))
            minimumHeight = host.dp(44)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        val texts = LinearLayout(host.ctx).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(host, title, bold = true))
        if (desc != null) texts.addView(hint(host, desc))
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(
            TextView(host.ctx).apply {
                text = "$value  ›"
                textSize = 14f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.END
                maxWidth = host.dp(180)
                setTextColor(0xFF333333.toInt())
                setPadding(host.dp(8), 0, 0, 0)
            },
        )
        parent.addView(row)
    }

    /** 只读信息行：无点击和箭头，返回右侧数值控件以便异步更新。 */
    private fun addInfoRow(host: Host, parent: LinearLayout, title: String, value: String, desc: String? = null): TextView {
        if (parent.childCount > 0) addDivider(host, parent)
        val row = LinearLayout(host.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(host.dp(4), host.dp(8), host.dp(4), host.dp(8))
            minimumHeight = host.dp(44)
        }
        val texts = LinearLayout(host.ctx).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(host, title, bold = true))
        if (desc != null) texts.addView(hint(host, desc))
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valueView = TextView(host.ctx).apply {
            text = value
            textSize = 14f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.END
            maxWidth = host.dp(220)
            setTextColor(0xFF333333.toInt())
            setPadding(host.dp(8), 0, 0, 0)
        }
        row.addView(valueView)
        parent.addView(row)
        return valueView
    }
}
