package com.WCL.launcher.core.launch

/**
 * 组装启动参数：主类、classpath、jvmArgs、gameArgs。
 *
 * 自主实现；参数组装的产品思路可在注释中借鉴 PCL2，不得复制其代码或命名。
 * 参考 ZL2 的启动参数结构时请予以标注，并保持与 GPL 兼容。
 */
data class LaunchSpec(
    val mainClass: String,
    val classpath: List<String>,
    val jvmArgs: List<String>,
    val gameArgs: List<String>,
    val workingDir: String,
) {
    /** 展开为可执行的命令行片段（不含 java 二进制路径）。 */
    fun toCommandLine(): List<String> =
        jvmArgs + listOf("-cp", classpath.joinToString(classpathSeparator()), mainClass) + gameArgs

    companion object {
        /** common 层使用冒号；平台应用层可按操作系统再行替换。 */
        fun classpathSeparator(): String = ":"
    }
}

data class LaunchRequest(
    val versionId: String,
    val gameDir: String,
    val assetsDir: String,
    val libraries: List<String>,
    val mainClass: String = "net.minecraft.client.main.Main",
    val extraJvmArgs: List<String> = emptyList(),
    val extraGameArgs: List<String> = emptyList(),
    val username: String = "Player",
    val uuid: String = "00000000-0000-0000-0000-000000000000",
    val accessToken: String = "0",
)

interface LaunchSpecFactory {
    fun build(request: LaunchRequest): LaunchSpec
}

class DefaultLaunchSpecFactory : LaunchSpecFactory {
    override fun build(request: LaunchRequest): LaunchSpec {
        val jvm = buildList {
            add("-Xmx2G")
            add("-Djava.library.path=${request.gameDir}/natives")
            addAll(request.extraJvmArgs)
        }
        val game = buildList {
            add("--version"); add(request.versionId)
            add("--gameDir"); add(request.gameDir)
            add("--assetsDir"); add(request.assetsDir)
            add("--username"); add(request.username)
            add("--uuid"); add(request.uuid)
            add("--accessToken"); add(request.accessToken)
            addAll(request.extraGameArgs)
        }
        return LaunchSpec(
            mainClass = request.mainClass,
            classpath = request.libraries,
            jvmArgs = jvm,
            gameArgs = game,
            workingDir = request.gameDir,
        )
    }
}
