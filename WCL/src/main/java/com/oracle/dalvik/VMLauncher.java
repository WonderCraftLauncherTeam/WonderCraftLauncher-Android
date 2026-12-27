package com.oracle.dalvik;

/**
 * JNI 接口类名需与 pojavexec（jre_launcher.c）中的
 * Java_com_oracle_dalvik_VMLauncher_launchJVM 对齐。
 * 在 WCL 执行路径下维护，不恢复上游 UI。
 */
public final class VMLauncher {
    private VMLauncher() {
    }

    public static native int launchJVM(String[] args);
}
