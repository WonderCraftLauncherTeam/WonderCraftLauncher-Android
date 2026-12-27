package com.WCLTeam.WonderCraftLauncher.game

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Process
import android.util.Log
import com.WCLTeam.WonderCraftLauncher.engine.WclBridgeCallback
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 在独立进程中运行 Forge / NeoForge 安装器。一个进程只能启动一次 JVM，且 JVM 退出时会终止整个进程，
 * 因此不能放在启动器进程中；结果只能通过日志判断。
 */
class WclInstallerService : Service() {
    private var started = false

    override fun onBind(intent: Intent?): IBinder = Binder()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val javaHome = intent?.getStringExtra(EXTRA_JAVA_HOME)
        val args = intent?.getStringArrayExtra(EXTRA_ARGS)
        val workDir = intent?.getStringExtra(EXTRA_WORK_DIR)
        val log = intent?.getStringExtra(EXTRA_LOG)
        if (started || javaHome == null || args == null || workDir == null || log == null) return START_NOT_STICKY
        started = true
        val bridge = WclNativeLauncher.prepareTool(this, File(javaHome), args, workDir, log)
        bridge.execute(null, object : WclBridgeCallback {
            override fun onCursorModeChange(mode: Int) = Unit
            override fun onLog(log: String?) = Unit
            override fun onExit(code: Int) {
                Log.i(TAG, "installer exit $code")
                Process.killProcess(Process.myPid())
            }
        })
        return START_NOT_STICKY
    }

    companion object {
        private const val TAG = "WclInstallerService"
        private const val EXTRA_JAVA_HOME = "javaHome"
        private const val EXTRA_ARGS = "args"
        private const val EXTRA_WORK_DIR = "workDir"
        private const val EXTRA_LOG = "log"
        private const val TIMEOUT_MINUTES = 30L

        /** 运行一次 `java [args]`，等待安装进程结束。会阻塞，不可在主线程调用。 */
        fun run(
            context: Context,
            javaHome: File,
            args: List<String>,
            workDir: File,
            log: File,
            onTick: () -> Unit,
        ) {
            val app = context.applicationContext
            log.parentFile?.mkdirs()
            log.delete()
            val intent = Intent(app, WclInstallerService::class.java)
                .putExtra(EXTRA_JAVA_HOME, javaHome.absolutePath)
                .putExtra(EXTRA_ARGS, args.toTypedArray())
                .putExtra(EXTRA_WORK_DIR, workDir.absolutePath)
                .putExtra(EXTRA_LOG, log.absolutePath)
            val gone = CountDownLatch(1)
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit
                override fun onServiceDisconnected(name: ComponentName?) = gone.countDown()
            }
            app.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            try {
                app.startService(intent)
                val deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(TIMEOUT_MINUTES)
                while (!gone.await(1, TimeUnit.SECONDS)) {
                    check(System.currentTimeMillis() < deadline) { "安装器运行超过 $TIMEOUT_MINUTES 分钟仍未结束" }
                    onTick()
                }
            } finally {
                app.unbindService(connection)
                app.stopService(intent)
            }
        }
    }
}
