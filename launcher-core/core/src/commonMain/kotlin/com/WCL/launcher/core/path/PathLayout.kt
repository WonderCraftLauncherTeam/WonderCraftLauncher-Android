package com.WCL.launcher.core.path

/**
 * 跨平台路径抽象：gameDir、assets、libraries、instances。
 *
 * 自主设计的路径布局；目录命名避免照搬 PCL2。若与 ZL2 的目录约定对齐，请予以标注并保持与 GPL 兼容。
 *
 * 默认工厂 [DefaultPathLayoutFactory]：`<root>/game` 为游戏目录，assets/libraries/versions 在 root 下。
 * 安卓现网工厂 [WclAndroidPathLayoutFactory]：`<root>/.minecraft` 为游戏目录，
 * assets/libraries/versions 在 `.minecraft` 下，日志在 `<root>/log`。
 */
data class PathLayout(
    val root: String,
    val gameDir: String,
    val assets: String,
    val libraries: String,
    val instances: String,
    val versions: String,
    /** 启动与运行日志目录。默认工厂与安卓工厂均为 `<root>/log`。 */
    val logDir: String,
) {
    fun instanceDir(instanceId: String): String = "$instances/${requireName(instanceId, "instance id")}"
    fun versionDir(versionId: String): String = "$versions/${requireName(versionId, "version id")}"
    fun libraryFile(relative: String): String = "$libraries/${requireRelative(relative)}"

    /** 版本 JSON：versions/<id>/<id>.json */
    fun versionJson(versionId: String): String = "${versionDir(versionId)}/$versionId.json"

    /** client jar：versions/<id>/<id>.jar */
    fun clientJar(versionId: String): String = "${versionDir(versionId)}/$versionId.jar"

    /** natives 解压目录：GameInstaller 在安装末尾将 classifier jar 解压至此。 */
    fun nativesDir(versionId: String): String = "${versionDir(versionId)}/natives"

    /** asset index：assets/indexes/<id>.json */
    fun assetIndexFile(indexId: String): String =
        "$assets/indexes/${requireName(indexId, "asset index id")}.json"

    /** asset object：assets/objects/ab/<hash> */
    fun assetObjectFile(hash: String): String {
        requireName(hash, "asset hash")
        require(hash.length >= 2 && !hash.startsWith(".")) { "unsafe asset hash: '$hash'" }
        val prefix = hash.take(2)
        return "$assets/objects/$prefix/$hash"
    }
}

// 这些值来自版本 JSON、资源索引或用户输入，不得使读写操作越出数据目录

private fun requireName(value: String, what: String): String {
    require(value.isNotBlank() && value != "." && value != ".." && value.none { it == '/' || it == '\\' || it == '\u0000' }) {
        "unsafe $what: '$value'"
    }
    return value
}

private fun requireRelative(value: String): String {
    val segments = value.split('/', '\\')
    require(segments.all { it.isNotEmpty() && it != "." && it != ".." } && '\u0000' !in value) {
        "unsafe relative path: '$value'"
    }
    return value
}

interface PathLayoutFactory {
    /** 以 root 为启动器数据根目录生成标准布局。 */
    fun create(root: String): PathLayout
}

class DefaultPathLayoutFactory : PathLayoutFactory {
    override fun create(root: String): PathLayout {
        val normalized = root.trimEnd('/', '\\')
        return PathLayout(
            root = normalized,
            gameDir = "$normalized/game",
            assets = "$normalized/assets",
            libraries = "$normalized/libraries",
            instances = "$normalized/instances",
            versions = "$normalized/versions",
            logDir = "$normalized/log",
        )
    }
}

/**
 * 安卓现网布局工厂：与已有的外部存储数据对齐，不改变 [DefaultPathLayoutFactory] 的默认测试值。
 *
 * 例：root=`/storage/emulated/0/WCL`
 * - gameDir = `<root>/.minecraft`
 * - assets/libraries/versions/instances 在 `.minecraft` 下
 * - logDir = `<root>/log`
 */
class WclAndroidPathLayoutFactory : PathLayoutFactory {
    override fun create(root: String): PathLayout {
        val normalized = root.trimEnd('/', '\\')
        val minecraft = "$normalized/.minecraft"
        return PathLayout(
            root = normalized,
            gameDir = minecraft,
            assets = "$minecraft/assets",
            libraries = "$minecraft/libraries",
            instances = "$minecraft/instances",
            versions = "$minecraft/versions",
            logDir = "$normalized/log",
        )
    }
}
