package com.WCLTeam.WonderCraftLauncher.util

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.WCLTeam.WonderCraftLauncher.R
import com.WCLTeam.WonderCraftLauncher.game.WclJreInstaller
import com.WCLTeam.WonderCraftLauncher.game.WclJreSupport
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 首次打开的流程（参考 FCL）：
 * ① 用户协议与隐私政策（同意之前不申请权限，也不执行安装）；
 * ② 开启“全部文件访问”（必须，不可跳过）；
 * ③ 安装运行库：基础库 + Java 8/17/21/25 并发解压，逐项显示状态，失败时给出完整堆栈。
 * 运行库按版本号检查：APK 升级引入新版本时会再次显示该流程并自动重新安装。
 */
object WclFirstRun {
    private const val TAG = "WclFirstRun"
    private const val PREFS = "wcl_first_run"
    private const val KEY_EULA = "eula_accepted"
    private const val OVERLAY_TAG = "wcl_first_run_overlay"
    const val EULA_VERSION = 1

    private class Item(val key: String, val title: String) {
        @Volatile var state = State.PENDING
        @Volatile var error: String? = null
    }

    private enum class State { PENDING, RUNNING, DONE, FAILED }

    private val items = listOf(Item("extras", "基础运行库（JNA / LWJGL / Caciocavallo）")) +
        WclJreSupport.BUNDLED_JRE_IDS.map { Item(it, "Java ${it.removePrefix("jre")}") }

    @Volatile private var installing = false

    fun eulaAccepted(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_EULA, 0) >= EULA_VERSION

    private fun upToDate(ctx: Context, item: Item) =
        if (item.key == "extras") WclJreInstaller.areExtrasUpToDate(ctx) else WclJreInstaller.isJavaUpToDate(ctx, item.key)

    private fun needed(ctx: Context): Boolean =
        !eulaAccepted(ctx) || !WclStorageAccess.hasAccess(ctx) || items.any { !upToDate(ctx, it) }

    /** 首次引导是否正在显示（主界面的功能引导需等待其结束）。 */
    fun isShowing(activity: Activity): Boolean =
        activity.findViewById<ViewGroup>(android.R.id.content).findViewWithTag<View>(OVERLAY_TAG) != null

    /** 需要引导且激活页已通过时显示引导页；已在显示则刷新状态。可重复调用。 */
    fun maybeShow(activity: Activity) {
        if (!WclBeta.isActivated(activity)) return
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        val existing = root.findViewWithTag<View>(OVERLAY_TAG)
        if (existing != null) {
            (existing.getTag(R.id.wcl_more_panel) as? Runnable)?.run()
            return
        }
        if (!needed(activity)) return
        show(activity, root)
    }

    private fun show(activity: Activity, root: ViewGroup) {
        fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()
        val overlay = FrameLayout(activity).apply {
            tag = OVERLAY_TAG
            setBackgroundColor(activity.getColor(R.color.wireframe_chrome_yellow))
            isClickable = true
            isFocusable = true
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.wcl_dl_card_bg)
            setPadding(dp(22), dp(16), dp(22), dp(16))
        }
        fun text(s: String, size: Float, bold: Boolean = false, color: Int = 0xFF111111.toInt()) = TextView(activity).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        box.addView(text("欢迎使用 Wonder Craft Launcher", 22f, bold = true))
        box.addView(content)

        fun renderEula() {
            content.removeAllViews()
            content.addView(text("第一步：用户协议与隐私政策", 15f, bold = true).apply { setPadding(0, dp(6), 0, dp(6)) })
            val body = text(EULA_TEXT, 12.5f, color = 0xFF333333.toInt())
            content.addView(body)
            content.addView(text("点击“同意并继续”，即表示已阅读并接受以上内容。在同意之前，启动器不会申请任何权限。", 12f, color = 0xFF777777.toInt()).apply { setPadding(0, dp(6), 0, 0) })
            content.addView(LinearLayout(activity).apply {
                gravity = Gravity.END
                setPadding(0, dp(10), 0, 0)
                addView(Button(activity).apply { text = "不同意并退出"; setOnClickListener { activity.finishAffinity() } })
                addView(Button(activity).apply {
                    text = "同意并继续"
                    setOnClickListener {
                        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_EULA, EULA_VERSION).apply()
                        (overlay.getTag(R.id.wcl_more_panel) as Runnable).run()
                    }
                })
            })
        }

        val permStatus = text("", 13f, color = 0xFF555555.toInt())
        val permBtn = Button(activity).apply {
            text = "前往开启"
            setOnClickListener { WclStorageAccess.requestAccess(activity) }
        }
        val rowStatus = items.associateWith { text("", 13f) }
        val rowBars = items.associateWith {
            ProgressBar(activity, null, android.R.attr.progressBarStyle).apply { visibility = View.GONE }
        }
        val errorView = text("", 11f, color = 0xFFC62828.toInt()).apply { setTextIsSelectable(true) }
        val retryBtn = Button(activity).apply { text = "重试" }
        val doneBtn = Button(activity).apply { text = "开始使用" }
        val exitBtn = Button(activity).apply { text = "退出"; setOnClickListener { activity.finishAffinity() } }

        fun renderSetup() {
            content.removeAllViews()
            content.addView(text("第二步：开启权限并安装运行库", 15f, bold = true).apply { setPadding(0, dp(6), 0, dp(6)) })
            content.addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text("全部文件访问（必须）", 15f, bold = true))
                    addView(permStatus)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(permBtn)
            })
            content.addView(text("游戏、版本和存档存放于 /storage/emulated/0/WCL，未授予该权限将无法安装游戏。请在系统设置页中允许后返回。", 12f, color = 0xFF777777.toInt()))
            content.addView(text("运行库（已内置于应用，仅需解压，无需联网）", 15f, bold = true).apply { setPadding(0, dp(10), 0, dp(2)) })
            items.forEach { item ->
                content.addView(LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(3), 0, dp(3))
                    addView(text(item.title, 14f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(rowStatus[item]!!)
                    addView(rowBars[item]!!, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(8) })
                })
            }
            content.addView(errorView)
            content.addView(LinearLayout(activity).apply {
                gravity = Gravity.END
                setPadding(0, dp(10), 0, 0)
                addView(exitBtn)
                addView(retryBtn)
                addView(doneBtn)
            })
        }

        fun startInstall() {
            if (installing) return
            installing = true
            items.forEach { if (it.state != State.DONE || !upToDate(activity, it)) { it.state = State.PENDING; it.error = null } }
            val app = activity.applicationContext
            val todo = items.filter { !upToDate(app, it) }
            items.filter { it !in todo }.forEach { it.state = State.DONE }
            if (todo.isEmpty()) { installing = false; return }
            val left = AtomicInteger(todo.size)
            val pool = Executors.newFixedThreadPool(minOf(4, todo.size))
            todo.forEach { item ->
                item.state = State.RUNNING
                pool.execute {
                    try {
                        if (item.key == "extras") WclJreInstaller.installRuntimeExtras(app) else WclJreInstaller.installJavaIfNeeded(app, item.key)
                        item.state = State.DONE
                    } catch (t: Throwable) {
                        // 完整堆栈：仅显示 message 往往无法定位问题（ROM 层 IO 错误的 message 常为空）
                        Log.e(TAG, "install ${item.key} failed", t)
                        item.error = Log.getStackTraceString(t)
                        item.state = State.FAILED
                    } finally {
                        if (left.decrementAndGet() == 0) {
                            installing = false
                            pool.shutdown()
                        }
                        activity.runOnUiThread { (overlay.getTag(R.id.wcl_more_panel) as Runnable).run() }
                    }
                }
            }
            (overlay.getTag(R.id.wcl_more_panel) as Runnable).run()
        }

        var shownStep = 0
        fun refresh() {
            if (!eulaAccepted(activity)) {
                if (shownStep != 1) { shownStep = 1; renderEula() }
                return
            }
            if (shownStep != 2) { shownStep = 2; renderSetup() }
            val permOk = WclStorageAccess.hasAccess(activity)
            permStatus.text = if (permOk) "✓ 已开启" else "未开启"
            permStatus.setTextColor(if (permOk) 0xFF2E7D32.toInt() else 0xFFC62828.toInt())
            permBtn.visibility = if (permOk) View.GONE else View.VISIBLE

            var allOk = true
            val errors = StringBuilder()
            items.forEach { item ->
                val ok = upToDate(activity, item) && item.state != State.RUNNING
                if (ok) item.state = State.DONE
                val st = rowStatus[item]!!
                when (item.state) {
                    State.DONE -> { st.text = "✓ 已就绪"; st.setTextColor(0xFF2E7D32.toInt()) }
                    State.RUNNING -> { st.text = "安装中…"; st.setTextColor(0xFF555555.toInt()) }
                    State.FAILED -> { st.text = "失败"; st.setTextColor(0xFFC62828.toInt()); errors.append(item.title).append("：\n").append(item.error).append('\n') }
                    State.PENDING -> { st.text = "等待"; st.setTextColor(0xFF555555.toInt()) }
                }
                rowBars[item]!!.visibility = if (item.state == State.RUNNING) View.VISIBLE else View.GONE
                if (item.state != State.DONE) allOk = false
            }
            errorView.text = errors.toString()
            errorView.visibility = if (errors.isEmpty()) View.GONE else View.VISIBLE
            val anyFailed = items.any { it.state == State.FAILED }
            retryBtn.visibility = if (anyFailed && !installing) View.VISIBLE else View.GONE
            retryBtn.setOnClickListener { startInstall() }
            doneBtn.isEnabled = permOk && allOk && !installing
            doneBtn.setOnClickListener { root.removeView(overlay); (activity as? Activity)?.let { WclGuide.maybeShow(it) } }
            // 无失败且未在安装：自动开始（不需要权限，权限与安装并行）
            if (!installing && !anyFailed && items.any { it.state != State.DONE }) startInstall()
        }
        overlay.setTag(R.id.wcl_more_panel, Runnable { refresh() })
        refresh()
        overlay.addView(
            ScrollView(activity).apply { isFillViewport = false; isVerticalScrollBarEnabled = true; addView(box) },
            FrameLayout.LayoutParams(dp(580), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER).apply { topMargin = dp(12); bottomMargin = dp(12) },
        )
        root.addView(overlay, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        overlay.bringToFront()
    }

    private const val EULA_TEXT = """Wonder Craft Launcher（WCL）是一款在 Android 上启动 Minecraft: Java 版的第三方启动器。

1. 与官方的关系
WCL 是第三方启动器，和 Mojang、微软没有关系。Minecraft 是 Mojang 的商标。

2. 正版与游戏文件
游戏文件从 Mojang 官方服务器或镜像站（如 BMCLAPI）下载。请你确保拥有 Minecraft: Java 版的合法授权，并遵守 Minecraft EULA 及使用准则。

3. 开源许可
WCL 基于 GPL-3.0 开源，内置的第三方组件（OpenJDK、LWJGL、GL4ES、MobileGlues、Zink 等）各自遵循其许可证，详见“关于”页。

4. 隐私
- 账号、设置、游戏文件都保存在你的设备本地，WCL 不收集也不上传你的个人信息。
- 联网只用于：下载游戏与依赖、拉取版本清单、登录验证（如你使用相应账号）。
- 导出日志功能会生成本地文件，是否发给他人由你决定；日志中的令牌会被屏蔽。
- 为了识别手机里已安装的渲染器插件，WCL 会读取已安装应用列表，这些信息只在本机使用。

5. 权限
WCL 需要“全部文件访问”权限，用来把游戏、版本和存档存放在 /storage/emulated/0/WCL，方便你管理与备份。

6. 免责声明
WCL 按“现状”提供，不对使用中可能造成的数据丢失、设备发热或其他损失作任何担保。"""
}
