package com.WCLTeam.WonderCraftLauncher.util

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.WCLTeam.WonderCraftLauncher.R

/**
 * 功能高亮引导（参考 FCL 的 GuideUtil）：全屏遮罩将目标控件镂空高亮，并在旁边显示一句说明。
 * 每一步仅展示一次并持久化；目标不可见的步骤直接跳过且不记录，下次仍会出现；
 * “跳过”会将剩余步骤全部记为已查看。
 */
object WclGuide {
    private const val PREFS = "wcl_guide"
    private const val OVERLAY_TAG = "wcl_guide_overlay"

    private class Step(val tag: String, val viewId: Int, val text: String)

    private val steps = listOf(
        Step("account", R.id.wcl_user_card, "账户入口。点击可切换或添加账户（离线 / 正版）。"),
        Step("version", R.id.wcl_bottom_version_select, "在此选择要启动的游戏版本。"),
        Step("renderer", R.id.wcl_bottom_renderer, "在此选择渲染器。列表包含内置渲染器及设备上已安装的渲染器插件；画面异常时可尝试更换渲染器。"),
        Step("launch", R.id.wcl_bottom_launch, "选择版本后，点击此处启动游戏。"),
        Step("download", R.id.wcl_btn_download, "尚无游戏版本？可在此下载，并可同时安装 Fabric。"),
        Step("settings", R.id.wcl_btn_settings, "设置入口：下载源、Java、游戏语言、导出日志等。"),
        Step("more", R.id.wcl_btn_more, "更多功能与关于信息位于此处。"),
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun maybeShow(activity: Activity) {
        if (!WclBeta.isActivated(activity)) return
        if (WclFirstRun.isShowing(activity)) return
        if (!WclFirstRun.eulaAccepted(activity)) return
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        if (root.findViewWithTag<View>(OVERLAY_TAG) != null) return
        val shown = prefs(activity).getStringSet("shown", emptySet()).orEmpty()
        if (steps.all { it.tag in shown }) return
        // 待布局完成后再获取控件位置
        root.post { runCatching { start(activity, root) } }
    }

    private fun start(activity: Activity, root: ViewGroup) {
        if (root.findViewWithTag<View>(OVERLAY_TAG) != null || WclFirstRun.isShowing(activity)) return
        val pending = steps.filter { it.tag !in prefs(activity).getStringSet("shown", emptySet()).orEmpty() }
            .filter { s ->
                activity.findViewById<View>(s.viewId)?.let { it.isShown && it.width > 0 && it.height > 0 } == true
            }
        if (pending.isEmpty()) return
        fun mark(tags: Collection<String>) {
            val p = prefs(activity)
            p.edit().putStringSet("shown", p.getStringSet("shown", emptySet()).orEmpty() + tags).apply()
        }
        fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

        val holeRect = RectF()
        val dim = object : FrameLayout(activity) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
            private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat(); color = Color.WHITE
            }
            override fun dispatchDraw(canvas: Canvas) {
                val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
                paint.color = 0xB3000000.toInt()
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
                val r = dp(10).toFloat()
                canvas.drawRoundRect(holeRect, r, r, clear)
                canvas.restoreToCount(layer)
                canvas.drawRoundRect(holeRect, r, r, ring)
                super.dispatchDraw(canvas)
            }
        }.apply {
            tag = OVERLAY_TAG
            setWillNotDraw(false)
            isClickable = true
            isFocusable = true
        }
        val bubble = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.wcl_dl_card_bg)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val title = TextView(activity).apply { textSize = 12f; setTextColor(0xFF777777.toInt()) }
        val body = TextView(activity).apply { textSize = 15f; setTextColor(0xFF111111.toInt()); setPadding(0, dp(4), 0, dp(8)) }
        val skip = Button(activity).apply { text = "跳过" }
        val next = Button(activity)
        bubble.addView(title)
        bubble.addView(body)
        bubble.addView(LinearLayout(activity).apply { gravity = Gravity.END; addView(skip); addView(next) })
        dim.addView(bubble, FrameLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.WRAP_CONTENT))

        var index = 0
        fun close() { root.removeView(dim) }
        fun show(i: Int) {
            val step = pending[i]
            val target = activity.findViewById<View>(step.viewId)
            if (target == null || !target.isShown) { // 中途变为不可见：跳过且不记录
                if (i + 1 < pending.size) show(i + 1) else close()
                return
            }
            index = i
            mark(listOf(step.tag))
            val loc = IntArray(2); target.getLocationInWindow(loc)
            val rootLoc = IntArray(2); root.getLocationInWindow(rootLoc)
            val pad = dp(4)
            holeRect.set(
                (loc[0] - rootLoc[0] - pad).toFloat(), (loc[1] - rootLoc[1] - pad).toFloat(),
                (loc[0] - rootLoc[0] + target.width + pad).toFloat(), (loc[1] - rootLoc[1] + target.height + pad).toFloat(),
            )
            title.text = "功能引导 ${i + 1}/${pending.size}"
            body.text = step.text
            next.text = if (i == pending.size - 1) "完成" else "下一步"
            // 气泡置于目标上方或下方空间较大的一侧，水平方向尽量与目标对齐，并限制在屏幕范围内
            val lp = bubble.layoutParams as FrameLayout.LayoutParams
            val bw = dp(300)
            lp.gravity = Gravity.TOP or Gravity.START
            lp.leftMargin = holeRect.centerX().toInt().minus(bw / 2).coerceIn(dp(8), (root.width - bw - dp(8)).coerceAtLeast(dp(8)))
            val below = root.height - holeRect.bottom
            val estH = dp(130)
            lp.topMargin = if (below >= estH + dp(12)) (holeRect.bottom + dp(12)).toInt()
                else (holeRect.top - estH - dp(12)).toInt().coerceAtLeast(dp(8))
            bubble.layoutParams = lp
            dim.invalidate()
        }
        skip.setOnClickListener { mark(pending.map { it.tag }); close() }
        next.setOnClickListener { if (index + 1 < pending.size) show(index + 1) else close() }
        root.addView(dim, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dim.bringToFront()
        show(0)
    }
}
