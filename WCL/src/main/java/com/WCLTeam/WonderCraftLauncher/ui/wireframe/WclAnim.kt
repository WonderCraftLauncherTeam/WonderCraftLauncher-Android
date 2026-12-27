package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.AbsListView
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.SeekBar
import kotlin.math.abs
import kotlin.math.min

/**
 * 界面动画的统一入口，保持全应用节奏一致（时长短、幅度小、减速曲线）：
 * - [enter]：整页淡入 + 轻微位移；
 * - [stagger]：页面内的卡片依次滑入；
 * - [PressFeedback]：点按时按钮轻微缩小，松开后回弹；
 * - [smoothProgress]：进度条平滑过渡。
 *
 * 系统设置中关闭动画（动画时长缩放 = 0）时，ViewPropertyAnimator 会直接跳至终点，此处无需额外判断。
 */
object WclAnim {
    private const val ENTER_MS = 200L
    private const val STAGGER_MS = 240L
    private const val STAGGER_STEP_MS = 32L
    private const val STAGGER_MAX_ITEMS = 10

    /** 整页淡入。[fromXdp] 不为 0 时横向滑入（用于进入子页面），否则竖直轻微上移。 */
    fun enter(view: View, fromXdp: Int = 0, fromYdp: Int = 8) {
        val d = view.resources.displayMetrics.density
        view.animate().cancel()
        view.alpha = 0f
        view.translationX = fromXdp * d
        view.translationY = if (fromXdp == 0) fromYdp * d else 0f
        view.animate()
            .alpha(1f)
            .translationX(0f)
            .translationY(0f)
            .setStartDelay(0)
            .setDuration(ENTER_MS)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()
    }

    /** 容器内的子项依次淡入并上移；子项较多时，靠后的子项同时出现，避免总时长过长。 */
    fun stagger(container: ViewGroup) {
        val d = container.resources.displayMetrics.density
        val dy = 12 * d
        for (i in 0 until container.childCount) {
            val c = container.getChildAt(i)
            c.animate().cancel()
            c.alpha = 0f
            c.translationY = dy
            c.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(min(i, STAGGER_MAX_ITEMS) * STAGGER_STEP_MS)
                .setDuration(STAGGER_MS)
                .setInterpolator(DecelerateInterpolator(1.8f))
                .start()
        }
    }

    // 页面内容为异步填充：先进入“待触发”状态，内容填充完成后首次调用 staggerIfArmed 才执行动画，
    // 这样仅在进入页面时播放动画，页面内切换开关等操作引起的重绘不会重复播放。
    private var armedAt = 0L

    fun arm() {
        armedAt = SystemClock.elapsedRealtime()
    }

    fun staggerIfArmed(container: ViewGroup) {
        val at = armedAt
        if (at == 0L) return
        armedAt = 0L
        if (SystemClock.elapsedRealtime() - at > 3000) return
        stagger(container)
    }

    /** 进度条平滑过渡到新值，而非逐格跳变。 */
    fun smoothProgress(bar: ProgressBar, value: Int) {
        if (bar.isShown) bar.setProgress(value, true) else bar.progress = value
    }

    /**
     * 点按反馈：手指按下时定位触点下最内层的可点击视图并略微缩小；松开或滑出后恢复。
     * 在 Activity 的 dispatchTouchEvent 中统一分发事件，全页（含动态生成的列表行）自动生效，无需逐个设置监听。
     * 仅观察事件，不消费。
     */
    class PressFeedback(private val root: () -> View) {
        private var pressed: View? = null
        private var downX = 0f
        private var downY = 0f
        private val loc = IntArray(2)
        private var rootArea = 0L

        fun onEvent(ev: MotionEvent) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    release()
                    val r = root()
                    rootArea = r.width.toLong() * r.height
                    val target = hit(r, ev.rawX.toInt(), ev.rawY.toInt()) ?: return
                    pressed = target
                    downX = ev.rawX
                    downY = ev.rawY
                    val d = target.resources.displayMetrics.density
                    // 小按钮缩放幅度较明显，整行或整张卡片仅轻微缩放
                    val s = (1f - 6f * d / target.width.coerceAtLeast(1)).coerceIn(0.9f, 0.985f)
                    target.animate().cancel()
                    target.animate()
                        .scaleX(s).scaleY(s)
                        .setStartDelay(0)
                        .setDuration(90)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val v = pressed ?: return
                    val slop = ViewConfiguration.get(v.context).scaledTouchSlop * 2
                    if (abs(ev.rawX - downX) > slop || abs(ev.rawY - downY) > slop) release()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
            }
        }

        private fun release() {
            val v = pressed ?: return
            pressed = null
            v.animate().cancel()
            v.animate()
                .scaleX(1f).scaleY(1f)
                .setStartDelay(0)
                .setDuration(170)
                .setInterpolator(OvershootInterpolator(2.2f))
                .start()
        }

        private fun hit(v: View, rx: Int, ry: Int): View? {
            if (v.visibility != View.VISIBLE) return null
            v.getLocationOnScreen(loc)
            if (rx < loc[0] || rx >= loc[0] + v.width || ry < loc[1] || ry >= loc[1] + v.height) return null
            if (v is ViewGroup) {
                for (i in v.childCount - 1 downTo 0) {
                    hit(v.getChildAt(i), rx, ry)?.let { return it }
                }
            }
            return v.takeIf { eligible(it) }
        }

        private fun eligible(v: View): Boolean =
            v.isClickable && v.isEnabled && v.width > 0 &&
                // 占据大半屏幕的可点击容器（如遮罩）不缩放，否则整页会随之晃动
                v.width.toLong() * v.height * 2 < rootArea &&
                v !is EditText && v !is CompoundButton && v !is SeekBar && v !is AbsListView
    }
}
