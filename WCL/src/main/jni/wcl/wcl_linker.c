// 编入 libpojavexec：WclBridge 的动态链接相关原生方法。

#include <jni.h>
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <android/log.h>

#include <androidnsbypass/nsbypass.h>
#include "global_state.h"
#include "log.h"

#define TAG "WclJvm"
#define BRIDGE_FN(name) Java_com_WCLTeam_WonderCraftLauncher_engine_WclBridge_##name

typedef void (*update_search_path_fn)(const char *);

JNIEXPORT void JNICALL
BRIDGE_FN(setLdLibraryPath)(JNIEnv *env, jobject self, jstring path) {
    (void) self;
    if (path == NULL) return;
    void *libdl = dlopen("libdl.so", RTLD_LAZY);
    void *symbol = libdl ? dlsym(libdl, "android_update_LD_LIBRARY_PATH") : NULL;
    if (symbol == NULL && libdl != NULL) {
        symbol = dlsym(libdl, "__loader_android_update_LD_LIBRARY_PATH");
    }
    if (symbol == NULL) {
        __android_log_print(ANDROID_LOG_ERROR, TAG,
                            "android_update_LD_LIBRARY_PATH unavailable, search path unchanged");
        return;
    }
    const char *value = (*env)->GetStringUTFChars(env, path, NULL);
    if (value == NULL) return;
    ((update_search_path_fn) symbol)(value);
    (*env)->ReleaseStringUTFChars(env, path, value);
}

JNIEXPORT jlong JNICALL
BRIDGE_FN(dlopen)(JNIEnv *env, jobject self, jstring path) {
    (void) self;
    if (path == NULL) return 0;
    const char *name = (*env)->GetStringUTFChars(env, path, NULL);
    if (name == NULL) return 0;

    void *handle = dlopen(name, RTLD_GLOBAL | RTLD_LAZY);
    if (handle == NULL) {
        // 普通 dlopen 打不开时改用逃逸命名空间，以便加载私有 API 库
        handle = linker_ns_dlopen(name, RTLD_GLOBAL | RTLD_LAZY, app_escapeNs);
    }
    if (handle == NULL) {
        const char *error = dlerror();
        WCL_LOG("DLOPEN: %s failed: %s", name, error ? error : "unknown error");
    } else {
        WCL_LOG("DLOPEN: loaded %s", name);
    }
    (*env)->ReleaseStringUTFChars(env, path, name);
    return (jlong) (uintptr_t) handle;
}
