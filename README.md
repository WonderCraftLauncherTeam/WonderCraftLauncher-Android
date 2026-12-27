# Wonder Craft Launcher

**在 Android 设备上运行 Minecraft Java 版的启动器。**

Wonder Craft Launcher（简称 WCL）由 WonderCraftLauncher Team 开发，集版本下载、加载器安装、Mod 管理与触屏操控于一体。当前为 **Beta 路线**，版本号形如 `b1.0.0`。

> WCL 与 Mojang Studios、Microsoft 无任何隶属关系。Minecraft 是 Mojang Studios 的商标。请支持正版。

## 界面预览

以下均为 Android 模拟器上的真实截图。

| 启动页 | 下载页 |
| :---: | :---: |
| ![启动页](docs/images/home.jpg) | ![下载页](docs/images/download.jpg) |
| 显示当前账户与将要启动的版本，一键启动游戏 | 正式版、快照版、愚人节版、远古版，并提供 Mod、整合包、资源包、光影包入口 |

| 安装选项 | 版本选择 |
| :---: | :---: |
| ![安装选项](docs/images/install.jpg) | ![版本选择](docs/images/version-select.jpg) |
| 安装时可同时选择 Fabric、Forge、NeoForge、OptiFine | 已安装版本一览，可设为当前版本或删除 |

| 版本设置 | 设置 |
| :---: | :---: |
| ![版本设置](docs/images/version-settings.jpg) | ![设置](docs/images/settings.jpg) |
| 每个版本拥有独立设置页，可修改 Fabric Loader | 语言、下载源、游戏与高级启动参数 |

| 游戏主菜单 | 游戏内触屏操作 |
| :---: | :---: |
| ![游戏主菜单](docs/images/game-menu.jpg) | ![游戏内触屏操作](docs/images/game-world.jpg) |
| Minecraft 1.21.1 在 WCL 中运行 | 虚拟摇杆、视角滑动，以及跳、潜行、攻击、使用等按键 |

| 关于 |
| :---: |
| ![关于](docs/images/about.jpg) |
| 版本号、赞助入口、开源许可与 GPL-3.0 全文 |

## 功能

### 下载与安装
- 从官方版本清单获取 **正式版、快照版、愚人节版、远古版**，一键安装。
- 支持安装 **Fabric、Forge、NeoForge、OptiFine**。
- 下载源可选自动、官方或镜像；自动模式优先使用镜像，镜像不可用时回退官方源。版本清单加载失败时自动重试，并提供“重试”入口。
- 下载 **Mod、整合包（含 Modrinth 的 `.mrpack`）、资源包、光影包**。

### 版本管理
- 多版本并存，版本选择后会被记住。
- 每个版本拥有独立的设置页：版本内存、Mod 管理、删除。
- 可在版本设置中 **修改 Fabric Loader**（仅替换主 jar 与版本 json，用于升级 Loader）。

### 账户
- 微软账户登录（设备码方式）。
- 外置登录（Yggdrasil / authlib-injector）。
- 离线账户。

### 游戏运行
- 支持 **Java 8 / 17 / 21 / 25** 运行时，按游戏版本自动准备与选择，也可在设置中手动指定。
- 渲染器：**GL4ES**、**MobileGlues**、**Zink**（部分渲染器以插件形式提供）。
- 内存、分辨率缩放与自定义 JVM 参数。
- 首次启动可自动将游戏语言设为简体中文。
- 崩溃时生成报告，并支持一键导出日志（登录令牌会被抹除）。

### 设置与工具
- 设置页：语言、启动器名称、下载源、录音权限（语音类 Mod 需要）、默认内存、Java 版本、渲染器、自动进入服务器、高级启动参数。
- 工具：打开游戏目录、导出日志、清除缓存（不影响版本与存档）。
- 内置用户协议、隐私政策、开源许可与 GPL-3.0 全文。

### 触屏操控
- 虚拟摇杆、视角滑动、跳跃、潜行、攻击、使用、背包等按键。
- 支持自定义布局与多套控制方案。
- 游戏内菜单，返回键等同于 Esc。

## 系统要求

| 项目 | 要求 |
| --- | --- |
| Android 版本 | 8.0（API 26）及以上 |
| 架构 | arm64-v8a / armeabi-v7a（`arm-all` 包），x86_64（`x64` 包，主要用于模拟器） |
| 存储权限 | 需要“所有文件访问”权限，游戏数据位于 `/storage/emulated/0/WCL/` |
| 网络 | 下载版本、资源与登录账户时需要 |

## 安装

1. 在 Releases 页面下载与设备架构对应的安装包：
   - 绝大多数手机请选择 `WonderCraftLauncher-arm-all-<版本>.apk`；
   - 模拟器或 x86_64 设备请选择 `WonderCraftLauncher-x64-<版本>.apk`。
2. 安装后授予“所有文件访问”权限。
3. 进入 **下载** 页安装一个游戏版本，回到 **启动** 页点击“启动游戏”。

官方 Beta 安装包需要内测激活码；激活模块的实现不随本仓库公开，自行构建的安装包不受此限制。

## 版本号

WCL 使用两条版本路线，由根目录 `version.properties` 的 `channel` 决定：

| 路线 | 版本号 | 说明 |
| --- | --- | --- |
| alpha（默认） | `a年.月.日.序号`，如 `a26.12.17.1` | 每次构建自动计数 |
| beta | `b` + `betaVersion`，如 `b1.0.0` | 版本名固定，升级时手动修改 `betaVersion` |

## 构建

需要 JDK 17 及以上（推荐 21）与 Android SDK（compileSdk 35）。在仓库根目录创建 `local.properties`（不要提交），写入：

```
sdk.dir=/path/to/Android/sdk
```

构建调试包：

```
./gradlew :WCL:assembleDebug
```

一次构建同时生成两个安装包，位于 `WCL/build/outputs/apk/`：

- `x64/debug/WonderCraftLauncher-x64-<版本>.apk`
- `armAll/debug/WonderCraftLauncher-arm-all-<版本>.apk`

核心库测试：

```
./gradlew :core:jvmTest
```

签名密钥不入库，请在本地准备 keystore。应用名为 Wonder Craft Launcher，applicationId 为 `com.WCLTeam.wondercraftlauncher`。

## 目录结构

| 目录 | 说明 |
| --- | --- |
| `WCL/` | Android 应用：界面、游戏启动、触屏控制、原生执行桥 |
| `launcher-core/` | 启动器核心逻辑：版本清单、安装、加载器、启动参数（Kotlin Multiplatform） |
| `LWJGL/`、`ZipFileSystem/`、`Terracotta/`、`third_party/` | 第三方组件，保留各自许可证 |
| `docs/`、`qa/`、`scripts/` | 设计文档、验证脚本与辅助脚本 |

## 已知限制

- b1.7.3 等依赖 AWT 窗口的远古版本暂时无法启动。
- 尚未在多款真机上完成全面测试，不同设备的兼容性与性能存在差异。
- 部分功能（如渲染器插件）依赖设备的图形驱动。

遇到问题时，请在“更多 → 工具”中导出日志，并随问题描述一并提供。

## 赞助

如果本项目对你有帮助，欢迎通过爱发电赞助开发者：<https://afdian.com/a/mcWCL>。赞助完全自愿，不影响软件的任何功能。

## 许可

本项目采用 [GPL-3.0](LICENSE) 许可。第三方组件保留其原许可证，必要声明见 [NOTICE](NOTICE.md)。
