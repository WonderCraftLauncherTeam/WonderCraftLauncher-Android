package com.WCLTeam.WonderCraftLauncher.activity

import com.WCLTeam.WonderCraftLauncher.util.WclCrashReport
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclInstallerBridge
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.lwjgl.glfw.CallbackBridge
import kotlin.math.roundToInt
import android.view.Surface
import android.view.TextureView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.WCLTeam.WonderCraftLauncher.R
import com.WCLTeam.WonderCraftLauncher.game.WclJreInstaller
import com.WCLTeam.WonderCraftLauncher.game.WclJvmBridge
import com.WCLTeam.WonderCraftLauncher.game.WclLaunchMessages
import com.WCLTeam.WonderCraftLauncher.game.WclLaunchPacket
import com.WCLTeam.WonderCraftLauncher.game.WclLaunchPlanner
import com.WCLTeam.WonderCraftLauncher.game.WclLaunchPreflight
import com.WCLTeam.WonderCraftLauncher.game.WclRuntimeSupport
import com.WCLTeam.WonderCraftLauncher.game.sdl.SdlBridge
import org.libsdl.app.SDLActivity
import org.libsdl.app.SDLSurface
import com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclShellSettings
import com.WCLTeam.WonderCraftLauncher.util.WclStorageAccess
import com.WCLTeam.WonderCraftLauncher.util.WclTheme
import com.WCLTeam.WonderCraftLauncher.engine.WclBridge
import com.WCLTeam.WonderCraftLauncher.engine.WclBridgeCallback
import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.launch.LaunchPlan
import java.util.concurrent.Executors

/**
 * 在默认进程中接收 [WclLaunchPacket]，解压内置 JRE，并在预检通过且桥接就绪后启动 JVM。
 * 不回调壳侧单例，不依赖跨进程静态字段，也不声明闪退问题已修复。
 */
class WclGameActivity : AppCompatActivity(), TextureView.SurfaceTextureListener, WclBridgeCallback {
    private lateinit var status: TextView
    private lateinit var panel: ScrollView
    private lateinit var backButton: Button
    private lateinit var textureView: TextureView
    private lateinit var controls: WclTouchControls
    private lateinit var menu: WclGameMenu
    private var surfaceTexture: SurfaceTexture? = null
    private var pendingPlan: LaunchPlan? = null
    private var gameSurface: Surface? = null
    private var started = false
    private var statusText: String = ""
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WclBridge.bindContext(this)
        status = TextView(this).apply {
            setTextColor(getColor(R.color.wcl_game_text_black))
            setPadding(dp(20), dp(20), dp(20), dp(20))
            textSize = 16f
            gravity = Gravity.CENTER
        }
        backButton = Button(this).apply {
            text = "返回首页"
            visibility = View.GONE
            setOnClickListener { finish() }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(status)
            addView(backButton, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
        }
        panel = ScrollView(this).apply {
            setBackgroundColor(getColor(R.color.wcl_game_panel_bg))
            isFillViewport = true
            addView(column)
        }
        textureView = TextureView(this).apply {
            surfaceTextureListener = this@WclGameActivity
        }
        controls = WclTouchControls(this).apply { visibility = View.GONE }
        menu = WclGameMenu(this, controls) {
            finishAndRemoveTask()
            android.os.Process.killProcess(android.os.Process.myPid())
        }.apply { visibility = View.GONE }
        val root = FrameLayout(this).apply {
            setBackgroundColor(getColor(R.color.wcl_game_panel_bg))
            addView(textureView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ))
            addView(controls, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ))
            addView(menu, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ))
            addView(panel, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ))
        }
        setContentView(root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WclTheme.applyCutout(window)
        hideSystemBars()
        // 游戏内返回键/返回手势等同于 Esc，避免误退出导致游戏进程处于异常状态
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (started && menu.isOpen) {
                    menu.close()
                } else if (started) {
                    sendKey(KEY_ESCAPE, true)
                    sendKey(KEY_ESCAPE, false)
                } else {
                    finish()
                }
            }
        })
        beginPrepare()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    /** SDL 原生代码通过该方法在当前 Activity 上显示对话框。 */
    @androidx.annotation.Keep
    fun messageboxShowMessageBox(
        flags: Int, title: String?, message: String?, buttonFlags: IntArray,
        buttonIds: IntArray, buttonTexts: Array<String>, colors: IntArray?,
    ): Int = SDLActivity.messageboxShowMessageBox(this, flags, title, message, buttonFlags, buttonIds, buttonTexts, colors)

    override fun onPause() {
        if (started) {
            controls.releaseAll()
            // 游戏进行中切换到后台时打开暂停菜单
            if (CallbackBridge.isGrabbing()) {
                sendKey(KEY_ESCAPE, true)
                sendKey(KEY_ESCAPE, false)
            }
        }
        super.onPause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (started) {
            val code = WclKeyMap.glfwCode(event.keyCode)
            if (code != null) {
                val pressed = event.action == KeyEvent.ACTION_DOWN
                sendKey(code, pressed)
                val typed = event.unicodeChar
                if (pressed && typed >= 32) CallbackBridge.sendChar(typed.toChar())
                return true
            }
        } else if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            // 游戏未运行（准备中、启动失败或虚拟机已退出）时，Esc 与返回键作用一致，避免界面无响应。
            if (event.action == KeyEvent.ACTION_UP) onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun sendKey(code: Int, pressed: Boolean) {
        CallbackBridge.sendKeyPress(code, 0.toChar(), 0, 0, pressed)
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    /** 游戏窗口大小 = 画面像素 × 分辨率缩放；宽高均取偶数。 */
    private fun applyWindowSize(surface: SurfaceTexture, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val scale = (WclShellSettings.scaleFactor(this) ?: 1f).coerceIn(0.25f, 1f)
        val w = (width * scale).roundToInt() and 1.inv()
        val h = (height * scale).roundToInt() and 1.inv()
        surface.setDefaultBufferSize(w, h)
        CallbackBridge.physicalWidth = width
        CallbackBridge.physicalHeight = height
        CallbackBridge.sendUpdateWindowSize(w, h)
    }

    override fun onResume() {
        super.onResume()
        WclBridge.bindContext(this)
        if (pendingPlan == null && !started && statusText.contains("全部文件访问")) {
            beginPrepare()
        }
    }

    private fun beginPrepare() {
        val packet = readPacket()
        if (packet == null) {
            show(WclLaunchMessages.MISSING_PACKET)
            return
        }
        if (!WclStorageAccess.ensureAccess(this)) {
            show(WclStorageAccess.missingAccessMessage())
            return
        }
        show("正在准备 Java 运行时…", busy = true)
        executor.execute {
            try {
                val javaPref = try {
                    WclShellSettings.javaFor(this, packet.versionId)
                } catch (_: Throwable) {
                    null
                }
                WclJreInstaller.installRuntimeExtras(this)
                val java = WclJreInstaller.ensureJava(this, WclInstallerBridge.gameVersionOf(packet.versionId), javaPref)
                if (java is WclJreInstaller.Result.Err) {
                    runOnUiThread { show(java.message) }
                    return@execute
                }
                val ok = java as WclJreInstaller.Result.Ok
                val config = packet.toLaunchConfig().copy(javaPath = ok.javaExecutable.absolutePath)
                val plan = WclLaunchPlanner.from(config)
                Log.i(TAG, plan.toString())
                val checked = WclLaunchPreflight.check(plan, WclRuntimeSupport.androidEnv(this))
                if (checked is WclLaunchPreflight.Result.Err) {
                    writeLog(plan, checked.message)
                    runOnUiThread { show(checked.message) }
                    return@execute
                }
                if (!WclJvmBridge.isAvailable()) {
                    val msg = WclLaunchMessages.jvmBridgeMissing(plan.gameLogFile)
                    writeLog(plan, msg)
                    runOnUiThread { show(msg) }
                    return@execute
                }
                val starting = "启动配置已就绪，正在尝试启动 Java 虚拟机。日志已写入 ${plan.gameLogFile}。"
                writeLog(plan, starting)
                runOnUiThread {
                    pendingPlan = plan
                    show(starting, busy = true)
                    tryStartJvm()
                }
            } catch (t: Throwable) {
                Log.e(TAG, "prepare failed", t)
                val msg = "启动准备失败：${t.javaClass.simpleName}: ${t.message}"
                runOnUiThread { show(msg) }
            }
        }
    }

    private fun tryStartJvm() {
        val plan = pendingPlan ?: return
        val surface = gameSurface ?: return
        if (started) return
        if (!WclJvmBridge.isAvailable()) {
            show(WclLaunchMessages.jvmBridgeMissing(plan.gameLogFile))
            return
        }
        started = true
        try {
            // 原生库已在 isAvailable() 中加载，窗口尺寸须在拼装启动参数之前写入
            surfaceTexture?.let { applyWindowSize(it, textureView.width, textureView.height) }
            SdlBridge.attach(this, textureView.parent as ViewGroup, surface)
            com.WCLTeam.WonderCraftLauncher.util.WclGameOptions.applyDefaults(plan.workingDir, com.WCLTeam.WonderCraftLauncher.ui.wireframe.WclShellSettings.autoChinese(this))
            WclCrashReport.onLaunch(this, readPacket()?.versionId.orEmpty(), plan.gameLogFile)
            WclJvmBridge.start(this, plan, surface, this)
            CallbackBridge.setGrabListener { grabbed -> runOnUiThread { controls.setGrabbed(grabbed) } }
            controls.visibility = View.VISIBLE
            menu.visibility = View.VISIBLE
            panel.visibility = View.GONE
        } catch (t: Throwable) {
            started = false
            Log.e(TAG, "start jvm failed", t)
            show("无法启动 Java 虚拟机：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun writeLog(plan: LaunchPlan, visible: String) {
        try {
            WclRuntimeSupport.writeGameLog(
                plan.gameLogFile,
                listOf("WCL game log", plan.toString(), visible),
            )
        } catch (e: Exception) {
            Log.w(TAG, "failed to write game log: ${e.message}")
        }
    }

    /** busy 为 true 表示仍在准备中；否则表示出错或已退出，此时显示返回按钮。 */
    private fun show(text: String, busy: Boolean = false) {
        statusText = text
        status.text = text
        backButton.visibility = if (busy) View.GONE else View.VISIBLE
        panel.visibility = if (started) View.GONE else View.VISIBLE
    }

    private fun readPacket(): WclLaunchPacket? {
        return if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(WclLaunchPacket.EXTRA, WclLaunchPacket::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(WclLaunchPacket.EXTRA)
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        surfaceTexture = surface
        gameSurface = Surface(surface)
        if (started && SdlBridge.isEnabled()) {
            // 从后台返回时获得的是新的画面
            SdlBridge.attach(this, textureView.parent as ViewGroup, gameSurface)
            SDLSurface.setNativeSurface(gameSurface)
            applyWindowSize(surface, width, height)
        }
        tryStartJvm()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        if (started) applyWindowSize(surface, width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        surfaceTexture = null
        if (SdlBridge.isEnabled()) SDLActivity.getSDLSurface()?.surfaceDestroyed()
        gameSurface?.release()
        gameSurface = null
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        menu.onFrame()
    }

    override fun onCursorModeChange(mode: Int) {
    }

    override fun onLog(log: String) {
        // 游戏日志已由原生 redirectStdio 写入；此处避免将 token 再次输出到界面
        Log.i(TAG, LaunchConfig.redactArgs(listOf(log)).firstOrNull() ?: log)
    }

    override fun onExit(code: Int) {
        // 原生层回调结束后即终止进程，记录须在此处同步写入
        if (code != 0) WclCrashReport.onAbnormalExit(this, code)
        runOnUiThread {
            started = false
            controls.releaseAll()
            controls.visibility = View.GONE
            menu.close()
            menu.visibility = View.GONE
            show("Java 虚拟机已退出，退出码 $code。日志已写入 ${pendingPlan?.gameLogFile ?: "/storage/emulated/0/WCL/log/wcl-game.log"}。")
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        CallbackBridge.setGrabListener(null)
        SdlBridge.detach()
        executor.shutdownNow()
        gameSurface?.release()
        gameSurface = null
    }

    companion object {
        private const val TAG = "WclGameActivity"
        private const val KEY_ESCAPE = 256
    }
}
