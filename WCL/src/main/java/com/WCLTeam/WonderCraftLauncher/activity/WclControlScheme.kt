package com.WCLTeam.WonderCraftLauncher.activity

import android.content.Context
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 单个虚拟控件。位置按“屏幕剩余空间”的比例计算，大小按屏幕高度的比例计算。 */
class CtrlSpec(
    var type: String,
    var label: String,
    var code: Int,
    var toggle: Boolean,
    var x: Float,
    var y: Float,
    var w: Float,
    var h: Float,
    var gameOnly: Boolean,
) {
    fun toJson() = JSONObject().apply {
        put("type", type); put("label", label); put("code", code); put("toggle", toggle)
        put("x", x.toDouble()); put("y", y.toDouble()); put("w", w.toDouble()); put("h", h.toDouble())
        put("gameOnly", gameOnly)
    }

    fun copy() = CtrlSpec(type, label, code, toggle, x, y, w, h, gameOnly)

    companion object {
        const val KEY = "key"
        const val MOUSE_LEFT = "mouse_left"
        const val MOUSE_RIGHT = "mouse_right"
        const val SCROLL_UP = "scroll_up"
        const val SCROLL_DOWN = "scroll_down"
        const val KEYBOARD = "keyboard"
        const val GUI = "gui"
        const val JOYSTICK = "joystick"

        fun fromJson(o: JSONObject) = CtrlSpec(
            o.getString("type"), o.optString("label"), o.optInt("code"), o.optBoolean("toggle"),
            o.optDouble("x").toFloat(), o.optDouble("y").toFloat(),
            o.optDouble("w", 0.12).toFloat().coerceIn(0.03f, 0.8f),
            o.optDouble("h", 0.12).toFloat().coerceIn(0.03f, 0.8f),
            o.optBoolean("gameOnly"),
        )
    }
}

class ControlScheme(val name: String, val items: MutableList<CtrlSpec>) {
    fun toJson() = JSONObject().apply {
        put("name", name)
        put("version", 1)
        put("items", JSONArray().also { a -> items.forEach { a.put(it.toJson()) } })
    }

    fun deepCopy(newName: String) = ControlScheme(newName, items.map { it.copy() }.toMutableList())
}

/** 可选按键：名称 → GLFW 键码。 */
object WclControlKeys {
    val all: List<Pair<String, Int>> = buildList {
        for (c in 'A'..'Z') add(c.toString() to c.code)
        for (c in '0'..'9') add(c.toString() to c.code)
        for (i in 1..12) add("F$i" to 289 + i)
        add("空格" to 32); add("Shift" to 340); add("Ctrl" to 341); add("Alt" to 342)
        add("Tab" to 258); add("Esc" to 256); add("回车" to 257); add("退格" to 259)
        add("↑" to 265); add("↓" to 264); add("←" to 263); add("→" to 262)
    }

    fun nameOf(code: Int): String = all.firstOrNull { it.second == code }?.first ?: "键$code"
}

/** 方案的保存、读取与导入导出。内置“默认”方案不可修改，修改时会先复制一份。 */
object WclControlSchemes {
    const val DEFAULT = "默认"
    private const val PREFS = "wcl_game_menu"

    private fun dir(ctx: Context) = File(ctx.filesDir, "controls").apply { mkdirs() }

    fun exportDir() = File(Environment.getExternalStorageDirectory(), "WCL/controls")

    fun builtin(): ControlScheme {
        val bw = 0.2289f
        val bh = 0.11f
        fun k(label: String, code: Int, x: Float, y: Float, w: Float, h: Float, game: Boolean, toggle: Boolean = false) =
            CtrlSpec(CtrlSpec.KEY, label, code, toggle, x, y, w, h, game)
        return ControlScheme(DEFAULT, mutableListOf(
            k("Esc", 256, 0f, 0f, bw, bh, false),
            k("F3", 292, 0.1154f, 0f, bw, bh, false),
            k("F5", 294, 0.2308f, 0f, bw, bh, false),
            k("Tab", 258, 0f, 0.1239f, bw, bh, false),
            k("T", 84, 0.1154f, 0.1239f, bw, bh, false),
            CtrlSpec(CtrlSpec.KEYBOARD, "键盘", 0, false, 0.2308f, 0.1239f, bw, bh, false),
            CtrlSpec(CtrlSpec.GUI, "界面", 0, false, 1f, 0f, bw, bh, false),
            k("E", 69, 0.733f, 1f, 0.12f, 0.12f, false),
            k("Ctrl", 341, 0.0846f, 0.3105f, 0.2621f, bh, true, toggle = true),
            k("Alt", 342, 0.219f, 0.3105f, 0.2621f, bh, true, toggle = true),
            CtrlSpec(CtrlSpec.MOUSE_LEFT, "攻击", 0, false, 0.7614f, 0.548f, 0.215f, 0.138f, true),
            CtrlSpec(CtrlSpec.MOUSE_RIGHT, "使用", 0, false, 0.869f, 0.548f, 0.215f, 0.138f, true),
            k("潜行", 340, 0.7614f, 0.708f, 0.215f, 0.138f, true, toggle = true),
            k("跳", 32, 0.869f, 0.708f, 0.215f, 0.138f, true),
            CtrlSpec(CtrlSpec.SCROLL_UP, "◀", 0, false, 0.97f, 0.40f, 0.11f, 0.11f, true),
            CtrlSpec(CtrlSpec.SCROLL_DOWN, "▶", 0, false, 1f, 0.40f, 0.11f, 0.11f, true),
            CtrlSpec(CtrlSpec.JOYSTICK, "", 0, false, 0.1121f, 0.7953f, 0.3417f, 0.3417f, true),
        ))
    }

    fun names(ctx: Context): List<String> =
        listOf(DEFAULT) + (dir(ctx).listFiles { f -> f.extension == "json" }?.map { it.nameWithoutExtension }?.sorted() ?: emptyList())

    fun load(ctx: Context, name: String): ControlScheme {
        if (name == DEFAULT) return builtin()
        return runCatching { parse(File(dir(ctx), "$name.json").readText(), name) }.getOrNull() ?: builtin()
    }

    private fun parse(text: String, fallbackName: String): ControlScheme {
        val o = JSONObject(text)
        val a = o.getJSONArray("items")
        val items = (0 until a.length()).mapNotNull { runCatching { CtrlSpec.fromJson(a.getJSONObject(it)) }.getOrNull() }
        require(items.isNotEmpty())
        return ControlScheme(o.optString("name", fallbackName).ifBlank { fallbackName }, items.toMutableList())
    }

    fun save(ctx: Context, scheme: ControlScheme) {
        if (scheme.name == DEFAULT) return
        val target = File(dir(ctx), "${scheme.name}.json")
        val part = File(dir(ctx), "${scheme.name}.json.part")
        part.writeText(scheme.toJson().toString(2))
        part.renameTo(target)
    }

    fun delete(ctx: Context, name: String) {
        if (name != DEFAULT) File(dir(ctx), "$name.json").delete()
    }

    fun active(ctx: Context): String {
        val n = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("scheme", DEFAULT) ?: DEFAULT
        return if (n in names(ctx)) n else DEFAULT
    }

    fun setActive(ctx: Context, name: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("scheme", name).apply()
    }

    fun clean(name: String) = name.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").take(30)

    fun uniqueName(ctx: Context, base: String): String {
        val existing = names(ctx).toSet()
        val b = clean(base).ifBlank { "我的布局" }
        if (b !in existing) return b
        var i = 2
        while ("$b$i" in existing) i++
        return "$b$i"
    }

    fun exportTo(scheme: ControlScheme): File? = runCatching {
        val d = exportDir().apply { mkdirs() }
        File(d, "${scheme.name}.json").also { it.writeText(scheme.toJson().toString(2)) }
    }.getOrNull()

    fun importable(): List<File> =
        exportDir().listFiles { f -> f.extension == "json" }?.sortedBy { it.name } ?: emptyList()

    /** 导入：方案重名时自动改名，并返回新的方案名。 */
    fun importFrom(ctx: Context, file: File): String? = runCatching {
        val s = parse(file.readText(), file.nameWithoutExtension)
        val name = uniqueName(ctx, s.name)
        save(ctx, ControlScheme(name, s.items))
        name
    }.getOrNull()
}
