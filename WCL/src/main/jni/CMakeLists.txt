cmake_minimum_required(VERSION 3.18.1)

project("wcl")

# Android 15+ 16KB page-size：NDK r27 默认仍按 4KB 链；对本 CMake 自编全部 SHARED 强制 16KB LOAD Align
# 参考 https://developer.android.com/guide/practices/page-sizes
add_link_options(
        -Wl,-z,max-page-size=16384
        -Wl,-z,common-page-size=16384
)

# 设置 C 标准
set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 11)

# ByteHook 1.1.1：vendor 到 jniLibs（Maven prefab 会引入不含 x86_64 的 shadowhook，导致 configure 失败）
# x86/x86_64 的 libbytehook 不依赖 shadowhook；arm* 另 vendor libshadowhook.so
# WCL：预编译 bytehook 在仓根 third_party/jniLibs，不走模块内的 jniLibs
if (NOT DEFINED WCL_JNI_LIBS_DIR)
    set(WCL_JNI_LIBS_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/jniLibs")
endif ()
set(BYTEHOOK_LIB "${WCL_JNI_LIBS_DIR}/${ANDROID_ABI}/libbytehook.so")
if (NOT EXISTS "${BYTEHOOK_LIB}")
    message(FATAL_ERROR "libbytehook.so missing for ${ANDROID_ABI}: ${BYTEHOOK_LIB}")
endif ()
add_library(bytehook SHARED IMPORTED)
set_target_properties(bytehook PROPERTIES
        IMPORTED_LOCATION "${BYTEHOOK_LIB}"
        INTERFACE_INCLUDE_DIRECTORIES "${CMAKE_CURRENT_SOURCE_DIR}/third_party/bytehook/include"
)
add_library(bytehook::bytehook ALIAS bytehook)

# 设置全局包含目录
include_directories(
        ${CMAKE_CURRENT_SOURCE_DIR}
)

# 检查架构
if (${ANDROID_ABI} STREQUAL "arm64-v8a")
    add_definitions(-DCUSTOM_VKDRIVER_POSSIBLE)
endif ()

# 模块：androidnsbypass - Android linker 命名空间绕过工具库
# （vendor 自 Amethyst-Android 的 androidnsbypass 子模块 616dc33，MIT 协议）
add_library(
        androidnsbypass
        SHARED
        androidnsbypass/android_linker_ns.cpp
        androidnsbypass/elf_soname_patcher.c
        androidnsbypass/nsbypass.c
        androidnsbypass/nsbypass_dlfcn.c
        androidnsbypass/utils.c
)

set_target_properties(
        androidnsbypass
        PROPERTIES
        CXX_STANDARD 17
        CXX_STANDARD_REQUIRED ON
)

target_include_directories(
        androidnsbypass
        PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/androidnsbypass/include
)

target_link_libraries(
        androidnsbypass
        PRIVATE
        log
)

# 模块：wcl - 执行桥核心（日志管道、环境、退出拦截）
add_library(
        wcl
        SHARED
        wcl/wcl_core.c
)

target_link_libraries(
        wcl
        PRIVATE
        log
)

# 模块：linkerhook - 拦截 libvulkan 加载器以加载自定义 Vulkan 驱动（Turnip / panvk 等）
add_library(
        linkerhook
        SHARED
        driver_helper/internal_android_dlopen_hook/driver/hook.c
)

target_link_libraries(
        linkerhook
        PRIVATE
        androidnsbypass
)

# 符号全局化，确保 libvulkan 加载器优先解析到 hook 的 android_dlopen_ext
target_link_options(
        linkerhook
        PRIVATE
        -z global
)

# 模块：awt_headless - 占位库
add_library(
        awt_headless
        SHARED
        # 空库，仅作为占位
        ${CMAKE_CURRENT_SOURCE_DIR}/awt_headless/placeholder.c
)

# 为占位库添加必要的链接选项
target_link_libraries(
        awt_headless
        PRIVATE
        log
)

# 模块：awt_xawt
add_library(
        awt_xawt
        SHARED
        awt_xawt/xawt_fake.c
)

target_include_directories(
        awt_xawt
        PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/awt_xawt
)

target_link_libraries(
        awt_xawt
        PRIVATE
        awt_headless
)

# 模块：pojavexec_awt
add_library(
        pojavexec_awt
        SHARED
        wcl/wcl_awt.c
)

# 模块：pojavexec
add_library(
    pojavexec
    SHARED
    egl_bridge.c
    ctxbridges/loader_dlopen.c
    ctxbridges/gl_bridge.c
    ctxbridges/osm_bridge.c
    ctxbridges/egl_loader.c
    ctxbridges/osmesa_loader.c
    ctxbridges/swap_interval_no_egl.c
    environ/environ.c
    input_bridge_v3.c
    virgl/virgl.c
    jre_launcher.c
    utils.c
    wcl/wcl_linker.c
    jvm_hooks/java_exec_hooks.c
    jvm_hooks/emui_iterator_fix_hook.c
    jvm_hooks/lwjgl_dlopen_hook.c
    native_hooks/exit_hook.c
    native_hooks/chmod_hook.c
    native_hooks/sdl_hook.c
    native_hooks/sdl_dlopen_hook.c
)

target_include_directories(
        pojavexec
        PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}
        ${CMAKE_CURRENT_SOURCE_DIR}/ctxbridges
        ${CMAKE_CURRENT_SOURCE_DIR}/environ
        ${CMAKE_CURRENT_SOURCE_DIR}/virgl
)

target_link_libraries(
        pojavexec
        PRIVATE
        wcl
        androidnsbypass
        log
        dl
        android
        bytehook::bytehook
)

# 仅在 arm64-v8a 架构下链接EGL和GLESv2
if (${ANDROID_ABI} STREQUAL "arm64-v8a")
    target_link_libraries(
            pojavexec
            PRIVATE
            EGL
            GLESv2
    )
endif ()

# 模块：vulkan_check - Vulkan 设备能力检测
# dlopen 系统 libvulkan 或经 liblinkerhook 加载自定义驱动后枚举物理设备，
# 读取 apiVersion/扩展/特性供启动器评估 MC Vulkan 后端支持情况
add_library(
        vulkan_check
        SHARED
        vulkan_check/vulkan_checker.c
)

target_include_directories(
        vulkan_check
        PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/androidnsbypass/include
)

target_link_libraries(
        vulkan_check
        PRIVATE
        androidnsbypass
        log
        dl
)

# 仅在 arm64-v8a 架构下链接EGL和GLESv2（Adreno 探测需要）
if (${ANDROID_ABI} STREQUAL "arm64-v8a")
    target_link_libraries(
            vulkan_check
            PRIVATE
            EGL
            GLESv2
    )
endif ()

# 模块：vkshim - 系统 Vulkan 加载器包装层
# 驱动缺失 VK_EXT_vertex_attribute_divisor 时，用 VK_KHR_vertex_attribute_divisor
# （或 Vulkan 1.3 核心等价功能）合成前者
add_library(
        vkshim
        SHARED
        driver_helper/vkshim/vkshim.c
)

target_link_libraries(
        vkshim
        PRIVATE
        dl
)

# 模块：glxshim - 为 LWJGL 3.3.5 之前的版本提供 glXGetProcAddress 符号
add_library(
        glxshim
        SHARED
        driver_helper/glxshim/glxshim.c
)

target_link_libraries(
        glxshim
        PRIVATE
        pojavexec
)

# 模块：jsound - OpenJDK libjsound 核心 + OpenAL 平台后端
# 为四套 JRE（jre8/17/21/25）提供 javax.sound.sampled 的原生实现，
# 核心 .c/.h 文件 vendor 自 openjdk/jdk17u
# （https://github.com/openjdk/jdk17u/blob/master/src/java.desktop/share/native/libjsound，
# GPL-2.0 + Classpath 异常，与本项目 GPL-3.0 兼容；8u 与 17u 的该目录字节级一致，
# 故一套源码可同时服务两代 ABI）。PORT/MIDI 子系统关闭（桩返回 0 设备），
# 音频路径由 jsound_openal.c 桥接 OpenAL，JDK8 的 Platform 额外 native 由 jdk8_compat.c 补齐
add_library(
        jsound
        SHARED
        jsound/Utilities.c
        jsound/Platform.c
        jsound/DirectAudioDevice.c
        jsound/DirectAudioDeviceProvider.c
        jsound/PortMixer.c
        jsound/PortMixerProvider.c
        jsound/MidiOutDevice.c
        jsound/MidiOutDeviceProvider.c
        jsound/MidiInDevice.c
        jsound/MidiInDeviceProvider.c
        jsound/PlatformMidi.c
        jsound/jsound_openal.c
        jsound/jdk8_compat.c
)

target_include_directories(
        jsound
        PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/jsound
)

target_compile_definitions(
        jsound
        PRIVATE
        X_PLATFORM=X_LINUX
        _LITTLE_ENDIAN
        USE_DAUDIO=TRUE
        USE_PORTS=FALSE
        USE_PLATFORM_MIDI_OUT=FALSE
        USE_PLATFORM_MIDI_IN=FALSE
)

target_link_libraries(
        jsound
        PRIVATE
        log
        dl
)

# 模块：flite 系列 shim —— 游戏 text2speech 经 JNA 按名加载的 flite 语音引擎接口，
# 桥接到安卓系统 TTS（核心见 flite/flite_bridge.c 与 com.mio.flite.FliteTts，
# 依赖启动器注入的 DALVIK_JAVAVM / DALVIK_APPLICATION 环境变量）
add_library(
        flite
        SHARED
        flite/flite_bridge.c
)

target_link_libraries(
        flite
        PRIVATE
        log
)

# fliteWrapper：text2speech 1.13.9 及更早的接口名（init/say），转发 libflite
add_library(
        fliteWrapper
        SHARED
        flite/flite_wrapper.c
)

target_link_libraries(
        fliteWrapper
        PRIVATE
        flite
)

# flite_cmu_us_kal16：仅提供非空 voice 指针的占位符号
add_library(
        flite_cmu_us_kal16
        SHARED
        flite/flite_cmu_us_kal16.c
)
