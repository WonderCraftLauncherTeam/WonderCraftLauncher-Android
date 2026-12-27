// utils.c — 原生层公共辅助函数（自 Amethyst-Android 经上游迁移，见 NOTICE）
// android.view.Surface 与 android.os.OpenJDKNativeRegister 为运行时类挂钩，保留原类名
#include <jni.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <unistd.h>
#include <android/log.h>

#include "environ/environ.h"
#include "utils.h"
#include "log.h"


long shared_awt_surface;

char** convert_to_char_array(JNIEnv *env, jobjectArray jstringArray) {
    int num_rows = (*env)->GetArrayLength(env, jstringArray);
    char **cArray = (char **) malloc(num_rows * sizeof(char*));
    jstring row;

    for (int i = 0; i < num_rows; i++) {
        row = (jstring) (*env)->GetObjectArrayElement(env, jstringArray, i);
        cArray[i] = (char*)(*env)->GetStringUTFChars(env, row, 0);
    }

    return cArray;
}

jobjectArray convert_from_char_array(JNIEnv *env, char **charArray, int num_rows) {
    jobjectArray resultArr = (*env)->NewObjectArray(env, num_rows, (*env)->FindClass(env, "java/lang/String"), NULL);
    jstring row;

    for (int i = 0; i < num_rows; i++) {
        row = (jstring) (*env)->NewStringUTF(env, charArray[i]);
        (*env)->SetObjectArrayElement(env, resultArr, i, row);
    }

    return resultArr;
}

void free_char_array(JNIEnv *env, jobjectArray jstringArray, const char **charArray) {
    int num_rows = (*env)->GetArrayLength(env, jstringArray);
    jstring row;

    for (int i = 0; i < num_rows; i++) {
        row = (jstring) (*env)->GetObjectArrayElement(env, jstringArray, i);
        (*env)->ReleaseStringUTFChars(env, row, charArray[i]);
    }
}

jstring convertStringJVM(JNIEnv* srcEnv, JNIEnv* dstEnv, jstring srcStr) {
    if (srcStr == NULL) {
        return NULL;
    }

    const char* srcStrC = (*srcEnv)->GetStringUTFChars(srcEnv, srcStr, 0);
    jstring dstStr = (*dstEnv)->NewStringUTF(dstEnv, srcStrC);
    (*srcEnv)->ReleaseStringUTFChars(srcEnv, srcStr, srcStrC);
    return dstStr;
}

jintArray convertIntArrayJVM(JNIEnv* srcEnv, JNIEnv* dstEnv, jintArray srcIntArray) {
    if (srcIntArray == NULL) {
        return NULL;
    }

    jsize len = (*srcEnv)->GetArrayLength(srcEnv, srcIntArray);
    jint* srcPtr = (*srcEnv)->GetIntArrayElements(srcEnv, srcIntArray, NULL);

    jintArray dstIntArray = (*dstEnv)->NewIntArray(dstEnv, len);
    (*dstEnv)->SetIntArrayRegion(dstEnv, dstIntArray, 0, len, srcPtr);

    (*srcEnv)->ReleaseIntArrayElements(srcEnv, srcIntArray, srcPtr, JNI_ABORT);

    return dstIntArray;
}

JNIEnv* get_attached_env(JavaVM* jvm) {
    JNIEnv *jvm_env = NULL;
    jint env_result = (*jvm)->GetEnv(jvm, (void**)&jvm_env, JNI_VERSION_1_4);
    if(env_result == JNI_EDETACHED) {
        env_result = (*jvm)->AttachCurrentThread(jvm, &jvm_env, NULL);
    }
    if(env_result != JNI_OK) {
        printf("get_attached_env failed: %i\n", env_result);
        return NULL;
    }
    return jvm_env;
}

bool notifyLauncher(JNIEnv *dvm_env, int type, int actions[], int len) {
    jintArray actionArray = (*dvm_env)->NewIntArray(dvm_env, len);
    (*dvm_env)->SetIntArrayRegion(dvm_env, actionArray, 0, len, actions);
    return (*dvm_env)->CallStaticBooleanMethod(dvm_env, pojav_environ->bridgeClazz,
            pojav_environ->method_notifyLauncher, type, actionArray);
}

JNIEXPORT jlong JNICALL Java_android_view_Surface_nativeGetBridgeSurfaceAWT(JNIEnv *env, jclass clazz) {
    return (jlong) shared_awt_surface;
}

JNIEXPORT jint JNICALL Java_android_os_OpenJDKNativeRegister_nativeRegisterNatives(JNIEnv *env, jclass clazz, jstring registerSymbol) {
    const char *register_symbol_c = (*env)->GetStringUTFChars(env, registerSymbol, 0);
    void *symbol = dlsym(RTLD_DEFAULT, register_symbol_c);
    if (symbol == NULL) {
        printf("dlsym %s failed: %s\n", register_symbol_c, dlerror());
        return -1;
    }

    int (*registerNativesForClass)(JNIEnv*) = symbol;
    int result = registerNativesForClass(env);
    (*env)->ReleaseStringUTFChars(env, registerSymbol, register_symbol_c);

    return (jint) result;
}
