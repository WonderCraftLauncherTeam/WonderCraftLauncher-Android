package com.WCLTeam.WonderCraftLauncher.engine;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.util.Log;
import android.view.Surface;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;

import org.lwjgl.glfw.CallbackBridge;

/**
 * 启动器进程与游戏 JVM 之间的执行桥。
 *
 * 原生实现：
 * - libwcl（wcl/wcl_core.c）：日志管道、环境变量、工作目录、退出拦截、JavaVM 指针
 * - libpojavexec（wcl/wcl_linker.c、native_hooks/exit_hook.c）：dlopen、库搜索路径、hook
 * - libpojavexec_awt（wcl/wcl_awt.c）：AWT 画面与输入
 *
 * 原生代码按名字查找 {@link #receiveLog} 和 {@link #onExit}，重命名时必须同步修改 C 代码。
 */
@Keep
public final class WclBridge {
    private static final String TAG = "WclJvm";

    /** AWT（caciocavallo）画面的固定尺寸。 */
    public static final int AWT_WIDTH = 1280;
    public static final int AWT_HEIGHT = 720;

    public static final int CURSOR_DISABLED = 0;
    public static final int CURSOR_ENABLED = 1;

    // 事件类型值与 JVM 侧 CTCAndroidInput.receiveData 约定一致，不可修改
    private static final int EVENT_KEY_PRESS = 2;
    private static final int EVENT_KEY_RELEASE = 3;
    private static final int EVENT_BUTTON_PRESS = 4;
    private static final int EVENT_BUTTON_RELEASE = 5;
    private static final int EVENT_POINTER = 6;
    private static final int EVENT_CHAR = 7;
    private static final int EVENT_WINDOW_SIZE = 22;

    static {
        try {
            System.loadLibrary("wcl");
            System.loadLibrary("pojavexec_awt");
        } catch (Throwable t) {
            Log.w(TAG, "native libs not loaded at class init", t);
        }
    }

    private volatile WclBridgeCallback callback;
    private volatile boolean surfaceDestroyed;
    private Thread launchThread;
    private String logPath = "";
    private String gameDir;

    public static void bindContext(@NonNull Context context) {
        HostActions.bind(context);
    }

    public void setLogPath(@NonNull String path) {
        logPath = path;
    }

    public void setGameDir(String dir) {
        gameDir = dir;
    }

    /** 实际启动 JVM 的线程；{@link #execute} 在日志和窗口准备完成后启动该线程。 */
    public void setLaunchThread(@NonNull Thread thread) {
        launchThread = thread;
    }

    public void setSurfaceDestroyed(boolean destroyed) {
        surfaceDestroyed = destroyed;
    }

    public void execute(Surface surface, @NonNull WclBridgeCallback callback) {
        this.callback = callback;
        CallbackBridge.setBridge(this);
        receiveLog("==================== Before Start ====================\n");
        int error = redirectStdio(logPath);
        if (error != 0) {
            receiveLog("redirect stdio failed, error code: " + error + "\n");
        }
        if (surface != null) {
            attachWindow(surface);
        }
        if (launchThread == null) {
            Log.e(TAG, "execute: launch thread is null, cannot start JVM");
            return;
        }
        launchThread.start();
        Log.i(TAG, "launch thread started: " + launchThread.getName());
    }

    /** 游戏使用 GLFW 窗口；没有游戏目录时（运行普通 jar）使用 AWT 画面。 */
    private void attachWindow(Surface surface) {
        if (gameDir != null) {
            CallbackBridge.setupBridgeWindow(surface);
            return;
        }
        new Thread(() -> drawAwtFrames(surface), "WclAwtRenderer").start();
    }

    private void drawAwtFrames(Surface surface) {
        Bitmap frame = Bitmap.createBitmap(AWT_WIDTH, AWT_HEIGHT, Bitmap.Config.ARGB_8888);
        try {
            while (!surfaceDestroyed && surface.isValid()) {
                Canvas canvas = surface.lockCanvas(null);
                canvas.drawRGB(0, 0, 0);
                int[] pixels = renderAwtFrame();
                if (pixels != null) {
                    frame.setPixels(pixels, 0, AWT_WIDTH, 0, 0, AWT_WIDTH, AWT_HEIGHT);
                    canvas.drawBitmap(frame, 0, 0, null);
                }
                surface.unlockCanvasAndPost(canvas);
            }
        } catch (Throwable t) {
            receiveLog("AWT renderer stopped: " + t + "\n");
        } finally {
            frame.recycle();
        }
    }

    // ---------- 供原生代码与启动器调用的回调 ----------

    public void receiveLog(String line) {
        WclBridgeCallback target = callback;
        if (target != null) {
            target.onLog(line);
        }
    }

    public void onExit(int code) {
        WclBridgeCallback target = callback;
        if (target != null) {
            target.onLog("\nOpenJDK exited with code : " + code + "\n");
            target.onExit(code);
        }
    }

    public void setCursorMode(int mode) {
        WclBridgeCallback target = callback;
        if (target != null) {
            target.onCursorModeChange(mode);
        }
    }

    // ---------- AWT 输入 ----------

    public void pushMouseButton(int button, boolean press) {
        sendAwtInput(press ? EVENT_BUTTON_PRESS : EVENT_BUTTON_RELEASE, button, 0, 0, 0);
    }

    public void pushPointer(int x, int y) {
        sendAwtInput(EVENT_POINTER, 0, 0, x, y);
    }

    public void pushKey(int keyCode, int keyChar, boolean press) {
        sendAwtInput(press ? EVENT_KEY_PRESS : EVENT_KEY_RELEASE, keyCode, keyChar, 0, 0);
    }

    public void pushChar(char keyChar) {
        sendAwtInput(EVENT_CHAR, keyChar, 0, 0, 0);
    }

    public void pushWindowSize(int width, int height) {
        sendAwtInput(EVENT_WINDOW_SIZE, width, height, 0, 0);
    }

    // ---------- native ----------

    /** 将 stdout/stderr 重定向到日志管道，写入 logPath 并回调 {@link #receiveLog}。0 表示成功。 */
    private native int redirectStdio(String logPath);

    public native void setenv(String name, String value);

    public native int chdir(String path);

    /** 以 RTLD_GLOBAL 方式加载动态库，失败返回 0。 */
    public native long dlopen(String path);

    public native void setLdLibraryPath(String path);

    /** 进程退出时回调 {@link #onExit}。 */
    public native void installExitTrap();

    public static native void initializeHooks();

    public static native long getJavaVMPointer();

    /** 为对象创建全局引用，返回其地址字符串，供原生库通过环境变量获取。 */
    public static native String pinGlobalRef(Object object);

    private static native int[] renderAwtFrame();

    private static native void sendAwtInput(int type, int i1, int i2, int i3, int i4);

    public static native void moveAwtWindow(int dx, int dy);
}
