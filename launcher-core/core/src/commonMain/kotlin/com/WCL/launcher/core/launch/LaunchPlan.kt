package com.WCL.launcher.core.launch

import okio.FileSystem
import okio.Path.Companion.toPath

/**
 * 可由应用层执行的启动计划。本库不在安卓上启动 JVM，也不硬编码安卓路径。
 *
 * accessToken 仅保留在 [gameArgs]（及上游 session）中，不是本类型的独立可打印字段；
 * [toString] 对参数列表走 [LaunchConfig.redactArgs]。
 */
data class LaunchPlan(
    val kind: LaunchKind,
    val versionId: String,
    val workingDir: String,
    val javaPath: String?,
    val mainClass: String,
    val jvmArgs: List<String>,
    val gameArgs: List<String>,
    val classpath: List<String>,
    val nativesDir: String,
    val assetsDir: String,
    val logDir: String,
    val gameLogFile: String,
    val rendererId: String?,
    val username: String,
    val uuid: String,
) {
    override fun toString(): String = buildString {
        append("LaunchPlan(")
        append("kind=").append(kind)
        append(", versionId=").append(versionId)
        append(", workingDir=").append(workingDir)
        append(", javaPath=").append(javaPath)
        append(", mainClass=").append(mainClass)
        append(", jvmArgs=").append(LaunchConfig.redactArgs(jvmArgs))
        append(", gameArgs=").append(LaunchConfig.redactArgs(gameArgs))
        append(", classpathSize=").append(classpath.size)
        append(", nativesDir=").append(nativesDir)
        append(", assetsDir=").append(assetsDir)
        append(", logDir=").append(logDir)
        append(", gameLogFile=").append(gameLogFile)
        append(", rendererId=").append(rendererId)
        append(", username=").append(username)
        append(", uuid=").append(uuid)
        append(")")
    }
}

/**
 * 从 [LaunchConfig] 生成 [LaunchPlan]，并做启动前检查。
 * 不隐式填充 Java 路径；缺失项将明确失败，不返回成功状态。
 */
class LaunchPlanner(
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) {
    fun from(config: LaunchConfig): LaunchPlan {
        val logDir = config.logDir
        return LaunchPlan(
            kind = config.kind,
            versionId = config.versionId,
            workingDir = config.spec.workingDir,
            javaPath = config.javaPath,
            mainClass = config.spec.mainClass,
            jvmArgs = config.spec.jvmArgs,
            gameArgs = config.spec.gameArgs,
            classpath = config.spec.classpath,
            nativesDir = config.nativesDir,
            assetsDir = config.assetsDir,
            logDir = logDir,
            gameLogFile = gameLogFile(logDir),
            rendererId = config.rendererId,
            username = config.username,
            uuid = config.uuid,
        )
    }

    /**
     * 检查计划是否可交由应用层执行。
     * javaPath 为空或不存在，或 workingDir / nativesDir / classpath / mainClass 缺失时抛出
     * [IllegalStateException]，消息中说明缺失的内容。
     */
    fun precheck(plan: LaunchPlan) {
        val missing = ArrayList<String>()
        val javaPath = plan.javaPath?.trim().orEmpty()
        when {
            javaPath.isEmpty() -> missing += "javaPath"
            !existsAsFile(javaPath) -> missing += "javaPath ($javaPath)"
        }
        if (plan.workingDir.isBlank() || !exists(plan.workingDir)) {
            missing += "workingDir"
        }
        if (plan.nativesDir.isBlank() || !exists(plan.nativesDir)) {
            missing += "nativesDir"
        }
        if (plan.mainClass.isBlank()) {
            missing += "mainClass"
        }
        if (plan.classpath.none { it.isNotBlank() }) {
            missing += "classpath"
        }
        if (missing.isNotEmpty()) {
            throw IllegalStateException(
                "LaunchPlan precheck failed: missing ${missing.joinToString(", ")}",
            )
        }
    }

    private fun exists(path: String): Boolean {
        if (path.isBlank()) return false
        return fileSystem.exists(path.toPath())
    }

    private fun existsAsFile(path: String): Boolean {
        if (!exists(path)) return false
        val meta = fileSystem.metadataOrNull(path.toPath()) ?: return false
        return !meta.isDirectory
    }

    companion object {
        fun from(config: LaunchConfig): LaunchPlan = LaunchPlanner().from(config)

        fun precheck(plan: LaunchPlan) = LaunchPlanner().precheck(plan)

        fun gameLogFile(logDir: String): String {
            val trimmed = logDir.trimEnd('/', '\\')
            return if (trimmed.isEmpty()) "wcl-game.log" else "$trimmed/wcl-game.log"
        }
    }
}
