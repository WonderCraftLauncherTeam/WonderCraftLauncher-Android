package org.lwjgl.glfw;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;

import com.WCLTeam.WonderCraftLauncher.engine.HostActions;
import com.WCLTeam.WonderCraftLauncher.engine.WclBridge;
import com.WCLTeam.WonderCraftLauncher.game.sdl.SdlBridge;
import com.WCLTeam.WonderCraftLauncher.activity.WclKeyMap;

import android.view.MotionEvent;
import com.WCLTeam.WonderCraftLauncher.util.WclInputDebug;

import org.libsdl.app.SDLActivity;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * 与 pojavexec / input_bridge JNI 符号对齐的最小衔接层，在 WCL 执行路径下维护。
 * 负责加载 libpojavexec，并为游戏窗口与输入桥提供 native 入口。
 *
 * 类名和方法签名是 LWJGL/Pojav 体系的约定（input_bridge_v3.c 按名称查找），不可重命名。
 */
@Keep
public class CallbackBridge {
    public static final int CLIPBOARD_COPY = 2000;
    public static final int CLIPBOARD_PASTE = 2001;
    public static final int CLIPBOARD_OPEN = 2002;

    public static final int EVENT_TYPE_CHAR = 1000;
    public static final int EVENT_TYPE_CHAR_MODS = 1001;
    public static final int EVENT_TYPE_CURSOR_ENTER = 1002;
    public static final int EVENT_TYPE_CURSOR_POS = 1003;
    public static final int EVENT_TYPE_FRAMEBUFFER_SIZE = 1004;
    public static final int EVENT_TYPE_KEY = 1005;
    public static final int EVENT_TYPE_MOUSE_BUTTON = 1006;
    public static final int EVENT_TYPE_SCROLL = 1007;
    public static final int EVENT_TYPE_WINDOW_SIZE = 1008;

    public static volatile int windowWidth, windowHeight;
    public static volatile int physicalWidth, physicalHeight;
    public static float mouseX, mouseY, deltaX, deltaY;

    public static final ByteBuffer sGamepadButtonBuffer;
    public static final FloatBuffer sGamepadAxisBuffer;
    public static boolean sGamepadDirectInput = false;
    public static final boolean INPUT_DEBUG_ENABLED = false;

    private static volatile WclBridge bridge;
    private static volatile boolean grabbing;

    public static void setBridge(WclBridge value) {
        bridge = value;
    }

    // ---------- 以下 4 个方法由 input_bridge_v3.c 在加载时按名称查找，缺少任何一个都会导致库加载失败 ----------

    /** 游戏读写剪贴板或打开链接；action 取值为 CLIPBOARD_*。 */
    public static String accessAndroidClipboard(int action, String copy) {
        switch (action) {
            case CLIPBOARD_COPY:
                HostActions.writeClipboard(copy);
                return null;
            case CLIPBOARD_PASTE:
                String text = HostActions.readClipboard();
                return text == null ? "" : text;
            case CLIPBOARD_OPEN:
                HostActions.openLink(copy);
                return null;
            default:
                return null;
        }
    }

    /** 鼠标的游戏捕获状态发生变化时回调（在游戏线程上）。 */
    public interface GrabListener {
        void onGrabChanged(boolean grabbed);
    }

    private static volatile GrabListener grabListener;

    public static void setGrabListener(GrabListener listener) {
        grabListener = listener;
    }

    public static void onGrabStateChanged(boolean grab) {
        grabbing = grab;
        GrabListener listener = grabListener;
        if (listener != null) {
            listener.onGrabChanged(grab);
        }
        WclBridge target = bridge;
        if (target != null) {
            target.setCursorMode(grab ? WclBridge.CURSOR_DISABLED : WclBridge.CURSOR_ENABLED);
        }
    }

    public static void onDirectInputEnable() {
        sGamepadDirectInput = true;
    }

    /** 原生侧请求启动器配合（目前仅有 SDL 集成）。返回 false 表示未处理。 */
    public static boolean notifyLauncher(int type, int[] action) {
        // type 0 = SDL，action[0] 0 = 初始化启动器集成（见 utils.h）
        if (type == 0 && action != null && action.length > 0 && action[0] == 0) {
            return SdlBridge.enable();
        }
        android.util.Log.w("WclJvm", "notifyLauncher not handled, type=" + type);
        return false;
    }

    public static native boolean nativeSetInputReady(boolean ready);

    public static native String nativeClipboard(int action, byte[] copy);

    public static native void nativeSetGrabbing(boolean grab);

    public static native boolean nativeNotifyLauncher(int type, int[] action);

    public static native void nativeEnableGamepadDirectInput();

    public static native void nativeSetUseInputStackQueue(boolean useInputStackQueue);

    public static native void nativeSendCursorEnter(int entered);

    public static native void nativeSetWindowAttrib(int attrib, int value);

    public static native void setupBridgeWindow(Object surface);

    public static native int getFps();

    private static native boolean nativeSendChar(char codepoint);

    private static native boolean nativeSendCharMods(char codepoint, int mods);

    private static native void nativeSendKey(int key, int scancode, int action, int mods);

    private static native void nativeSendCursorPos(float x, float y);

    private static native void nativeSendMouseButton(int button, int action, int mods);

    private static native void nativeResetInputState();

    private static native void nativeSendScroll(double xoffset, double yoffset);

    private static native void nativeSendScreenSize(int width, int height);

    private static native ByteBuffer nativeCreateGamepadButtonBuffer();

    private static native ByteBuffer nativeCreateGamepadAxisBuffer();

    /** SDL 要求每次鼠标事件携带当前按下的全部按键。 */
    private static int sdlButtons;
    private static int sdlMoves;

    public static void sendCursorPos(float x, float y) {
        float dx = x - mouseX;
        float dy = y - mouseY;
        mouseX = x;
        mouseY = y;
        nativeSendCursorPos(x, y);
        if (!SdlBridge.isEnabled()) return;
        // 视角控制使用相对位移，菜单中使用绝对坐标
        try {
            if (grabbing) {
                SDLActivity.onNativeMouse(sdlButtons, MotionEvent.ACTION_MOVE, dx, dy, true);
            } else {
                SDLActivity.onNativeMouse(sdlButtons, MotionEvent.ACTION_MOVE, x, y, false);
            }
            if (sdlMoves++ < 5) WclInputDebug.log("sdl move x=" + x + " y=" + y + " grab=" + grabbing + " win=" + windowWidth + "x" + windowHeight);
        } catch (Throwable t) {
            WclInputDebug.log("sdl move FAILED " + t);
        }
    }

    private static void sdlKey(int glfwKey, boolean down) {
        if (!SdlBridge.isEnabled()) return;
        int code = WclKeyMap.androidCode(glfwKey);
        if (code == 0) return;
        if (down) {
            SDLActivity.onNativeKeyDown(code);
        } else {
            SDLActivity.onNativeKeyUp(code);
        }
    }

    public static void sendKeyPress(int keyCode, char keyChar, int scancode, int modifiers, boolean status) {
        nativeSendKey(keyCode, scancode, status ? 1 : 0, modifiers);
        if (status && keyChar != 0) {
            nativeSendCharMods(keyChar, modifiers);
        }
        sdlKey(keyCode, status);
    }

    /** 输入法输入的字符。按游戏所注册的字符回调类型分发。 */
    public static void sendChar(char codepoint) {
        if (SdlBridge.isEnabled()) {
            SDLActivity.onNativeTextInput(String.valueOf(codepoint));
        }
        if (!nativeSendCharMods(codepoint, 0)) {
            nativeSendChar(codepoint);
        }
    }

    public static void sendMouseButton(int button, boolean status) {
        nativeSendMouseButton(button, status ? 1 : 0, 0);
        if (!SdlBridge.isEnabled()) return;
        int bit = button == 0 ? MotionEvent.BUTTON_PRIMARY
                : button == 1 ? MotionEvent.BUTTON_SECONDARY
                : button == 2 ? MotionEvent.BUTTON_TERTIARY : 0;
        if (bit == 0) return;
        sdlButtons = status ? sdlButtons | bit : sdlButtons & ~bit;
        int action = status ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_UP;
        try {
            if (grabbing) {
                SDLActivity.onNativeMouse(sdlButtons, action, 0f, 0f, true);
            } else {
                SDLActivity.onNativeMouse(sdlButtons, action, mouseX, mouseY, false);
            }
            WclInputDebug.log("sdl button " + button + (status ? " down" : " up") + " buttons=" + sdlButtons + " at " + mouseX + "," + mouseY + " grab=" + grabbing);
        } catch (Throwable t) {
            WclInputDebug.log("sdl button FAILED " + t);
        }
    }

    public static void sendScroll(double xoffset, double yoffset) {
        nativeSendScroll(xoffset, yoffset);
        if (SdlBridge.isEnabled()) {
            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_SCROLL, (float) xoffset, (float) yoffset, false);
        }
    }

    public static void sendUpdateWindowSize(int w, int h) {
        windowWidth = w;
        windowHeight = h;
        nativeSendScreenSize(w, h);
        SdlBridge.resize(w, h);
    }

    public static boolean isGrabbing() {
        return grabbing;
    }

    public static void resetInputState() {
        nativeResetInputState();
        sdlButtons = 0;
    }

    static {
        ByteBuffer buttons;
        FloatBuffer axes;
        try {
            System.loadLibrary("pojavexec");
            buttons = nativeCreateGamepadButtonBuffer();
            ByteBuffer axis = nativeCreateGamepadAxisBuffer();
            axes = axis == null
                    ? ByteBuffer.allocateDirect(16).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    : axis.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        } catch (Throwable t) {
            android.util.Log.w("WclJvm", "pojavexec not loaded at class init", t);
            buttons = ByteBuffer.allocateDirect(32).order(ByteOrder.LITTLE_ENDIAN);
            axes = ByteBuffer.allocateDirect(16).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        }
        sGamepadButtonBuffer = buttons;
        sGamepadAxisBuffer = axes;
    }
}
