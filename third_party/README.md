# 第三方组件

本目录存放从原应用模块中迁出的第三方二进制，按各组件原许可证保留，不是 WCL 自写源码。

- `libs/`：LWJGL natives、SDL、OpenAL、NG-GL4ES、MobileGlues、kopper-zink、spirv-cross、SimpleFPEWrapper 等 AAR
- `jreAssets/`：捆绑的 Java 运行时资源
- `jniLibs/`：预编译本地库
- `app_runtime/`：JNA、LWJGL、Caciocavallo 等运行时文件

此外，仓库根目录的 `LWJGL/`、`ZipFileSystem/`、`Terracotta/` 同为第三方模块，不在本目录内。
