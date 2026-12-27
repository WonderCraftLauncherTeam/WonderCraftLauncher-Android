package com.WCLTeam.WonderCraftLauncher.engine;

import android.os.Build;

import androidx.annotation.Nullable;

import java.util.Locale;

/** 设备 CPU 架构。 */
public enum DeviceArch {
    ARM64("arm64", "arm64-v8a"),
    ARM("arm", "armeabi-v7a"),
    X86_64("x86_64", "x86_64"),
    X86("x86", "x86");

    /** 短名：用于 JRE 资源包和版本 JSON 的 os.arch。 */
    public final String shortName;
    /** 安卓 ABI 目录名。 */
    public final String abi;

    DeviceArch(String shortName, String abi) {
        this.shortName = shortName;
        this.abi = abi;
    }

    public static boolean is64Bit() {
        return Build.SUPPORTED_64_BIT_ABIS.length > 0;
    }

    /**
     * 当前设备架构。部分 x86 设备会将 ARM 排在 ABI 列表前面（指令转译），
     * 因此需要扫描整个列表，只要出现 x86 即按 x86 处理。
     */
    public static DeviceArch current() {
        boolean wide = is64Bit();
        DeviceArch x86 = wide ? X86_64 : X86;
        String[] abis = wide ? Build.SUPPORTED_64_BIT_ABIS : Build.SUPPORTED_32_BIT_ABIS;
        for (String name : abis) {
            if (parse(name) == x86) {
                return x86;
            }
        }
        return wide ? ARM64 : ARM;
    }

    /** 解析多种写法（ABI 名、JRE release 文件中的 OS_ARCH 等）；无法识别时返回 null。 */
    @Nullable
    public static DeviceArch parse(String raw) {
        if (raw == null) {
            return null;
        }
        String name = raw.toLowerCase(Locale.ROOT).replace(" ", "").trim();
        if (name.contains("arm64") || name.equals("aarch64")) {
            return ARM64;
        }
        if (name.contains("arm") || name.equals("aarch32")) {
            return ARM;
        }
        if (name.contains("x86_64") || name.contains("amd64")) {
            return X86_64;
        }
        if (name.contains("x86") || name.matches("i\\d86")) {
            return X86;
        }
        return null;
    }
}
