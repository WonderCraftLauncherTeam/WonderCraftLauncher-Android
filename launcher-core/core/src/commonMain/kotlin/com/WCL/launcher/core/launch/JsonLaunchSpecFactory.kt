package com.WCL.launcher.core.launch

import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.session.AccountSession
import com.WCL.launcher.core.session.AccountType
import com.WCL.launcher.core.version.LibraryRules
import com.WCL.launcher.core.version.VersionJson
import com.WCL.launcher.core.version.mavenPathFromName
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import okio.FileSystem
import okio.Path.Companion.toPath

/**
 * 从已安装的版本 JSON 组装真实 [LaunchSpec]。
 * 安卓暂不启动 JVM，相关字段可交由应用层使用。
 *
 * 自主实现，未复制 ZL2/PCL2。占位符名称来自 Mojang 公开协议。
 */
class JsonLaunchSpecFactory(
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val osName: String = "linux",
    private val osArch: String = "x86_64",
    private val features: Map<String, Boolean> = mapOf(
        "is_demo_user" to false,
        "has_custom_resolution" to false,
    ),
) : LaunchSpecFactory {

    /** 兼容旧版 [LaunchRequest]：直接使用请求中的库与主类进行组装。 */
    override fun build(request: LaunchRequest): LaunchSpec {
        val fallback = DefaultLaunchSpecFactory().build(request)
        return fallback
    }

    /**
     * 读取 layout 下的 versions/<id>/<id>.json，生成真实的启动规格。
     */
    fun buildFromInstalled(
        versionId: String,
        layout: PathLayout,
        session: AccountSession,
        extraJvmArgs: List<String> = emptyList(),
        extraGameArgs: List<String> = emptyList(),
        assetIndexId: String? = null,
    ): LaunchSpec {
        val jsonPath = layout.versionJson(versionId)
        require(fileSystem.exists(jsonPath.toPath())) {
            "version json missing: $jsonPath（请先执行 GameInstaller.install）"
        }
        val text = fileSystem.read(jsonPath.toPath()) { readUtf8() }
        // 带 inheritsFrom 的版本（Fabric/Forge 等）需要合并原版的库、参数与资源索引
        val parsed = VersionJson.resolve(text) { parentId ->
            val parentPath = layout.versionJson(parentId).toPath()
            if (fileSystem.exists(parentPath)) fileSystem.read(parentPath) { readUtf8() } else null
        }

        val classpath = mutableListOf<String>()
        for (lib in parsed.libraries) {
            if (!LibraryRules.allows(lib.rules, osName, osArch)) continue
            val art = lib.artifact ?: continue
            val path = art.path ?: mavenPathFromName(lib.name)
            classpath += layout.libraryFile(path)
        }
        classpath += layout.clientJar(versionId)

        val natives = layout.nativesDir(versionId)
        val assetsId = assetIndexId ?: parsed.assetIndex?.id ?: parsed.assets ?: versionId
        val vars = mapOf(
            "auth_player_name" to session.username,
            "version_name" to versionId,
            "game_directory" to layout.gameDir,
            "assets_root" to layout.assets,
            "assets_index_name" to assetsId,
            "auth_uuid" to session.uuid,
            "auth_access_token" to session.accessToken,
            "clientid" to "0",
            "auth_xuid" to "0",
            "user_type" to userType(session),
            // 1.7～1.8 的参数中包含此项，若不填充则会原样传递给游戏
            "user_properties" to "{}",
            // 标题界面左下角显示为 “Minecraft <版本>/WonderCraftLauncher”
            "version_type" to "WonderCraftLauncher",
            "natives_directory" to natives,
            "launcher_name" to "WonderCraftLauncher",
            "launcher_version" to "0.1.0",
            "classpath" to classpath.joinToString(LaunchSpec.classpathSeparator()),
            "library_directory" to layout.libraries,
            "classpath_separator" to LaunchSpec.classpathSeparator(),
        )

        val jvmArgs = buildList {
            addAll(resolveArgumentList(parsed.jvmArgumentElements, vars))
            if (none { it.startsWith("-Djava.library.path") }) {
                add(0, "-Djava.library.path=$natives")
            }
            addAll(extraJvmArgs)
        }.let { ArgumentInterpolator.replaceAll(it, vars) }

        val gameArgs = buildList {
            // 旧格式 minecraftArguments 与新格式 arguments.game 可能同时出现（子版本继承合并后），两者均需使用
            val legacy = parsed.minecraftArguments
            val modern = parsed.gameArgumentElements
            if (legacy != null) {
                addAll(legacy.split(" ").filter { it.isNotBlank() })
            }
            if (modern != null) {
                addAll(resolveArgumentList(modern, vars))
            }
            if (legacy == null && modern == null) {
                add("--username"); add(session.username)
                add("--version"); add(versionId)
                add("--gameDir"); add(layout.gameDir)
                add("--assetsDir"); add(layout.assets)
                add("--assetIndex"); add(assetsId)
                add("--uuid"); add(session.uuid)
                add("--accessToken"); add(session.accessToken)
                add("--userType"); add(userType(session))
                add("--versionType"); add("WonderCraftLauncher")
            }
            addAll(adaptJoinServer(extraGameArgs, modern))
        }.let { ArgumentInterpolator.replaceAll(it, vars) }

        return LaunchSpec(
            mainClass = parsed.mainClass,
            classpath = classpath,
            jvmArgs = jvmArgs,
            gameArgs = gameArgs,
            workingDir = layout.gameDir,
        )
    }

    private fun userType(session: AccountSession): String = when (session.type) {
        AccountType.MICROSOFT -> "msa"
        AccountType.AUTHLIB -> "mojang"
        AccountType.OFFLINE -> "legacy"
    }

    private fun resolveArgumentList(arr: JsonArray?, vars: Map<String, String>): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (el in arr) {
            when (el) {
                is JsonPrimitive -> {
                    val s = el.contentOrNull ?: continue
                    out += s
                }
                is JsonObject -> {
                    val rules = el["rules"]?.jsonArray
                    if (!LibraryRules.evaluate(rules, osName, osArch, features)) continue
                    when (val value = el["value"]) {
                        is JsonPrimitive -> value.contentOrNull?.let { out += it }
                        is JsonArray -> value.forEach { v ->
                            (v as? JsonPrimitive)?.contentOrNull?.let { out += it }
                        }
                        else -> Unit
                    }
                }
                else -> Unit
            }
        }
        return out
    }

    /**
     * 1.20 起的客户端使用 `--quickPlayMultiplayer host:port` 直连，旧版的 `--server/--port` 会被忽略。
     * 仅当版本 JSON 声明了 quickPlay 参数时才改写。
     */
    private fun adaptJoinServer(args: List<String>, gameArguments: JsonArray?): List<String> {
        if (gameArguments?.toString()?.contains("--quickPlayMultiplayer") != true) return args
        val at = args.indexOf("--server")
        if (at < 0 || at + 1 >= args.size) return args
        val hasPort = args.getOrNull(at + 2) == "--port" && at + 3 < args.size
        val host = args[at + 1]
        val address = if (':' in host) "[$host]" else host
        val target = if (hasPort) "$address:${args[at + 3]}" else address
        val end = at + if (hasPort) 4 else 2
        return args.subList(0, at) + listOf("--quickPlayMultiplayer", target) + args.subList(end, args.size)
    }
}
