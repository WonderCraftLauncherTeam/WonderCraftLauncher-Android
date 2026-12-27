package com.WCLTeam.WonderCraftLauncher.game.sdl;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;
import android.view.ViewGroup;

import org.libsdl.app.SDL;
import org.libsdl.app.SDLActivity;
import org.libsdl.app.SDLSurface;
import org.lwjgl.glfw.CallbackBridge;

/**
 * MC 26.3 起使用 SDL 取代 GLFW。SDL 的安卓后端需要 Java 侧配合：此处将其挂接到游戏界面现有的画面上。
 * <p>
 * 界面创建画面时调用 {@link #attach}；游戏内 SDL 初始化时，原生钩子经 CallbackBridge.notifyLauncher
 * 调用 {@link #enable}。旧版本不使用 SDL，{@link #isEnabled} 始终为 false。
 */
public final class SdlBridge {
    private static final String TAG = "SdlBridge";

    private static Activity activity;
    private static ViewGroup layout;
    private static Surface surface;
    private static volatile boolean enabled;

    private SdlBridge() {
    }

    public static synchronized void attach(Activity host, ViewGroup container, Surface gameSurface) {
        activity = host;
        layout = container;
        surface = gameSurface;
    }

    public static synchronized void detach() {
        enabled = false;
        activity = null;
        layout = null;
        surface = null;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /** 由 SDL_Init 的钩子在游戏线程上调用。 */
    public static synchronized boolean enable() {
        if (enabled) return true;
        if (activity == null || surface == null) {
            Log.e(TAG, "no game surface to attach SDL to");
            com.WCLTeam.WonderCraftLauncher.util.WclInputDebug.log("no game surface to attach SDL to");
            return false;
        }
        try {
            System.loadLibrary("SDL3");
            SDL.setupJNI();
            SDL.initialize();
            SDL.setContext(activity);
            // SDLSurface 是 View，须在主线程创建；游戏线程在此等待其完成
            final Activity host = activity;
            final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            final Throwable[] failure = {null};
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    enabled = true;
                    SDL.setContext(host);
                    SDLActivity.externalInitialize(new SDLSurface(host), layout, surface);
                    resize(CallbackBridge.windowWidth, CallbackBridge.windowHeight);
                } catch (Throwable t) {
                    failure[0] = t;
                } finally {
                    done.countDown();
                }
            });
            if (!done.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new IllegalStateException("main thread did not answer");
            }
            if (failure[0] != null) throw failure[0];
            Log.i(TAG, "SDL attached");
            com.WCLTeam.WonderCraftLauncher.util.WclInputDebug.log("SDL attached ok, surface=" + SDLActivity.getSDLSurface());
            return true;
        } catch (Throwable t) {
            enabled = false;
            Log.e(TAG, "SDL attach failed", t);
            com.WCLTeam.WonderCraftLauncher.util.WclInputDebug.log("SDL attach FAILED " + t);
            return false;
        }
    }

    public static void resize(int width, int height) {
        if (!enabled || width <= 0 || height <= 0) return;
        SDLSurface view = SDLActivity.getSDLSurface();
        if (view == null) return;
        // surfaceChanged 会登记分辨率并通知 SDL 画面就绪
        view.surfaceChanged(null, 0, width, height);
    }

    // ---- 以下由 libpojavexec 实现，名称与 input_bridge_v3.c 对应 ----

    public static native void initializeControllerSubsystems();

    public static native boolean isSdlRenderActive();

    public static native boolean setNativeTextInputActive(boolean active);

    public static native boolean isNativeTextInputActive();
}
