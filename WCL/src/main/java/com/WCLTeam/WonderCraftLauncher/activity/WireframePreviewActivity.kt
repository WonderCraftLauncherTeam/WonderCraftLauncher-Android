package com.WCLTeam.WonderCraftLauncher.activity

import com.WCLTeam.WonderCraftLauncher.util.WclCrashReport
import com.WCL.launcher.core.version.VersionRemoval
import android.content.ClipboardManager
import android.content.ClipData
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.LoaderChoice
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.LoaderKind
import java.io.File
import android.os.Environment
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import com.WCL.launcher.core.mods.ContentType
import com.WCL.launcher.core.mods.ModSummary
import com.WCL.launcher.core.mods.ModFile
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclModBridge
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclRendererMismatch
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclModpackBridge
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.InstalledMod
import kotlinx.coroutines.CancellationException
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import android.content.Context
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclAnim
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclShellPages
import com.WCLTeam.WonderCraftLauncher.util.WclInstalledVersions
import com.WCLTeam.WonderCraftLauncher.util.WclOfficialInstall
import com.WCLTeam.WonderCraftLauncher.util.WclIntents
import com.WCLTeam.WonderCraftLauncher.util.WclLocale
import com.WCLTeam.WonderCraftLauncher.util.WclMemory
import com.WCLTeam.WonderCraftLauncher.util.WclTheme
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.runBlocking
import com.WCLTeam.WonderCraftLauncher.util.WclTasks
import com.WCLTeam.WonderCraftLauncher.util.WclInstallSteps
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclDownloadListPage
import android.widget.Toast
import com.WCLTeam.WonderCraftLauncher.R
import com.WCL.launcher.core.version.formatManifestFetchUserMessage
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclCoreBridge
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclDirectLaunch
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclInstallerBridge
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclLoaderUpgrade
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclAccountDialogs
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclAuthlibBridge
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclAuthlibStore
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclMicrosoftBridge
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclMicrosoftStore
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclOfflineAccountStore
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclRendererCatalog
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclRendererInfo
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclShellSettings
import com.WCLTeam.WonderCraftLauncher.util.LegalAgreement
import com.WCLTeam.WonderCraftLauncher.util.WclFirstRun
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * WCL 外壳主界面：渲染器页对接外壳侧目录与下载安装源。
 *
 * 冷启动旁路 A14–A17 handoff；左下角参照 PCL 单按钮：无版本时仅显示「下载游戏」并进入下载页，
 * 有版本时仅显示「启动游戏」，通过 WclDirectLaunch 组装启动包（本阶段不启动 JVM）。
 * 底栏仅在 Page.Home 且无覆盖层时显示。主题继承自 AppCompat，供直接启动 TaskDialog 使用。
 * 右栏「下载」→ Page.Download（游戏下载页）；请勿与渲染器左栏「下载新渲染器」混淆。
 */
class WireframePreviewActivity : AppCompatActivity() {

    private var page: Page = Page.Home
    private var leftTab: LeftTab = LeftTab.Existing
    private var selectedRendererId: String? = null
    /** 用户是否已有持久化的选中项（手动选择或首次识别写入）；已有时自动识别不予覆盖 */
    private var hasPersistedSelection: Boolean = false

    private lateinit var homeContent: View
    private lateinit var rendererPanel: View
    private lateinit var launchTitle: TextView
    private lateinit var versionLabel: TextView
    private lateinit var rendererValue: TextView

    private lateinit var menuExisting: TextView
    private lateinit var menuDownload: TextView
    private lateinit var rendererListScroll: ScrollView
    private lateinit var rendererList: LinearLayout
    private lateinit var downloadPanel: View
    private lateinit var installGithub: View
    private lateinit var installNetdisk: View

    private lateinit var gameDownloadPanel: View
    private lateinit var tasksPanel: LinearLayout
    private lateinit var downloadList: WclDownloadListPage
    private lateinit var settingsPanel: View
    private lateinit var settingsBody: LinearLayout
    private lateinit var morePanel: View
    private lateinit var moreBody: LinearLayout
    private lateinit var versionSelectPanel: View
    private lateinit var versionSelectBody: LinearLayout
    private lateinit var versionSettingsPanel: View
    private lateinit var versionSettingsBody: LinearLayout
    private lateinit var mainBg: ImageView
    private lateinit var btnLaunch: View
    private lateinit var btnDownload: View
    private lateinit var btnSettings: View
    private lateinit var btnMore: View
    private lateinit var bottomBar: View
    private lateinit var bottomStart: View
    private lateinit var bottomLaunch: View
    private var bottomBarRule: View? = null
    private var bottomLeftDivider: View? = null
    /** 右栏高亮项：settings / more；与 Page 叠加使用 */
    private var railHighlight: String? = null

    private var downloadCat: DownloadCat = DownloadCat.Vanilla
    private val downloadCatViews = mutableMapOf<DownloadCat, View>()

    /** 原版 catalog 缓存（PCLCE：最新正式版 + 条件快照；四类列表均可安装） */
    private var latestReleaseId: String? = null
    private var latestSnapshotId: String? = null
    private var cachedReleaseRows: List<Pair<String, String>> = emptyList() // id to lore/time
    private var cachedSnapshotRows: List<Pair<String, String>> = emptyList()
    private var cachedFoolRows: List<Pair<String, String>> = emptyList()
    private var cachedAncientRows: List<Pair<String, String>> = emptyList()
    private var catalogJob: Job? = null
    private var launchJob: Job? = null

    private lateinit var usernameView: TextView
    private lateinit var startSub: TextView
    private var launchInFlight: Boolean = false
    private var shellOverlay: FrameLayout? = null

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var detectJob: Job? = null
    private var pageAnimToken: Int = 0

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(WclLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val t0 = SystemClock.elapsedRealtime()
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawableResource(R.color.wireframe_chrome_yellow)
        setContentView(R.layout.activity_wireframe_preview)
        WclTheme.setup(applicationContext)
        WclDirectLaunch.loadPathsQuietly(this)
        Log.i(TAG, "shell setContentView +${SystemClock.elapsedRealtime() - t0}ms")

        homeContent = findViewById(R.id.wcl_home_content)
        rendererPanel = findViewById(R.id.wcl_renderer_panel)
        launchTitle = findViewById(R.id.wcl_bottom_launch_title)
        versionLabel = findViewById(R.id.wcl_version_label)
        rendererValue = findViewById(R.id.wcl_renderer_value)

        menuExisting = findViewById(R.id.wcl_renderer_menu_existing)
        menuDownload = findViewById(R.id.wcl_renderer_menu_download)
        rendererListScroll = findViewById(R.id.wcl_renderer_list_scroll)
        rendererList = findViewById(R.id.wcl_renderer_list)
        downloadPanel = findViewById(R.id.wcl_renderer_download_panel)
        installGithub = findViewById(R.id.wcl_renderer_install_github)
        installNetdisk = findViewById(R.id.wcl_renderer_install_netdisk)

        usernameView = findViewById(R.id.wcl_username)
        refreshUsername()

        mainBg = findViewById(R.id.wcl_main_bg)
        gameDownloadPanel = findViewById(R.id.wcl_download_panel)
        tasksPanel = findViewById(R.id.wcl_tasks_panel)
        downloadList = WclDownloadListPage(tasksPanel)
        settingsBody = findViewById(R.id.wcl_settings_panel)
        settingsPanel = settingsBody
        moreBody = findViewById(R.id.wcl_more_panel)
        morePanel = moreBody
        versionSelectPanel = findViewById(R.id.wcl_version_select_panel)
        versionSelectBody = findViewById(R.id.wcl_version_select_body)
        versionSettingsBody = findViewById(R.id.wcl_version_settings_panel)
        versionSettingsPanel = versionSettingsBody
        applySavedLauncherTitle()
        WclFirstRun.maybeShow(this)
        com.WCLTeam.WonderCraftLauncher.util.WclGuide.maybeShow(this)
        btnLaunch = findViewById(R.id.wcl_btn_launch)
        btnDownload = findViewById(R.id.wcl_btn_download)
        btnSettings = findViewById(R.id.wcl_btn_settings)
        btnMore = findViewById(R.id.wcl_btn_more)
        bottomBar = findViewById(R.id.wcl_bottom_bar)
        bottomBarRule = findViewById(R.id.wcl_bottom_bar_rule)
        bottomStart = findViewById(R.id.wcl_bottom_start)
        bottomLaunch = findViewById(R.id.wcl_bottom_launch)
        bottomLeftDivider = findViewById(R.id.wcl_bottom_left_divider)

        btnLaunch.setOnClickListener {
            Log.i(TAG, "tap: 右栏启动 → Page.Home")
            showPage(Page.Home)
        }
        btnDownload.setOnClickListener {
            Log.i(TAG, "tap: 右栏下载 → Page.Download")
            showPage(Page.Download)
        }
        btnSettings.setOnClickListener {
            Log.i(TAG, "tap: 右栏设置 → Page.Settings")
            showPage(Page.Settings)
        }
        btnMore.setOnClickListener {
            Log.i(TAG, "tap: 右栏更多 → Page.More")
            showPage(Page.More)
        }
        btnDownload.setOnLongClickListener {
            Log.i(TAG, "long press: 下载 → 下载列表")
            showPage(Page.Downloads)
            true
        }
        findViewById<View>(R.id.wcl_user_card).setOnClickListener {
            Log.i(TAG, "tap: 用户卡 → 账户")
            WclAccountDialogs(this, onOffline = { showOfflineAccountDialog() }, onChanged = { refreshUsername() })
                .showMenu()
        }
        startSub = findViewById(R.id.wcl_bottom_start_sub)
        bottomStart.setOnClickListener {
            Log.i(TAG, "tap: 底栏启动游戏 → WclDirectLaunch")
            startMinecraftFromHome()
        }
        bindDownloadPage()
        hideUnavailableDownloadEntries()
        refreshLaunchBarStatus()

        menuExisting.setOnClickListener {
            Log.i(TAG, "tap: 选择已有的渲染器 → LeftTab.Existing")
            selectLeftTab(LeftTab.Existing)
        }
        menuDownload.setOnClickListener {
            Log.i(TAG, "tap: 下载新渲染器 → LeftTab.Download")
            selectLeftTab(LeftTab.Download)
            showRendererInstallDialog()
        }

        installGithub.setOnClickListener {
            Log.i(TAG, "tap: 从 Github 安装渲染器插件")
            WclIntents.openLink(this, RENDERER_GITHUB_URL)
        }
        installNetdisk.setOnClickListener {
            Log.i(TAG, "tap: 从网盘安装渲染器插件")
            WclIntents.openLink(this, RENDERER_NETDISK_URL)
        }
        findViewById<View>(R.id.wcl_bottom_renderer).setOnClickListener {
            if (page == Page.Renderer) {
                Log.i(TAG, "tap: 渲染器 → toggle close Home")
                showPage(Page.Home)
            } else {
                Log.i(TAG, "tap: 渲染器 → page RendererSelect")
                showPage(Page.Renderer)
            }
        }
        bottomLaunch.setOnClickListener {
            Log.i(TAG, "tap: 底栏下载游戏 → Page.Download")
            showPage(Page.Download)
        }
        findViewById<View>(R.id.wcl_bottom_version_settings).setOnClickListener {
            Log.i(TAG, "tap: 底栏版本设置 → Page.VersionSettings")
            WclShellPages.versionSettingsId = null
            showPage(Page.VersionSettings)
        }
        findViewById<View>(R.id.wcl_bottom_version_select).setOnClickListener {
            Log.i(TAG, "tap: 底栏版本选择 → Page.VersionSelect")
            showPage(Page.VersionSelect)
        }

        // 冷启动：先读取持久化数据，再加载列表（禁止直接取 first）
        WclRendererCatalog.refreshPlugins(this)
        ensureRenderersLoaded()
        rebuildRendererList()
        refreshLeftTabUi()
        refreshRendererSelectionUi()

        // 初始状态：主页可见，渲染器/下载面板隐藏且 alpha=1（动画前复位）
        rendererPanel.visibility = View.GONE
        rendererPanel.alpha = 1f
        gameDownloadPanel.visibility = View.GONE
        gameDownloadPanel.alpha = 1f
        homeContent.visibility = View.VISIBLE
        homeContent.alpha = 1f
        showPage(Page.Home, animate = false)
        setupBackNavigation()
        playStartupAnimation()
        Log.i(TAG, "shell ready +${SystemClock.elapsedRealtime() - t0}ms (renderer persist/autodetect)")
    }

    override fun onResume() {
        super.onResume()
        WclFirstRun.maybeShow(this)
        com.WCLTeam.WonderCraftLauncher.util.WclGuide.maybeShow(this)
        if (!::rendererList.isInitialized) return
        if (page == Page.Downloads) downloadList.start()
        showCrashIfAny()
        WclRendererCatalog.refreshPlugins(this)
        ensureRenderersLoaded()
        rebuildRendererList()
        refreshRendererSelectionUi()
        refreshUsername()
        refreshLaunchBarStatus()
        Log.i(TAG, "onResume refreshed renderer catalog size=${WclRendererCatalog.list().size}")
    }

    override fun onDestroy() {
        detectJob?.cancel()
        catalogJob?.cancel()
        launchJob?.cancel()
        WclCoreBridge.setProgressSink(null)
        uiScope.cancel()
        super.onDestroy()
    }

    private fun prefs() =
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * 以 Prefs 为唯一数据源：读取 wcl_renderer_prefs/selected_renderer_id。
     */
    private fun loadPersistedRendererId(): String? {
        val fromPrefs = WclRendererCatalog.selectedId(this)
        if (!fromPrefs.isNullOrBlank()) {
            Log.i(TAG, "loadPersisted from Prefs $KEY_RENDERER_ID=$fromPrefs")
            return fromPrefs
        }
        return null
    }


    private fun persistRendererId(id: String, fromUser: Boolean) {
        // Prefs 使用 commit() 以保证进程终止前完成写入；不得仅使用 apply
        val ok = prefs().edit().putString(KEY_RENDERER_ID, id).commit()
        Log.i(TAG, "persist Prefs $KEY_RENDERER_ID=$id commit=$ok fromUser=$fromUser")
        try {
            WclRendererCatalog.persist(this, id)
            Log.i(TAG, "persist renderer=$id (shell prefs)")
        } catch (t: Throwable) {
            Log.i(TAG, "persist Prefs-only ($KEY_RENDERER_ID=$id); VS 未就绪: ${t.javaClass.simpleName}")
        }
        hasPersistedSelection = true
    }

    private fun ensureRenderersLoaded() {
        if (selectedRendererId == null) {
            val prefsHas = prefs().contains(KEY_RENDERER_ID) &&
                !prefs().getString(KEY_RENDERER_ID, null).isNullOrBlank()
            val persisted = loadPersistedRendererId()
            if (!persisted.isNullOrBlank() &&
                WclRendererCatalog.list().any { it.id == persisted }
            ) {
                selectedRendererId = persisted
                // 仅当 Prefs 中存在有效选中项时视为用户已选；VS 默认回退值不计入
                hasPersistedSelection = prefsHas
            } else if (!persisted.isNullOrBlank()) {
                // 已持久化但不在当前列表：保留标记，待列表刷新；不以 first() 覆盖已保存的选择
                selectedRendererId = persisted
                hasPersistedSelection = prefsHas
                Log.w(TAG, "persisted id=$persisted not in current list yet prefsHas=$prefsHas")
            }
            // 无持久化数据：保持 null，等待自动识别或用户选择；禁止直接取 first()
        }
    }

    private fun selectLeftTab(tab: LeftTab) {
        leftTab = tab
        refreshLeftTabUi()
    }

    private fun refreshLeftTabUi() {
        val selectedColor = 0xFF111111.toInt()
        val normalColor = 0xFF666666.toInt()
        fun style(tv: TextView, selected: Boolean) {
            tv.setTextColor(if (selected) selectedColor else normalColor)
            tv.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
        style(menuExisting, leftTab == LeftTab.Existing)
        style(menuDownload, leftTab == LeftTab.Download)

        when (leftTab) {
            LeftTab.Existing -> {
                rendererListScroll.visibility = View.VISIBLE
                downloadPanel.visibility = View.GONE
            }
            LeftTab.Download -> {
                rendererListScroll.visibility = View.GONE
                downloadPanel.visibility = View.VISIBLE
            }
        }
    }

    private fun rebuildRendererList() {
        rendererList.removeAllViews()
        val items = WclRendererCatalog.list()
        if (items.isEmpty()) {
            val empty = TextView(this).apply {
                text = "暂无可用渲染器"
                setTextColor(0xFF888888.toInt())
                textSize = 15f
                setPadding(dp(8), dp(16), dp(8), dp(16))
            }
            rendererList.addView(empty)
            return
        }
        // 已持久化但不在列表：不覆盖为 first()；无选中项且无持久化数据：保持 null
        if (selectedRendererId != null && items.none { it.id == selectedRendererId }) {
            if (!hasPersistedSelection) {
                selectedRendererId = null
            }
        }
        items.forEachIndexed { index, renderer ->
            val row = buildRendererRow(renderer)
            row.setOnClickListener {
                Log.i(TAG, "tap: renderer ${renderer.des} id=${renderer.id}")
                selectRenderer(renderer.id, fromUser = true)
            }
            rendererList.addView(row)
            if (index < items.lastIndex) {
                rendererList.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(1)
                    )
                    setBackgroundColor(0xFFCCCCCC.toInt())
                })
            }
        }
        refreshRendererSelectionUi()
    }

    private fun buildRendererRow(renderer: WclRendererInfo): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            isClickable = true
            isFocusable = true
            setPadding(dp(8), dp(8), dp(4), dp(8))
            tag = renderer.id
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val title = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f)
            text = renderer.des.ifEmpty { renderer.name }
            setTextColor(0xFF111111.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
        }
        val range = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f)
            gravity = Gravity.CENTER
            text = formatVersionRange(renderer)
            setTextColor(0xFF111111.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        val source = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f)
            gravity = Gravity.END
            text = renderer.name
            setTextColor(0xFF111111.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        row.addView(title)
        row.addView(range)
        row.addView(source)
        return row
    }

    private fun formatVersionRange(renderer: WclRendererInfo): String {
        val displayMax = renderer.maxMcVer
        return when {
            renderer.minMcVer.isNotEmpty() && displayMax.isNotEmpty() ->
                "适配 ${renderer.minMcVer}~$displayMax"
            renderer.minMcVer.isNotEmpty() -> "适配 >=${renderer.minMcVer}"
            displayMax.isNotEmpty() -> "适配 <=$displayMax"
            else -> "适配 所有版本"
        }
    }

    /**
     * @param fromUser 用户手动选择 → 立即写入存储
     * @param persist 自动识别首次写入时为 true；已有持久化数据时，识别路径传入 false
     */
    private fun selectRenderer(id: String, fromUser: Boolean, persist: Boolean = fromUser) {
        if (leftTab != LeftTab.Existing) {
            leftTab = LeftTab.Existing
            refreshLeftTabUi()
        }
        selectedRendererId = id
        if (persist) {
            persistRendererId(id, fromUser = fromUser)
        }
        refreshRendererSelectionUi()
        // 手动选择后自动切换回主页（选择完成即关闭；底栏渲染器按钮仍可再次开关）
        if (fromUser) {
            Log.i(TAG, "fromUser select → auto toggle Home")
            showPage(Page.Home)
        }
    }

    private fun refreshRendererSelectionUi() {
        val selectedBg = R.drawable.wcl_renderer_item_selected
        val id = selectedRendererId
        for (i in 0 until rendererList.childCount) {
            val child = rendererList.getChildAt(i)
            if (child is LinearLayout && child.tag is String) {
                val selected = child.tag == id
                if (selected) {
                    child.setBackgroundResource(selectedBg)
                } else {
                    child.background = null
                }
            }
        }
        val label = WclRendererCatalog.find(id)?.let {
            it.des.ifEmpty { it.name }
        } ?: "自动"
        rendererValue.text = label
        Log.i(TAG, "rendererValue=$label id=$id leftTab=$leftTab persisted=$hasPersistedSelection")
    }

    /** 渲染器插件：选择 Github 或网盘来源后打开对应链接 */
    private fun showRendererInstallDialog() {
        val netdisk = getString(R.string.settings_download_netdisk)
        showSafeDialog {
            setTitle(R.string.message_install_plugin)
            setItems(arrayOf("Github", netdisk)) { _, which ->
                WclIntents.openLink(
                    this@WireframePreviewActivity, when (which) {
                        0 -> RENDERER_GITHUB_URL
                        1 -> RENDERER_NETDISK_URL
                        else -> return@setItems
                    }
                )
            }
            setNegativeButton(android.R.string.cancel, null)
        }
    }

    /**
     * 进入渲染器页时自动执行：切换至已安装列表并显示已保存的选择。
     */
    private fun runAutoDetect() {
        selectLeftTab(LeftTab.Existing)
        // 识别相关 Toast 均不显示：检测中/保留建议/成功建议/失败仅输出 Log
        Log.i(TAG, "autodetect: start (silent, no detecting toast)")
        detectJob?.cancel()
        detectJob = uiScope.launch {
            ensureRenderersLoaded()
            if (hasPersistedSelection && !selectedRendererId.isNullOrBlank()) {
                Log.i(TAG, "autodetect skip overwrite (persisted=$selectedRendererId)")
                return@launch
            }
            // 不代用户保存默认值：一旦保存将覆盖按游戏版本的自动选择
        }
    }

    private fun showPage(target: Page, animate: Boolean = true) {
        dismissShellOverlay()
        if (page == target && animate) {
            if (target == Page.Renderer) {
                ensureRenderersLoaded()
                rebuildRendererList()
                refreshLeftTabUi()
                refreshRendererSelectionUi()
                runAutoDetect()
            } else if (target == Page.Downloads) {
                downloadList.start()
            } else if (target == Page.Settings) {
                WclShellPages.fillSettings(shellHost(), settingsBody)
            } else if (target == Page.More) {
                WclShellPages.fillMore(shellHost(), moreBody)
            } else if (target == Page.VersionSelect) {
                WclShellPages.fillVersionSelect(shellHost(), versionSelectBody)
            } else if (target == Page.VersionSettings) {
                WclShellPages.fillVersionSettings(shellHost(), versionSettingsBody)
            }
            refreshLaunchBarStatus()
            refreshRightRailUi()
            refreshBottomBarVisibility()
            Log.i(TAG, "showPage=$target (same)")
            return
        }
        val from = page
        page = target
        refreshLaunchBarStatus()
        refreshRightRailUi()
        refreshBottomBarVisibility()

        when (target) {
            Page.Home -> {
                hideShellPages()
                hideAllPanelsInstant(keep = "home", animateFrom = from, animate = animate)
            }
            Page.Renderer -> {
                hideShellPages()
                ensureRenderersLoaded()
                rebuildRendererList()
                refreshLeftTabUi()
                refreshRendererSelectionUi()
                if (animate && from == Page.Home) {
                    // 复用原主页↔渲染器的淡入淡出动画
                    gameDownloadPanel.visibility = View.GONE
                    gameDownloadPanel.alpha = 1f
                    animatePanelSwap(showHome = false)
                } else {
                    homeContent.visibility = View.GONE
                    homeContent.alpha = 1f
                    gameDownloadPanel.visibility = View.GONE
                    gameDownloadPanel.alpha = 1f
                    rendererPanel.alpha = 1f
                    rendererPanel.visibility = View.VISIBLE
                }
                runAutoDetect()
            }
            Page.Download -> {
                hideShellPages()
                refreshDownloadCatUi()
                mainBg.setImageResource(R.drawable.wcl_download_bg)
                if (animate && (from == Page.Home || from == Page.Renderer)) {
                    animateToDownload(from)
                } else {
                    homeContent.visibility = View.GONE
                    homeContent.alpha = 1f
                    rendererPanel.visibility = View.GONE
                    rendererPanel.alpha = 1f
                    gameDownloadPanel.alpha = 1f
                    gameDownloadPanel.visibility = View.VISIBLE
                }
                if (downloadCat == DownloadCat.Vanilla) {
                    refreshVanillaCatalog()
                }
            }
            Page.Downloads -> {
                showFullShellPage(tasksPanel)
                if (animate) WclAnim.enter(tasksPanel)
                downloadList.start()
            }
            Page.Settings -> {
                showFullShellPage(settingsPanel)
                if (animate) { WclAnim.enter(settingsPanel); WclAnim.arm() }
                WclShellPages.fillSettings(shellHost(), settingsBody)
            }
            Page.More -> {
                showFullShellPage(morePanel)
                if (animate) { WclAnim.enter(morePanel); WclAnim.arm() }
                WclShellPages.fillMore(shellHost(), moreBody)
            }
            Page.VersionSelect -> {
                showFullShellPage(versionSelectPanel)
                // 从“版本设置”返回：自左侧滑回；其它情况轻微竖直上移
                if (animate) {
                    WclAnim.enter(versionSelectPanel, fromXdp = if (from == Page.VersionSettings) -28 else 0)
                    WclAnim.arm()
                }
                WclShellPages.fillVersionSelect(shellHost(), versionSelectBody)
            }
            Page.VersionSettings -> {
                versionSettingsReturn = if (from == Page.VersionSelect) Page.VersionSelect else Page.Home
                showFullShellPage(versionSettingsPanel)
                // 进入子页面：自右侧滑入
                if (animate) {
                    WclAnim.enter(versionSettingsPanel, fromXdp = if (from == Page.VersionSelect) 28 else 0)
                    WclAnim.arm()
                }
                WclShellPages.fillVersionSettings(shellHost(), versionSettingsBody)
            }
        }
        // 从整页（设置/下载列表等）返回主页/渲染器/下载：目标面板同样淡入，不直接切换
        if (animate && from != target && from.isShellPage()) {
            when (target) {
                Page.Home -> WclAnim.enter(homeContent)
                Page.Renderer -> WclAnim.enter(rendererPanel)
                Page.Download -> WclAnim.enter(gameDownloadPanel)
                else -> {}
            }
        }
        if (target == Page.Downloads || target == Page.Settings || target == Page.More) {
            mainBg.setImageResource(R.drawable.wcl_download_bg)
        } else if (target != Page.Download) {
            mainBg.setImageResource(R.drawable.wcl_main_bg)
        }
        Log.i(TAG, "showPage=$target from=$from animate=$animate")
    }

    private fun Page.isShellPage() =
        this == Page.Downloads || this == Page.Settings || this == Page.More ||
            this == Page.VersionSelect || this == Page.VersionSettings

    /** 版本设置页的“上一级”：由版本选择进入时返回版本选择，其它入口（底栏）返回主页。 */
    private var versionSettingsReturn: Page = Page.Home

    /**
     * 返回上一级：先关闭覆盖的弹层；版本设置返回其来源页；其它页返回主页。
     * 已在主页时返回 false，交由系统处理（退出应用）。
     */
    private fun goBack(): Boolean {
        if (shellOverlay != null) {
            dismissShellOverlay()
            return true
        }
        return when (page) {
            Page.Home -> false
            Page.VersionSettings -> {
                WclShellPages.versionSettingsId = null
                showPage(versionSettingsReturn)
                true
            }
            else -> {
                showPage(Page.Home)
                true
            }
        }
    }

    private fun setupBackNavigation() {
        findViewById<View>(R.id.wcl_back)?.setOnClickListener { goBack() }
        onBackPressedDispatcher.addCallback(
            this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (!goBack()) finish()
                }
            },
        )
        refreshBottomBarVisibility()
    }

    /** 冷启动：主内容淡入，右侧按钮自右侧滑入，底栏自下方升起。 */
    private fun playStartupAnimation() {
        WclAnim.enter(homeContent)
        findViewById<View>(R.id.wcl_right_rail)?.let { WclAnim.enter(it, fromXdp = 24) }
        if (::bottomBar.isInitialized) WclAnim.enter(bottomBar, fromYdp = 18)
    }

    private val pressFeedback = WclAnim.PressFeedback { window.decorView }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        pressFeedback.onEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    private fun hideAllPanelsInstant(keep: String, animateFrom: Page, animate: Boolean) {
        if (keep == "home") {
            if (animate && animateFrom == Page.Renderer) {
                gameDownloadPanel.visibility = View.GONE
                gameDownloadPanel.alpha = 1f
                animatePanelSwap(showHome = true)
            } else if (animate && animateFrom == Page.Download) {
                animateFromDownloadToHome()
            } else {
                homeContent.animate().cancel()
                rendererPanel.animate().cancel()
                gameDownloadPanel.animate().cancel()
                homeContent.alpha = 1f
                homeContent.visibility = View.VISIBLE
                rendererPanel.visibility = View.GONE
                rendererPanel.alpha = 1f
                gameDownloadPanel.visibility = View.GONE
                gameDownloadPanel.alpha = 1f
            }
        }
    }

    private fun animateToDownload(from: Page) {
        val token = ++pageAnimToken
        val dur = 180L
        val dy = dp(8).toFloat()
        homeContent.animate().cancel()
        rendererPanel.animate().cancel()
        gameDownloadPanel.animate().cancel()
        gameDownloadPanel.alpha = 0f
        gameDownloadPanel.translationY = dy
        gameDownloadPanel.visibility = View.VISIBLE
        val hiding = if (from == Page.Renderer) rendererPanel else homeContent
        val other = if (from == Page.Renderer) homeContent else rendererPanel
        other.visibility = View.GONE
        other.alpha = 1f
        hiding.animate()
            .alpha(0f)
            .translationY(-dy)
            .setDuration(dur)
            .withEndAction {
                if (token != pageAnimToken) return@withEndAction
                hiding.visibility = View.GONE
                hiding.alpha = 1f
                hiding.translationY = 0f
            }
            .start()
        gameDownloadPanel.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(dur)
            .start()
    }

    private fun animateFromDownloadToHome() {
        val token = ++pageAnimToken
        val dur = 180L
        val dy = dp(8).toFloat()
        homeContent.animate().cancel()
        rendererPanel.animate().cancel()
        gameDownloadPanel.animate().cancel()
        homeContent.alpha = 0f
        homeContent.translationY = -dy
        homeContent.visibility = View.VISIBLE
        rendererPanel.visibility = View.GONE
        gameDownloadPanel.animate()
            .alpha(0f)
            .translationY(dy)
            .setDuration(dur)
            .withEndAction {
                if (token != pageAnimToken) return@withEndAction
                gameDownloadPanel.visibility = View.GONE
                gameDownloadPanel.alpha = 1f
                gameDownloadPanel.translationY = 0f
            }
            .start()
        homeContent.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(dur)
            .start()
    }

    /** 黄白线框风格：短时淡入淡出 + 轻微竖直位移 */
    private fun animatePanelSwap(showHome: Boolean) {
        val token = ++pageAnimToken
        val dur = 180L
        val dy = dp(8).toFloat()
        homeContent.animate().cancel()
        rendererPanel.animate().cancel()
        if (showHome) {
            homeContent.alpha = 0f
            homeContent.translationY = -dy
            homeContent.visibility = View.VISIBLE
            rendererPanel.animate()
                .alpha(0f)
                .translationY(dy)
                .setDuration(dur)
                .withEndAction {
                    if (token != pageAnimToken) return@withEndAction
                    rendererPanel.visibility = View.GONE
                    rendererPanel.alpha = 1f
                    rendererPanel.translationY = 0f
                }
                .start()
            homeContent.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(dur)
                .start()
        } else {
            rendererPanel.alpha = 0f
            rendererPanel.translationY = dy
            rendererPanel.visibility = View.VISIBLE
            homeContent.animate()
                .alpha(0f)
                .translationY(-dy)
                .setDuration(dur)
                .withEndAction {
                    if (token != pageAnimToken) return@withEndAction
                    homeContent.visibility = View.GONE
                    homeContent.alpha = 1f
                    homeContent.translationY = 0f
                }
                .start()
            rendererPanel.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(dur)
                .start()
        }
    }

    private fun refreshUsername() {
        if (!::usernameView.isInitialized) return
        val authlib = WclAuthlibStore.active(this)
        val microsoft = WclMicrosoftStore.active(this)
        val sel = microsoft?.profileName ?: authlib?.profileName ?: WclOfflineAccountStore.selectedUsername(this)
        usernameView.text = sel ?: "未登录"
        val typeView = findViewById<TextView>(R.id.wcl_account_type)
        typeView?.text = when {
            microsoft != null -> "微软账户"
            authlib != null -> "外置登录 · ${authlib.serverName}"
            sel.isNullOrEmpty() -> "点击添加账户"
            else -> "离线账户"
        }
        refreshAvatar(authlib, microsoft)
        Log.i(TAG, "display user=${usernameView.text}")
    }

    /** 外置账户显示皮肤头像：先使用缓存，再联网更新；离线账户使用默认头像。 */
    private fun refreshAvatar(account: WclAuthlibStore.Account?, microsoft: WclMicrosoftStore.Account? = null) {
        val avatar = findViewById<ImageView>(R.id.wcl_avatar) ?: return
        if (microsoft != null) {
            val cachedMs = WclMicrosoftBridge.cachedHead(this, microsoft)
            if (cachedMs != null) avatar.setImageBitmap(cachedMs) else avatar.setImageResource(R.drawable.wcl_avatar_steve)
            uiScope.launch {
                val head = withContext(Dispatchers.IO) { WclMicrosoftBridge.fetchHead(this@WireframePreviewActivity, microsoft) }
                    ?: return@launch
                if (WclMicrosoftStore.active(this@WireframePreviewActivity)?.key == microsoft.key) avatar.setImageBitmap(head)
            }
            return
        }
        val cached = account?.let { WclAuthlibBridge.cachedHead(this, it) }
        if (cached != null) avatar.setImageBitmap(cached) else avatar.setImageResource(R.drawable.wcl_avatar_steve)
        if (account == null) return
        uiScope.launch {
            val head = withContext(Dispatchers.IO) {
                WclAuthlibBridge.fetchHead(this@WireframePreviewActivity, account)
            } ?: return@launch
            // 下载期间账户可能已发生切换
            if (WclAuthlibStore.active(this@WireframePreviewActivity)?.key == account.key) {
                avatar.setImageBitmap(head)
            }
        }
    }

    private fun refreshLaunchBarStatus() {
        if (!::launchTitle.isInitialized) return
        launchTitle.text = "下载游戏"
        uiScope.launch {
            val (ids, id) = withContext(Dispatchers.IO) {
                WclDirectLaunch.ensureConfigBlocking(this@WireframePreviewActivity)
                val list = WclDirectLaunch.listInstalledVersionIds(this@WireframePreviewActivity)
                val selected = WclDirectLaunch.resolveInstalledVersionId(this@WireframePreviewActivity)
                list to selected
            }
            if (!::launchTitle.isInitialized) return@launch
            // 以已安装列表是否为空作为判定依据，而非仅依据底栏副文案 / 当前选中项
            applyPclCornerButton(ids.isNotEmpty())
            if (id.isNullOrEmpty()) {
                if (::startSub.isInitialized) startSub.text = "尚未安装版本，请先下载"
                versionLabel.text = "未找到可用的游戏版本"
                versionLabel.setTextColor(0xFF888888.toInt())
            } else {
                if (::startSub.isInitialized) startSub.text = "将启动 $id"
                versionLabel.text = id
                versionLabel.setTextColor(0xFF555555.toInt())
            }
        }
    }

    /** 无已安装版本时仅显示「下载游戏」，有则仅显示「启动游戏」，不得并列显示。 */
    private fun applyPclCornerButton(hasVersions: Boolean) {
        if (!::bottomStart.isInitialized || !::bottomLaunch.isInitialized) return
        if (hasVersions) {
            bottomStart.visibility = View.VISIBLE
            bottomLaunch.visibility = View.GONE
        } else {
            bottomStart.visibility = View.GONE
            bottomLaunch.visibility = View.VISIBLE
        }
        bottomLeftDivider?.visibility = View.GONE
    }

    /** 底栏仅在启动页（Home）且无设置/更多等覆盖层时显示。 */
    private fun refreshBottomBarVisibility() {
        if (!::bottomBar.isInitialized) return
        val show = page == Page.Home && shellOverlay == null
        val vis = if (show) View.VISIBLE else View.GONE
        bottomBar.visibility = vis
        bottomBarRule?.visibility = vis
        findViewById<View>(R.id.wcl_back)?.visibility = if (show) View.GONE else View.VISIBLE
        Log.i(TAG, "bottomBar visible=$show page=$page overlay=${shellOverlay != null}")
    }

    private fun currentVersionName(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }
            .getOrNull()
            .orEmpty()
            .ifEmpty { getString(R.string.app_version) }

    private fun aboutDescription(): String = getString(R.string.about_desc, currentVersionName())

    /** 以 [rendererId] 启动游戏；为空时按设置自动选择。该选择仅对本次启动有效。 */
    private fun launchWithRenderer(ready: WclDirectLaunch.PrepareResult.Ready, rendererId: String?) {
        try {
            WclRendererCatalog.launchOverride = rendererId
            WclDirectLaunch.launchPrepared(this, ready)
        } catch (t: Throwable) {
            Log.e(TAG, "launch assemble failed", t)
            showLaunchMessage(
                "启动失败",
                "无法启动 ${ready.versionId}：${WclDirectLaunch.describeError(t, ready.versionId)}",
            )
        } finally {
            WclRendererCatalog.launchOverride = null
        }
    }

    /** 所选渲染器不适用于该版本时提示用户：可改用推荐的渲染器、仍然使用所选渲染器，或取消。 */
    private fun promptRendererMismatch(
        ready: WclDirectLaunch.PrepareResult.Ready,
        mismatch: WclRendererMismatch,
    ) {
        val message = buildString {
            append("游戏版本：").append(mismatch.gameVersion).append('\n')
            append("当前渲染器：").append(mismatch.chosenName).append("\n\n")
            append(mismatch.reason).append("\n\n")
            if (mismatch.recommendedName != null) {
                append("建议本次改用 ").append(mismatch.recommendedName).append("；该选择仅对本次启动有效，不会修改设置。")
            } else {
                append("没有可推荐的渲染器，可在“设置”中更换渲染器后重试。")
            }
        }
        showSafeDialog {
            setTitle("渲染器与游戏版本不匹配")
            setMessage(message)
            if (mismatch.recommendedId != null) {
                setPositiveButton("改用推荐") { _, _ ->
                    launchWithRenderer(ready, mismatch.recommendedId)
                }
                setNeutralButton("仍然使用所选") { _, _ ->
                    launchWithRenderer(ready, mismatch.chosenId)
                }
            } else {
                setPositiveButton("仍然启动") { _, _ -> launchWithRenderer(ready, mismatch.chosenId) }
            }
            setNegativeButton("取消", null)
        }
    }

    private fun startMinecraftFromHome() {
        if (launchInFlight) {
            Log.i(TAG, "launch already in flight — skip")
            return
        }
        launchInFlight = true
        val pad = dp(20)
        val progressView = TextView(this).apply {
            text = "正在准备启动…"
            setPadding(pad, pad, pad, dp(8))
            setTextColor(0xFF111111.toInt())
            textSize = 15f
        }
        val preparing = showSafeDialog {
            setTitle("启动游戏")
            setView(progressView)
            setCancelable(false)
        }
        launchJob?.cancel()
        launchJob = uiScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    WclDirectLaunch.prepareForLaunch(this@WireframePreviewActivity) { msg ->
                        runOnUiThread { progressView.text = msg }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "prepareForLaunch crashed", t)
                WclDirectLaunch.PrepareResult.Error(
                    "准备启动失败：${t.javaClass.simpleName}: ${t.message}",
                )
            }
            if (preparing?.isShowing == true) preparing.dismiss()
            when (result) {
                is WclDirectLaunch.PrepareResult.Ready -> {
                    try {
                        Log.i(
                            TAG,
                            "launchPrepared version=${result.versionId} user=${result.username}",
                        )
                        val mismatch = WclRendererCatalog.check(this@WireframePreviewActivity, result.versionId)
                        if (mismatch == null) {
                            launchWithRenderer(result, null)
                        } else {
                            promptRendererMismatch(result, mismatch)
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "launch assemble failed", t)
                        showLaunchMessage(
                            "启动失败",
                            "无法启动 ${result.versionId}：${WclDirectLaunch.describeError(t, result.versionId)}",
                        )
                    }
                }
                WclDirectLaunch.PrepareResult.NeedDownload -> {
                    showSafeDialog {
                        setTitle("无法启动")
                        setMessage("尚未安装游戏版本，请先前往下载页安装后再启动。")
                        setPositiveButton("前往下载") { _, _ -> showPage(Page.Download) }
                        setNegativeButton("取消", null)
                    }
                }
                WclDirectLaunch.PrepareResult.NeedAccount -> {
                    showSafeDialog {
                        setTitle("无法启动")
                        setMessage("尚未添加账户，请添加离线用户名，或点击左侧头像卡片使用外置登录。")
                        setPositiveButton("添加账户") { _, _ ->
                            showOfflineAccountDialog { startMinecraftFromHome() }
                        }
                        setNegativeButton("取消", null)
                    }
                }
                is WclDirectLaunch.PrepareResult.Error -> {
                    showLaunchMessage("启动失败", result.message)
                }
            }
            launchInFlight = false
        }
    }

    private fun showLaunchMessage(title: String, message: String) {
        showSafeDialog {
            setTitle(title)
            setMessage(message)
            setPositiveButton("确定", null)
        }
    }

    private fun showOfflineAccountDialog(afterSave: (() -> Unit)? = null) {
        val existing = WclOfflineAccountStore.listUsernames(this)
        val pad = dp(20)
        val input = EditText(this).apply {
            hint = "离线用户名"
            setText(WclOfflineAccountStore.selectedUsername(this@WireframePreviewActivity).orEmpty())
            setPadding(pad, dp(12), pad, dp(12))
            setSingleLine()
        }
        val summary = if (existing.isEmpty()) {
            "尚无离线账户，请输入用户名后保存。"
        } else {
            "已有账户：${existing.joinToString("、")}\n请输入用户名，保存后将自动选中。"
        }
        showSafeDialog {
            setTitle("离线账户")
            setMessage(summary)
            setView(input)
            setPositiveButton("保存并选中") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    showLaunchMessage("无法保存", "用户名不可为空")
                } else {
                    WclOfflineAccountStore.addAndSelect(this@WireframePreviewActivity, name)
                    refreshUsername()
                    afterSave?.invoke()
                }
            }
            setNegativeButton("取消", null)
        }
    }

    private fun showSafeDialog(configure: AlertDialog.Builder.() -> Unit): AlertDialog? {
        return try {
            val dialog = AlertDialog.Builder(this).apply(configure).create()
            dialog.show()
            dialog
        } catch (t: Throwable) {
            Log.e(TAG, "dialog show failed", t)
            try {
                Toast.makeText(
                    this,
                    "无法显示对话框：${t.message ?: t.javaClass.simpleName}",
                    Toast.LENGTH_LONG,
                ).show()
            } catch (t2: Throwable) {
                Log.e(TAG, "toast fallback failed", t2)
            }
            null
        }
    }

    private fun showChoices(title: String, items: List<String>, selected: Int, onPick: (Int) -> Unit) {
        showSafeDialog {
            setTitle(title)
            setSingleChoiceItems(items.toTypedArray(), selected) { d, which ->
                d.dismiss()
                onPick(which)
            }
            setNegativeButton(android.R.string.cancel, null)
        }
    }

    private fun hideShellPages() {
        if (!::settingsPanel.isInitialized) return
        tasksPanel.visibility = View.GONE
        settingsPanel.visibility = View.GONE
        settingsPanel.alpha = 1f
        morePanel.visibility = View.GONE
        morePanel.alpha = 1f
        versionSelectPanel.visibility = View.GONE
        versionSelectPanel.alpha = 1f
        versionSettingsPanel.visibility = View.GONE
        versionSettingsPanel.alpha = 1f
    }

    private fun showFullShellPage(panel: View) {
        homeContent.animate().cancel()
        rendererPanel.animate().cancel()
        gameDownloadPanel.animate().cancel()
        homeContent.visibility = View.GONE
        homeContent.alpha = 1f
        homeContent.translationY = 0f
        rendererPanel.visibility = View.GONE
        rendererPanel.alpha = 1f
        rendererPanel.translationY = 0f
        gameDownloadPanel.visibility = View.GONE
        gameDownloadPanel.alpha = 1f
        gameDownloadPanel.translationY = 0f
        hideShellPages()
        panel.alpha = 1f
        panel.visibility = View.VISIBLE
    }

    private fun applySavedLauncherTitle() {
        val prefs = getSharedPreferences(WclShellPages.PREFS_LAUNCHER, MODE_PRIVATE)
        val name = prefs.getString("custom_launcher_name", null)
        if (!name.isNullOrBlank()) {
            findViewById<TextView>(R.id.wcl_title).text = name
        }
    }

    private fun shellHost(): WclShellPages.Host = object : WclShellPages.Host {
        override val ctx get() = this@WireframePreviewActivity
        override val uiScope get() = this@WireframePreviewActivity.uiScope
        override fun dp(value: Int) = this@WireframePreviewActivity.dp(value)
        override fun showAlert(title: String, message: String) = showLaunchMessage(title, message)
        override fun showChoices(title: String, items: List<String>, selected: Int, onPick: (Int) -> Unit) =
            this@WireframePreviewActivity.showChoices(title, items, selected, onPick)
        override fun showLegal(document: LegalAgreement.Document) = showLegalDocument(document)
        override fun aboutText(): String = aboutDescription()
        override fun openRendererPage() = showPage(Page.Renderer)
        override fun openDownloadPage() = showPage(Page.Download)
        override fun confirmDeleteVersion(id: String) = this@WireframePreviewActivity.confirmDeleteVersion(id)
        override fun openModManage(versionId: String, dir: File) = showModManagePage(versionId, dir)
        override fun rememberVersion(id: String) = rememberSelectedVersion(id)
        override fun refreshLaunchBar() = refreshLaunchBarStatus()
        override fun applyLauncherTitle(name: String) {
            findViewById<TextView>(R.id.wcl_title).text = name
        }
        override fun requestAudioPermission() = WclShellPages.requestAudio(this@WireframePreviewActivity, REQ_RECORD_AUDIO)
        override fun openVersionSettings(id: String) {
            WclShellPages.versionSettingsId = id
            showPage(Page.VersionSettings)
        }
        override fun openVersionSelect() = showPage(Page.VersionSelect)
        override fun confirm(title: String, message: String, positive: String, onYes: () -> Unit) {
            showSafeDialog {
                setTitle(title)
                setMessage(message)
                setPositiveButton(positive) { _, _ -> onYes() }
                setNegativeButton("取消", null)
            }
        }
        override fun upgradeLoader(versionId: String, target: String) =
            this@WireframePreviewActivity.upgradeLoader(versionId, target)
        override fun showInput(
            title: String,
            value: String,
            hint: String,
            numeric: Boolean,
            multiLine: Boolean,
            onSave: (String) -> Unit,
        ) {
            val input = EditText(this@WireframePreviewActivity).apply {
                setText(value)
                this.hint = hint
                inputType = when {
                    numeric -> android.text.InputType.TYPE_CLASS_NUMBER
                    multiLine -> android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    else -> android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
                if (multiLine) minLines = 2
                imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                setSelection(text.length)
            }
            showSafeDialog {
                setTitle(title)
                setView(input)
                setPositiveButton("保存") { _, _ -> onSave(input.text.toString()) }
                setNegativeButton("取消", null)
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_RECORD_AUDIO) return
        val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (ok) {
            Toast.makeText(this, "已授予录音权限", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "未授予录音权限", Toast.LENGTH_LONG).show()
            if (!ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)) {
                WclShellPages.openAppDetails(this)
            }
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    private enum class Page { Home, Renderer, Download, Downloads, Settings, More, VersionSelect, VersionSettings }

    private enum class LeftTab { Existing, Download }

    /** 下载页左侧分类（与渲染器 LeftTab.Download「下载新渲染器」无关） */
    private enum class DownloadCat {
        Vanilla, Mod, Modpack, Datapack, Resourcepack, Shader, World, Favorites,
        Server, OptiFine, Forge, NeoForge, Cleanroom, Fabric, LegacyFabric, LabyMod, LiteLoader
    }

    private fun bindDownloadPage() {
        fun bindCat(id: Int, cat: DownloadCat, label: String) {
            val v = findViewById<View>(id)
            downloadCatViews[cat] = v
            v.setOnClickListener {
                Log.i(TAG, "tap: 下载分类 $label")
                selectDownloadCat(cat)
            }
        }
        findViewById<View>(R.id.wcl_dl_open_list).setOnClickListener { showPage(Page.Downloads) }
        bindCat(R.id.wcl_dl_cat_vanilla, DownloadCat.Vanilla, "原版游戏")
        bindCat(R.id.wcl_dl_cat_mod, DownloadCat.Mod, "Mod")
        bindCat(R.id.wcl_dl_cat_modpack, DownloadCat.Modpack, "整合包")
        bindCat(R.id.wcl_dl_cat_datapack, DownloadCat.Datapack, "数据包")
        bindCat(R.id.wcl_dl_cat_resourcepack, DownloadCat.Resourcepack, "资源包")
        bindCat(R.id.wcl_dl_cat_shader, DownloadCat.Shader, "光影包")
        bindCat(R.id.wcl_dl_cat_world, DownloadCat.World, "世界")
        bindCat(R.id.wcl_dl_cat_favorites, DownloadCat.Favorites, "收藏")
        bindCat(R.id.wcl_dl_cat_server, DownloadCat.Server, "服务端")
        bindCat(R.id.wcl_dl_cat_optifine, DownloadCat.OptiFine, "OptiFine")
        bindCat(R.id.wcl_dl_cat_forge, DownloadCat.Forge, "Forge")
        bindCat(R.id.wcl_dl_cat_neoforge, DownloadCat.NeoForge, "NeoForge")
        bindCat(R.id.wcl_dl_cat_cleanroom, DownloadCat.Cleanroom, "Cleanroom")
        bindCat(R.id.wcl_dl_cat_fabric, DownloadCat.Fabric, "Fabric")
        bindCat(R.id.wcl_dl_cat_legacyfabric, DownloadCat.LegacyFabric, "LegacyFabric")
        bindCat(R.id.wcl_dl_cat_labymod, DownloadCat.LabyMod, "LabyMod")
        bindCat(R.id.wcl_dl_cat_liteloader, DownloadCat.LiteLoader, "LiteLoader")

        findViewById<View>(R.id.wcl_dl_ver_26_3).setOnClickListener {
            val id = latestReleaseId
            Log.i(TAG, "tap: 最新正式版 id=${id ?: "-"}")
            if (id.isNullOrBlank()) {
                Toast.makeText(this, "版本清单未就绪，请稍后重试", Toast.LENGTH_SHORT).show()
            } else {
                openInstallConfig(id)
            }
        }
        findViewById<View>(R.id.wcl_dl_ver_snapshot).setOnClickListener {
            val id = latestSnapshotId
            Log.i(TAG, "tap: 最新快照 id=${id ?: "-"}")
            if (id.isNullOrBlank()) {
                Toast.makeText(this, "暂无可用快照", Toast.LENGTH_SHORT).show()
            } else {
                openInstallConfig(id)
            }
        }
        findViewById<View>(R.id.wcl_dl_card_release).setOnClickListener {
            Log.i(TAG, "tap: 正式版列表 count=${cachedReleaseRows.size}")
            toggleVanillaList(VanillaList.Release)
        }
        findViewById<View>(R.id.wcl_dl_card_snapshot).setOnClickListener {
            Log.i(TAG, "tap: 快照版列表 count=${cachedSnapshotRows.size}")
            toggleVanillaList(VanillaList.Snapshot)
        }
        findViewById<View>(R.id.wcl_dl_card_fool).setOnClickListener {
            Log.i(TAG, "tap: 愚人节版列表 count=${cachedFoolRows.size}")
            toggleVanillaList(VanillaList.Fool)
        }
        findViewById<View>(R.id.wcl_dl_card_ancient).setOnClickListener {
            Log.i(TAG, "tap: 远古版列表 count=${cachedAncientRows.size}")
            toggleVanillaList(VanillaList.Ancient)
        }
        refreshDownloadCatUi()
    }

    private fun selectDownloadCat(cat: DownloadCat) {
        downloadCat = cat
        refreshDownloadCatUi()
        val latest = findViewById<View>(R.id.wcl_dl_card_latest)
        val release = findViewById<View>(R.id.wcl_dl_card_release)
        val snapshot = findViewById<View>(R.id.wcl_dl_card_snapshot)
        val fool = findViewById<View>(R.id.wcl_dl_card_fool)
        val ancient = findViewById<View>(R.id.wcl_dl_card_ancient)
        val empty = findViewById<TextView>(R.id.wcl_dl_empty_hint)
        val installerHost = findViewById<LinearLayout>(R.id.wcl_dl_installer_host)
        if (cat == DownloadCat.Vanilla) {
            installerHost.visibility = View.GONE
            latest.visibility = View.VISIBLE
            release.visibility = View.VISIBLE
            snapshot.visibility = View.VISIBLE
            fool.visibility = View.VISIBLE
            ancient.visibility = View.VISIBLE
            empty.visibility = View.GONE
            empty.text = ""
            refreshVanillaCatalog()
        } else if (contentTypeOf(cat) != null) {
            catalogJob?.cancel()
            collapseVanillaLists()
            listOf(latest, release, snapshot, fool, ancient, empty).forEach { it.visibility = View.GONE }
            installerHost.visibility = View.VISIBLE
            loadContentPage(installerHost, contentTypeOf(cat)!!)
        } else {
            catalogJob?.cancel()
            collapseVanillaLists()
            latest.visibility = View.GONE
            release.visibility = View.GONE
            snapshot.visibility = View.GONE
            fool.visibility = View.GONE
            ancient.visibility = View.GONE
            installerHost.visibility = View.GONE
            empty.visibility = View.VISIBLE
            empty.text = "该分类暂未开放，敬请期待。"
        }
    }

    private var modLoader = LoaderKind.Fabric
    private var contentType = ContentType.Mod

    private fun contentTypeOf(cat: DownloadCat): ContentType? = when (cat) {
        DownloadCat.Mod -> ContentType.Mod
        DownloadCat.Resourcepack -> ContentType.ResourcePack
        DownloadCat.Shader -> ContentType.Shader
        DownloadCat.Modpack -> ContentType.Modpack
        else -> null
    }

    private fun contentLabel(type: ContentType) = when (type) {
        ContentType.Mod -> "Mod"
        ContentType.ResourcePack -> "资源包"
        ContentType.Shader -> "光影包"
        ContentType.Modpack -> "整合包"
    }

    private fun loadContentPage(host: LinearLayout, type: ContentType) {
        contentType = type
        host.removeAllViews()
        host.addView(statusLine("${contentLabel(type)}（来源 Modrinth）", bold = true))
        if (type == ContentType.Shader) host.addView(statusLine("光影包需搭配 OptiFine，或在 Fabric 版本中安装 Iris Mod 方可使用。"))
        if (type == ContentType.Modpack) host.addView(statusLine("整合包将安装为独立的游戏版本。面向电脑端的大型整合包在手机上可能无法正常运行。"))
        val loaderRow = statusLine("").apply {
            setPadding(dp(4), dp(10), dp(4), dp(10))
            isClickable = true
            isFocusable = true
        }
        val input = EditText(this).apply {
            hint = "请输入英文名称搜索，留空则显示热门内容"
            textSize = 14f
            setTextColor(0xFF111111.toInt())
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        input.setOnEditorActionListener { _, _, _ ->
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
            searchMods(input.text.toString(), results)
            true
        }
        fun useLoader(kind: LoaderKind) {
            modLoader = kind
            loaderRow.text = "加载器：${kind.name}  ▾"
            searchMods(input.text.toString(), results)
        }
        loaderRow.setOnClickListener {
            val kinds = LoaderKind.entries - LoaderKind.OptiFine
            showSafeDialog {
                setTitle("选择 Mod 加载器")
                setItems(kinds.map { it.name }.toTypedArray()) { _, i -> useLoader(kinds[i]) }
            }
        }
        if (type == ContentType.Mod) host.addView(loaderRow)
        host.addView(input)
        host.addView(results)
        // 仅 mod 区分加载器
        if (type != ContentType.Mod) return searchMods("", results)
        // 默认跟随当前选中的版本
        modTask(
            "读取当前版本",
            { WclModBridge.currentLoader(this) },
            onFailure = { useLoader(LoaderKind.Fabric) },
        ) { useLoader(it) }
    }

    /** 后台获取数据，失败时弹出提示；取消不视为失败。 */
    private fun <T> modTask(what: String, block: () -> T, onFailure: (String) -> Unit, onSuccess: (T) -> Unit) =
        uiScope.launch {
            val value = try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, what, t)
                onFailure("$what 失败：${t.message}")
                return@launch
            }
            onSuccess(value)
        }

    private fun searchMods(query: String, results: LinearLayout) {
        results.removeAllViews()
        results.addView(statusLine("搜索中…"))
        catalogJob?.cancel()
        catalogJob = modTask(
            "搜索",
            { WclModBridge.search(this, query, modLoader, contentType) },
            onFailure = { results.removeAllViews(); results.addView(statusLine(it)) },
        ) { hits ->
            results.removeAllViews()
            if (hits.isEmpty()) results.addView(statusLine("未找到${contentLabel(contentType)}。"))
            hits.forEach { results.addView(buildModRow(it)) }
        }
    }

    private fun buildModRow(mod: ModSummary): View {
        fun line(value: String, size: Float, color: Long) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color.toInt())
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
            addView(line(mod.title, 15f, 0xFF111111).apply { setTypeface(null, Typeface.BOLD) })
            addView(line(mod.description, 11f, 0xFF666666))
            addView(line("下载量 ${mod.downloads / 10000} 万", 11f, 0xFF999999))
            isClickable = true
            isFocusable = true
            setOnClickListener { pickModGameVersion(mod) }
        }
    }

    private fun showCrashIfAny() {
        uiScope.launch {
            val crash = withContext(Dispatchers.IO) { WclCrashReport.consume(this@WireframePreviewActivity) } ?: return@launch
            showSafeDialog {
                setTitle(crash.title)
                setMessage("${crash.advice}\n\n${crash.detail}")
                setPositiveButton("确定", null)
                setNeutralButton("复制") { _, _ ->
                    getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("crash", "${crash.title}\n${crash.advice}\n${crash.detail}"))
                }
            }
        }
    }

    private fun showMessage(title: String, message: String) {
        showSafeDialog {
            setTitle(title)
            setMessage(message)
            setPositiveButton(android.R.string.ok, null)
        }
    }

    /** 第一步：选择游戏版本（当前版本置顶）；第二步：选择该游戏版本下的 Mod 版本。 */
    private fun pickModGameVersion(mod: ModSummary) {
        val loading = showSafeDialog { setTitle(mod.title).setMessage("正在读取版本列表…") }
        modTask(
            "读取版本列表",
            {
                WclModBridge.versions(this, mod.projectId, modLoader, contentType) to
                    WclInstallerBridge.resolveGameVersion(this, latestReleaseId)
            },
            onFailure = { loading?.dismiss(); showMessage(mod.title, it) },
        ) { (files, current) ->
            loading?.dismiss()
            val all = files.flatMap { it.gameVersions }.distinct()
            // 快照版本数量过多，仅在没有正式版时列出
            val releases = all.filter { v -> v.split('.').all { it.toIntOrNull() != null } }
            val games = releases.ifEmpty { all }.sortedWith(
                compareByDescending<String> { it == current }.thenByDescending { v ->
                    v.split('.').joinToString("") { (it.toIntOrNull() ?: 0).toString().padStart(4, '0') }
                },
            )
            if (games.isEmpty()) return@modTask showMessage(mod.title, "暂无可下载的版本。")
            val labels = games.map { if (it == current) "Minecraft $it（当前）" else "Minecraft $it" }
            showSafeDialog {
                setTitle("${mod.title}：选择游戏版本")
                setItems(labels.toTypedArray()) { _, i ->
                    pickModFile(mod, games[i], files.filter { games[i] in it.gameVersions })
                }
                setNegativeButton("取消", null)
            }
        }
    }

    private fun pickModFile(mod: ModSummary, gameVersion: String, files: List<ModFile>) {
        val labels = files.map { if (it.type == "release") it.versionNumber else "${it.versionNumber}（测试版）" }
        showSafeDialog {
            setTitle("${mod.title}：选择${contentLabel(contentType)}版本")
            setItems(labels.toTypedArray()) { _, i ->
                if (contentType == ContentType.Modpack) return@setItems nameModpack(mod, files[i])
                val type = contentType
                modTask(
                    "打开文件夹",
                    { WclModBridge.defaultFolder(this@WireframePreviewActivity, type) },
                    onFailure = { showMessage(mod.title, it) },
                ) { start ->
                    pickFolder(start) { downloadMod(mod, files[i], gameVersion, it) }
                }
            }
            setNegativeButton("取消", null)
        }
    }

    private fun nameModpack(pack: ModSummary, file: ModFile) {
        val input = EditText(this).apply {
            setText(WclModpackBridge.versionName(pack.title))
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        showSafeDialog {
            setTitle("版本名称")
            setView(input)
            setPositiveButton("安装") { _, _ -> installModpack(file, input.text.toString().trim()) }
            setNegativeButton("取消", null)
        }
    }

    private fun installModpack(file: ModFile, name: String) =
        runInstall(name) { progress -> WclModpackBridge.install(applicationContext, file, name, progress) }

    /** 简易文件夹选择对话框，范围限于内部存储。 */
    private fun pickFolder(dir: File, onPicked: (File) -> Unit) {
        val root = Environment.getExternalStorageDirectory()
        dir.mkdirs()
        val children = dir.listFiles { f -> f.isDirectory && !f.name.startsWith(".") || f.name == ".minecraft" }
            .orEmpty().sortedBy { it.name.lowercase() }
        val up = dir.parentFile?.takeIf { dir != root && it.path.startsWith(root.path) }
        val entries = listOfNotNull(up) + children
        val labels = entries.map { if (it == up) "⬆ 上一级" else "📁 ${it.name}" }
        showSafeDialog {
            setTitle("保存到 " + dir.path.removePrefix(root.path).ifEmpty { "/" })
            setItems(labels.toTypedArray()) { _, i -> pickFolder(entries[i], onPicked) }
            setPositiveButton("保存到此处") { _, _ -> onPicked(dir) }
            setNegativeButton("取消", null)
        }
    }

    private fun downloadMod(mod: ModSummary, file: ModFile, gameVersion: String, folder: File) {
        val type = contentType
        val loader = modLoader
        runTask("下载 ${mod.title}") { progress ->
            val names = WclModBridge.download(applicationContext, file, gameVersion, loader, folder, type, progress)
            "已保存到 ${folder.path}：\n" + names.joinToString("\n")
        }
    }

    /**
     * 与 PCLCE 对齐：进入原版主区 ensure 并切换至真实网络，拉取 Official 清单（可回退至 Bmcl）；
     * 最新正式版必定显示；快照仅在比正式版更新时显示（与 PageDownloadInstall 一致）。
     */
    private fun refreshVanillaCatalog() {
        catalogJob?.cancel()
        applyVanillaCatalogLoading()
        catalogJob = uiScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    WclCoreBridge.ensure(this@WireframePreviewActivity)
                    if (WclCoreBridge.usingFixture) {
                        val sw = WclCoreBridge.switchMode(this@WireframePreviewActivity, useFixture = false)
                        Log.i(TAG, "catalog switchMode(false): $sw")
                    }
                    WclCoreBridge.loadVanillaCatalog()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "loadVanillaCatalog failed", t)
                applyVanillaCatalogError(formatManifestFetchUserMessage(t))
                return@launch
            }
            applyVanillaCatalog(result)
        }
    }

    private fun applyVanillaCatalogLoading() {
        findViewById<TextView>(R.id.wcl_dl_ver_release_title).text = "加载中…"
        findViewById<TextView>(R.id.wcl_dl_ver_release_sub).text = "正在获取版本清单…"
        findViewById<TextView>(R.id.wcl_dl_ver_snapshot_title).text = "加载中…"
        findViewById<TextView>(R.id.wcl_dl_ver_snapshot_sub).text = "正在获取版本清单…"
        findViewById<TextView>(R.id.wcl_dl_card_release_title).text = "正式版（…）"
        findViewById<TextView>(R.id.wcl_dl_card_snapshot_title).text = "快照版（…）"
        findViewById<TextView>(R.id.wcl_dl_card_fool_title).text = "愚人节版（…）"
        findViewById<TextView>(R.id.wcl_dl_card_ancient_title).text = "远古版（…）"
        findViewById<View>(R.id.wcl_dl_ver_26_3).isEnabled = false
        findViewById<View>(R.id.wcl_dl_ver_snapshot).isEnabled = false
        findViewById<View>(R.id.wcl_dl_card_release).isEnabled = false
        findViewById<View>(R.id.wcl_dl_card_snapshot).isEnabled = false
        findViewById<View>(R.id.wcl_dl_card_fool).isEnabled = false
        findViewById<View>(R.id.wcl_dl_card_ancient).isEnabled = false
        findViewById<View>(R.id.wcl_dl_ver_snapshot).visibility = View.VISIBLE
        findViewById<View>(R.id.wcl_dl_ver_latest_divider).visibility = View.VISIBLE
    }

    private fun applyVanillaCatalogError(msg: String) {
        latestReleaseId = null
        latestSnapshotId = null
        cachedReleaseRows = emptyList()
        cachedSnapshotRows = emptyList()
        cachedFoolRows = emptyList()
        cachedAncientRows = emptyList()
        findViewById<TextView>(R.id.wcl_dl_ver_release_title).text = "清单加载失败"
        findViewById<TextView>(R.id.wcl_dl_ver_release_sub).text = msg
        findViewById<TextView>(R.id.wcl_dl_ver_snapshot_title).text = "—"
        findViewById<TextView>(R.id.wcl_dl_ver_snapshot_sub).text = "请检查网络连接后重试，或重新进入下载页"
        findViewById<TextView>(R.id.wcl_dl_card_release_title).text = "正式版（0）"
        findViewById<TextView>(R.id.wcl_dl_card_snapshot_title).text = "快照版（0）"
        findViewById<TextView>(R.id.wcl_dl_card_fool_title).text = "愚人节版（0）"
        findViewById<TextView>(R.id.wcl_dl_card_ancient_title).text = "远古版（0）"
        findViewById<View>(R.id.wcl_dl_ver_26_3).isEnabled = false
        findViewById<View>(R.id.wcl_dl_ver_snapshot).isEnabled = false
        findViewById<View>(R.id.wcl_dl_card_release).isEnabled = false
        findViewById<View>(R.id.wcl_dl_card_snapshot).isEnabled = false
        findViewById<View>(R.id.wcl_dl_card_fool).isEnabled = false
        findViewById<View>(R.id.wcl_dl_card_ancient).isEnabled = false
        Toast.makeText(this, "版本清单加载失败：$msg", Toast.LENGTH_LONG).show()
        showSafeDialog {
            setTitle("版本清单加载失败")
            setMessage(msg)
            setPositiveButton("重试") { _, _ -> refreshVanillaCatalog() }
            setNegativeButton("关闭", null)
        }
    }

    private fun applyVanillaCatalog(cat: WclCoreBridge.VanillaCatalog) {
        val release = cat.latestRelease
        val snapshot = cat.latestSnapshot
        latestReleaseId = release?.id
        fun rowsOf(list: List<com.WCL.launcher.core.version.GameVersion>) =
            list.map { gv -> gv.id to formatReleaseLore(prefix = null, releaseTime = gv.releaseTime) }
        cachedReleaseRows = rowsOf(cat.releases)
        cachedSnapshotRows = rowsOf(cat.snapshots)
        cachedFoolRows = rowsOf(cat.fools)
        cachedAncientRows = rowsOf(cat.ancients)

        val releaseTitle = findViewById<TextView>(R.id.wcl_dl_ver_release_title)
        val releaseSub = findViewById<TextView>(R.id.wcl_dl_ver_release_sub)
        val snapRow = findViewById<View>(R.id.wcl_dl_ver_snapshot)
        val snapTitle = findViewById<TextView>(R.id.wcl_dl_ver_snapshot_title)
        val snapSub = findViewById<TextView>(R.id.wcl_dl_ver_snapshot_sub)

        if (release == null) {
            releaseTitle.text = "无正式版"
            releaseSub.text = "清单为空（mode=${WclCoreBridge.modeLabel()}）"
            findViewById<View>(R.id.wcl_dl_ver_26_3).isEnabled = false
            latestReleaseId = null
        } else {
            releaseTitle.text = release.id
            releaseSub.text = formatReleaseLore("最新正式版", release.releaseTime)
            findViewById<View>(R.id.wcl_dl_ver_26_3).isEnabled = true
        }

        // PCLCE：仅当快照发布时间晚于正式版时，才固定显示在「最新版本」卡片
        val showSnap = snapshot != null && (
            release == null || isReleaseTimeNewer(snapshot.releaseTime, release.releaseTime)
        )
        val divider = findViewById<View>(R.id.wcl_dl_ver_latest_divider)
        if (showSnap && snapshot != null) {
            latestSnapshotId = snapshot.id
            snapRow.visibility = View.VISIBLE
            divider.visibility = View.VISIBLE
            snapTitle.text = snapshot.id
            snapSub.text = formatReleaseLore("最新快照", snapshot.releaseTime)
            snapRow.isEnabled = true
        } else {
            latestSnapshotId = null
            snapRow.visibility = View.GONE
            divider.visibility = View.GONE
            snapRow.isEnabled = false
        }

        fun bindCatCard(titleId: Int, label: String, n: Int) {
            findViewById<TextView>(titleId).text = "$label（$n）"
        }
        bindCatCard(R.id.wcl_dl_card_release_title, "正式版", cat.releases.size)
        bindCatCard(R.id.wcl_dl_card_snapshot_title, "快照版", cat.snapshots.size)
        bindCatCard(R.id.wcl_dl_card_fool_title, "愚人节版", cat.fools.size)
        bindCatCard(R.id.wcl_dl_card_ancient_title, "远古版", cat.ancients.size)
        findViewById<View>(R.id.wcl_dl_card_release).isEnabled = true
        findViewById<View>(R.id.wcl_dl_card_snapshot).isEnabled = true
        findViewById<View>(R.id.wcl_dl_card_fool).isEnabled = true
        findViewById<View>(R.id.wcl_dl_card_ancient).isEnabled = true
        expandedVanillaList?.let { populateVanillaList(it, vanillaRows(it)) }
        Log.i(
            TAG,
            "vanilla catalog UI release=${latestReleaseId ?: "-"} snapshot=${latestSnapshotId ?: "-"} " +
                "releases=${cat.releases.size} snapshots=${cat.snapshots.size} " +
                "fools=${cat.fools.size} ancients=${cat.ancients.size} " +
                "mode=${WclCoreBridge.modeLabel()} active=${WclCoreBridge.activeEndpointsLabel()}",
        )
    }

    /** lore：最新正式版，发布于 yyyy/M/d HH:mm（与 PCLCE 对齐） */
    private fun formatReleaseLore(prefix: String?, releaseTime: String?): String {
        val whenStr = formatReleaseTime(releaseTime)
        return if (prefix.isNullOrBlank()) {
            if (whenStr == null) "发布时间未知" else "发布于 $whenStr"
        } else {
            if (whenStr == null) prefix else "$prefix，发布于 $whenStr"
        }
    }

    private fun formatReleaseTime(iso: String?): String? {
        if (iso.isNullOrBlank()) return null
        return try {
            val instant = Instant.parse(iso)
            val zdt = ZonedDateTime.ofInstant(instant, ZoneId.of("Asia/Shanghai"))
            DateTimeFormatter.ofPattern("yyyy/M/d HH:mm").format(zdt)
        } catch (_: Throwable) {
            try {
                // 宽松解析：截取至分钟
                iso.replace('T', ' ').take(16).replace('-', '/')
            } catch (_: Throwable) {
                iso
            }
        }
    }

    private fun isReleaseTimeNewer(a: String?, b: String?): Boolean {
        val ia = parseReleaseInstant(a) ?: return false
        val ib = parseReleaseInstant(b) ?: return true
        return ia.isAfter(ib)
    }

    private fun parseReleaseInstant(iso: String?): Instant? {
        if (iso.isNullOrBlank()) return null
        return try {
            Instant.parse(iso)
        } catch (_: Throwable) {
            null
        }
    }

    private enum class VanillaList { Release, Snapshot, Fool, Ancient }

    private var expandedVanillaList: VanillaList? = null

    /**
     * 在分类卡片下原地展开/收起列表（互斥）；点击列表项 → installOfficialText。
     * 不再使用 AlertDialog 弹出列表。
     */
    private fun toggleVanillaList(kind: VanillaList) {
        if (expandedVanillaList == kind) {
            Log.i(TAG, "collapse vanilla list $kind")
            collapseVanillaLists()
            return
        }
        collapseVanillaLists()
        populateVanillaList(kind, vanillaRows(kind))
        vanillaListView(kind).visibility = View.VISIBLE
        vanillaChevron(kind).text = "▲"
        expandedVanillaList = kind
        Log.i(TAG, "expand vanilla list $kind count=${vanillaRows(kind).size}")
    }

    private fun collapseVanillaLists() {
        for (kind in VanillaList.entries) {
            vanillaListView(kind).visibility = View.GONE
            vanillaChevron(kind).text = "▼"
        }
        expandedVanillaList = null
    }

    private fun vanillaRows(kind: VanillaList): List<Pair<String, String>> = when (kind) {
        VanillaList.Release -> cachedReleaseRows
        VanillaList.Snapshot -> cachedSnapshotRows
        VanillaList.Fool -> cachedFoolRows
        VanillaList.Ancient -> cachedAncientRows
    }

    private fun vanillaListView(kind: VanillaList): LinearLayout = findViewById(
        when (kind) {
            VanillaList.Release -> R.id.wcl_dl_card_release_list
            VanillaList.Snapshot -> R.id.wcl_dl_card_snapshot_list
            VanillaList.Fool -> R.id.wcl_dl_card_fool_list
            VanillaList.Ancient -> R.id.wcl_dl_card_ancient_list
        },
    )

    private fun vanillaChevron(kind: VanillaList): TextView = findViewById(
        when (kind) {
            VanillaList.Release -> R.id.wcl_dl_card_release_chevron
            VanillaList.Snapshot -> R.id.wcl_dl_card_snapshot_chevron
            VanillaList.Fool -> R.id.wcl_dl_card_fool_chevron
            VanillaList.Ancient -> R.id.wcl_dl_card_ancient_chevron
        },
    )

    private fun vanillaLabel(kind: VanillaList): String = when (kind) {
        VanillaList.Release -> "正式版"
        VanillaList.Snapshot -> "快照版"
        VanillaList.Fool -> "愚人节版"
        VanillaList.Ancient -> "远古版"
    }

    private fun populateVanillaList(kind: VanillaList, rows: List<Pair<String, String>>) {
        val list = vanillaListView(kind)
        list.removeAllViews()
        if (rows.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "暂无${vanillaLabel(kind)}，请等待清单加载完成"
                setTextColor(0xFF888888.toInt())
                textSize = 13f
                setPadding(dp(4), dp(8), dp(4), dp(4))
            })
            return
        }
        val padV = dp(8)
        for ((id, lore) in rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(4), padV, dp(4), padV)
                isClickable = true
                isFocusable = true
                addView(TextView(this@WireframePreviewActivity).apply {
                    text = id
                    setTextColor(0xFF222222.toInt())
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                })
                addView(TextView(this@WireframePreviewActivity).apply {
                    text = lore
                    setTextColor(0xFF888888.toInt())
                    textSize = 11f
                })
                setOnClickListener {
                    Log.i(TAG, "tap: ${vanillaLabel(kind)} item $id")
                    openInstallConfig(id)
                }
            }
            list.addView(row)
            list.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    1,
                )
                setBackgroundColor(0x22000000)
            })
        }
    }

    /** 真实网络 installOfficialText；进度 Dialog；失败时显示返回的提示文案 */
    /** 选定游戏版本后的配置页：版本名称 + 加载器，一次性完成安装。 */
    private fun openInstallConfig(gameVersion: String) {
        val host = findViewById<LinearLayout>(R.id.wcl_dl_installer_host)
        catalogJob?.cancel()
        collapseVanillaLists()
        listOf(
            R.id.wcl_dl_card_latest, R.id.wcl_dl_card_release, R.id.wcl_dl_card_snapshot,
            R.id.wcl_dl_card_fool, R.id.wcl_dl_card_ancient, R.id.wcl_dl_empty_hint,
        ).forEach { findViewById<View>(it).visibility = View.GONE }
        host.visibility = View.VISIBLE
        host.removeAllViews()

        val kinds = LoaderKind.entries
        val available = mutableMapOf<LoaderKind, List<String>>()
        val failed = mutableMapOf<LoaderKind, String>()
        var chosen: LoaderChoice? = null
        var apiList: List<ModFile> = emptyList()
        var api: ModFile? = null
        var autoName = gameVersion

        fun option(value: String) = statusLine(value).apply {
            setPadding(dp(4), dp(12), dp(4), dp(12))
            isClickable = true
            isFocusable = true
        }
        val back = option("← 返回版本列表")
        back.setOnClickListener { selectDownloadCat(DownloadCat.Vanilla) }
        val name = EditText(this).apply {
            setText(gameVersion)
            textSize = 16f
            setTextColor(0xFF111111.toInt())
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        val rows = kinds.associateWith { option("") }
        val apiRow = option("")
        val start = Button(this).apply { text = "开始安装" }

        fun refresh() {
            kinds.forEach { kind ->
                val list = available[kind]
                rows.getValue(kind).text = when {
                    kind in failed -> failed.getValue(kind)
                    list == null -> "${kind.name}：正在读取…"
                    list.isEmpty() -> "${kind.name}：该版本无可用项"
                    else -> "${kind.name}：${chosen?.takeIf { it.kind == kind }?.version ?: "不安装"}  ▾"
                }
            }
            val isFabric = chosen?.kind == LoaderKind.Fabric
            apiRow.visibility = if (isFabric) View.VISIBLE else View.GONE
            apiRow.text = "Fabric API：${api?.versionNumber ?: "不安装"}  ▾"
            // 用户未修改名称时，名称随选择项同步变化
            val next = gameVersion + chosen?.let { "-${it.kind.name}-${it.version}" }.orEmpty()
            if (name.text.toString() == autoName) name.setText(next)
            autoName = next
        }

        kinds.forEach { kind ->
            rows.getValue(kind).setOnClickListener {
                val list = available[kind].orEmpty()
                if (list.isEmpty()) return@setOnClickListener
                showSafeDialog {
                    setTitle("选择 ${kind.name} 版本")
                    setItems((listOf("不安装") + list).toTypedArray()) { _, i ->
                        // 加载器只能安装一个
                        chosen = list.getOrNull(i - 1)?.let { LoaderChoice(kind, it) }
                        // 绝大多数 Fabric Mod 依赖 Fabric API，默认一并安装
                        api = if (chosen?.kind == LoaderKind.Fabric) {
                            apiList.firstOrNull { it.type == "release" } ?: apiList.firstOrNull()
                        } else {
                            null
                        }
                        refresh()
                    }
                }
            }
        }
        apiRow.setOnClickListener {
            val labels = listOf("不安装") + apiList.map { it.versionNumber }
            showSafeDialog {
                setTitle("选择 Fabric API 版本")
                setItems(labels.toTypedArray()) { _, i ->
                    api = apiList.getOrNull(i - 1)
                    refresh()
                }
            }
        }
        start.setOnClickListener {
            val target = name.text.toString().trim()
            if (chosen == null && target == gameVersion) {
                startOfficialInstall(gameVersion)
            } else {
                installVersion(gameVersion, target, chosen, api)
            }
        }

        host.addView(back)
        host.addView(statusLine("Minecraft $gameVersion  版本名称：", bold = true))
        host.addView(name)
        rows.values.forEach { host.addView(it) }
        host.addView(apiRow)
        host.addView(start)
        refresh()

        // 三个列表分别读取，其中一个失败不影响另外两个
        catalogJob = uiScope.launch {
            kinds.forEach { kind ->
                launch {
                    modTask(
                        "读取 ${kind.name} 版本",
                        {
                            if (kind == LoaderKind.OptiFine) {
                                WclInstallerBridge.optiFineVersions(this@WireframePreviewActivity, gameVersion) to
                                    emptyList<ModFile>()
                            } else if (kind == LoaderKind.Fabric) {
                                val loaders = WclInstallerBridge.fabricVersions(this@WireframePreviewActivity, gameVersion)
                                loaders.map { it.version } to if (loaders.isEmpty()) {
                                    emptyList()
                                } else {
                                    WclInstallerBridge.fabricApiVersions(this@WireframePreviewActivity, gameVersion)
                                }
                            } else {
                                WclInstallerBridge.forgeVersions(this@WireframePreviewActivity, kind, gameVersion) to
                                    emptyList<ModFile>()
                            }
                        },
                        onFailure = { failed[kind] = it; refresh() },
                    ) { (versions, apis) ->
                        available[kind] = versions
                        if (kind == LoaderKind.Fabric) apiList = apis
                        refresh()
                    }
                }
            }
        }
    }

    private fun installVersion(gameVersion: String, name: String, loader: LoaderChoice?, fabricApi: ModFile?) =
        runInstall(name) { progress ->
            WclInstallerBridge.install(applicationContext, gameVersion, name, loader, fabricApi, progress)
            null
        }

    /** [work] 返回需要一并提示的文字。 */
    private fun runInstall(name: String, work: ((String) -> Unit) -> String?) =
        runTask("安装 $name", onSuccess = { rememberSelectedVersion(name) }) { progress ->
            val note = work(progress)
            listOfNotNull("已安装 $name，返回首页后即可启动。", note).joinToString("\n\n")
        }

    /** 加入下载队列并跳转至下载列表页；离开页面后下载仍将继续。 */
    private fun runTask(title: String, onSuccess: () -> Unit = {}, work: ((String) -> Unit) -> String) {
        WclTasks.submit(title, work) { task ->
            if (isDestroyed) return@submit
            val done = task.state == WclTasks.State.Done
            if (done) {
                onSuccess()
                refreshLaunchBarStatus()
            }
            Toast.makeText(this, if (done) "$title 已完成" else "$title 失败", Toast.LENGTH_LONG).show()
        }
        showPage(Page.Downloads)
    }

    private fun startOfficialInstall(versionId: String) {
        val id = versionId.trim()
        if (id.isEmpty()) return
        Log.i(TAG, "startOfficialInstall id=$id")
        val app = applicationContext
        runTask("安装 $id", onSuccess = { rememberSelectedVersion(id) }) { progress ->
            WclCoreBridge.ensure(app)
            if (WclCoreBridge.usingFixture) WclCoreBridge.switchMode(app, useFixture = false)
            WclCoreBridge.setSelectedVersion(id)
            WclTasks.plan(WclInstallSteps.vanilla)
            WclCoreBridge.setProgressSink(progress)
            val result = try {
                runBlocking { WclCoreBridge.installOfficialText(id) }
            } finally {
                WclCoreBridge.setProgressSink(null)
            }
            check(result.startsWith("✅")) { result }
            result
        }
    }

    private fun refreshDownloadCatUi() {
        downloadCatViews.forEach { (cat, view) ->
            val selected = cat == downloadCat
            if (selected) {
                view.setBackgroundResource(R.drawable.wcl_dl_cat_selected)
            } else {
                view.background = null
            }
            // 加粗文字：遍历子 TextView
            fun styleText(v: View, bold: Boolean) {
                when (v) {
                    is TextView -> v.setTypeface(null, if (bold) Typeface.BOLD else Typeface.NORMAL)
                    is LinearLayout -> {
                        for (i in 0 until v.childCount) styleText(v.getChildAt(i), bold)
                    }
                }
            }
            styleText(view, selected)
        }
    }

    private fun refreshRightRailUi() {
        val selectedBg = R.drawable.wcl_side_btn_selected
        val normalBg = R.drawable.wcl_side_btn_bg
        val highlight = railHighlight
        btnLaunch.setBackgroundResource(
            if (page == Page.Home && highlight == null) selectedBg else normalBg,
        )
        btnDownload.setBackgroundResource(
            if (page == Page.Download || page == Page.Downloads) selectedBg else normalBg,
        )
        btnSettings.setBackgroundResource(
            if (page == Page.Settings || highlight == "settings") selectedBg else normalBg,
        )
        btnMore.setBackgroundResource(
            if (page == Page.More || highlight == "more") selectedBg else normalBg,
        )
    }

    private fun hideUnavailableDownloadEntries() {
        val hidden = intArrayOf(
            R.id.wcl_dl_cat_datapack,
            R.id.wcl_dl_cat_world,
            R.id.wcl_dl_cat_favorites,
            R.id.wcl_dl_cat_server,
            R.id.wcl_dl_cat_labymod,
            // 加载器在安装版本时选择，不单独列出
            R.id.wcl_dl_cat_optifine,
            R.id.wcl_dl_cat_forge,
            R.id.wcl_dl_cat_neoforge,
            R.id.wcl_dl_cat_cleanroom,
            R.id.wcl_dl_cat_fabric,
            R.id.wcl_dl_cat_legacyfabric,
            R.id.wcl_dl_cat_liteloader,
        )
        hidden.forEach { id ->
            findViewById<View>(id)?.visibility = View.GONE
        }
    }

    private fun statusLine(text: String, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(0xFF333333.toInt())
            if (bold) setTypeface(null, Typeface.BOLD)
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }

    private fun rememberSelectedVersion(id: String) {
        val vid = id.trim()
        if (vid.isEmpty()) return
        WclCoreBridge.setSelectedVersion(vid)
        runCatching {
            val err = WclDirectLaunch.ensureConfigBlocking(this)
            if (err != null) {
                Log.w(TAG, "remember version config: $err")
            }
        }.onFailure { Log.w(TAG, "remember selected version $vid", it) }
        refreshLaunchBarStatus()
    }

    private fun dismissShellOverlay(refreshChrome: Boolean = true) {
        (shellOverlay?.parent as? ViewGroup)?.removeView(shellOverlay)
        shellOverlay = null
        railHighlight = null
        if (refreshChrome) {
            refreshBottomBarVisibility()
            refreshRightRailUi()
        }
    }

    private fun showShellOverlay(
        title: String,
        rail: String? = null,
        builder: (LinearLayout) -> Unit,
    ) {
        dismissShellOverlay(refreshChrome = false)
        railHighlight = rail
        val stage = findViewById<FrameLayout>(R.id.wcl_main_stage)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.wcl_renderer_panel_bg)
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(
            TextView(this).apply {
                text = title
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF111111.toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        titleRow.addView(
            TextView(this).apply {
                text = "关闭"
                textSize = 15f
                setTextColor(0xFF333333.toInt())
                setPadding(dp(8), dp(4), dp(8), dp(4))
                isClickable = true
                isFocusable = true
                setOnClickListener { dismissShellOverlay() }
            },
        )
        panel.addView(titleRow)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        builder(body)
        val scroll = ScrollView(this).apply {
            addView(body)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        panel.addView(scroll)
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(0x66000000.toInt())
            setPadding(dp(18), dp(16), dp(18), dp(16))
            setOnClickListener { dismissShellOverlay() }
            addView(
                panel,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ).also { it.setMargins(0, 0, 0, 0) },
            )
            // 点击面板本身时不关闭
            panel.setOnClickListener { /* swallow */ }
        }
        stage.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        shellOverlay = overlay
        refreshBottomBarVisibility()
        refreshRightRailUi()
    }

    private fun showVersionSelectPage() {
        showShellOverlay("版本选择") { body ->
            body.addView(statusLine("正在列出已安装版本…"))
            uiScope.launch {
                val err = withContext(Dispatchers.IO) {
                    WclDirectLaunch.ensureConfigBlocking(this@WireframePreviewActivity)
                }
                val ids = withContext(Dispatchers.IO) {
                    WclDirectLaunch.listInstalledVersionIds(this@WireframePreviewActivity)
                }
                val selected = withContext(Dispatchers.IO) {
                    WclDirectLaunch.resolveInstalledVersionId(this@WireframePreviewActivity)
                }
                body.removeAllViews()
                if (!err.isNullOrEmpty()) {
                    body.addView(statusLine(err))
                }
                if (ids.isEmpty()) {
                    val notice = WclInstalledVersions.emptyListNotice()
                        ?: "尚未安装游戏版本。"
                    body.addView(statusLine(notice))
                    val go = Button(this@WireframePreviewActivity).apply {
                        text = "前往下载"
                        setOnClickListener {
                            dismissShellOverlay()
                            showPage(Page.Download)
                        }
                    }
                    body.addView(go)
                } else {
                    val fail = WclInstalledVersions.combinedFailureMessage()
                    val summary = buildString {
                        append("选择后将被记住，启动时使用该版本。当前：${selected ?: "未选择"}")
                        if (!fail.isNullOrEmpty()) {
                            append("\n")
                            append(fail)
                        }
                    }
                    body.addView(statusLine(summary))
                    ids.forEach { id ->
                        val row = TextView(this@WireframePreviewActivity).apply {
                            text = if (id == selected) "●  $id（当前）" else "○  $id"
                            textSize = 16f
                            setTypeface(null, if (id == selected) Typeface.BOLD else Typeface.NORMAL)
                            setTextColor(0xFF111111.toInt())
                            setPadding(dp(8), dp(12), dp(8), dp(12))
                            isClickable = true
                            isFocusable = true
                            setOnClickListener {
                                rememberSelectedVersion(id)
                                dismissShellOverlay()
                                showVersionSelectPage()
                            }
                        }
                        body.addView(row)
                    }
                }
            }
        }
    }

    private fun confirmDeleteVersion(id: String) {
        if (WclTasks.busy) return showMessage("删除版本", "仍有下载任务未完成，请稍后再试。")
        uiScope.launch {
            val (dependents, worlds) = withContext(Dispatchers.IO) {
                val layout = WclInstalledVersions.androidLayout()
                val removal = VersionRemoval()
                removal.dependents(id, layout) to removal.worldCount(id, layout)
            }
            if (dependents.isNotEmpty()) {
                return@launch showMessage("无法删除 $id", "以下版本依赖该版本，请先将其删除：\n" + dependents.joinToString("\n"))
            }
            showSafeDialog {
                setTitle("删除 $id？")
                setMessage(
                    if (worlds > 0) {
                        "该版本包含 $worlds 个存档，将与 Mod、设置一并永久删除，且无法恢复。"
                    } else {
                        "版本文件及其独立的 Mod、设置将被删除。"
                    },
                )
                setPositiveButton("删除") { _, _ -> deleteVersion(id) }
                setNegativeButton("取消", null)
            }
        }
    }

    private fun deleteVersion(id: String) {
        uiScope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching {
                    val removal = VersionRemoval()
                    removal.delete(id, WclInstalledVersions.androidLayout())
                    // 旧目录中残留的同名版本将在下次刷新时被再次迁移
                    removal.delete(id, WclInstalledVersions.legacyLayout(this@WireframePreviewActivity))
                }.exceptionOrNull()?.message
            }
            if (error != null) showMessage("删除失败", error)
            refreshLaunchBarStatus()
            WclShellPages.fillVersionSelect(shellHost(), versionSelectBody)
            if (error == null && page == Page.VersionSettings) {
                WclShellPages.versionSettingsId = null
                showPage(Page.VersionSelect)
            }
        }
    }

    /** 修改版本的 Fabric Loader：加入下载队列，完成后提示结果。 */
    private fun upgradeLoader(versionId: String, target: String) {
        if (WclTasks.busy) return showMessage("修改", "仍有下载任务未完成，请稍后再试。")
        val app = applicationContext
        runTask("修改 $versionId", onSuccess = { WclShellPages.versionSettingsId = versionId }) { progress ->
            WclLoaderUpgrade.upgrade(app, versionId, target, progress)
        }
    }

    private fun showModManagePage(versionId: String, dir: File) {
        showShellOverlay("Mod 管理") { body ->
            body.addView(statusLine("正在读取…"))
            // 默认面板为半透明，覆盖在设置页上时文字会相互重叠
            body.post {
                (body.parent?.parent as? View)?.background = GradientDrawable().apply {
                    setColor(0xFFFFFFFF.toInt())
                    cornerRadius = dp(18).toFloat()
                }
            }
            uiScope.launch {
                val mods = withContext(Dispatchers.IO) { WclModBridge.installedMods(dir) }
                body.removeAllViews()
                body.addView(statusLine("$versionId，共 ${mods.size} 个 Mod", bold = true))
                if (mods.isEmpty()) {
                    body.addView(statusLine("该版本尚未安装 Mod，可前往下载页的 Mod 分类下载。"))
                }
                mods.forEach { body.addView(buildInstalledModRow(versionId, dir, it)) }
            }
        }
    }

    private fun buildInstalledModRow(versionId: String, dir: File, mod: InstalledMod): View {
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = listOfNotNull(mod.title, mod.version).joinToString("  ")
                textSize = 15f
                setTextColor(0xFF111111.toInt())
            })
            addView(TextView(context).apply {
                text = mod.file.name
                textSize = 11f
                setTextColor(0xFF888888.toInt())
            })
        }
        val delete = TextView(this).apply {
            text = "删除"
            textSize = 14f
            setTextColor(0xFFC62828.toInt())
            setPadding(dp(14), dp(10), dp(8), dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                showSafeDialog {
                    setTitle("删除 ${mod.title}？")
                    setMessage("${mod.file.name}\n\n若其他 Mod 依赖该文件（例如 Fabric API），删除后游戏可能无法启动。")
                    setPositiveButton("删除") { _, _ ->
                        if (!mod.file.delete() && mod.file.exists()) {
                            showMessage(mod.title, "删除失败：${mod.file.path}")
                        }
                        showModManagePage(versionId, dir)
                    }
                    setNegativeButton("取消", null)
                }
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
            addView(info)
            addView(delete)
        }
    }

    private fun showLegalDocument(document: LegalAgreement.Document) {
        val holder = TextView(this).apply {
            text = "正在读取…"
            setTextIsSelectable(true)
            setTextColor(0xFF111111.toInt())
            textSize = 14f
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val scroll = ScrollView(this).apply { addView(holder) }
        val dlg = showSafeDialog {
            setTitle(getString(document.titleRes))
            setView(scroll)
            setPositiveButton("关闭", null)
        }
        if (dlg == null) return
        uiScope.launch {
            val text = withContext(Dispatchers.IO) {
                try {
                    LegalAgreement.load(this@WireframePreviewActivity, document)
                } catch (t: Throwable) {
                    Log.e(TAG, "load legal $document", t)
                    getString(R.string.legal_load_failed)
                }
            }
            holder.text = text
        }
    }

    companion object {
        private const val TAG = "WclShellM1b"
        private const val REQ_RECORD_AUDIO = 1902
        private const val PREFS_NAME = "wcl_renderer_prefs"
        private const val KEY_RENDERER_ID = "selected_renderer_id"
        private const val RENDERER_GITHUB_URL =
            "https://github.com/ShirosakiMio/FCLRendererPlugin/releases/tag/Renderer"
        private const val RENDERER_NETDISK_URL = "https://pan.quark.cn/s/a9f6e9d860d9"
    }
}
