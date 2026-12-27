package com.WCLTeam.WonderCraftLauncher.activity

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Debug
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import kotlin.math.abs

/**
 * 游戏内启动器菜单（参照 FCL）：可拖动的悬浮球，点击后左右各滑出一个半透明抽屉。
 * 左抽屉用于管理虚拟按键（透明度、大小、隐藏）；右抽屉按分类提供游戏设置（功能 / 视角 / 调试）。
 * 设置保存在 SharedPreferences 中，下次进入游戏时沿用。
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class WclGameMenu(
    context: Context,
    private val controls: WclTouchControls,
    private val onForceExit: () -> Unit,
) : FrameLayout(context) {
    private val prefs = context.getSharedPreferences("wcl_game_menu", Context.MODE_PRIVATE)
    private val density = resources.displayMetrics.density
    private val ball = TextView(context)
    private val editBar = LinearLayout(context)
    private val scrim = View(context)
    private val left = LinearLayout(context)
    private val right = LinearLayout(context)
    private val rightBody = LinearLayout(context)
    private val stats = TextView(context)
    private var guiSwitch: Switch? = null
    private var category = 0
    private var open = false
    private var showFps = false
    private var showMemory = false

    // FPS 统计
    private var frames = 0
    private var lastStamp = 0L
    private var fps = 0

    init {
        showFps = prefs.getBoolean("fps", false)
        showMemory = prefs.getBoolean("mem", false)
        controls.controlsOpacity = prefs.getInt("opacity", 100) / 100f
        controls.buttonScale = prefs.getInt("scale", 100) / 100f
        controls.lookSensitivity = prefs.getInt("sens", 100) / 100f
        controls.onGuiToggled = { guiSwitch?.isChecked = it }

        stats.apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            setShadowLayer(3f, 1f, 1f, Color.BLACK)
            visibility = GONE
            isClickable = false
        }
        addView(stats, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        scrim.setBackgroundColor(0x55000000)
        scrim.visibility = GONE
        scrim.setOnClickListener { close() }
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        buildLeft()
        buildRight()
        val width = dp(300)
        addView(left, LayoutParams(width, LayoutParams.MATCH_PARENT, Gravity.START))
        addView(right, LayoutParams(width, LayoutParams.MATCH_PARENT, Gravity.END))
        left.visibility = GONE
        right.visibility = GONE

        buildEditBar()
        buildBall()
        updateStats()
    }

    val isOpen get() = open

    fun close() {
        if (!open) return
        open = false
        scrim.visibility = GONE
        left.visibility = GONE
        right.visibility = GONE
        ball.visibility = VISIBLE
    }

    private fun openMenu() {
        controls.releaseAll()
        open = true
        scrim.visibility = VISIBLE
        left.visibility = VISIBLE
        right.visibility = VISIBLE
        ball.visibility = GONE
    }

    /** 游戏每输出一帧调用一次（主线程）。 */
    fun onFrame() {
        if (!showFps && !showMemory) return
        frames++
        val now = System.nanoTime()
        if (lastStamp == 0L) lastStamp = now
        if (now - lastStamp >= 1_000_000_000L) {
            fps = frames
            frames = 0
            lastStamp = now
            updateStats()
        }
    }

    private fun updateStats() {
        val parts = ArrayList<String>()
        if (showFps) parts += "FPS $fps"
        if (showMemory) {
            val mb = Debug.getPss() / 1024
            parts += "内存 ${mb}MB"
        }
        stats.text = parts.joinToString("   ")
        stats.visibility = if (parts.isEmpty()) GONE else VISIBLE
    }

    // ---------- 悬浮球 ----------

    private fun buildBall() {
        val size = dp(44)
        ball.apply {
            text = "≡"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x88000000.toInt())
                setStroke(dp(1), 0x66FFFFFF)
            }
        }
        val lp = LayoutParams(size, size, Gravity.TOP or Gravity.START)
        lp.leftMargin = prefs.getInt("ball_x", -1)
        lp.topMargin = prefs.getInt("ball_y", dp(8))
        addView(ball, lp)
        // 未拖动过时，默认放置在右上角“界面”键的左侧
        addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
            if (lp.leftMargin < 0 && r - l > 0) {
                lp.leftMargin = (r - l) - size - (0.23f * (resources.displayMetrics.heightPixels)).toInt() - dp(12)
                ball.layoutParams = lp
            }
        }
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var dx = 0f
        var dy = 0f
        var startX = 0f
        var startY = 0f
        var dragging = false
        ball.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX - lp.leftMargin
                    dy = e.rawY - lp.topMargin
                    startX = e.rawX
                    startY = e.rawY
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && (abs(e.rawX - startX) > slop || abs(e.rawY - startY) > slop)) dragging = true
                    if (dragging) {
                        lp.leftMargin = (e.rawX - dx).toInt().coerceIn(0, (width - size).coerceAtLeast(0))
                        lp.topMargin = (e.rawY - dy).toInt().coerceIn(0, (height - size).coerceAtLeast(0))
                        v.layoutParams = lp
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        prefs.edit().putInt("ball_x", lp.leftMargin).putInt("ball_y", lp.topMargin).apply()
                    } else {
                        openMenu()
                    }
                }
            }
            true
        }
    }

    // ---------- 左抽屉：虚拟按键 ----------

    private lateinit var leftBody: LinearLayout

    private fun buildLeft() {
        leftBody = drawer(left, "虚拟按键")
        controls.onEditItem = { editItem(it) }
        controls.onSchemeEdited = { saveScheme() }
        renderLeft()
    }

    private fun renderLeft() {
        val body = leftBody
        body.removeAllViews()
        body.addView(buttonRow("当前方案：${controls.scheme.name}", "切换") { chooseScheme() })
        body.addView(switchRow("编辑布局", controls.editMode) { toggleEdit(it) })
        body.addView(seek("按键透明度", 10, 100, prefs.getInt("opacity", 100), "%") {
            prefs.edit().putInt("opacity", it).apply()
            controls.controlsOpacity = it / 100f
        })
        body.addView(seek("按键大小", 60, 140, prefs.getInt("scale", 100), "%") {
            prefs.edit().putInt("scale", it).apply()
            controls.buttonScale = it / 100f
        })
        val sw = switchRow("隐藏全部按键", controls.guiHidden) { controls.guiHidden = it }
        guiSwitch = sw.getChildAt(1) as Switch
        body.addView(sw)
        body.addView(note("隐藏后屏幕上仍保留“界面”键，点击该键可恢复显示。"))
        body.addView(label("方案管理"))
        body.addView(buttonRow("新建方案", "复制当前") { newScheme() })
        body.addView(buttonRow("删除当前方案", "删除") { deleteScheme() })
        body.addView(buttonRow("导出当前方案", "导出") { exportScheme() })
        body.addView(buttonRow("导入方案", "选择") { importScheme() })
        body.addView(note("导出/导入的文件位于 /storage/emulated/0/WCL/controls/。"))
    }

    private fun dialog() = AlertDialog.Builder(context, android.R.style.Theme_Material_Dialog_Alert)

    private fun toast(msg: String) = android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()

    private fun saveScheme() = WclControlSchemes.save(context, controls.scheme)

    private fun useScheme(name: String) {
        WclControlSchemes.setActive(context, name)
        controls.applyScheme(WclControlSchemes.load(context, name))
        renderLeft()
    }

    private fun chooseScheme() {
        val names = WclControlSchemes.names(context)
        dialog().setTitle("选择方案")
            .setSingleChoiceItems(names.toTypedArray(), names.indexOf(controls.scheme.name)) { d, i ->
                d.dismiss()
                useScheme(names[i])
            }
            .setNegativeButton("取消", null).show()
    }

    private fun askName(title: String, initial: String, onOk: (String) -> Unit) {
        val input = android.widget.EditText(context).apply {
            setText(initial)
            setSelectAllOnFocus(true)
            setSingleLine()
            setTextColor(Color.WHITE)
        }
        val box = FrameLayout(context).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        dialog().setTitle(title).setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ -> onOk(input.text.toString()) }
            .show()
    }

    private fun newScheme() {
        askName("新方案名称", WclControlSchemes.uniqueName(context, "我的布局")) { raw ->
            val name = WclControlSchemes.uniqueName(context, raw)
            WclControlSchemes.save(context, controls.scheme.deepCopy(name))
            useScheme(name)
            toast("已新建方案“$name”，可开启“编辑布局”进行修改")
        }
    }

    private fun deleteScheme() {
        val name = controls.scheme.name
        if (name == WclControlSchemes.DEFAULT) { toast("内置的“默认”方案不可删除"); return }
        dialog().setTitle("删除方案“$name”？").setMessage("删除后将无法恢复。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                WclControlSchemes.delete(context, name)
                useScheme(WclControlSchemes.DEFAULT)
            }.show()
    }

    private fun exportScheme() {
        val f = WclControlSchemes.exportTo(controls.scheme)
        toast(if (f != null) "已导出到 ${f.absolutePath}" else "导出失败，请确认已授予“全部文件访问”权限")
    }

    private fun importScheme() {
        val files = WclControlSchemes.importable()
        if (files.isEmpty()) {
            toast("未找到方案文件，请将 .json 文件放置于 ${WclControlSchemes.exportDir().absolutePath}")
            return
        }
        dialog().setTitle("导入方案")
            .setItems(files.map { it.name }.toTypedArray()) { _, i ->
                val name = WclControlSchemes.importFrom(context, files[i])
                if (name == null) toast("该文件不是有效的方案文件") else { useScheme(name); toast("已导入“$name”") }
            }
            .setNegativeButton("取消", null).show()
    }

    // ---------- 编辑模式 ----------

    private fun buildEditBar() {
        editBar.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(0xDD1B1B1F.toInt()) }
            visibility = GONE
            addView(text("编辑布局：拖动按键可调整位置，点按按键可修改设置", 13f))
            addView(smallButton("添加按钮") { addControl() }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
            addView(smallButton("完成") { toggleEdit(false) }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        }
        addView(editBar, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(30) })
    }

    private fun toggleEdit(on: Boolean) {
        if (on) {
            if (controls.scheme.name == WclControlSchemes.DEFAULT) {
                val name = WclControlSchemes.uniqueName(context, "我的布局")
                WclControlSchemes.save(context, controls.scheme.deepCopy(name))
                useScheme(name)
                toast("内置“默认”方案不可修改，已复制为“$name”后再编辑")
            }
            controls.guiHidden = false
            controls.editMode = true
            editBar.visibility = VISIBLE
            close()
        } else {
            controls.editMode = false
            editBar.visibility = GONE
            saveScheme()
            renderLeft()
        }
    }

    private fun addControl() {
        val hasGui = controls.scheme.items.any { it.type == CtrlSpec.GUI }
        val hasStick = controls.scheme.items.any { it.type == CtrlSpec.JOYSTICK }
        val options = ArrayList<Pair<String, () -> Unit>>()
        options += "键盘按键…" to { pickKey("选择按键") { name, code -> place(CtrlSpec(CtrlSpec.KEY, name, code, false, 0.5f, 0.5f, 0.12f, 0.12f, false)) } }
        options += "攻击键" to { place(CtrlSpec(CtrlSpec.MOUSE_LEFT, "攻击", 0, false, 0.5f, 0.5f, 0.2f, 0.13f, true)) }
        options += "使用键" to { place(CtrlSpec(CtrlSpec.MOUSE_RIGHT, "使用", 0, false, 0.5f, 0.5f, 0.2f, 0.13f, true)) }
        options += "快捷栏 ◀" to { place(CtrlSpec(CtrlSpec.SCROLL_UP, "◀", 0, false, 0.5f, 0.5f, 0.11f, 0.11f, true)) }
        options += "快捷栏 ▶" to { place(CtrlSpec(CtrlSpec.SCROLL_DOWN, "▶", 0, false, 0.5f, 0.5f, 0.11f, 0.11f, true)) }
        options += "软键盘键" to { place(CtrlSpec(CtrlSpec.KEYBOARD, "键盘", 0, false, 0.5f, 0.5f, 0.2f, 0.11f, false)) }
        if (!hasGui) options += "界面键（显示/隐藏按键）" to { place(CtrlSpec(CtrlSpec.GUI, "界面", 0, false, 1f, 0f, 0.2f, 0.11f, false)) }
        if (!hasStick) options += "摇杆" to { place(CtrlSpec(CtrlSpec.JOYSTICK, "", 0, false, 0.1f, 0.8f, 0.34f, 0.34f, true)) }
        dialog().setTitle("添加按钮")
            .setItems(options.map { it.first }.toTypedArray()) { _, i -> options[i].second() }
            .setNegativeButton("取消", null).show()
    }

    private fun place(spec: CtrlSpec) {
        controls.scheme.items.add(spec)
        controls.rebuild()
        saveScheme()
        toast("已添加，请拖动至所需位置")
    }

    private fun pickKey(title: String, onPick: (String, Int) -> Unit) {
        val keys = WclControlKeys.all
        dialog().setTitle(title)
            .setItems(keys.map { it.first }.toTypedArray()) { _, i -> onPick(keys[i].first, keys[i].second) }
            .setNegativeButton("取消", null).show()
    }

    private fun editItem(spec: CtrlSpec) {
        val snapshot = spec.copy()
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), 0) }
        var labelInput: android.widget.EditText? = null
        if (spec.type != CtrlSpec.JOYSTICK) {
            labelInput = android.widget.EditText(context).apply {
                setText(spec.label); setSingleLine(); setTextColor(Color.WHITE)
                hint = "按钮上显示的文字"; setHintTextColor(0x66FFFFFF)
            }
            col.addView(labelInput)
        }
        if (spec.type == CtrlSpec.KEY) {
            val keyBtn = smallButton("按键：${WclControlKeys.nameOf(spec.code)}") {}
            keyBtn.setOnClickListener {
                pickKey("选择按键") { name, code ->
                    val oldName = WclControlKeys.nameOf(spec.code)
                    if (labelInput?.text?.toString() == oldName) labelInput.setText(name)
                    spec.code = code
                    keyBtn.text = "按键：$name"
                }
            }
            col.addView(keyBtn, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            col.addView(android.widget.CheckBox(context).apply {
                text = "按下锁定，再次按下松开"; setTextColor(Color.WHITE); isChecked = spec.toggle
                setOnCheckedChangeListener { _, v -> spec.toggle = v }
            })
        }
        if (spec.type != CtrlSpec.GUI) {
            col.addView(android.widget.CheckBox(context).apply {
                text = "仅在游戏中显示（菜单中隐藏）"; setTextColor(Color.WHITE); isChecked = spec.gameOnly
                setOnCheckedChangeListener { _, v -> spec.gameOnly = v }
            })
        }
        col.addView(seek("宽度", 3, 60, (spec.w * 100).toInt(), "%") { spec.w = it / 100f; controls.requestLayout() })
        col.addView(seek("高度", 3, 60, (spec.h * 100).toInt(), "%") { spec.h = it / 100f; controls.requestLayout() })
        val scroll = ScrollView(context).apply { addView(col) }
        val b = dialog().setTitle("修改按钮").setView(scroll)
            .setNegativeButton("取消") { _, _ ->
                spec.label = snapshot.label; spec.code = snapshot.code; spec.toggle = snapshot.toggle
                spec.w = snapshot.w; spec.h = snapshot.h; spec.gameOnly = snapshot.gameOnly
                controls.rebuild()
            }
            .setOnCancelListener {
                spec.label = snapshot.label; spec.code = snapshot.code; spec.toggle = snapshot.toggle
                spec.w = snapshot.w; spec.h = snapshot.h; spec.gameOnly = snapshot.gameOnly
                controls.rebuild()
            }
            .setPositiveButton("确定") { _, _ ->
                labelInput?.let { spec.label = it.text.toString() }
                controls.rebuild()
                saveScheme()
            }
        if (spec.type != CtrlSpec.GUI) {
            b.setNeutralButton("删除") { _, _ ->
                controls.scheme.items.remove(spec)
                controls.rebuild()
                saveScheme()
            }
        }
        b.show()
    }

    // ---------- 右抽屉：游戏设置（分类） ----------

    private fun buildRight() {
        val body = drawer(right, "游戏设置")
        val tabs = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val names = listOf("功能", "视角", "调试")
        val tabViews = names.mapIndexed { i, n ->
            TextView(context).apply {
                text = n
                gravity = Gravity.CENTER
                textSize = 14f
                setPadding(0, dp(8), 0, dp(8))
                setOnClickListener { category = i; renderCategory(); styleTabs(tabs) }
            }.also { tabs.addView(it, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)) }
        }
        body.addView(tabs)
        styleTabs(tabs)
        rightBody.orientation = LinearLayout.VERTICAL
        body.addView(rightBody)
        renderCategory()
        check(tabViews.size == names.size)
    }

    private fun styleTabs(tabs: LinearLayout) {
        for (i in 0 until tabs.childCount) {
            (tabs.getChildAt(i) as TextView).apply {
                setTextColor(if (i == category) Color.WHITE else 0x99FFFFFF.toInt())
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(if (i == category) 0x33FFFFFF else 0x00000000)
                }
            }
        }
    }

    private fun renderCategory() {
        rightBody.removeAllViews()
        when (category) {
            0 -> {
                rightBody.addView(switchRow("显示 FPS", showFps) {
                    showFps = it
                    prefs.edit().putBoolean("fps", it).apply()
                    updateStats()
                })
                rightBody.addView(label("发送按键"))
                rightBody.addView(buttonGrid(
                    listOf("Esc" to 256, "F1" to 290, "F2" to 291, "F3" to 292, "F4" to 293, "F5" to 294,
                        "F11" to 300, "Tab" to 258, "T" to 84, "E" to 69),
                ) { code -> close(); controls.tapKey(code) })
                rightBody.addView(buttonRow("软键盘", "打开 / 收起") { close(); controls.showKeyboard() })
            }
            1 -> {
                rightBody.addView(seek("视角灵敏度", 30, 300, prefs.getInt("sens", 100), "%") {
                    prefs.edit().putInt("sens", it).apply()
                    controls.lookSensitivity = it / 100f
                })
                rightBody.addView(note("数值越大，视角转动越快。在空白处拖动，以及按住“攻击/使用”键时拖动，均适用该设置。"))
            }
            else -> {
                rightBody.addView(switchRow("显示内存占用", showMemory) {
                    showMemory = it
                    prefs.edit().putBoolean("mem", it).apply()
                    updateStats()
                })
                rightBody.addView(buttonRow("强制退出游戏", "退出") {
                    dialog()
                        .setTitle("强制退出游戏？")
                        .setMessage("未保存的进度将会丢失。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("退出") { _, _ -> onForceExit() }
                        .show()
                })
            }
        }
    }

    // ---------- 通用行 ----------

    private fun drawer(container: LinearLayout, title: String): LinearLayout {
        container.orientation = LinearLayout.VERTICAL
        container.setBackgroundColor(0xDD1B1B1F.toInt())
        container.isClickable = true // 拦截触摸事件，避免穿透到游戏
        container.addView(TextView(context).apply {
            text = title
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(dp(16), dp(14), dp(16), dp(8))
        })
        val scroll = ScrollView(context)
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(10), dp(12))
        }
        scroll.addView(body)
        container.addView(scroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        return body
    }

    private fun card(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(0x1AFFFFFF)
        }
        layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(8) }
    }

    private fun text(s: String, size: Float = 14f) = TextView(context).apply {
        text = s
        textSize = size
        setTextColor(Color.WHITE)
    }

    private fun label(s: String) = text(s, 13f).apply {
        setTextColor(0xAAFFFFFF.toInt())
        setPadding(dp(4), dp(12), 0, 0)
    }

    private fun note(s: String) = text(s, 12f).apply {
        setTextColor(0x88FFFFFF.toInt())
        setPadding(dp(4), dp(8), dp(4), 0)
    }

    private fun switchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout =
        card().also { row ->
            row.addView(text(title), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Switch(context).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, v -> onChange(v) }
            })
        }

    private fun seek(title: String, min: Int, max: Int, value: Int, suffix: String, onChange: (Int) -> Unit): LinearLayout {
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(0x1AFFFFFF)
            }
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) }
        }
        val head = text("$title  ${value.coerceIn(min, max)}$suffix")
        col.addView(head)
        col.addView(SeekBar(context).apply {
            this.max = max - min
            progress = value.coerceIn(min, max) - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    head.text = "$title  ${p + min}$suffix"
                    if (fromUser) onChange(p + min)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        })
        return col
    }

    private fun smallButton(label: String, onClick: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(0x33FFFFFF)
        }
        setOnClickListener { onClick() }
    }

    private fun buttonRow(title: String, buttonText: String, onClick: () -> Unit): LinearLayout =
        card().also { row ->
            row.addView(text(title), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(smallButton(buttonText, onClick))
        }

    private fun buttonGrid(items: List<Pair<String, Int>>, onClick: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        items.chunked(4).forEach { chunk ->
            val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { (name, code) ->
                line.addView(smallButton(name) { onClick(code) }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                    .apply { topMargin = dp(8); marginEnd = dp(6) })
            }
            repeat(4 - chunk.size) {
                line.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply { marginEnd = dp(6) })
            }
            box.addView(line)
        }
        return box
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
