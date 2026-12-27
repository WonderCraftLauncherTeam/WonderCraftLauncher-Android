// libwcl：WclBridge 的进程级原生实现。
// 日志管道、环境变量、工作目录、退出拦截、JavaVM 指针。

#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <android/log.h>

#include "wcl_internal.h"

#define TAG "WclJvm"
#define BRIDGE_FN(name) Java_com_WCLTeam_WonderCraftLauncher_engine_WclBridge_##name

#define LOG_ERROR(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

// ---------------------------------------------------------------- 日志管道

static pthread_mutex_t log_lock = PTHREAD_MUTEX_INITIALIZER;
static JavaVM *log_vm;
static jobject log_bridge;          // 全局引用，受 log_lock 保护
static jmethodID log_receive;
static int log_read_fd = -1;
static int log_file_fd = -1;

/*
 * UTF-8 → UTF-16。非法字节替换为 U+FFFD；末尾不完整的序列留到下次读取，
 * 避免中文、表情符号在缓冲区边界处被截断而产生乱码。dst 容量须不小于 len。
 * 返回写出的 jchar 数，*used 为消费掉的字节数。
 */
static size_t decode_utf8(const unsigned char *src, size_t len, jchar *dst, size_t *used) {
    size_t i = 0, out = 0;
    while (i < len) {
        unsigned char lead = src[i];
        size_t need;
        uint32_t cp;
        unsigned char low = 0x80, high = 0xBF;  // 第二个字节的合法范围

        if (lead < 0x80) {
            dst[out++] = lead;
            i++;
            continue;
        } else if (lead >= 0xC2 && lead <= 0xDF) {
            need = 1;
            cp = lead & 0x1F;
        } else if (lead >= 0xE0 && lead <= 0xEF) {
            need = 2;
            cp = lead & 0x0F;
            if (lead == 0xE0) low = 0xA0;
            if (lead == 0xED) high = 0x9F;
        } else if (lead >= 0xF0 && lead <= 0xF4) {
            need = 3;
            cp = lead & 0x07;
            if (lead == 0xF0) low = 0x90;
            if (lead == 0xF4) high = 0x8F;
        } else {
            dst[out++] = 0xFFFD;
            i++;
            continue;
        }

        size_t have = 1;
        while (have <= need && i + have < len) {
            unsigned char next = src[i + have];
            if (next < low || next > high) break;
            cp = (cp << 6) | (next & 0x3F);
            low = 0x80;
            high = 0xBF;
            have++;
        }
        if (have <= need) {
            if (i + have >= len) break;     // 序列尚未读完
            dst[out++] = 0xFFFD;            // 序列被打断
            i += have;
            continue;
        }
        if (cp >= 0x10000) {
            cp -= 0x10000;
            dst[out++] = (jchar) (0xD800 | (cp >> 10));
            dst[out++] = (jchar) (0xDC00 | (cp & 0x3FF));
        } else {
            dst[out++] = (jchar) cp;
        }
        i += have;
    }
    *used = i;
    return out;
}

static void deliver(JNIEnv *env, const jchar *text, size_t length) {
    pthread_mutex_lock(&log_lock);
    jobject bridge = log_bridge ? (*env)->NewLocalRef(env, log_bridge) : NULL;
    pthread_mutex_unlock(&log_lock);
    if (bridge == NULL) return;

    jstring line = (*env)->NewString(env, text, (jsize) length);
    if (line != NULL) {
        (*env)->CallVoidMethod(env, bridge, log_receive, line);
        (*env)->DeleteLocalRef(env, line);
    }
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    (*env)->DeleteLocalRef(env, bridge);
}

static void write_fully(int fd, const unsigned char *data, size_t length) {
    while (length > 0) {
        ssize_t written = write(fd, data, length);
        if (written < 0 && errno == EINTR) continue;
        if (written <= 0) return;
        data += written;
        length -= (size_t) written;
    }
}

static void *log_pump(void *unused) {
    (void) unused;
    JNIEnv *env = NULL;
    if ((*log_vm)->AttachCurrentThread(log_vm, (void *) &env, NULL) != JNI_OK) {
        LOG_ERROR("log thread cannot attach to the VM");
        return NULL;
    }
    unsigned char bytes[4096];
    jchar chars[4096];
    size_t pending = 0;
    for (;;) {
        ssize_t got = read(log_read_fd, bytes + pending, sizeof(bytes) - pending);
        if (got < 0 && errno == EINTR) continue;
        if (got <= 0) break;                // 出错或写端全部关闭
        if (log_file_fd >= 0) write_fully(log_file_fd, bytes + pending, (size_t) got);
        pending += (size_t) got;

        size_t used = 0;
        size_t count = decode_utf8(bytes, pending, chars, &used);
        pending -= used;                    // 剩余最多 3 个字节
        memmove(bytes, bytes + used, pending);
        if (count > 0) deliver(env, chars, count);
    }
    (*log_vm)->DetachCurrentThread(log_vm);
    return NULL;
}

/* 返回 0 成功；1 创建管道失败；2 重定向失败；4 找不到回调方法；5 创建线程失败。 */
JNIEXPORT jint JNICALL
BRIDGE_FN(redirectStdio)(JNIEnv *env, jobject self, jstring path) {
    jclass cls = (*env)->GetObjectClass(env, self);
    jmethodID receive = (*env)->GetMethodID(env, cls, "receiveLog", "(Ljava/lang/String;)V");
    (*env)->DeleteLocalRef(env, cls);
    if (receive == NULL) {
        (*env)->ExceptionClear(env);
        return 4;
    }

    pthread_mutex_lock(&log_lock);
    if (log_bridge != NULL) (*env)->DeleteGlobalRef(env, log_bridge);
    log_bridge = (*env)->NewGlobalRef(env, self);
    log_receive = receive;
    pthread_mutex_unlock(&log_lock);

    if (log_read_fd >= 0) return 0;         // 已重定向过，仅需更换回调对象

    int fds[2];
    if (pipe(fds) != 0) {
        LOG_ERROR("cannot create log pipe: %s", strerror(errno));
        return 1;
    }
    setvbuf(stdout, NULL, _IOLBF, 0);
    setvbuf(stderr, NULL, _IONBF, 0);
    if (dup2(fds[1], STDOUT_FILENO) != STDOUT_FILENO ||
        dup2(fds[1], STDERR_FILENO) != STDERR_FILENO) {
        LOG_ERROR("cannot redirect stdio: %s", strerror(errno));
        close(fds[0]);
        close(fds[1]);
        return 2;
    }
    close(fds[1]);
    log_read_fd = fds[0];

    if (path != NULL) {
        const char *file = (*env)->GetStringUTFChars(env, path, NULL);
        if (file != NULL) {
            if (file[0] != '\0') {
                log_file_fd = open(file, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0644);
                if (log_file_fd < 0) LOG_ERROR("cannot open log file %s: %s", file, strerror(errno));
            }
            (*env)->ReleaseStringUTFChars(env, path, file);
        }
    }

    (*env)->GetJavaVM(env, &log_vm);
    pthread_t thread;
    if (pthread_create(&thread, NULL, log_pump, NULL) != 0) return 5;
    pthread_detach(thread);
    return 0;
}

// ---------------------------------------------------------------- 进程环境

JNIEXPORT void JNICALL
BRIDGE_FN(setenv)(JNIEnv *env, jobject self, jstring name, jstring value) {
    (void) self;
    if (name == NULL || value == NULL) return;
    const char *key = (*env)->GetStringUTFChars(env, name, NULL);
    const char *val = (*env)->GetStringUTFChars(env, value, NULL);
    if (key != NULL && val != NULL && setenv(key, val, 1) != 0) {
        LOG_ERROR("setenv %s failed: %s", key, strerror(errno));
    }
    if (val != NULL) (*env)->ReleaseStringUTFChars(env, value, val);
    if (key != NULL) (*env)->ReleaseStringUTFChars(env, name, key);
}

JNIEXPORT jint JNICALL
BRIDGE_FN(chdir)(JNIEnv *env, jobject self, jstring path) {
    (void) self;
    if (path == NULL) return -1;
    const char *dir = (*env)->GetStringUTFChars(env, path, NULL);
    if (dir == NULL) return -1;
    int result = chdir(dir);
    if (result != 0) LOG_ERROR("chdir %s failed: %s", dir, strerror(errno));
    (*env)->ReleaseStringUTFChars(env, path, dir);
    return result;
}

JNIEXPORT jlong JNICALL
BRIDGE_FN(getJavaVMPointer)(JNIEnv *env, jclass cls) {
    (void) cls;
    JavaVM *vm = NULL;
    if ((*env)->GetJavaVM(env, &vm) != JNI_OK) return -1;
    return (jlong) (uintptr_t) vm;
}

// 引用故意不释放：原生库在整个进程生命周期内使用它。
JNIEXPORT jstring JNICALL
BRIDGE_FN(pinGlobalRef)(JNIEnv *env, jclass cls, jobject object) {
    (void) cls;
    if (object == NULL) return NULL;
    jobject ref = (*env)->NewGlobalRef(env, object);
    if (ref == NULL) return NULL;
    char address[32];
    snprintf(address, sizeof(address), "%p", (void *) ref);
    return (*env)->NewStringUTF(env, address);
}

// ---------------------------------------------------------------- 退出拦截

static JavaVM *exit_vm;
static jobject exit_bridge;
static jmethodID exit_callback;

_Noreturn void nominal_exit(int code) {
    JNIEnv *env = NULL;
    if (exit_vm != NULL) {
        jint state = (*exit_vm)->GetEnv(exit_vm, (void **) &env, JNI_VERSION_1_6);
        if (state == JNI_EDETACHED &&
            (*exit_vm)->AttachCurrentThread(exit_vm, (void *) &env, NULL) != JNI_OK) {
            env = NULL;
        }
    }
    if (env == NULL) {
        // 无法进入安卓虚拟机则无法执行正常退出流程，直接结束进程组
        killpg(getpgrp(), SIGTERM);
        _exit(code);
    }
    if (code != 0 && exit_bridge != NULL) {
        (*env)->CallVoidMethod(env, exit_bridge, exit_callback, (jint) code);
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    }
    jclass system = (*env)->FindClass(env, "java/lang/System");
    jmethodID exit_method = (*env)->GetStaticMethodID(env, system, "exit", "(I)V");
    (*env)->CallStaticVoidMethod(env, system, exit_method, 0);
    for (;;) pause();
}

JNIEXPORT void JNICALL
BRIDGE_FN(installExitTrap)(JNIEnv *env, jobject self) {
    jclass cls = (*env)->GetObjectClass(env, self);
    jmethodID on_exit = (*env)->GetMethodID(env, cls, "onExit", "(I)V");
    (*env)->DeleteLocalRef(env, cls);
    if (on_exit == NULL) return;            // 保留异常，交由 Java 侧处理
    if (exit_bridge != NULL) (*env)->DeleteGlobalRef(env, exit_bridge);
    exit_bridge = (*env)->NewGlobalRef(env, self);
    exit_callback = on_exit;
    (*env)->GetJavaVM(env, &exit_vm);
}
