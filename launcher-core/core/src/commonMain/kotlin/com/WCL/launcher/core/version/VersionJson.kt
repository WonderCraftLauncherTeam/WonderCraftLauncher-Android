package com.WCL.launcher.core.version

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Mojang 版本 JSON 的轻量解析（自主实现，基于公开协议字段）。
 * arguments 数组中同时包含 string 与 object，因此使用 JsonElement。
 */
object VersionJson {
    val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(text: String): ParsedVersion {
        val root = json.parseToJsonElement(text).jsonObject
        val id = root.str("id") ?: error("version json missing id")
        val mainClass = root.str("mainClass") ?: "net.minecraft.client.main.Main"
        val type = root.str("type")
        val inheritsFrom = root.str("inheritsFrom")
        val clientVersion = root.str("clientVersion")
        val assets = root.str("assets")
        val minecraftArguments = root.str("minecraftArguments")
        val assetIndex = root["assetIndex"]?.jsonObject?.let { ai ->
            AssetIndexMeta(
                id = ai.str("id") ?: error("assetIndex.id"),
                sha1 = ai.str("sha1"),
                size = ai["size"]?.jsonPrimitive?.longOrNull,
                url = ai.str("url"),
                totalSize = ai["totalSize"]?.jsonPrimitive?.longOrNull,
            )
        }
        val client = root["downloads"]?.jsonObject?.get("client")?.jsonObject?.let { c ->
            ArtifactMeta(
                path = null,
                sha1 = c.str("sha1"),
                size = c["size"]?.jsonPrimitive?.longOrNull,
                url = c.str("url") ?: error("client.url"),
            )
        }
        val libraries = root["libraries"]?.jsonArray.orEmpty().mapNotNull { parseLibrary(it) }
        val arguments = root["arguments"]?.jsonObject
        return ParsedVersion(
            id = id,
            mainClass = mainClass,
            type = type,
            inheritsFrom = inheritsFrom,
            clientVersion = clientVersion,
            assets = assets,
            assetIndex = assetIndex,
            client = client,
            libraries = libraries,
            jvmArgumentElements = arguments?.get("jvm")?.jsonArray,
            gameArgumentElements = arguments?.get("game")?.jsonArray,
            minecraftArguments = minecraftArguments,
            raw = root,
        )
    }

    /**
     * 解析版本 JSON，并沿 `inheritsFrom` 链合并父版本（子版本覆盖父版本）。
     *
     * 合并规则（与常见启动器一致）：
     * - mainClass / type / assets / assetIndex / client：子版本存在则使用子版本，否则取父版本
     *   （mainClass 以子 JSON 中是否显式声明该字段为准）
     * - libraries：子版本的库在前；父版本中与子版本相同 `group:artifact[:classifier]` 的库被丢弃
     * - arguments.jvm / arguments.game：父版本在前、子版本在后依次拼接
     * - minecraftArguments（旧格式）：子版本存在则使用子版本，否则取父版本
     *
     * @param loadParentText 按版本 id 读取父版本 JSON 文本；返回 null 表示不存在
     * @throws IllegalArgumentException 父版本缺失或 inheritsFrom 形成循环
     */
    fun resolve(text: String, loadParentText: (String) -> String?): ParsedVersion =
        resolveInternal(text, loadParentText, emptySet())

    private fun resolveInternal(
        text: String,
        loadParentText: (String) -> String?,
        chain: Set<String>,
    ): ParsedVersion {
        val child = parse(text)
        val parentId = child.inheritsFrom?.trim()?.takeIf { it.isNotEmpty() } ?: return child
        val seen = chain + child.id
        require(parentId !in seen) {
            "circular inheritsFrom involving $parentId (chain: ${(seen + parentId).joinToString(" -> ")})"
        }
        val parentText = loadParentText(parentId)
            ?: throw IllegalArgumentException(
                // 刻意不包含 "version json missing"：应用层会将该字样视为"本版本 json 缺失"
                "required parent version $parentId is not installed (needed by ${child.id})",
            )
        val parent = resolveInternal(parentText, loadParentText, seen)
        return merge(parent, child)
    }

    internal fun merge(parent: ParsedVersion, child: ParsedVersion): ParsedVersion {
        val childKeys = child.libraries.map { libraryKey(it.name) }.toSet()
        return child.copy(
            mainClass = if (child.raw.containsKey("mainClass")) child.mainClass else parent.mainClass,
            type = child.type ?: parent.type,
            assets = child.assets ?: parent.assets,
            assetIndex = child.assetIndex ?: parent.assetIndex,
            client = child.client ?: parent.client,
            libraries = child.libraries + parent.libraries.filter { libraryKey(it.name) !in childKeys },
            jvmArgumentElements = concatArrays(parent.jvmArgumentElements, child.jvmArgumentElements),
            gameArgumentElements = concatArrays(parent.gameArgumentElements, child.gameArgumentElements),
            minecraftArguments = child.minecraftArguments ?: parent.minecraftArguments,
        )
    }

    /** `group:artifact[:version[:classifier]][@ext]` → `group:artifact[:classifier]`（忽略版本）。 */
    private fun libraryKey(name: String): String {
        val parts = name.substringBefore('@').split(":")
        if (parts.size < 2) return name
        val classifier = parts.getOrNull(3)
        return if (classifier != null) "${parts[0]}:${parts[1]}:$classifier" else "${parts[0]}:${parts[1]}"
    }

    private fun concatArrays(first: JsonArray?, second: JsonArray?): JsonArray? {
        if (first == null && second == null) return null
        return JsonArray(first.orEmpty() + second.orEmpty())
    }

    private fun parseLibrary(el: JsonElement): LibraryMeta? {
        val o = el as? JsonObject ?: return null
        val name = o.str("name") ?: return null
        val rules = o["rules"]?.jsonArray
        val downloads = o["downloads"]?.jsonObject
        // Fabric / Quilt 等加载器仅提供 name 与 maven 仓库地址，不含 downloads 块
        val mavenBase = o.str("url")?.takeIf { downloads == null }
        val artifact = if (mavenBase != null) {
            val path = mavenPathFromName(name)
            ArtifactMeta(
                path = path,
                sha1 = o.str("sha1"),
                size = o["size"]?.jsonPrimitive?.longOrNull,
                url = mavenBase.trimEnd('/') + "/" + path,
            )
        } else downloads?.get("artifact")?.jsonObject?.let { art ->
            ArtifactMeta(
                path = art.str("path"),
                sha1 = art.str("sha1"),
                size = art["size"]?.jsonPrimitive?.longOrNull,
                url = art.str("url"),
            )
        }
        val classifiers = downloads?.get("classifiers")?.jsonObject?.mapValues { (_, v) ->
            val art = v.jsonObject
            ArtifactMeta(
                path = art.str("path"),
                sha1 = art.str("sha1"),
                size = art["size"]?.jsonPrimitive?.longOrNull,
                url = art.str("url"),
            )
        }.orEmpty()
        val natives = o["natives"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
        return LibraryMeta(
            name = name,
            rules = rules,
            artifact = artifact,
            classifiers = classifiers,
            natives = natives,
        )
    }

    /** 仅取 `libraries`，用于 Forge 安装器中不含版本 id 的 install_profile.json。 */
    fun libraries(text: String): List<LibraryMeta> =
        json.parseToJsonElement(text).jsonObject["libraries"]?.jsonArray.orEmpty().mapNotNull { parseLibrary(it) }

    /** 将版本重命名为 [id]，并记录其游戏版本。 */
    fun rename(text: String, id: String, gameVersion: String): String = JsonObject(
        json.parseToJsonElement(text).jsonObject +
            mapOf("id" to JsonPrimitive(id), "clientVersion" to JsonPrimitive(gameVersion)),
    ).toString()

    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull
}

data class ParsedVersion(
    val id: String,
    val mainClass: String,
    val type: String?,
    /** Mojang/加载器 version json 标准字段；原版通常为 null。 */
    val inheritsFrom: String? = null,
    /** 重命名后的版本通过它记录原有的游戏版本号（PCL / HMCL 中的同名字段）。 */
    val clientVersion: String? = null,
    val assets: String?,
    val assetIndex: AssetIndexMeta?,
    val client: ArtifactMeta?,
    val libraries: List<LibraryMeta>,
    val jvmArgumentElements: JsonArray?,
    val gameArgumentElements: JsonArray?,
    val minecraftArguments: String?,
    val raw: JsonObject,
)

data class AssetIndexMeta(
    val id: String,
    val sha1: String?,
    val size: Long?,
    val url: String?,
    val totalSize: Long?,
)

data class ArtifactMeta(
    val path: String?,
    val sha1: String?,
    val size: Long?,
    val url: String?,
)

data class LibraryMeta(
    val name: String,
    val rules: JsonArray?,
    val artifact: ArtifactMeta?,
    val classifiers: Map<String, ArtifactMeta>,
    val natives: Map<String, String>,
)

/**
 * Mojang library rules：无 rules → 允许；allow/disallow + os.name/arch。
 * 安卓默认按 [osName]=linux 处理（可放宽）。
 */
object LibraryRules {
    /**
     * 将各种写法的 CPU 架构名称归一化：`aarch64`/`arm64-v8a`→`arm64`，`amd64`/`x64`→`x86_64`，
     * `i386`…`i686`→`x86`，`arm`/`armv7*`→`arm32`；其余保持原样并转为小写。
     */
    fun canonicalArch(raw: String): String {
        val a = raw.lowercase().trim()
        return when {
            a == "arm64" || a == "aarch64" || a == "arm64-v8a" -> "arm64"
            a == "x86_64" || a == "amd64" || a == "x64" -> "x86_64"
            a == "x86" || (a.startsWith("i") && a.endsWith("86")) -> "x86"
            a == "arm32" || a == "arm" || a == "aarch32" || a.startsWith("armv7") || a == "armeabi-v7a" -> "arm32"
            else -> a
        }
    }

    fun allows(rules: JsonArray?, osName: String, osArch: String = "x86_64"): Boolean =
        evaluate(rules, osName, osArch, features = emptyMap())

    /**
     * 按顺序求值：每条规则的 os 与 features 条件均满足时才生效，由最后一条生效的规则决定结果；
     * 没有规则时允许，有规则但均不生效时拒绝。
     */
    fun evaluate(
        rules: JsonArray?,
        osName: String,
        osArch: String,
        features: Map<String, Boolean>,
    ): Boolean {
        if (rules == null || rules.isEmpty()) return true
        var allowed = false
        for (el in rules) {
            val rule = el as? JsonObject ?: continue
            val action = rule["action"]?.jsonPrimitive?.content ?: continue
            if (!osMatches(rule["os"]?.jsonObject, osName, osArch)) continue
            if (!featuresMatch(rule["features"]?.jsonObject, features)) continue
            allowed = action.equals("allow", ignoreCase = true)
        }
        return allowed
    }

    private fun osMatches(os: JsonObject?, osName: String, osArch: String): Boolean {
        if (os == null) return true
        val nameOk = os["name"]?.jsonPrimitive?.content?.equals(osName, true) ?: true
        val archOk = os["arch"]?.jsonPrimitive?.content?.let { canonicalArch(it) == canonicalArch(osArch) } ?: true
        return nameOk && archOk
    }

    private fun featuresMatch(wanted: JsonObject?, features: Map<String, Boolean>): Boolean =
        wanted == null || wanted.entries.all { (key, value) ->
            val prim = value as? JsonPrimitive ?: return@all false
            val want = prim.booleanOrNull ?: prim.contentOrNull?.toBooleanStrictOrNull() ?: false
            (features[key] ?: false) == want
        }
}
