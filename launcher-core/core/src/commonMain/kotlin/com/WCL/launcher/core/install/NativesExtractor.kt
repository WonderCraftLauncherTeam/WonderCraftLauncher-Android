package com.WCL.launcher.core.install

/**
 * 将 natives classifier jar 解压到版本 natives 目录。
 *
 * JVM / Android 共用 java.util.zip 实现（见 jvmAndAndroidMain）。
 * 自主实现，未复制 ZL2/PCL2/HMCL 的代码。
 */
expect object NativesExtractor {
    /**
     * 解压单个 jar/zip 到 [destDir]。
     *
     * - 跳过目录项与 META-INF 下的条目
     * - 原生库（.so / .dll / .dylib）以 basename 置于 [destDir] 根目录（适配 -Djava.library.path）
     * - 其余非 META 条目保留相对路径（仍进行 zip-slip 校验）
     * - 幂等，覆盖已有文件
     *
     * @return 写出的文件数（含覆盖）
     * @throws IllegalArgumentException zip-slip 或条目名不安全
     */
    fun extractJar(jarPath: String, destDir: String): Int

    /**
     * 依次解压多个 jar；跳过不存在的路径。
     * @return 累计写出文件数
     */
    fun extractAll(jarPaths: List<String>, destDir: String): Int
}
