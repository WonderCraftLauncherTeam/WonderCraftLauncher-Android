package com.WCL.launcher.core.version

/** `group:artifact:version[:classifier]` → Maven 仓库中的相对路径。 */
internal fun mavenPathFromName(name: String): String {
    val parts = name.split(":")
    require(parts.size >= 3) { "bad maven name $name" }
    val (groupId, artifact, version) = parts
    val classifier = parts.getOrNull(3)?.let { "-$it" }.orEmpty()
    return "${groupId.replace('.', '/')}/$artifact/$version/$artifact-$version$classifier.jar"
}
