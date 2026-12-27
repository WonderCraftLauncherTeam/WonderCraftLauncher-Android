package com.WCL.launcher.core.loader

import com.WCL.launcher.core.version.VersionJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 已安装版本中的 Fabric 信息；[gameVersion] 无法读取时为 null。 */
data class FabricInstalled(val loaderVersion: String, val gameVersion: String?)

/**
 * 仅升级（或降级）Fabric Loader：将新加载器的库、主类、启动参数合并到版本 json，
 * 其余内容（id、clientVersion、其他库、其他参数）保持不变。
 * 纯函数，不访问文件和网络。
 */
object FabricUpgrade {
    private const val LOADER_KEY = "net.fabricmc:fabric-loader"
    private const val INTERMEDIARY_KEY = "net.fabricmc:intermediary"

    fun detect(versionText: String): FabricInstalled? {
        val root = runCatching { VersionJson.json.parseToJsonElement(versionText).jsonObject }.getOrNull()
            ?: return null
        var loader: String? = null
        var intermediary: String? = null
        for (lib in root["libraries"]?.jsonArray.orEmpty()) {
            val name = lib.jsonObject.str("name") ?: continue
            when (key(name)) {
                LOADER_KEY -> loader = loader ?: versionOf(name)
                INTERMEDIARY_KEY -> intermediary = intermediary ?: versionOf(name)
            }
        }
        loader ?: return null
        val game = root.str("inheritsFrom")?.takeIf { it.isNotBlank() }
            ?: root.str("clientVersion")?.takeIf { it.isNotBlank() }
            ?: intermediary
        return FabricInstalled(loader, game)
    }

    /**
     * @param current 当前版本 json
     * @param oldProfile 当前 Loader 对应的 Fabric 配置，用于识别哪些库来自旧加载器；无法获取时传入 null，
     *   此时按 net.fabricmc: / org.ow2.asm: 前缀清理
     * @param newProfile 目标 Loader 的 Fabric 配置
     */
    fun merge(current: String, oldProfile: String?, newProfile: String): String {
        val cur = VersionJson.json.parseToJsonElement(current).jsonObject
        val new = VersionJson.json.parseToJsonElement(newProfile).jsonObject
        val old = oldProfile?.let { runCatching { VersionJson.json.parseToJsonElement(it).jsonObject }.getOrNull() }

        val newLibs = new["libraries"]?.jsonArray.orEmpty().map { it.jsonObject }
        val oldKeys: Set<String> = if (old != null) {
            old["libraries"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject.str("name")?.let(::key) }.toSet()
        } else {
            cur["libraries"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject.str("name")?.let(::key) }
                .filter { it.startsWith("net.fabricmc:") || it.startsWith("org.ow2.asm:") }.toSet()
        }

        val out = LinkedHashMap<String, JsonElement>(cur)
        out["libraries"] = JsonArray(mergeLibs(cur["libraries"]?.jsonArray.orEmpty(), oldKeys, newLibs))

        val newMain = new.str("mainClass")
        val curMain = cur.str("mainClass")
        val oldMain = old?.str("mainClass")
        if (newMain != null && curMain != null && (curMain.startsWith("net.fabricmc.") || curMain == oldMain)) {
            out["mainClass"] = JsonPrimitive(newMain)
        }

        val curArgs = cur["arguments"] as? JsonObject
        val newArgs = new["arguments"] as? JsonObject
        val oldArgs = old?.get("arguments") as? JsonObject
        if (curArgs != null || newArgs != null) {
            val args = LinkedHashMap<String, JsonElement>(curArgs.orEmpty())
            for (k in listOf("jvm", "game")) {
                val merged = mergeArgs(
                    curArgs?.get(k)?.jsonArray.orEmpty(),
                    oldArgs?.get(k)?.jsonArray.orEmpty(),
                    newArgs?.get(k)?.jsonArray.orEmpty(),
                )
                if (merged.isNotEmpty() || args.containsKey(k)) args[k] = JsonArray(merged)
            }
            out["arguments"] = JsonObject(args)
        }
        return JsonObject(out).toString()
    }

    private fun mergeLibs(cur: List<JsonElement>, oldKeys: Set<String>, newLibs: List<JsonObject>): List<JsonElement> {
        val newByKey = newLibs.associateBy { key(it.str("name") ?: "") }
        val placed = HashSet<String>()
        val out = ArrayList<JsonElement>()
        var firstIdx = -1
        for (el in cur) {
            val name = (el as? JsonObject)?.str("name")
            if (name == null) {
                out += el
                continue
            }
            val k = key(name)
            val replacement = newByKey[k]
            if (replacement != null) {
                if (firstIdx < 0) firstIdx = out.size
                if (placed.add(k)) out += replacement
            } else if (k in oldKeys) {
                if (firstIdx < 0) firstIdx = out.size
            } else {
                out += el
            }
        }
        val extra = newLibs.filter { key(it.str("name") ?: "") !in placed }
        if (extra.isEmpty()) return out
        val at = if (firstIdx < 0) 0 else firstIdx
        return out.take(at) + extra + out.drop(at)
    }

    private fun mergeArgs(cur: List<JsonElement>, old: List<JsonElement>, new: List<JsonElement>): List<JsonElement> {
        val oldS = old.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
        val newS = new.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
        val have = HashSet<String>()
        val out = ArrayList<JsonElement>()
        for (a in cur) {
            val s = (a as? JsonPrimitive)?.contentOrNull
            if (s != null) {
                if (s in oldS && s !in newS) continue // 旧加载器独有的参数
                have += s
            }
            out += a
        }
        for (a in new) {
            val s = (a as? JsonPrimitive)?.contentOrNull
            if (s != null && s !in have) out += a
        }
        return out
    }

    /** `group:artifact[:version[:classifier]][@ext]` → `group:artifact[:classifier]`。 */
    private fun key(name: String): String {
        val p = name.substringBefore('@').split(":")
        if (p.size < 2) return name
        val cls = p.getOrNull(3)
        return if (cls != null) "${p[0]}:${p[1]}:$cls" else "${p[0]}:${p[1]}"
    }

    private fun versionOf(name: String): String? =
        name.substringBefore('@').split(":").getOrNull(2)

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject?.orEmpty(): JsonObject = this ?: JsonObject(emptyMap())
    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}
