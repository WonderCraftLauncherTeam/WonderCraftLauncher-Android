// libpojavexec_awt：安卓虚拟机与游戏 JVM（caciocavallo AWT）之间的画面、输入、剪贴板转发。
// 本库会被两个虚拟机各加载一次：先是安卓侧（dalvik），后是游戏侧（runtime）。

#include <jni.h>
#include <stddef.h>

#define BRIDGE_FN(name) Java_com_WCLTeam_WonderCraftLauncher_engine_WclBridge_##name
#define HOST_FN(name) Java_com_WCLTeam_WonderCraftLauncher_engine_HostActions_##name
#define HOST_CLASS "com/WCLTeam/WonderCraftLauncher/engine/HostActions"

static JavaVM *dalvik_vm;
static JavaVM *runtime_vm;

static jclass host_class;
static jmethodID host_open_link;
static jmethodID host_query_clipboard;
static jmethodID host_put_clipboard;

static jclass clipboard_class;             // 游戏 JVM 里的 CTCClipboard
static jmethodID clipboard_received;

static void clear_exception(JNIEnv *env) {
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
    }
}

jint JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) reserved;
    if (dalvik_vm == NULL) {
        dalvik_vm = vm;
        JNIEnv *env = NULL;
        if ((*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_4) != JNI_OK) return JNI_ERR;
        jclass local = (*env)->FindClass(env, HOST_CLASS);
        if (local == NULL) return JNI_ERR;
        host_class = (*env)->NewGlobalRef(env, local);
        (*env)->DeleteLocalRef(env, local);
        host_open_link = (*env)->GetStaticMethodID(env, host_class, "openLink",
                                                   "(Ljava/lang/String;)V");
        if (host_open_link == NULL) return JNI_ERR;
        host_query_clipboard = (*env)->GetStaticMethodID(env, host_class,
                                                         "querySystemClipboard", "()V");
        if (host_query_clipboard == NULL) return JNI_ERR;
        host_put_clipboard = (*env)->GetStaticMethodID(env, host_class, "putClipboardData",
                                                       "(Ljava/lang/String;Ljava/lang/String;)V");
        if (host_put_clipboard == NULL) return JNI_ERR;
    } else if (dalvik_vm != vm) {
        runtime_vm = vm;
    }
    return JNI_VERSION_1_4;
}

// 当前线程在游戏 JVM 中的 env。JNIEnv 只属于取得它的线程，不能跨线程缓存。
static JNIEnv *runtime_env(void) {
    if (runtime_vm == NULL) return NULL;
    JNIEnv *env = NULL;
    jint state = (*runtime_vm)->GetEnv(runtime_vm, (void **) &env, JNI_VERSION_1_4);
    if (state == JNI_OK) return env;
    if (state == JNI_EDETACHED &&
        (*runtime_vm)->AttachCurrentThreadAsDaemon(runtime_vm, (void *) &env, NULL) == JNI_OK) {
        return env;
    }
    return NULL;
}

static JNIEnv *dalvik_enter(int *attached) {
    *attached = 0;
    if (dalvik_vm == NULL) return NULL;
    JNIEnv *env = NULL;
    jint state = (*dalvik_vm)->GetEnv(dalvik_vm, (void **) &env, JNI_VERSION_1_4);
    if (state == JNI_OK) return env;
    if (state == JNI_EDETACHED &&
        (*dalvik_vm)->AttachCurrentThread(dalvik_vm, (void *) &env, NULL) == JNI_OK) {
        *attached = 1;
        return env;
    }
    return NULL;
}

static void dalvik_leave(int attached) {
    if (attached) (*dalvik_vm)->DetachCurrentThread(dalvik_vm);
}

// 跨虚拟机复制字符串（按 UTF-16 复制，任意字符均不丢失）
static jstring copy_string(JNIEnv *from, JNIEnv *to, jstring source) {
    if (source == NULL) return NULL;
    const jchar *chars = (*from)->GetStringChars(from, source, NULL);
    if (chars == NULL) return NULL;
    jstring result = (*to)->NewString(to, chars, (*from)->GetStringLength(from, source));
    (*from)->ReleaseStringChars(from, source, chars);
    return result;
}

// 两个版本的 caciocavallo 包名不同，返回全局引用
static jclass find_cacio_class(JNIEnv *env, const char *modern, const char *legacy) {
    jclass local = (*env)->FindClass(env, modern);
    if (local == NULL) {
        (*env)->ExceptionClear(env);
        local = (*env)->FindClass(env, legacy);
    }
    if (local == NULL) {
        clear_exception(env);
        return NULL;
    }
    jclass global = (*env)->NewGlobalRef(env, local);
    (*env)->DeleteLocalRef(env, local);
    return global;
}

// ---------------------------------------------------------------- 画面

JNIEXPORT jintArray JNICALL
BRIDGE_FN(renderAwtFrame)(JNIEnv *env, jclass cls) {
    (void) cls;
    static jclass screen;
    static jmethodID get_rgb;

    JNIEnv *game = runtime_env();
    if (game == NULL) return NULL;
    if (screen == NULL) {
        screen = find_cacio_class(game, "net/java/openjdk/cacio/ctc/CTCScreen",
                                  "com/github/caciocavallosilano/cacio/ctc/CTCScreen");
        if (screen == NULL) return NULL;
    }
    if (get_rgb == NULL) {
        get_rgb = (*game)->GetStaticMethodID(game, screen, "getCurrentScreenRGB", "()[I");
        if (get_rgb == NULL) {
            clear_exception(game);
            return NULL;
        }
    }

    jintArray source = (jintArray) (*game)->CallStaticObjectMethod(game, screen, get_rgb);
    clear_exception(game);
    if (source == NULL) return NULL;

    jsize length = (*game)->GetArrayLength(game, source);
    jintArray result = (*env)->NewIntArray(env, length);
    if (result != NULL) {
        jint *pixels = (*game)->GetIntArrayElements(game, source, NULL);
        if (pixels != NULL) {
            (*env)->SetIntArrayRegion(env, result, 0, length, pixels);
            (*game)->ReleaseIntArrayElements(game, source, pixels, JNI_ABORT);
        }
    }
    (*game)->DeleteLocalRef(game, source);      // 每帧产生一个，不删除将耗尽内存
    return result;
}

// ---------------------------------------------------------------- 输入

JNIEXPORT void JNICALL
BRIDGE_FN(sendAwtInput)(JNIEnv *env, jclass cls, jint type, jint i1, jint i2, jint i3, jint i4) {
    (void) env;
    (void) cls;
    static jclass input;
    static jmethodID receive;

    JNIEnv *game = runtime_env();
    if (game == NULL) return;
    if (input == NULL) {
        input = find_cacio_class(game, "net/java/openjdk/cacio/ctc/CTCAndroidInput",
                                 "com/github/caciocavallosilano/cacio/ctc/CTCAndroidInput");
        if (input == NULL) return;
    }
    if (receive == NULL) {
        receive = (*game)->GetStaticMethodID(game, input, "receiveData", "(IIIII)V");
        if (receive == NULL) {
            clear_exception(game);
            return;
        }
    }
    (*game)->CallStaticVoidMethod(game, input, receive, type, i1, i2, i3, i4);
    clear_exception(game);
}

JNIEXPORT void JNICALL
BRIDGE_FN(moveAwtWindow)(JNIEnv *env, jclass cls, jint dx, jint dy) {
    (void) env;
    (void) cls;
    JNIEnv *game = runtime_env();
    if (game == NULL || (*game)->PushLocalFrame(game, 16) != 0) return;

    jclass frame_class = (*game)->FindClass(game, "java/awt/Frame");
    jclass rect_class = frame_class ? (*game)->FindClass(game, "java/awt/Rectangle") : NULL;
    if (rect_class != NULL) {
        jmethodID get_frames = (*game)->GetStaticMethodID(game, frame_class, "getFrames",
                                                          "()[Ljava/awt/Frame;");
        jmethodID get_bounds = (*game)->GetMethodID(game, frame_class, "getBounds",
                                                    "(Ljava/awt/Rectangle;)Ljava/awt/Rectangle;");
        jmethodID set_bounds = (*game)->GetMethodID(game, frame_class, "setBounds",
                                                    "(Ljava/awt/Rectangle;)V");
        jmethodID new_rect = (*game)->GetMethodID(game, rect_class, "<init>", "()V");
        jfieldID x = (*game)->GetFieldID(game, rect_class, "x", "I");
        jfieldID y = (*game)->GetFieldID(game, rect_class, "y", "I");

        jobject bounds = (*game)->NewObject(game, rect_class, new_rect);
        jobjectArray frames = (*game)->CallStaticObjectMethod(game, frame_class, get_frames);
        jsize count = frames ? (*game)->GetArrayLength(game, frames) : 0;
        for (jsize i = 0; i < count; i++) {
            jobject frame = (*game)->GetObjectArrayElement(game, frames, i);
            jobject ignored = (*game)->CallObjectMethod(game, frame, get_bounds, bounds);
            (*game)->SetIntField(game, bounds, x, (*game)->GetIntField(game, bounds, x) + dx);
            (*game)->SetIntField(game, bounds, y, (*game)->GetIntField(game, bounds, y) + dy);
            (*game)->CallVoidMethod(game, frame, set_bounds, bounds);
            (*game)->DeleteLocalRef(game, ignored);
            (*game)->DeleteLocalRef(game, frame);
        }
    }
    clear_exception(game);
    (*game)->PopLocalFrame(game, NULL);
}

// ---------------------------------------------------------------- 打开链接与剪贴板

static void open_link(JNIEnv *game, jstring link) {
    int attached;
    JNIEnv *env = dalvik_enter(&attached);
    if (env == NULL) return;
    jstring copy = copy_string(game, env, link);
    if (copy != NULL) {
        (*env)->CallStaticVoidMethod(env, host_class, host_open_link, copy);
        clear_exception(env);
        (*env)->DeleteLocalRef(env, copy);
    }
    dalvik_leave(attached);
}

static void query_clipboard(JNIEnv *game, jclass cls) {
    if (clipboard_received == NULL) {
        clipboard_class = (*game)->NewGlobalRef(game, cls);
        clipboard_received = (*game)->GetStaticMethodID(
                game, cls, "systemClipboardDataReceived",
                "(Ljava/lang/String;Ljava/lang/String;)V");
        if (clipboard_received == NULL) {
            clear_exception(game);
            return;
        }
    }
    int attached;
    JNIEnv *env = dalvik_enter(&attached);
    if (env == NULL) return;
    (*env)->CallStaticVoidMethod(env, host_class, host_query_clipboard);
    clear_exception(env);
    dalvik_leave(attached);
}

static void put_clipboard(JNIEnv *game, jstring data, jstring mime) {
    int attached;
    JNIEnv *env = dalvik_enter(&attached);
    if (env == NULL) return;
    jstring data_copy = copy_string(game, env, data);
    jstring mime_copy = copy_string(game, env, mime);
    (*env)->CallStaticVoidMethod(env, host_class, host_put_clipboard, data_copy, mime_copy);
    clear_exception(env);
    (*env)->DeleteLocalRef(env, data_copy);
    (*env)->DeleteLocalRef(env, mime_copy);
    dalvik_leave(attached);
}

// 安卓侧读到剪贴板后送回游戏 JVM
JNIEXPORT void JNICALL
HOST_FN(nativeClipboardReceived)(JNIEnv *env, jclass cls, jstring data, jstring mime) {
    (void) cls;
    if (clipboard_received == NULL) return;
    JNIEnv *game = runtime_env();
    if (game == NULL) return;
    jstring data_copy = copy_string(env, game, data);
    jstring mime_copy = copy_string(env, game, mime);
    (*game)->CallStaticVoidMethod(game, clipboard_class, clipboard_received, data_copy, mime_copy);
    clear_exception(game);
    (*game)->DeleteLocalRef(game, data_copy);
    (*game)->DeleteLocalRef(game, mime_copy);
}

// ---------------------------------------------------------------- caciocavallo 的 native 入口

#define DESKTOP_PEER(prefix)                                                             \
    JNIEXPORT void JNICALL prefix##_CTCDesktopPeer_openFile(JNIEnv *env, jclass cls,     \
                                                            jstring path) {              \
        (void) cls;                                                                      \
        open_link(env, path);                                                            \
    }                                                                                    \
    JNIEXPORT void JNICALL prefix##_CTCDesktopPeer_openUri(JNIEnv *env, jclass cls,      \
                                                           jstring uri) {                \
        (void) cls;                                                                      \
        open_link(env, uri);                                                             \
    }

#define CLIPBOARD(prefix)                                                                \
    JNIEXPORT void JNICALL prefix##_CTCClipboard_nQuerySystemClipboard(JNIEnv *env,      \
                                                                       jclass cls) {     \
        query_clipboard(env, cls);                                                       \
    }                                                                                    \
    JNIEXPORT void JNICALL prefix##_CTCClipboard_nPutClipboardData(                      \
            JNIEnv *env, jclass cls, jstring data, jstring mime) {                       \
        (void) cls;                                                                      \
        put_clipboard(env, data, mime);                                                  \
    }

DESKTOP_PEER(Java_net_java_openjdk_cacio_ctc)
CLIPBOARD(Java_net_java_openjdk_cacio_ctc)
CLIPBOARD(Java_com_github_caciocavallosilano_cacio_ctc)
