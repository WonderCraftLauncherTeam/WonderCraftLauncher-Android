package com.WCLTeam.WonderCraftLauncher.game

import android.os.Parcel
import android.os.Parcelable
import com.WCL.launcher.core.launch.LaunchConfig
import com.WCL.launcher.core.launch.LaunchKind
import com.WCL.launcher.core.launch.LaunchSpec

/**
 * 可跨进程传递的启动包：Parcelable 承载核心 [LaunchConfig] 字段（含 LaunchSpec）。
 * 不依赖已删除的上游启动类型。本阶段仅组包，不启动 JVM。
 * 日志请使用 [describeForLog]，不得输出未 redact 的 gameArgs 或 accessToken。
 */
class WclLaunchPacket(
    val kind: LaunchKind,
    val versionId: String,
    val nativesDir: String,
    val assetsDir: String,
    val javaPath: String?,
    val rendererId: String?,
    val logDir: String,
    val scaleFactor: Float?,
    val controller: String?,
    val username: String,
    val uuid: String,
    val mainClass: String,
    val classpath: List<String>,
    val jvmArgs: List<String>,
    val gameArgs: List<String>,
    val workingDir: String,
) : Parcelable {

    constructor(parcel: Parcel) : this(
        kind = runCatching { LaunchKind.valueOf(parcel.readString() ?: LaunchKind.MINECRAFT.name) }
            .getOrDefault(LaunchKind.MINECRAFT),
        versionId = parcel.readString().orEmpty(),
        nativesDir = parcel.readString().orEmpty(),
        assetsDir = parcel.readString().orEmpty(),
        javaPath = parcel.readString(),
        rendererId = parcel.readString(),
        logDir = parcel.readString().orEmpty(),
        scaleFactor = if (parcel.readInt() != 0) parcel.readFloat() else null,
        controller = parcel.readString(),
        username = parcel.readString().orEmpty(),
        uuid = parcel.readString().orEmpty(),
        mainClass = parcel.readString().orEmpty(),
        classpath = parcel.createStringArrayList().orEmpty(),
        jvmArgs = parcel.createStringArrayList().orEmpty(),
        gameArgs = parcel.createStringArrayList().orEmpty(),
        workingDir = parcel.readString().orEmpty(),
    )

    fun toLaunchConfig(): LaunchConfig = LaunchConfig(
        spec = LaunchSpec(
            mainClass = mainClass,
            classpath = classpath,
            jvmArgs = jvmArgs,
            gameArgs = gameArgs,
            workingDir = workingDir,
        ),
        versionId = versionId,
        nativesDir = nativesDir,
        assetsDir = assetsDir,
        javaPath = javaPath,
        rendererId = rendererId,
        logDir = logDir,
        scaleFactor = scaleFactor,
        controller = controller,
        kind = kind,
        username = username,
        uuid = uuid,
    )

    /** 使用核心 [LaunchConfig.toString]（已打码 accessToken）。 */
    fun describeForLog(): String = toLaunchConfig().toString()

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeString(kind.name)
        dest.writeString(versionId)
        dest.writeString(nativesDir)
        dest.writeString(assetsDir)
        dest.writeString(javaPath)
        dest.writeString(rendererId)
        dest.writeString(logDir)
        if (scaleFactor != null) {
            dest.writeInt(1)
            dest.writeFloat(scaleFactor)
        } else {
            dest.writeInt(0)
        }
        dest.writeString(controller)
        dest.writeString(username)
        dest.writeString(uuid)
        dest.writeString(mainClass)
        dest.writeStringList(classpath)
        dest.writeStringList(jvmArgs)
        dest.writeStringList(gameArgs)
        dest.writeString(workingDir)
    }

    override fun describeContents(): Int = 0

    companion object {
        const val EXTRA = "wcl_launch_packet"

        fun from(config: LaunchConfig): WclLaunchPacket = WclLaunchPacket(
            kind = config.kind,
            versionId = config.versionId,
            nativesDir = config.nativesDir,
            assetsDir = config.assetsDir,
            javaPath = config.javaPath,
            rendererId = config.rendererId,
            logDir = config.logDir,
            scaleFactor = config.scaleFactor,
            controller = config.controller,
            username = config.username,
            uuid = config.uuid,
            mainClass = config.spec.mainClass,
            classpath = config.spec.classpath,
            jvmArgs = config.spec.jvmArgs,
            gameArgs = config.spec.gameArgs,
            workingDir = config.spec.workingDir,
        )

        @JvmField
        val CREATOR: Parcelable.Creator<WclLaunchPacket> =
            object : Parcelable.Creator<WclLaunchPacket> {
                override fun createFromParcel(source: Parcel): WclLaunchPacket =
                    WclLaunchPacket(source)

                override fun newArray(size: Int): Array<WclLaunchPacket?> =
                    arrayOfNulls(size)
            }
    }
}
