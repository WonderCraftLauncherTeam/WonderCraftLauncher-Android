# launcher-core

Minecraft 启动器**公共核心**（Kotlin Multiplatform），包名 `com.WCL.launcher.core`。

自研代码。参考 ZL2 思路时须标注且整体 GPL 友好；PCL2 只借鉴产品思路写进注释，**禁止抄代码/命名**。当前未复制任何 ZL2/PCL2 源码。协议字段遵循 Mojang 公开 launcher meta。

## 模块图

```
安卓壳 / 桌面壳
       │
       ▼
 LauncherCore.default() / stubs() / fromFixtureManifest()
       │
       ├── VersionCatalog   (Http | File夹具 | Stub)
       ├── Downloader       (HttpDownloader | Stub)
       ├── LaunchSpecFactory(JsonLaunchSpecFactory | Default)
       ├── PathLayoutFactory
       ├── SessionStore     (OfflineSessionStore | InMemory)
       ├── GameInstaller    (core.gameInstaller())
       └── LaunchPlanner    (core.launchPlanner())
```

## 清单来源

| 源 | URL | 说明 |
|----|-----|------|
| 官方（默认） | `https://piston-meta.mojang.com/mc/game/version_manifest_v2.json` | `ManifestEndpoints.Official` |
| 镜像 BMCLAPI2 | `https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json` | `ManifestEndpoints.BmclApi` |
| 本地夹具 | `$rootDir/version_manifest_v2.json` | `ManifestSource.FILE` / `FileVersionCatalog` |

切换：

```kotlin
val core = LauncherCore.default(endpoints = ManifestEndpoints.BmclApi, osName = "linux")
// 或
val core = LauncherCore.real(ManifestEndpoints.Official)
```

### Official 优先 + Bmcl 回退

`LauncherCore.default()` / `HttpVersionCatalog` **默认仍 Official**。当 `listVersions()` 或
`resolveManifest(OFFICIAL)` 的首请求遇到 **超时 / 连接失败 / HTTP 5xx / 可识别 TLS 失败** 时，
库内自动再试 `ManifestEndpoints.BmclApi`，并把会话级 **`activeEndpoints`** 切到 Bmcl：

- `catalog.cachedSourceLabel()` / `catalog.activeEndpoints.label` 可看出用了 `official/piston-meta` 还是 `mirror/bmclapi2`
- `core.activeEndpoints` 与 `core.gameInstaller()` 使用**生效**端点做 `rewriteDownloadUrl`（回退后下载也走镜像）
- **4xx** 一般不回退；显式传入 `BmclApi` 或 `resolveManifest(MIRROR)` **不会**再回退 Official
- 壳仍可显式传 `endpoints`，不改 UI

下载 URL 在镜像模式（含回退后）会改写 piston/libraries/resources 主机（见 `ManifestEndpoints.rewriteDownloadUrl`）。


## 本地夹具清单（AVD 无出口）

夹具目录示例：`/workspace/mc-projects/qa/fixtures/manifest`（含 `version_manifest_v2.json`、`1.21.1.json`）。

```kotlin
val root = "/workspace/mc-projects/qa/fixtures/manifest"
val core = LauncherCore.fromFixtureManifest(root) // catalog=File；downloader=stub
val list = core.versions.listVersions()           // 或 resolveManifest(ManifestSource.FILE)
check(list.any { it.id == "1.21.1" })
val json = core.versions.fetchVersionJson("1.21.1") // 读本地 1.21.1.json，不发 HTTP
println(json!!.contains("mainClass"))
```

也可用 `FileVersionCatalog.fromRoot(root)` 单独构造。真网下载请继续用 `LauncherCore.default()`。

## 真实用法（约 20 行）

```kotlin
val core = LauncherCore.default() // 官方清单；安卓可 osName="linux"
val layout = core.paths.create("/data/data/.../files/launcher")

// 离线账号：单一构造口是 AccountSession.offline(username)
//（去空后 OfflineUuid.fromUsername，id=offline-$uuid，accessToken=0，type=OFFLINE；空名抛 IAE）。
// OfflineSessionStore.createOffline 走该工厂；持久化由壳做，核心不写死安卓路径。
val sessions = core.sessions as OfflineSessionStore
val account = sessions.createOffline("Alex")
// 等价：val account = AccountSession.offline("Alex"); sessions.save(account)

// 列版本 + 装 1.21.1（client + libs + assets）
core.versions.resolveManifest(ManifestSource.OFFICIAL)
val installer = core.gameInstaller(downloadAssetObjects = true)
val result = installer.install("1.21.1", layout) { p ->
    println("${p.phase} ${p.completed}/${p.total} ${p.currentFile}")
}
// 落点以传入 PathLayout 为准。清单/json 失败抛 IllegalArgumentException（消息含 id）；
// client 缺失或校验失败、目录不可写、inheritsFrom 父版本失败 / 循环依赖均为硬失败，
// 不会只写进 result.failures 后当作成功。图书馆/asset 单文件失败仍可进 failures。

// 启动规格（安卓可不启 JVM，只把字段交给壳）
val spec = core.jsonLaunchSpecs()!!.buildFromInstalled("1.21.1", layout, account)
println(spec.mainClass)
println(spec.classpath.size)
println(spec.gameArgs.take(8))

// 进服直连：gameArgs 末尾追加 --server / --port（host 空白则不加）
val join = core.jsonLaunchSpecs()!!.buildFromInstalled(
    "1.21.1", layout, account,
    extraGameArgs = JoinServer.args("play.example.com"), // 默认 port 25565
)
// 或 JoinServer.serverGameArgs(host, port)

// 启动配置门面（安卓壳接线；本库不执行 JVM/渲染）
val config = core.launchConfigFactory().buildFromInstalled(
    "1.21.1", layout, account,
    extras = LaunchConfigExtras(
        javaPath = "/data/data/.../jre/bin/java",
        rendererId = "gl4es",
        extraGameArgs = JoinServer.args("play.example.com"),
    ),
)
// 安卓现网布局（游戏目录 <root>/.minecraft，日志 <root>/log）：
// val layout = WclAndroidPathLayoutFactory().create("/storage/emulated/0/WCL")
// 默认厂仍是 <root>/game，保持既有测试。

// 启动计划门面：交给壳执行。本库不启 JVM、不暗填 Java 路径。
// gameLogFile = logDir + /wcl-game.log；accessToken 只留在 session/gameArgs，
// LaunchPlan.toString() 走 LaunchConfig.redactArgs。
val plan = core.launchPlanner().from(config)
core.launchPlanner().precheck(plan) // javaPath 为空或不存在、缺 workingDir/nativesDir/classpath/mainClass 时抛 ISE

core.close()
```

## 已装版本与清单门面（安卓壳）

列已装、读元数据一律按调用方传入的 `PathLayout`，核心不写死 `filesDir` 或其它安卓绝对路径。
安卓现网用 `WclAndroidPathLayoutFactory`（`gameDir=<root>/.minecraft`，versions 在 `.minecraft` 下）。
默认厂仍是 `<root>/game` + `<root>/versions`。本门面只读已装与清单；官方版安装见 `core.gameInstaller()`。

```kotlin
val core = LauncherCore.default(osName = "linux")
val layout = WclAndroidPathLayoutFactory().create("/storage/emulated/0/WCL")

val installed = core.installedVersions().listInstalled(layout)
val info = core.installedVersions().inspect("1.21.1", layout) // 缺目录或 json/jar 都缺会抛错

val manifest = core.versionManifest()
val available = manifest.listVersions()        // 默认源；也可传 ManifestSource
val json = manifest.fetchVersionJson("1.21.1") // 缺失会抛错，不返回空成功
```

Stub 联调仍可用：`LauncherCore.stubs()`。

## 安装失败语义与离线夹具

`GameInstaller.install(versionId, layout, onProgress)` 签名保持不变。

- 清单 / version json 拉不到或解析失败：抛 `IllegalArgumentException`，消息含 version id（如 `version json missing: $id`）。
- client jar 最终不存在或校验失败：抛异常硬失败，不再只写入 `InstallResult.failures` 后返回「看起来成功」。
- 目标目录不可写（建目录 / 写 json）硬失败。
- 若 version json 有 `inheritsFrom`：先装父版本再装本版本；父失败则本版本失败并说明（含父 id 与本 id）；循环继承硬失败。
- 子版本没有自己的 client 时，将父 client jar 复制到 `layout.clientJar(childId)`，使 `InstalledVersionIndex.listInstalled` 能把子版本列为完整已装（json+jar）。
- 图书馆 / asset 单文件失败仍可写入 `InstallResult.failures`。本块不做 Forge/Fabric 等模组加载器安装，也不启 JVM / 渲染。

离线验证见 `GameInstallerTest`：内存 `VersionCatalog` + 会写盘的本地 `Downloader`（测试专用，不发 HTTP）。
`LauncherCore.fromFixtureManifest()` 仍搭配 `StubDownloader`（假装成功、不写盘），不能用来断言已装文件。
真网冒烟 `LiveInstallSmokeTest` 默认跳过；设 `LAUNCHER_CORE_LIVE_INSTALL=1` 才跑。client 硬失败时会再试 Bmcl。


## Targets

| Target  | 验证 |
|---------|------|
| JVM     | `source /home/box/jdk/env.sh && ./gradlew :core:compileKotlinJvm :core:jvmTest` |
| Android | `./gradlew :core:compileDebugKotlinAndroid`（需 SDK） |

## 安卓壳依赖

```kotlin
// settings：project(":core").projectDir = file("../launcher-core/core")
dependencies { implementation(project(":core")) }
```

## 已知限制

- **natives**：下载 classifier jar 后解压到 `versions/<id>/natives/`（防 zip-slip；`.so`/`.dll`/`.dylib` 展平到目录根）。
- **assets**：默认拉全量 objects（体积大，可失败重试）；`downloadAssetObjects=false` 时只装 index。
- **微软登录**：未实现；仅离线 `OfflineSessionStore`。
- **模组加载器**：不做 Forge/Fabric 安装器或特殊 profile。
- **安卓主路径**：本库供壳 `project(":core")` 或桌面复用。

## 与 FCL / HMCL 对照

详见仓库旁 `../docs/core-vs-fcl-notes.md` 与下文历史备注。FCL/HMCL 为 GPL-3.0；本库自研接口，未抄其代码。

### 五能力对照（摘要）

| 本库 | FCL/HMCL | 说明 |
|------|----------|------|
| VersionCatalog | FCLCore 清单 | 本库已接真实 manifest |
| Downloader / GameInstaller | 依赖下载 | 本库 HTTP+SHA1 |
| LaunchSpec | FCLauncher / DefaultLauncher | 本库产出真实规格 |
| PathLayout | GameRepository 路径 | 跨端抽象 |
| SessionStore | 账号系统 | 本库仅离线 |

## 目录

```
launcher-core/
  core/   # KMP library
  README.md
```
