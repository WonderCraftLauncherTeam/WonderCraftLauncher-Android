package com.WCLTeam.WonderCraftLauncher.engine;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import java.io.File;
import java.lang.ref.WeakReference;

/**
 * 游戏请求安卓系统执行的操作：打开链接、读写剪贴板。
 * wcl/wcl_awt.c 按名称查找此处的静态方法。
 */
@Keep
public final class HostActions {
    private static final String TAG = "WclJvm";
    private static final String CLIP_LABEL = "WCL";

    private static volatile Context appContext;
    private static volatile WeakReference<Activity> activityRef = new WeakReference<>(null);

    private HostActions() {
    }

    static void bind(Context context) {
        appContext = context.getApplicationContext();
        if (context instanceof Activity) {
            activityRef = new WeakReference<>((Activity) context);
        }
    }

    public static void openLink(String link) {
        Activity activity = activityRef.get();
        if (activity == null || link == null) {
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW);
                if (link.startsWith("http")) {
                    intent.setData(Uri.parse(link));
                } else {
                    String path = link.startsWith("file:")
                            ? Uri.decode(link.replaceFirst("^file:/+", "/"))
                            : link;
                    Uri uri = FileProvider.getUriForFile(
                            activity,
                            activity.getPackageName() + ".provider",
                            new File(path));
                    intent.setDataAndType(uri, "*/*");
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                }
                activity.startActivity(Intent.createChooser(intent, ""));
            } catch (Exception e) {
                Log.e(TAG, "openLink failed: " + link, e);
            }
        });
    }

    /** 剪贴板中的纯文本；没有则返回 null。 */
    @Nullable
    public static String readClipboard() {
        ClipboardManager clipboard = clipboard();
        if (clipboard == null) {
            return null;
        }
        ClipData data = clipboard.getPrimaryClip();
        if (data == null || data.getItemCount() == 0) {
            return null;
        }
        CharSequence text = data.getItemAt(0).getText();
        return text == null ? null : text.toString();
    }

    public static void writeClipboard(String text) {
        ClipboardManager clipboard = clipboard();
        if (clipboard != null && text != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL, text));
        }
    }

    /** AWT 侧异步读取剪贴板：结果经 {@link #nativeClipboardReceived} 返回。 */
    public static void querySystemClipboard() {
        Activity activity = activityRef.get();
        if (activity == null) {
            return;
        }
        activity.runOnUiThread(() -> {
            String text = readClipboard();
            nativeClipboardReceived(text, text == null ? null : "plain");
        });
    }

    public static void putClipboardData(String data, String mimeType) {
        Activity activity = activityRef.get();
        if (activity == null || data == null) {
            return;
        }
        activity.runOnUiThread(() -> {
            ClipboardManager clipboard = clipboard();
            if (clipboard == null) {
                return;
            }
            ClipData clip = "text/html".equals(mimeType)
                    ? ClipData.newHtmlText(CLIP_LABEL, data, data)
                    : ClipData.newPlainText(CLIP_LABEL, data);
            clipboard.setPrimaryClip(clip);
        });
    }

    @Nullable
    private static ClipboardManager clipboard() {
        Context context = appContext;
        return context == null
                ? null
                : (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
    }

    private static native void nativeClipboardReceived(String data, String mimeType);
}
