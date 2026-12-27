package com.WCLTeam.WonderCraftLauncher.activity

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.WCLTeam.WonderCraftLauncher.util.WclInputDebug
import org.lwjgl.glfw.CallbackBridge
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 游戏画面上的触摸操作层。
 *
 * 菜单中（鼠标未被捕获）：手指等同于鼠标，按下/拖动/抬起分别对应左键的按下/拖动/抬起；双指上下滑动对应滚轮。
 * 游戏中（鼠标被捕获）：在空白处拖动用于转动视角，轻点 = 右键（放置/使用），长按 = 按住左键（挖掘/攻击）。
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class WclTouchControls(context: Context) : FrameLayout(context) {
    private val keyboard = KeyboardSink(context)
    /** 摆放在屏幕上的单个控件。位置与大小定义于 [CtrlSpec]，按屏幕高度的比例计算。 */
    private class Item(val spec: CtrlSpec, val view: View) {
        val gameOnly get() = spec.gameOnly
        val isGuiToggle get() = spec.type == CtrlSpec.GUI
    }

    /** 当前布局方案。 */
    var scheme: ControlScheme = WclControlSchemes.builtin()
        private set

    /** 编辑模式：拖动按键可调整位置，点按按键可修改其设置。 */
    var editMode = false
        set(value) {
            field = value
            releaseAll()
            refreshVisibility()
        }
    /** “界面”键切换后，通知菜单同步开关状态。 */
    var onGuiToggled: ((Boolean) -> Unit)? = null
    var onEditItem: ((CtrlSpec) -> Unit)? = null
    var onSchemeEdited: (() -> Unit)? = null

    private val items = ArrayList<Item>()
    private val allButtons = ArrayList<View>()
    private val joystick = Joystick(context)
    private var guiOff = false
    private var grabbedNow = false

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressMs = ViewConfiguration.getLongPressTimeout().toLong()

    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var holdingLeft = false
    private var downWasGrabbed = false
    private var scrolling = false
    private var scrollAccumulator = 0f

    private val longPress = Runnable {
        if (!moved && pointerId != MotionEvent.INVALID_POINTER_ID && CallbackBridge.isGrabbing()) {
            holdingLeft = true
            CallbackBridge.sendMouseButton(MOUSE_LEFT, true)
        }
    }

    init {
        isMotionEventSplittingEnabled = true
        val pad = View(context)
        pad.setOnTouchListener { view, event -> onPad(view, event) }
        addView(pad, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(keyboard, LayoutParams(1, 1))
    }

    /** 仅在游戏内有效的按键在菜单中隐藏。须在主线程调用。 */
    fun setGrabbed(grabbed: Boolean) {
        grabbedNow = grabbed
        refreshVisibility()
        if (!grabbed) releaseAll()
    }

    /** 视角灵敏度倍率（通过游戏内菜单调节）。 */
    var lookSensitivity = 1f

    /** 虚拟按键大小倍率。 */
    var buttonScale = 1f
        set(value) { field = value; requestLayout() }

    /** 虚拟按键透明度，范围 0.1..1（“界面”开关键不受影响）。 */
    var controlsOpacity = 1f
        set(value) {
            field = value
            items.forEach { if (!it.isGuiToggle) it.view.alpha = value }
        }

    /** 隐藏全部虚拟按键（仅保留“界面”键）。 */
    var guiHidden: Boolean
        get() = guiOff
        set(value) { guiOff = value; refreshVisibility(); if (value) releaseAll() }

    fun showKeyboard() = toggleKeyboard()

    fun tapKey(code: Int) {
        CallbackBridge.sendKeyPress(code, 0.toChar(), 0, 0, true)
        CallbackBridge.sendKeyPress(code, 0.toChar(), 0, 0, false)
    }

    private fun refreshVisibility() {
        items.forEach {
            it.view.visibility = when {
                editMode -> View.VISIBLE
                it.isGuiToggle -> View.VISIBLE
                guiOff -> View.GONE
                it.gameOnly && !grabbedNow -> View.GONE
                else -> View.VISIBLE
            }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val w = right - left
        val h = bottom - top
        if (w <= 0 || h <= 0) return
        items.forEach { item ->
            val bw = (item.spec.w * h * buttonScale).toInt().coerceAtLeast(1)
            val bh = (item.spec.h * h * buttonScale).toInt().coerceAtLeast(1)
            val x = (item.spec.x * (w - bw)).toInt()
            val y = (item.spec.y * (h - bh)).toInt()
            (item.view as? TextView)?.setTextSize(
                TypedValue.COMPLEX_UNIT_PX,
                (minOf(bw, bh) * 0.36f).coerceAtMost(dp(22).toFloat()),
            )
            item.view.measure(
                MeasureSpec.makeMeasureSpec(bw, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(bh, MeasureSpec.EXACTLY),
            )
            item.view.layout(x, y, x + bw, y + bh)
        }
    }

    /** 释放所有处于按下状态的按键，避免切换到后台或切换菜单后出现按键卡住的情况。 */
    fun releaseAll() {
        removeCallbacks(longPress)
        if (holdingLeft) {
            holdingLeft = false
            CallbackBridge.sendMouseButton(MOUSE_LEFT, false)
        }
        allButtons.filterIsInstance<KeyButton>().forEach { it.release() }
        joystick.release()
    }

    // ---------- 空白区域：鼠标与视角 ----------

    private fun onPad(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                WclInputDebug.log("pad down x=${event.x} y=${event.y} grab=${CallbackBridge.isGrabbing()} sdl=${com.WCLTeam.WonderCraftLauncher.game.sdl.SdlBridge.isEnabled()}")
                if (CallbackBridge.isGrabbing()) {
                    val slot = hotbarSlot(view, event.x, event.y)
                    if (slot >= 0) {
                        pointerId = MotionEvent.INVALID_POINTER_ID
                        val code = 49 + slot // GLFW 的 1..9
                        CallbackBridge.sendKeyPress(code, 0.toChar(), 0, 0, true)
                        CallbackBridge.sendKeyPress(code, 0.toChar(), 0, 0, false)
                        return true
                    }
                }
                pointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                moved = false
                scrolling = false
                downWasGrabbed = CallbackBridge.isGrabbing()
                if (downWasGrabbed) {
                    postDelayed(longPress, longPressMs)
                } else {
                    moveCursorTo(view, event.x, event.y)
                    holdingLeft = true
                    CallbackBridge.sendMouseButton(MOUSE_LEFT, true)
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (!CallbackBridge.isGrabbing()) {
                    // 第二根手指按下表示滚动操作，取消先前的左键操作
                    if (holdingLeft) {
                        holdingLeft = false
                        CallbackBridge.sendMouseButton(MOUSE_LEFT, false)
                    }
                    scrolling = true
                    scrollAccumulator = 0f
                    lastY = event.getY(0)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (scrolling) {
                    scrollAccumulator += event.getY(0) - lastY
                    lastY = event.getY(0)
                    val step = dp(32).toFloat()
                    while (abs(scrollAccumulator) >= step) {
                        val direction = if (scrollAccumulator > 0) 1.0 else -1.0
                        CallbackBridge.sendScroll(0.0, direction)
                        scrollAccumulator -= (direction * step).toFloat()
                    }
                    return true
                }
                val index = event.findPointerIndex(pointerId)
                if (index < 0) return true
                val x = event.getX(index)
                val y = event.getY(index)
                if (!moved && hypot(x - downX, y - downY) > touchSlop) {
                    moved = true
                    removeCallbacks(longPress)
                }
                if (CallbackBridge.isGrabbing()) {
                    if (moved) {
                        val scaleX = CallbackBridge.windowWidth.toFloat() / view.width.coerceAtLeast(1)
                        val scaleY = CallbackBridge.windowHeight.toFloat() / view.height.coerceAtLeast(1)
                        CallbackBridge.sendCursorPos(
                            CallbackBridge.mouseX + (x - lastX) * scaleX * lookSensitivity,
                            CallbackBridge.mouseY + (y - lastY) * scaleY * lookSensitivity,
                        )
                    }
                } else {
                    moveCursorTo(view, x, y)
                }
                lastX = x
                lastY = y
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == pointerId) endPadGesture(event, false)
            }

            MotionEvent.ACTION_UP -> endPadGesture(event, true)

            MotionEvent.ACTION_CANCEL -> endPadGesture(event, false)
        }
        return true
    }

    /** 触点所在的快捷栏格序号（0..8），不在快捷栏内则返回 -1。按 Minecraft 自动界面缩放比例估算。 */
    private fun hotbarSlot(view: View, x: Float, y: Float): Int {
        val ww = CallbackBridge.windowWidth
        val wh = CallbackBridge.windowHeight
        if (ww <= 0 || wh <= 0 || view.width <= 0 || view.height <= 0) return -1
        val scale = minOf(ww / 320, wh / 240).coerceAtLeast(1)
        val wx = x * ww / view.width
        val wy = y * wh / view.height
        val left = ww / 2f - 91f * scale
        if (wy < wh - 22f * scale || wx < left + 3f * scale || wx > left + 179f * scale) return -1
        return ((wx - left - 3f * scale) / (20f * scale)).toInt().coerceIn(0, 8)
    }

    private fun endPadGesture(event: MotionEvent, allowTap: Boolean) {
        removeCallbacks(longPress)
        if (holdingLeft) {
            holdingLeft = false
            CallbackBridge.sendMouseButton(MOUSE_LEFT, false)
        } else if (allowTap && downWasGrabbed && !moved && CallbackBridge.isGrabbing() &&
            event.eventTime - event.downTime < longPressMs
        ) {
            CallbackBridge.sendMouseButton(MOUSE_RIGHT, true)
            CallbackBridge.sendMouseButton(MOUSE_RIGHT, false)
        }
        pointerId = MotionEvent.INVALID_POINTER_ID
    }

    private fun moveCursorTo(view: View, x: Float, y: Float) {
        CallbackBridge.sendCursorPos(
            x * CallbackBridge.windowWidth / view.width.coerceAtLeast(1),
            y * CallbackBridge.windowHeight / view.height.coerceAtLeast(1),
        )
    }

    // ---------- 虚拟按键（布局参照 ZalithLauncher2 默认布局）----------

    /** 切换方案：移除原有控件，并按新方案重建。 */
    fun applyScheme(newScheme: ControlScheme) {
        releaseAll()
        scheme = newScheme
        rebuild()
    }

    /** 方案内容变更（增删或修改按键）后重建控件。 */
    fun rebuild() {
        items.forEach { removeView(it.view) }
        items.clear()
        allButtons.clear()
        guiOff = false
        scheme.items.forEach { spec ->
            val view = createView(spec)
            items += Item(spec, view)
            addView(view)
        }
        controlsOpacity = controlsOpacity
        refreshVisibility()
        requestLayout()
    }

    private fun createView(spec: CtrlSpec): View = when (spec.type) {
        CtrlSpec.KEY -> key(spec.label, spec.code, spec.toggle)
        CtrlSpec.MOUSE_LEFT -> mouse(spec.label, MOUSE_LEFT)
        CtrlSpec.MOUSE_RIGHT -> mouse(spec.label, MOUSE_RIGHT)
        CtrlSpec.SCROLL_UP -> tap(spec.label) { CallbackBridge.sendScroll(0.0, 1.0) }
        CtrlSpec.SCROLL_DOWN -> tap(spec.label) { CallbackBridge.sendScroll(0.0, -1.0) }
        CtrlSpec.KEYBOARD -> tap(spec.label) { toggleKeyboard() }
        CtrlSpec.GUI -> tap(spec.label) { guiHidden = !guiHidden; onGuiToggled?.invoke(guiHidden) }
        CtrlSpec.JOYSTICK -> joystick
        else -> button(spec.label)
    }.also { v -> if (v.parent != null) (v.parent as android.view.ViewGroup).removeView(v) }

    // ---------- 编辑模式：拖动 / 点击 ----------

    private var dragItem: Item? = null
    private var dragOffX = 0f
    private var dragOffY = 0f
    private var dragDownX = 0f
    private var dragDownY = 0f
    private var dragMoved = false

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = editMode || super.onInterceptTouchEvent(ev)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editMode) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragItem = items.lastOrNull { it.view.visibility == View.VISIBLE &&
                    event.x >= it.view.left && event.x <= it.view.right && event.y >= it.view.top && event.y <= it.view.bottom }
                dragItem?.let {
                    dragOffX = event.x - it.view.left
                    dragOffY = event.y - it.view.top
                }
                dragDownX = event.x
                dragDownY = event.y
                dragMoved = false
            }
            MotionEvent.ACTION_MOVE -> dragItem?.let { item ->
                if (!dragMoved && hypot(event.x - dragDownX, event.y - dragDownY) > touchSlop) dragMoved = true
                if (dragMoved) {
                    val bw = item.view.width
                    val bh = item.view.height
                    val freeW = (width - bw).coerceAtLeast(1)
                    val freeH = (height - bh).coerceAtLeast(1)
                    item.spec.x = ((event.x - dragOffX) / freeW).coerceIn(0f, 1f)
                    item.spec.y = ((event.y - dragOffY) / freeH).coerceIn(0f, 1f)
                    requestLayout()
                }
            }
            MotionEvent.ACTION_UP -> dragItem?.let { item ->
                if (dragMoved) onSchemeEdited?.invoke() else onEditItem?.invoke(item.spec)
                dragItem = null
            }
            MotionEvent.ACTION_CANCEL -> dragItem = null
        }
        return true
    }

    private fun button(label: String) = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        textSize = 14f
        background = GradientDrawable().apply {
            setColor(COLOR_IDLE)
            cornerRadius = dp(8).toFloat()
        }
        allButtons += this
    }

    private fun tap(label: String, action: () -> Unit): View =
        button(label).apply { setOnClickListener { action() } }

    private fun key(label: String, code: Int, toggle: Boolean = false): View {
        val view = KeyButton(context, code, toggle)
        view.text = label
        view.gravity = Gravity.CENTER
        view.setTextColor(Color.WHITE)
        allButtons += view
        return view
    }

    /**
     * 按住 = 按住鼠标键（攻击/挖掘、使用/放置）。
     * 按住的同时拖动手指也可转动视角（用于拉弓瞄准、进食、连续挖掘等另一只手正在操作摇杆的场景）。
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun mouse(label: String, button: Int): View = button(label).apply {
        var lastRawX = 0f
        var lastRawY = 0f
        var tracking = false
        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    (background as GradientDrawable).setColor(COLOR_DOWN)
                    CallbackBridge.sendMouseButton(button, true)
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    tracking = true
                }
                MotionEvent.ACTION_MOVE -> if (tracking && CallbackBridge.isGrabbing()) {
                    val dx = event.rawX - lastRawX
                    val dy = event.rawY - lastRawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    val scaleX = CallbackBridge.windowWidth.toFloat() / this@WclTouchControls.width.coerceAtLeast(1)
                    val scaleY = CallbackBridge.windowHeight.toFloat() / this@WclTouchControls.height.coerceAtLeast(1)
                    CallbackBridge.sendCursorPos(
                        CallbackBridge.mouseX + dx * scaleX * lookSensitivity,
                        CallbackBridge.mouseY + dy * scaleY * lookSensitivity,
                    )
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracking = false
                    (background as GradientDrawable).setColor(COLOR_IDLE)
                    CallbackBridge.sendMouseButton(button, false)
                }
            }
            true
        }
    }

    /** 虚拟摇杆：八个方向对应 WASD，推至最上沿时锁定疾跑（Ctrl）。 */
    private inner class Joystick(context: Context) : View(context) {
        private val base = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x33000000 }
        private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x88FFFFFF.toInt(); style = android.graphics.Paint.Style.STROKE; strokeWidth = dp(2).toFloat()
        }
        private val knob = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt() }
        private var tx = 0f
        private var ty = 0f
        private var active = false
        private var pid = MotionEvent.INVALID_POINTER_ID
        private var w = false; private var a = false; private var s = false; private var d = false; private var ctrl = false

        init { allButtons.add(this) }

        override fun onDraw(c: android.graphics.Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) / 2f
            c.drawCircle(cx, cy, r - dp(2), base)
            c.drawCircle(cx, cy, r - dp(2), ring)
            c.drawCircle(cx + tx, cy + ty, r * 0.32f, knob)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { pid = event.getPointerId(0); active = true; update(event.x, event.y) }
                MotionEvent.ACTION_MOVE -> if (active) {
                    val i = event.findPointerIndex(pid)
                    if (i >= 0) update(event.getX(i), event.getY(i))
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
            }
            return true
        }

        private fun update(x: Float, y: Float) {
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) / 2f
            var dx = x - cx
            var dy = y - cy
            val dist = hypot(dx, dy)
            val max = r * 0.68f
            if (dist > max) { dx = dx / dist * max; dy = dy / dist * max }
            tx = dx; ty = dy
            invalidate()
            val dead = r * 0.18f
            val nw = dy < -dead && abs(dy) > abs(dx) * 0.4f
            val ns = dy > dead && abs(dy) > abs(dx) * 0.4f
            val na = dx < -dead && abs(dx) > abs(dy) * 0.4f
            val nd = dx > dead && abs(dx) > abs(dy) * 0.4f
            // 推至最上沿 = 锁定疾跑
            val nctrl = nw && dist >= r * 0.9f && abs(dx) < abs(dy) * 0.5f
            set(KEY_W, w, nw) { w = it }
            set(KEY_A, a, na) { a = it }
            set(KEY_S, s, ns) { s = it }
            set(KEY_D, d, nd) { d = it }
            set(KEY_LEFT_CONTROL, ctrl, nctrl) { ctrl = it }
        }

        private inline fun set(code: Int, old: Boolean, new: Boolean, store: (Boolean) -> Unit) {
            if (old == new) return
            store(new)
            CallbackBridge.sendKeyPress(code, 0.toChar(), 0, 0, new)
        }

        fun release() {
            active = false
            pid = MotionEvent.INVALID_POINTER_ID
            tx = 0f; ty = 0f
            set(KEY_W, w, false) { w = it }
            set(KEY_A, a, false) { a = it }
            set(KEY_S, s, false) { s = it }
            set(KEY_D, d, false) { d = it }
            set(KEY_LEFT_CONTROL, ctrl, false) { ctrl = it }
            invalidate()
        }
    }

    private inner class KeyButton(context: Context, private val code: Int, private val toggle: Boolean) :
        TextView(context) {
        private var down = false
        private val shape = GradientDrawable().apply {
            setColor(COLOR_IDLE)
            cornerRadius = dp(8).toFloat()
        }

        init {
            background = shape
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> set(if (toggle) !down else true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!toggle) set(false)
            }
            return true
        }

        fun release() = set(false)

        private fun set(pressed: Boolean) {
            if (down == pressed) return
            down = pressed
            shape.setColor(if (pressed) COLOR_DOWN else COLOR_IDLE)
            CallbackBridge.sendKeyPress(code, 0.toChar(), 0, 0, pressed)
        }
    }

    // ---------- 软键盘 ----------

    private fun toggleKeyboard() {
        val manager = context.getSystemService(InputMethodManager::class.java)
        keyboard.requestFocus()
        manager.toggleSoftInputFromWindow(keyboard.windowToken, 0, 0)
    }

    private class KeyboardSink(context: Context) : View(context) {
        init {
            isFocusable = true
            isFocusableInTouchMode = true
        }

        override fun onCheckIsTextEditor() = true

        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
            // 不能使用 PASSWORD 类型：荣耀/华为等系统会因此弹出“安全键盘”，且无法输入中文。
            // NO_SUGGESTIONS 可减少输入法的联想组合，使字符尽快提交
            outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_SEND
            return object : BaseInputConnection(this, false) {
                override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                    text.forEach { c ->
                        if (c == '\n') press(KEY_ENTER) else CallbackBridge.sendChar(c)
                    }
                    return true
                }

                override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                    repeat(beforeLength) { press(KEY_BACKSPACE) }
                    return true
                }

                override fun performEditorAction(actionCode: Int): Boolean {
                    press(KEY_ENTER)
                    return true
                }

                override fun sendKeyEvent(event: KeyEvent): Boolean {
                    val code = WclKeyMap.glfwCode(event.keyCode) ?: return super.sendKeyEvent(event)
                    val pressed = event.action == KeyEvent.ACTION_DOWN
                    CallbackBridge.sendKeyPress(code, 0.toChar(), 0, 0, pressed)
                    return true
                }
            }
        }

        private fun press(code: Int) {
            CallbackBridge.sendKeyPress(code, 0.toChar(), 0, 0, true)
            CallbackBridge.sendKeyPress(code, 0.toChar(), 0, 0, false)
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    // 置于最后，确保上方属性均已初始化
    init {
        applyScheme(WclControlSchemes.load(context, WclControlSchemes.active(context)))
        setGrabbed(CallbackBridge.isGrabbing())
    }

    private companion object {
        const val MOUSE_LEFT = 0
        const val MOUSE_RIGHT = 1
        const val COLOR_IDLE = 0x66000000
        const val COLOR_DOWN = 0x99FFFFFF.toInt()

        // GLFW 键码
        const val KEY_SPACE = 32
        const val KEY_A = 65
        const val KEY_D = 68
        const val KEY_E = 69
        const val KEY_F = 70
        const val KEY_Q = 81
        const val KEY_S = 83
        const val KEY_T = 84
        const val KEY_W = 87
        const val KEY_ESCAPE = 256
        const val KEY_TAB = 258
        const val KEY_F3 = 292
        const val KEY_F5 = 294
        const val KEY_LEFT_ALT = 342
        const val KEY_ENTER = 257
        const val KEY_BACKSPACE = 259
        const val KEY_LEFT_SHIFT = 340
        const val KEY_LEFT_CONTROL = 341
    }
}
