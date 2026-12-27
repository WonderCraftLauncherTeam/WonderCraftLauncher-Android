package com.WCLTeam.WonderCraftLauncher.util

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.WCL.launcher.core.download.DownloadMeter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * 下载/安装任务队列：同一时间仅运行一个任务，其余排队。与界面无关，离开下载列表页后仍会继续。
 * 单任务运行也可避免两个任务争用同一个临时文件。
 *
 * 任务开始后通过 [plan] 列出步骤，再通过 [step] 报告各步骤进度；两者均作用于正在运行的任务。
 */
object WclTasks {
    private const val TAG = "WclTasks"

    enum class State { Queued, Running, Done, Failed }

    /** [weight] 表示该步骤约占整个任务的比重。 */
    data class Step(val name: String, val weight: Int, val fraction: Float = 0f)

    class Task(val title: String, internal val batch: Int) {
        @Volatile var state = State.Queued
            internal set

        /** 进行中时为当前步骤，结束后为结果或错误原因。 */
        @Volatile var message = "排队中"
            internal set

        @Volatile var steps: List<Step> = emptyList()
            internal set

        /** 当前步骤尚未下载的文件数。 */
        @Volatile var filesLeft = 0
            internal set

        @Volatile internal var startBytes = 0L
        @Volatile internal var endBytes: Long? = null
        @Volatile internal var startedAt = 0L
        @Volatile internal var endedAt = 0L

        /** 已用时间（毫秒）：排队时为 0，结束后固定。 */
        val elapsedMs: Long
            get() = when {
                state == State.Queued -> 0L
                endedAt != 0L -> endedAt - startedAt
                else -> SystemClock.elapsedRealtime() - startedAt
            }

        /** 预计剩余时间（毫秒），按已完成比例推算；刚开始时无法估算，返回 null。 */
        val remainingMs: Long?
            get() = estimate(elapsedMs, fraction)

        val finished get() = state == State.Done || state == State.Failed

        /** 该任务开始以来已下载的字节数。 */
        val bytes: Long
            get() = if (state == State.Queued) 0 else (endBytes ?: DownloadMeter.bytes) - startBytes

        /** 0..1 */
        val fraction: Float
            get() {
                if (state == State.Done) return 1f
                val all = steps
                val weight = all.sumOf { it.weight }
                if (weight == 0) return 0f
                return all.sumOf { (it.weight * it.fraction).toDouble() }.toFloat() / weight
            }
    }

    private val items = CopyOnWriteArrayList<Task>()
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var current: Task? = null
    private var batch = 0

    val tasks: List<Task> get() = items.toList()

    val busy: Boolean get() = items.any { !it.finished }

    /** 最近一批任务（队列清空后再次提交的任务计为新的一批）的总进度，0..1。 */
    val totalFraction: Float
        get() {
            val last = items.filter { it.batch == batch }
            if (last.isEmpty()) return 0f
            return last.sumOf { it.fraction.toDouble() }.toFloat() / last.size
        }

    internal fun estimate(elapsedMs: Long, fraction: Float): Long? =
        if (fraction < 0.02f || fraction >= 1f || elapsedMs < 2000) null
        else (elapsedMs * (1.0 - fraction) / fraction).toLong()

    /** 最近一批任务从第一个任务开始至当前（或至最后一个任务结束）的用时，单位为毫秒。 */
    val totalElapsedMs: Long
        get() {
            val last = items.filter { it.batch == batch && it.state != State.Queued }
            if (last.isEmpty()) return 0L
            val start = last.minOf { it.startedAt }
            val end = if (last.all { it.finished }) last.maxOf { it.endedAt } else SystemClock.elapsedRealtime()
            return end - start
        }

    /** 最近一批任务的预计剩余时间；全部结束或尚无法估算时为 null。 */
    val totalRemainingMs: Long?
        get() = if (items.none { it.batch == batch && !it.finished }) null else estimate(totalElapsedMs, totalFraction)

    /** [work] 在后台线程运行，其参数用于报告当前进行的操作，返回值为成功时显示的文案。[onFinished] 在主线程调用。 */
    fun submit(title: String, work: ((String) -> Unit) -> String, onFinished: (Task) -> Unit): Task {
        if (!busy) batch++
        val task = Task(title, batch)
        items.add(task)
        executor.execute {
            val started = SystemClock.elapsedRealtime()
            task.startBytes = DownloadMeter.bytes
            task.startedAt = started
            task.state = State.Running
            task.message = "准备中…"
            current = task
            val state = try {
                task.message = work { task.message = it }
                State.Done
            } catch (t: Throwable) {
                Log.e(TAG, title, t)
                task.message = t.message ?: t.javaClass.simpleName
                State.Failed
            }
            current = null
            task.filesLeft = 0
            task.endBytes = DownloadMeter.bytes
            task.endedAt = SystemClock.elapsedRealtime()
            task.state = state
            Log.i(TAG, "$title ${state.name} ${(SystemClock.elapsedRealtime() - started) / 1000}s ${task.bytes} bytes")
            main.post { onFinished(task) }
        }
        return task
    }

    /** 设置当前任务的步骤；同名步骤保留已有进度。 */
    @Synchronized
    fun plan(steps: List<Step>) {
        val task = current ?: return
        val done = task.steps.associate { it.name to it.fraction }
        task.steps = steps.map { it.copy(fraction = done[it.name] ?: 0f) }
    }

    /** [name] 步骤已完成 [fraction]（只增不减）；其之前的步骤均视为完成。未列出的步骤将被忽略。 */
    @Synchronized
    fun step(name: String, fraction: Float = 0f, filesLeft: Int = 0) {
        val task = current ?: return
        val index = task.steps.indexOfFirst { it.name == name }
        if (index < 0) return
        task.filesLeft = filesLeft
        task.steps = task.steps.mapIndexed { i, step ->
            when {
                i < index -> step.copy(fraction = 1f)
                i == index -> step.copy(fraction = maxOf(step.fraction, fraction.coerceIn(0f, 1f)))
                else -> step
            }
        }
    }

    fun clearFinished() {
        items.removeAll { it.finished }
    }
}
