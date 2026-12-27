package com.WCL.launcher.core.launch

import com.WCL.launcher.core.path.PathLayout
import com.WCL.launcher.core.session.AccountSession

/**
 * 启动类型。本模块仅组装配置，不执行 JVM 或渲染（执行属于后续模块）。
 */
enum class LaunchKind {
    MINECRAFT,
    JAR_EXECUTOR,
}

/**
 * [LaunchConfigFactory.buildFromInstalled] 的附加项。
 * 由应用层传入运行时选项（Java 路径、渲染器等）；缺省时不隐式填充可成功的路径。
 */
data class LaunchConfigExtras(
    val javaPath: String? = null,
    val rendererId: String? = null,
    val logDir: String? = null,
    val scaleFactor: Float? = null,
    val controller: String? = null,
    val extraJvmArgs: List<String> = emptyList(),
    val extraGameArgs: List<String> = emptyList(),
    val kind: LaunchKind = LaunchKind.MINECRAFT,
)

/**
 * 启动配置门面：在已有 [LaunchSpec] 上附带应用层所需的路径与选项。
 *
 * 自主实现；安卓暂不启动 JVM，相关字段交由应用层处理。[accessToken] 仅保留在 [AccountSession]
 * 与 [LaunchSpec.gameArgs] 中，不得出现在 [toString] 或日志中。
 */
data class LaunchConfig(
    val spec: LaunchSpec,
    val versionId: String,
    val nativesDir: String,
    val assetsDir: String,
    val javaPath: String?,
    val rendererId: String?,
    val logDir: String,
    val scaleFactor: Float?,
    val controller: String?,
    val kind: LaunchKind,
    val username: String,
    val uuid: String,
) {
    override fun toString(): String = buildString {
        append("LaunchConfig(")
        append("versionId=").append(versionId)
        append(", kind=").append(kind)
        append(", username=").append(username)
        append(", uuid=").append(uuid)
        append(", nativesDir=").append(nativesDir)
        append(", assetsDir=").append(assetsDir)
        append(", javaPath=").append(javaPath)
        append(", rendererId=").append(rendererId)
        append(", logDir=").append(logDir)
        append(", scaleFactor=").append(scaleFactor)
        append(", controller=").append(controller)
        append(", mainClass=").append(spec.mainClass)
        append(", workingDir=").append(spec.workingDir)
        append(", classpathSize=").append(spec.classpath.size)
        append(", jvmArgs=").append(redactArgs(spec.jvmArgs))
        append(", gameArgs=").append(redactArgs(spec.gameArgs))
        append(")")
    }

    companion object {
        /**
         * 从参数列表中移除 accessToken 及其后一个值，避免误写入日志。
         */
        fun redactArgs(args: List<String>): List<String> {
            val out = ArrayList<String>(args.size)
            var hideNext = false
            for (arg in args) {
                if (hideNext) {
                    out += "<redacted>"
                    hideNext = false
                    continue
                }
                val lower = arg.lowercase()
                when {
                    arg == "--accessToken" || lower == "--accesstoken" -> {
                        out += arg
                        hideNext = true
                    }
                    lower.startsWith("--accesstoken=") ||
                        lower.startsWith("accesstoken=") -> {
                        val prefix = arg.substringBefore('=')
                        out += "$prefix=<redacted>"
                    }
                    else -> out += arg
                }
            }
            return out
        }
    }
}

/**
 * 启动配置工厂：包装 [JsonLaunchSpecFactory.buildFromInstalled]。
 * 版本 JSON 缺失时抛出明确的异常，不会隐式视为成功。
 */
class LaunchConfigFactory(
    private val specFactory: JsonLaunchSpecFactory = JsonLaunchSpecFactory(),
) {
    fun buildFromInstalled(
        versionId: String,
        layout: PathLayout,
        session: AccountSession,
        extras: LaunchConfigExtras = LaunchConfigExtras(),
    ): LaunchConfig {
        val spec = specFactory.buildFromInstalled(
            versionId = versionId,
            layout = layout,
            session = session,
            extraJvmArgs = extras.extraJvmArgs,
            extraGameArgs = extras.extraGameArgs,
        )
        return LaunchConfig(
            spec = spec,
            versionId = versionId,
            nativesDir = layout.nativesDir(versionId),
            assetsDir = layout.assets,
            javaPath = extras.javaPath,
            rendererId = extras.rendererId,
            logDir = extras.logDir ?: layout.logDir,
            scaleFactor = extras.scaleFactor,
            controller = extras.controller,
            kind = extras.kind,
            username = session.username,
            uuid = session.uuid,
        )
    }
}
