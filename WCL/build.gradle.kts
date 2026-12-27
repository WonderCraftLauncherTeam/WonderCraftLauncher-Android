import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// 版本号分两条路线，由项目根目录 version.properties 的 channel 决定：
//   alpha（默认）：a + 年.月.日.当天的第几个版本，例如 a26.12.17.1；
//   beta：b + betaVersion，例如 b1.0.0（版本名固定，由 betaVersion 手动维护）。
// 每次执行 assemble 记为一次构建（计数保存在 version.properties 中，日期变化后从 1 重新计数），
// 构建计数用于生成 versionCode，两条路线均保证其单调递增。
val wclVersion: Pair<String, Int> = run {
    val file = rootProject.file("version.properties")
    val props = Properties().apply { if (file.isFile) file.inputStream().use { load(it) } }
    val today = LocalDate.now()
    val stamp = today.format(DateTimeFormatter.ofPattern("yyMMdd"))
    var count = if (props.getProperty("date") == stamp) props.getProperty("count", "0").toInt() else 0
    if (gradle.startParameter.taskNames.any { it.contains("assemble", ignoreCase = true) }) {
        count += 1
        props.setProperty("date", stamp)
        props.setProperty("count", count.toString())
        file.outputStream().use { props.store(it, "WCL build counter (date yyMMdd, count of today)") }
    }
    count = count.coerceAtLeast(1)
    val name = if (props.getProperty("channel") == "beta") {
        "b" + props.getProperty("betaVersion", "1.0.0")
    } else {
        "a" + today.format(DateTimeFormatter.ofPattern("yy.MM.dd")) + ".$count"
    }
    name to (stamp.toInt() * 100 + count.coerceAtMost(99))
}
val wclVersionName: String = wclVersion.first
val wclVersionCode: Int = wclVersion.second

android {
    namespace = "com.WCLTeam.WonderCraftLauncher"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.WCLTeam.wondercraftlauncher"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = wclVersionCode
        versionName = wclVersionName
        externalNativeBuild {
            cmake {
                arguments("-DANDROID_STL=c++_shared", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
            }
        }
    }

    // 每次生成两个包：x64 和 arm-all（32 位 + 64 位 ARM）。不构建 32 位 x86。
    flavorDimensions += "arch"
    productFlavors {
        create("x64") {
            dimension = "arch"
            ndk { abiFilters += "x86_64" }
        }
        create("armAll") {
            dimension = "arch"
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDir(rootProject.file("third_party/jniLibs"))
            assets.srcDir(rootProject.file("third_party/jreAssets"))
            // 非公开的内测激活实现；没有该目录时（公开版）仍可正常编译，只是不包含激活环节
            val privateSrc = file("private/src/main/java")
            if (privateSrc.exists()) java.srcDir(privateSrc)
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/jni/CMakeLists.txt")
        }
    }

    ndkVersion = "27.0.12077973"

    packaging {
        jniLibs {
            // 启动器按文件路径 dlopen 渲染器、OpenAL 等，安装时必须将 .so 解压到 nativeLibraryDir
            useLegacyPackaging = true
            pickFirsts += setOf("**/*.so")
        }
    }
}

// abiFilters 仅作用于 lib/，assets 中按架构划分的 JRE、JNA、LWJGL 需另行排除。模式按文件名或目录名整体匹配。
androidComponents {
    onVariants { variant ->
        val unused = when (variant.flavorName) {
            "x64" -> listOf("bin-arm.tar.xz", "bin-arm64.tar.xz", "bin-x86.tar.xz", "arm64-v8a", "armeabi-v7a", "x86")
            "armAll" -> listOf("bin-x86.tar.xz", "bin-x86_64.tar.xz", "x86", "x86_64")
            else -> emptyList()
        }
        // 保留默认的忽略项（隐藏文件等）
        variant.androidResources.ignoreAssetsPatterns.addAll(unused)
    }
}

// 文件名带版本号：WonderCraftLauncher-x64-a26.12.17.1.apk
android.applicationVariants.all {
    val arch = if (flavorName == "armAll") "arm-all" else "x64"
    outputs.all {
        (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
            "WonderCraftLauncher-$arch-$wclVersionName.apk"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// 将 third_party/app_runtime（caciocavallo / JNA / LWJGL jar）并入 assets，避免使用 libs AAR。
val prepareWclRuntimeAssets by tasks.registering(Copy::class) {
    from(rootProject.file("third_party/app_runtime"))
    into(layout.buildDirectory.dir("generated/wclRuntimeAssets/app_runtime"))
}

// lwjgl 3.3.3 与 3.4.1 natives AAR 共用 namespace org.angelauramc.lwjgl3x，不能使用 implementation 引入。
// 仅将其 assets（app_runtime/lwjgl/<ver>/natives/<abi>）解压到生成的资源中。
val unpackLwjglNatives by tasks.registering {
    val dest = layout.buildDirectory.dir("generated/wclRuntimeAssets")
    val aars = listOf("lwjgl-3.3.3-natives-release.aar", "lwjgl-3.4.1-natives-release.aar").map {
        rootProject.file("third_party/libs/$it")
    }
    inputs.files(aars)
    outputs.dir(dest)
    doLast {
        val destDir = dest.get().asFile
        destDir.mkdirs()
        aars.forEach { aar ->
            copy {
                from(zipTree(aar)) {
                    include("assets/**")
                    eachFile {
                        path = path.removePrefix("assets/")
                    }
                    includeEmptyDirs = false
                }
                into(destDir)
                duplicatesStrategy = DuplicatesStrategy.INCLUDE
            }
        }
    }
}

android.sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/wclRuntimeAssets"))
tasks.configureEach {
    if (name.startsWith("pre") && name.endsWith("Build")) {
        dependsOn(prepareWclRuntimeAssets, unpackLwjglNatives)
    }
}

dependencies {
    implementation(libs.appcompat)
    implementation(libs.core.ktx)
    implementation(libs.material)
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(project(":core"))
    // 壳侧迁移工具直接使用 okio FileSystem / VersionJson 解析资源索引
    implementation("com.squareup.okio:okio:3.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation(fileTree(mapOf(
        "dir" to rootProject.file("third_party/libs"),
        "include" to listOf("*.aar"),
        "exclude" to listOf("lwjgl-*-natives-release.aar"),
    )))
    implementation(project(":Terracotta"))
    implementation(project(":ZipFileSystem"))
}
