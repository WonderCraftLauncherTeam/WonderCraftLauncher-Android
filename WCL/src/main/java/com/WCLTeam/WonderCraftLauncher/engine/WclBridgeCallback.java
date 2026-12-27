package com.WCLTeam.WonderCraftLauncher.engine;

import androidx.annotation.Keep;

/** {@link WclBridge} 向界面层上报的事件。 */
@Keep
public interface WclBridgeCallback {
    void onCursorModeChange(int mode);

    void onLog(String log);

    void onExit(int code);
}
