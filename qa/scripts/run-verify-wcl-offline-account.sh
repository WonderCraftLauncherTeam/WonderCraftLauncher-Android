#!/usr/bin/env bash
set -euo pipefail
# 使用独立的 JVM Gradle 工程编译壳侧离线账户纯逻辑并运行夹具验证，不依赖真机，不生成 APK。
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
CORE_CLASSES="$REPO_ROOT/launcher-core/core/build/classes/kotlin/jvm/main"
TMP_DIR="$SCRIPT_DIR/../.tmp-verify-offline-account"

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
mkdir -p "$TMP_DIR/src/main/kotlin/com/WCLTeam/WonderCraftLauncher/ui/wireframe"

cp "$REPO_ROOT/WCL/src/main/java/com/WCLTeam/WonderCraftLauncher/ui/wireframe/WclOfflineAccountLogic.kt" \
  "$TMP_DIR/src/main/kotlin/com/WCLTeam/WonderCraftLauncher/ui/wireframe/WclOfflineAccountLogic.kt"
cp "$SCRIPT_DIR/VerifyWclOfflineAccount.kt" \
  "$TMP_DIR/src/main/kotlin/VerifyWclOfflineAccount.kt"

cat > "$TMP_DIR/settings.gradle.kts" <<'S'
pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}
rootProject.name = "verify-wcl-offline-account"
S

cat > "$TMP_DIR/build.gradle.kts" <<B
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
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    implementation("com.squareup.okio:okio:3.9.1")
}
kotlin {
    jvmToolchain(17)
}
tasks.register<JavaExec>("verify") {
    group = "verification"
    dependsOn(tasks.named("classes"))
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("VerifyWclOfflineAccountKt")
}
B

echo "core classes: $CORE_CLASSES"
echo "tmp project: $TMP_DIR"
"$REPO_ROOT/gradlew" -p "$TMP_DIR" --no-daemon verify
