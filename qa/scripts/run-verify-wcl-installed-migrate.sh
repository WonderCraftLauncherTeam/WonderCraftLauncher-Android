#!/usr/bin/env bash
set -euo pipefail
# 使用独立的 JVM Gradle 工程编译壳侧纯迁移工具并运行双落点验证，不依赖真机，不生成 APK。
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
CORE_CLASSES="$REPO_ROOT/launcher-core/core/build/classes/kotlin/jvm/main"
TMP_DIR="$SCRIPT_DIR/../.tmp-verify-installed-migrate"

# shellcheck disable=SC1091
source /home/box/jdk/env.sh

if [[ ! -d "$CORE_CLASSES" ]]; then
  echo "missing core jvm classes at $CORE_CLASSES; compiling :core:compileKotlinJvm" >&2
  (cd "$REPO_ROOT" && ./gradlew :core:compileKotlinJvm --quiet)
fi
if [[ ! -d "$CORE_CLASSES" ]]; then
  echo "still missing core jvm classes at $CORE_CLASSES" >&2
  exit 1
fi

rm -rf "$TMP_DIR"
mkdir -p "$TMP_DIR/src/main/kotlin/com/WCLTeam/WonderCraftLauncher/util"

cp "$REPO_ROOT/WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/util/WclInstalledLayoutMigrator.kt" \
  "$TMP_DIR/src/main/kotlin/com/WCLTeam/WonderCraftLauncher/util/WclInstalledLayoutMigrator.kt"
cp "$SCRIPT_DIR/VerifyWclInstalledMigrate.kt" \
  "$TMP_DIR/src/main/kotlin/VerifyWclInstalledMigrate.kt"

cat > "$TMP_DIR/settings.gradle.kts" <<'EOF'
pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}
rootProject.name = "verify-wcl-installed-migrate"
EOF

cat > "$TMP_DIR/build.gradle.kts" <<EOF
plugins {
    kotlin("jvm") version "2.4.10"
}
repositories {
    mavenCentral()
    google()
}
dependencies {
    implementation(files("$CORE_CLASSES"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okio:okio:3.9.1")
}
kotlin {
    jvmToolchain(17)
}
tasks.register<JavaExec>("verify") {
    group = "verification"
    dependsOn(tasks.named("classes"))
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("VerifyWclInstalledMigrateKt")
}
EOF

echo "core classes: $CORE_CLASSES"
echo "tmp project: $TMP_DIR"
"$REPO_ROOT/gradlew" -p "$TMP_DIR" --no-daemon verify
