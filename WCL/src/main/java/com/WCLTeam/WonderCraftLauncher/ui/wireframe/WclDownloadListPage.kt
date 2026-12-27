package com.WCLTeam.WonderCraftLauncher.ui.wireframe

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.WCL.launcher.core.download.DownloadMeter
import com.WCLTeam.WonderCraftLauncher.R
import com.WCLTeam.WonderCraftLauncher.util.WclTasks

/** 下载列表整页：左侧显示总进度与总速度，右侧每个任务一张卡片。所显示的信息项参考了 PCL 的下载管理页。 */
class WclDownloadListPage(private val root: LinearLayout) {
    private val context: Context = root.context

    private class Card(val view: LinearLayout) {
        lateinit var percent: TextView
        lateinit var bar: ProgressBar
        lateinit var status: TextView
        lateinit var detail: LinearLayout
        var shown: List<String> = emptyList()
    }

    private val cards = LinkedHashMap<WclTasks.Task, Card>()

    private val totalPercent: TextView
    private val totalBar: ProgressBar
    private val totalSpeed: TextView
    private val totalFiles: TextView
    private val totalTime: TextView
    private val totalCount: TextView
    private val list: LinearLayout
    private val empty: TextView

    /** 每秒采样一次以计算速度；键为 null 的项表示总量。 */
    private val sampled = HashMap<WclTasks.Task?, Long>()
    private val speeds = HashMap<WclTasks.Task?, Long>()
    private var sampledAt = 0L

    private val ticker = object : Runnable {
        override fun run() {
            if (!root.isShown) return
            refresh()
            root.postDelayed(this, 400)
        }
    }

    init {
        root.removeAllViews()
        val side = column().apply { setPadding(dp(14), dp(12), dp(14), dp(12)) }
        side.addView(text("总进度", 12f, INK))
        totalPercent = text("0%", 30f, INK, bold = true)
        side.addView(totalPercent)
        totalBar = bar()
        side.addView(totalBar)
        side.addView(text("下载速度", 12f, INK).apply { setPadding(0, dp(10), 0, 0) })
        totalSpeed = text("0 KB/s", 20f, INK, bold = true)
        side.addView(totalSpeed)
        side.addView(text("剩余文件", 12f, INK).apply { setPadding(0, dp(8), 0, 0) })
        totalFiles = text("0", 20f, INK, bold = true)
        side.addView(totalFiles)
        side.addView(text("已用时 / 剩余时间", 12f, INK).apply { setPadding(0, dp(8), 0, 0) })
        totalTime = text("--", 16f, INK, bold = true)
        side.addView(totalTime)
        totalCount = text("", 12f, INK).apply { setPadding(0, dp(8), 0, 0) }
        side.addView(totalCount)
        side.addView(
            text("清除已结束", 14f, INK, bold = true).apply {
                setBackgroundResource(R.drawable.wcl_side_btn_selected)
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(10) }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    WclTasks.clearFinished()
                    refresh()
                }
            },
        )
        root.addView(
            ScrollView(context).apply {
                setBackgroundResource(R.drawable.wcl_dl_sidebar_bg)
                isFillViewport = true
                addView(side)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.34f),
        )

        list = column()
        empty = text("暂无下载任务。", 14f, INK).apply {
            setBackgroundResource(R.drawable.wcl_dl_card_bg)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        list.addView(empty)
        root.addView(
            ScrollView(context).apply {
                setPadding(dp(12), dp(12), dp(12), dp(4))
                addView(list)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.66f),
        )
    }

    /** 页面显示时调用，开始定时刷新；页面隐藏后自动停止。 */
    fun start() {
        root.removeCallbacks(ticker)
        refresh()
        root.post(ticker)
    }

    private fun refresh() {
        val tasks = WclTasks.tasks
        sample(tasks)

        cards.keys.filter { it !in tasks }.forEach { list.removeView(cards.remove(it)!!.view) }
        tasks.forEach { update(it, cards.getOrPut(it) { newCard(it) }) }
        // 进行中的任务排在最前，其次是排队中的，已结束的排在最后（较新的在前）
        val (finished, pending) = tasks.partition { it.finished }
        val order = (pending + finished.asReversed()).map { cards.getValue(it).view }
        if (order != (1 until list.childCount).map { list.getChildAt(it) }) {
            list.removeViews(1, list.childCount - 1)
            order.forEach(list::addView)
        }
        empty.visibility = if (tasks.isEmpty()) View.VISIBLE else View.GONE

        val total = if (tasks.isEmpty()) 0f else WclTasks.totalFraction
        totalPercent.text = percentText(total)
        WclAnim.smoothProgress(totalBar, (total * 1000).toInt())
        totalSpeed.text = formatSpeed(speeds[null] ?: 0)
        totalFiles.text = tasks.sumOf { it.filesLeft }.toString()
        totalTime.text = if (tasks.none { it.state != WclTasks.State.Queued }) "--" else
            "${formatTime(WclTasks.totalElapsedMs)} / ${WclTasks.totalRemainingMs?.let(::formatTime) ?: "--"}"
        fun count(state: WclTasks.State) = tasks.count { it.state == state }
        totalCount.text = "进行中 ${count(WclTasks.State.Running)} · 排队 ${count(WclTasks.State.Queued)}\n" +
            "完成 ${count(WclTasks.State.Done)} · 失败 ${count(WclTasks.State.Failed)}"
    }

    private fun sample(tasks: List<WclTasks.Task>) {
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - sampledAt
        if (elapsed < 1000) return
        val current = HashMap<WclTasks.Task?, Long>()
        current[null] = DownloadMeter.bytes
        tasks.filter { it.state == WclTasks.State.Running }.forEach { current[it] = it.bytes }
        speeds.clear()
        // 离开页面较长时间后返回时，旧样本计算出的是平均速度，予以丢弃
        if (elapsed < 3000) {
            current.forEach { (key, bytes) -> sampled[key]?.let { speeds[key] = (bytes - it) * 1000 / elapsed } }
        }
        sampled.clear()
        sampled.putAll(current)
        sampledAt = now
    }

    private fun newCard(task: WclTasks.Task): Card {
        val view = column().apply {
            setBackgroundResource(R.drawable.wcl_dl_card_bg)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) }
        }
        return Card(view).apply {
            percent = text("", 15f, INK, bold = true)
            val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            head.addView(
                text(task.title, 15f, INK, bold = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            head.addView(percent)
            view.addView(head)
            bar = bar()
            view.addView(bar)
            status = text("", 12f, GRAY)
            view.addView(status)
            detail = column()
            view.addView(detail)
        }
    }

    private fun update(task: WclTasks.Task, card: Card) {
        val fraction = task.fraction
        val color = when (task.state) {
            WclTasks.State.Queued -> GRAY
            WclTasks.State.Running -> INK
            WclTasks.State.Done -> GREEN
            WclTasks.State.Failed -> RED
        }
        card.percent.text = percentText(fraction)
        card.percent.setTextColor(color)
        WclAnim.smoothProgress(card.bar, (fraction * 1000).toInt())
        val size = formatSize(task.bytes)
        card.status.setTextColor(color)
        card.status.text = when (task.state) {
            WclTasks.State.Queued -> "排队中"
            WclTasks.State.Running ->
                "下载中 · ${formatSpeed(speeds[task] ?: 0)} · 已下载 $size\n" +
                    "已用时 ${formatTime(task.elapsedMs)} · 剩余 ${task.remainingMs?.let(::formatTime) ?: "计算中"}"
            WclTasks.State.Done -> "已完成 · 共下载 $size · 用时 ${formatTime(task.elapsedMs)}"
            WclTasks.State.Failed -> "失败 · 共下载 $size · 用时 ${formatTime(task.elapsedMs)}"
        }

        // 进行中和失败时列出步骤；结束后显示结果或失败原因
        val lines = mutableListOf<String>()
        if (task.state == WclTasks.State.Running || task.state == WclTasks.State.Failed) {
            var reached = false
            task.steps.forEach { step ->
                lines += when {
                    step.fraction >= 1f -> "✓  ${step.name}"
                    !reached -> {
                        reached = true
                        val mark = if (task.state == WclTasks.State.Failed) "✕" else "▶"
                        val part = if (step.fraction > 0f) "　${percentText(step.fraction)}" else ""
                        "$mark  ${step.name}$part"
                    }
                    else -> "···  ${step.name}"
                }
            }
        }
        if (task.state != WclTasks.State.Queued) lines += task.message
        if (lines != card.shown) {
            card.shown = lines
            card.detail.removeAllViews()
            lines.forEachIndexed { i, line ->
                val isMessage = task.state != WclTasks.State.Queued && i == lines.lastIndex
                card.detail.addView(
                    text(line, if (isMessage) 11f else 13f, if (isMessage) GRAY else INK).apply {
                        setPadding(0, dp(2), 0, 0)
                    },
                )
            }
        }
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    /** 黑框黄条，与顶栏、右侧栏按钮保持一致的风格。 */
    private fun bar() = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        fun pill(fill: Int) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(6).toFloat()
            setStroke(dp(1), INK)
        }
        val track = pill(Color.WHITE)
        val done = ClipDrawable(pill(context.getColor(R.color.wireframe_chrome_yellow)), Gravity.START, ClipDrawable.HORIZONTAL)
        progressDrawable = LayerDrawable(arrayOf(track, done)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        }
    }

    private fun percentText(fraction: Float) = "${(fraction * 100).toInt()}%"

    private fun formatTime(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun formatSpeed(bytesPerSecond: Long) = formatSize(bytesPerSecond) + "/s"

    private fun formatSize(bytes: Long) = when {
        bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
        else -> "${bytes / 1024} KB"
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val INK = 0xFF111111.toInt()
        const val GRAY = 0xFF666666.toInt()
        const val GREEN = 0xFF2E7D32.toInt()
        const val RED = 0xFFC62828.toInt()
    }
}
