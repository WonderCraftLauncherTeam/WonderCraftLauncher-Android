# Wonder Craft Launcher

Wonder Craft Launcher（WCL）安卓版。本仓库为私有库。

本项目采用 [GPL-3.0](LICENSE) 许可。第三方组件保留其原许可证，见 `LWJGL/`、`ZipFileSystem/`、`Terracotta/` 与 `third_party/`。必要声明见 [NOTICE](NOTICE.md)。

当前 main 已不再包含上游启动器源码，构建暂不完整，不能作为可启动安装包使用。

## 构建

需要 JDK 17+ 与 Android SDK。在仓库根目录自行创建 `local.properties`（不要提交），写入：

```
sdk.dir=/path/to/Android/sdk
```

签名密钥不入库。请在本地准备 keystore。

应用名为 Wonder Craft Launcher，applicationId 为 `com.WCLTeam.wondercraftlauncher`。
