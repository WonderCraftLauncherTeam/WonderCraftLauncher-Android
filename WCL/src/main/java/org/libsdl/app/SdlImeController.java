package org.libsdl.app;

/**
 * 只记录 SDL 文本输入通道是否打开。软键盘本身由游戏界面的 WclTouchControls 弹出，
 * 文字经 CallbackBridge 传入 SDL，此处不再另建隐藏输入框。
 */
final class SdlImeController {
    enum Source { GAME, LAUNCHER, BACK }

    private static volatile boolean active;

    private SdlImeController() {
    }

    static boolean requestShow(Source source) {
        active = true;
        return true;
    }

    static boolean requestShow(Source source, int inputType, int x, int y, int w, int h) {
        active = true;
        return true;
    }

    static void requestHide(Source source) {
        active = false;
    }

    static boolean isTextInputActive() {
        return active;
    }

    static boolean isInputAccepted() {
        return active;
    }

    static boolean isEditAvailable() {
        return false;
    }

    static void notifyVisibilityChanged(boolean visible) {
    }

    static void reset() {
        active = false;
    }
}
