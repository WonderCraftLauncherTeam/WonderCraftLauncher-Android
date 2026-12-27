# 黄白线框嵌入 FCL fork 方案

> 工作副本：`/workspace/mc-projects/fcl-fork`（可改）  
> 只读源：`/workspace/mc-projects/fcl-src/FoldCraftLauncher-main`  
> 线框参考：`/workspace/mc-projects/launcher-android/.../ui/LauncherHomeWireframe.kt`  
> 草图：`/workspace/mc-projects/docs/ui-layout-classmate.jpg` + `ui-layout-spec.md`  
> 日期：2026-10-28（Asia/Shanghai）

---

## 1. 模块树（settings.gradle.kts）

| Gradle 模块 | 目录 | 角色 | 本阶段 |
|---|---|---|---|
| `:FCL` | `FCL/` | 主 App（applicationId `com.WCLTeam.WonderCraftLauncher`） | **可改（UI/壳）** |
| `:Terracotta` | `Terracotta/` | 联机 JNI 封装（AGPL 相关） | **勿动** |
| `:ZipFileSystem` | `ZipFileSystem/` | Zip FS 支持库 | **勿动** |
| `:LWJGL` | `LWJGL/` | LWJGL 父工程 | **勿动** |
| `:LWJGL:lwjgl-3.3.3` | `LWJGL/3.3.3` | LWJGL 3.3.3 | **勿动** |
| `:LWJGL:lwjgl-3.4.1` | `LWJGL/3.4.1` | LWJGL 3.4.1 | **勿动** |

根工程：AGP 8.13.2 / Kotlin 2.4.10 / compileSdk 35 / minSdk 26 / NDK 27.0.12077973 + CMake（`FCL/src/main/jni`）。

---

## 2. `:FCL` 包级「可改 / 勿动」

### 可改（UI / 壳 / 编排，线框与主题相关）

| 路径 | 说明 |
|---|---|
| `com.WCLTeam.WonderCraftLauncher.activity` | Splash / Main / Web / Controller / Shell… 入口 |
| `com.WCLTeam.WonderCraftLauncher.ui.*` | 主界面 8 页：main / version / manage / download / account / setting / controller / multiplayer |
| `com.WCLTeam.WonderCraftLauncher.fragment` | Eula / Runtime |
| `com.WCLTeam.WonderCraftLauncherlibrary.component` / `ui` / `anim` | 自定义控件、主题、FCLCommonUI |
| `res/layout`、`res/drawable`、主题色相关 `values` | XML 布局与皮肤 |
| `com.mio.ui.*` | 部分扩展 UI 组件 |

### 谨慎改（业务编排，功能未定前少动）

| 路径 | 说明 |
|---|---|
| `com.WCLTeam.WonderCraftLauncher.setting` | Accounts / Profiles / Config / Controllers |
| `com.WCLTeam.WonderCraftLauncher.game` | LauncherHelper、FCLGameLauncher、Repository |
| `com.WCLTeam.WonderCraftLauncher.upgrade` | 更新检查 |
| `com.mio.download` / `data` / `plugin` | 下载面板、收藏、插件 |

### 勿动（引擎 / native / 运行时）

| 路径 | 说明 |
|---|---|
| `com.tungsten.fclauncher` + `FCL/src/main/jni/**` | JVM 桥、EGL、输入桥、CMake |
| `com.WCLTeam.WonderCraftLaunchercore.**` | HMCL 移植核心（auth/download/game/mod/launch） |
| `org.libsdl` / `org.lwjgl` / `com.oracle.dalvik` | SDL / LWJGL / Dalvik 辅助 |
| `FCL/libs/*.aar` | NG-GL4ES、MobileGlues、SDL、OpenAL、LWJGL natives… |
| `src/main/jniLibs/**`、`jreAssets/**` | 预置 so / JRE 资产 |
| `:Terracotta` / `:LWJGL*` / `:ZipFileSystem` | 子模块 |
| `LICENSE`、许可证声明、`assets/legal/**` | **禁止删改许可证** |

---

## 3. 主入口链路

```
SplashActivity (LAUNCHER)
  → 协议同意 / 存储权限 / 运行时解压(JRE/LWJGL/…)
  → MainActivity
       ├─ activity_main.xml：左侧菜单 + 账户卡 + 版本卡 + 启动键 + 右侧栏 + ui_layout(ViewPager2)
       └─ UIManager：垂直 ViewPager2，8 页工厂
            0 MainUI · 1 ManageUI · 2 DownloadUI · 3 ControllerUI
            4 MultiplayerUI · 5 SettingUI · 6 AccountUI · 7 VersionUI
  → Versions.launch() → LauncherHelper → JVMActivity（游戏进程）
```

Manifest：`android:name=".FCLApp"`；默认横屏 `sensorLandscape`。

---

## 4. UI 技术栈

| 项 | 现状 |
|---|---|
| 主 UI | **传统 View / XML** + ViewBinding + 自定义 `fcllibrary` 控件 |
| 页面容器 | ViewPager2 + `FCLCommonUI` / `FCLMultiPageUI` |
| Kotlin | 混用（Activity / 部分 UI 已 Kotlin） |
| **Jetpack Compose** | **未引入**（`libs.versions.toml` 无 compose；无 `setContent` / ComposeView） |
| 主题 | `ThemeEngine`（fcllibrary），非 Material3 Compose |

结论：同学黄白线框现实现是 Compose；嵌进 FCL 要么引入 Compose，要么用 XML/View 重画五区。

---

## 5. 黄白五区 ↔ FCL 现有界面对应

| 草图区 | 线框组件 | FCL 现状对应 | 映射说明 |
|---|---|---|---|
| 左上「添加账号」 | `AccountBar` | `activity_main` 右侧栏 `@id/account` + `AccountUI` | 账户入口已有；草图把账号放到左上 |
| 左中三 Tab「启动游戏｜版本选择｜渲染器」 | `TabRow` / `HomeTab` | 启动：`@id/launch`→`Versions.launch`；版本：`VersionUI` + 版本卡；渲染器：长按启动 / `RendererSelectDialog` + `VersionSetting.renderer` | 草图把三件事收成主屏 Tab，信息架构与 FCL 左侧 8 菜单不同 |
| 左下「设置」 | `SettingsPanel` | 左侧菜单 `@id/setting` → `SettingUI` | 功能对应明确 |
| 右上「下载」 | `DownloadButton` | 左侧菜单 `@id/download` → `DownloadUI` + 右侧 `download_panel` | 草图把下载升为右上大 CTA |
| 右侧主内容区 | `ContentPlaceholder` | `ui_layout`（ViewPager2 内容）+ 公告/皮肤（MainUI） | 草图右侧偏「当前 Tab 详情」；FCL 是整页切换 |

**重要**：草图是扁平五区仪表盘；FCL 是「左图标菜单 + 右内容 ViewPager」。嵌入时不要把 8 页业务硬塞进五区，本阶段只对齐视觉分区占位。

---

## 6. 推荐最小路径：**Compose 旁路预览 Activity**

### 6.1 做法（推荐）

1. 在 `:FCL` **增量引入 Compose**（Kotlin 2.4 用 `org.jetbrains.kotlin.plugin.compose` + Compose BOM）。
2. 迁入精简版 `LauncherHomeWireframe`（包名改为 `com.WCLTeam.WonderCraftLauncher.ui.wireframe`，去掉 Preview 依赖或仅 debug）。
3. 新增 `WireframePreviewActivity`：`ComponentActivity` + `setContent { LauncherHomeWireframe() }`。
4. Manifest 注册：**不设 LAUNCHER**、`exported=false`；可选仅 `fordebug` 源集或 debuggable 入口（adb：`am start -n com.WCLTeam.WonderCraftLauncher.debug/.activity.WireframePreviewActivity`）。
5. **不改** `SplashActivity` / `MainActivity` 默认启动链，不接业务、不接 launcher-core KMP。

### 6.2 为何不先改主屏

- `MainActivity` + `UIManager` + 8 UI 耦合深（账户绑定、下载面板、启动链、主题、返回键杀进程）。
- 功能列表未定；改主屏易破坏可玩路径。
- 旁路预览可独立验证黄白五区，等老板定功能再决定替换 `activity_main` 还是主题化现有页。

### 6.3 备选（Compose 成本过高时）

用 `ConstraintLayout` 画同构五区 XML Activity（无 Compose 依赖）。视觉可对齐，但与已有 `LauncherHomeWireframe.kt` 双份维护。仅在「Compose 插件/版本冲突导致主构建失败」时启用。

---

## 7. 风险

| 风险 | 说明 | 缓解 |
|---|---|---|
| **GPL-3.0** | fork 须保留 LICENSE；衍生作品同协议；对外分发需遵守 GPL | 不删 LICENSE；新增文件保留项目许可证头；不引入与 GPL 不兼容的闭源依赖 |
| **双套核心** | 仓库另有 `launcher-core` KMP；老板暂不定接 `:core` | **本阶段不依赖** launcher-core；继续用 FCL 自带 `fclcore` |
| **非 Compose 互操作** | 主 UI 全是 View；Compose 与 View 混用需 `ComposeView` / `AndroidView` | 旁路 Activity 纯 Compose，暂不嵌入 MainActivity |
| **引入 Compose 体积与编译** | 增加 BOM/编译器插件；首次编译变慢；Kotlin/AGP/Compose 版本需匹配 | 用官方 BOM；改动限制在 deps + 新文件；先 fordebug 验证 |
| **Native 构建** | `externalNativeBuild` 强制 CMake+NDK；环境缺件则整包编不过 | 使用 SDK Manager 装 NDK 27 + CMake；`-Darch=arm64` 缩短时间 |
| **签名 / API Key** | release 要 `FCL_KEYSTORE_PASSWORD`；Curse/OAuth key 可为空字符串但功能受限 | 本地用 `assembleForDebug` + 自带 `debug-key.jks` |

---

## 8. 实施清单（本阶段）

- [x] 摸底模块 / 入口 / 技术栈（本文档）
- [x] 环境：NDK 27 + CMake（Gradle 自动安装）；`local.properties` → `sdk.dir=/home/box/android-sdk`
- [x] 基线：`./gradlew :FCL:assembleForDebug -Darch=arm64` 通过
- [x] Compose 旁路：`WireframePreviewActivity` + `LauncherHomeWireframe`（`src/fordebug`）
- [x] 连带最小修复：`FileBrowserLauncher` Intent 空安全（activity-compose 升级）
- [x] 复编 fordebug 通过：`FCL/build/outputs/apk/fordebug/FCL-fordebug-1.3.4.2-arm64-v8a.apk`
- [x] 不扩草图外功能；不接 launcher-core；未改 Splash/Main 默认启动

### 建议验证命令

```bash
export JAVA_HOME=/home/box/jdk/jdk-17.0.21+9
cd /workspace/mc-projects/fcl-fork
./gradlew :FCL:assembleForDebug -Darch=arm64 --no-daemon
# 旁路预览（fordebug 包名带 .debug）落地后：
# adb shell am start -n com.WCLTeam.WonderCraftLauncher.debug/com.WCLTeam.WonderCraftLauncher.activity.WireframePreviewActivity
```

---

## 9. 后续（等老板 / 功能列表）

1. 定五区与 FCL 8 页的信息架构合并策略（替换主壳 vs 主题换皮）。
2. 账户 / 下载 / 启动 / 渲染器 Tab 接到现有 `Accounts` / `DownloadUI` / `Versions.launch` / Renderer 对话框。
3. 再评估是否值得全面 Compose 化或继续 View + 黄白主题资源。


---

## 10. 本轮实际改动（2026-10-28）

| 文件 | 作用 |
|---|---|
| `docs/wireframe-embed-plan.md` | 本方案 |
| `gradle/libs.versions.toml` | Compose BOM / activity-compose / kotlin-compose 插件 |
| `build.gradle.kts` | 声明 `kotlin.compose` 插件 |
| `FCL/build.gradle.kts` | `compose=true`；`fordebugImplementation` Compose 依赖 |
| `FCL/src/fordebug/AndroidManifest.xml` | 注册旁路 Activity（exported=false） |
| `FCL/src/fordebug/.../WireframePreviewActivity.kt` | Compose 预览入口 |
| `FCL/src/fordebug/.../ui/wireframe/LauncherHomeWireframe.kt` | 黄白五区线框 |
| `FCL/.../FileBrowserLauncher.kt` | `ActivityResultLauncher<Intent?>` → `<Intent>`（兼容 activity 1.9） |
| `local.properties` | `sdk.dir`（本地，通常不入库） |

验证：
```bash
export JAVA_HOME=/home/box/jdk/jdk-17.0.21+9
cd /workspace/mc-projects/fcl-fork
./gradlew :FCL:assembleForDebug -Darch=arm64 --no-daemon
# 安装后：
# adb shell am start -n com.WCLTeam.WonderCraftLauncher.debug/com.WCLTeam.WonderCraftLauncher.activity.WireframePreviewActivity
```

---

## 11. A 线进度（老板指令覆盖「本阶段不改主屏」）— 2026-10-28

老板验收通过轻量线框冒烟后，本阶段改为：

1. **fordebug 主界面 = 黄白五分区**（`WireframePreviewActivity` 升为 LAUNCHER；Splash LAUNCHER 仅在 fordebug 用 `tools:node="remove"` 摘掉；release 不变）
2. **对接 launcher-core stubs**：`include(":core")` → `../launcher-core/core`，`fordebugImplementation(project(":core"))`
3. 壳入口：下载 / 版本选择 / 启动游戏 / 添加账号 → `LauncherCore.stubs()`；设置/渲染器占位 Toast
4. 仍纯 View + 独立进程 `:wireframe`；不重写下载/启动/鉴权；不启 JVM

验证：
```bash
export JAVA_HOME=/home/box/jdk/jdk-17.0.21+9
cd /workspace/mc-projects/fcl-fork
./gradlew :FCL:assembleFordebug -Darch=x86_64 --no-daemon
adb install -r FCL/build/outputs/apk/fordebug/FCL-fordebug-1.3.4.2-x86_64.apk
adb shell am start -n com.WCLTeam.WonderCraftLauncher.debug/com.WCLTeam.WonderCraftLauncher.activity.WireframePreviewActivity
```

