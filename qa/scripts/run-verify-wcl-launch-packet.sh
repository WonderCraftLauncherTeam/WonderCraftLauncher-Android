#!/usr/bin/env bash
set -euo pipefail
# 使用核心 JVM 类路径，通过 javac/java 运行组包验证，不依赖 Android 设备，不生成 APK。
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
CORE_CLASSES="/workspace/mc-projects/fcl-wcl-mvp/launcher-core/core/build/classes/kotlin/jvm/main"
OUT_DIR="${SCRIPT_DIR}/../.tmp-verify-launchpacket"
mkdir -p "$OUT_DIR"

if [[ ! -d "$CORE_CLASSES" ]]; then
  echo "missing core jvm classes at $CORE_CLASSES" >&2
  exit 1
fi

find_jar() {
  local pattern="$1"
  local jar
  jar="$(find /home/box/.gradle/caches "$HOME/.gradle/caches" \
    /workspace/mc-projects/fcl-wcl-mvp/launcher-core/.gradle/caches \
    -name "$pattern" -type f 2>/dev/null | grep -v -- '-sources.jar' | grep -v -- '-javadoc.jar' | head -n 1 || true)"
  if [[ -z "$jar" ]]; then
    echo "cannot find jar $pattern" >&2
    exit 1
  fi
  printf '%s' "$jar"
}

STDLIB="$(find_jar 'kotlin-stdlib-2.0.21.jar')"
OKIO="$(find_jar 'okio-jvm-3.9.1.jar')"
SERIAL="$(find_jar 'kotlinx-serialization-json-jvm-1.7.3.jar')"
SERIAL_CORE="$(find_jar 'kotlinx-serialization-core-jvm-1.7.3.jar')"
CP="$CORE_CLASSES:$STDLIB:$OKIO:$SERIAL:$SERIAL_CORE"

echo "classpath:"
echo "  $CORE_CLASSES"
echo "  $STDLIB"
echo "  $OKIO"
echo "  $SERIAL"
echo "  $SERIAL_CORE"

javac --release 17 -cp "$CP" -d "$OUT_DIR" "$SCRIPT_DIR/VerifyWclLaunchPacket.java"
java -cp "$OUT_DIR:$CP" VerifyWclLaunchPacket
