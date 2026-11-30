#!/usr/bin/env bash
# Builds the Rust core + Android launcher and runs tests (emulator by default).
# Usage: bash build_all.sh [--install] [--fresh] [--shot NAME] [--serial ADB_SERIAL]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export PATH="$HOME/.cargo/bin:$HOME/Android/Sdk/platform-tools:$PATH"
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/29.0.14206865"
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
SERIAL=emulator-5554

INSTALL=0; FRESH=0; SHOT=""
while [ $# -gt 0 ]; do
  case "$1" in
    --install) INSTALL=1 ;;
    --fresh) FRESH=1 ;;
    --shot) SHOT="$2"; shift ;;
    # Real device: --serial <adb-serial> (default: emulator)
    --serial) SERIAL="$2"; shift ;;
  esac
  shift
done

echo "== [0] S3-Grafiken aus der Firmware (tools/tw-assets)"
cd "$ROOT/tools/tw-assets"
cargo test --release 2>&1 | grep -E "^test result|panicked|FAILED" | head -3
cargo build --release 2>&1 | grep -E "^error" -A5 | head -20 || true
./target/release/tw-assets "$ROOT/theme/assets.toml" | sed "s/^/   /"

echo "== [1] Rust-Tests"
cd "$ROOT/core/twcore"
cargo fmt --check >/dev/null 2>&1 || echo "   (rustfmt: Abweichungen, nicht blockierend)"
cargo test 2>&1 | grep -E "^test result|panicked|FAILED" | head -5

echo "== [2] Rust -> Android (arm64-v8a, x86_64)"
cargo ndk -t arm64-v8a -t x86_64 -o "$ROOT/launcher/app/src/main/jniLibs" build --release 2>&1 \
  | grep -E "^(warning: variable|error)|Finished" | head -5

echo "== [3] Gradle assembleDebug"
cd "$ROOT/launcher"
./gradlew --no-daemon assembleDebug > /tmp/twbuild.log 2>&1 && echo "   BUILD OK" || { echo "   BUILD FEHLGESCHLAGEN"; grep -E "^e: |What went wrong" -A2 /tmp/twbuild.log | head -20; exit 1; }
APK="$ROOT/launcher/app/build/outputs/apk/debug/app-debug.apk"
ls -la "$APK" | awk '{print "   APK:", $5, "Bytes"}'

if [ "$INSTALL" = 1 ]; then
  echo "== [4] Emulator: Installation"
  adb -s $SERIAL install -r "$APK" | tail -1
  # Hilfs-App für WLAN/Bluetooth-Schalter (Ziel-SDK 28)
  TAPK="$ROOT/launcher/toggles/build/outputs/apk/debug/toggles-debug.apk"
  [ -f "$TAPK" ] && { adb -s $SERIAL install -r "$TAPK" | tail -1; } || true
  if [ "$FRESH" = 1 ]; then adb -s $SERIAL shell pm clear de.oxa.touchwiz.launcher >/dev/null; fi
  adb -s $SERIAL logcat -c
  adb -s $SERIAL shell am start -W -n de.oxa.touchwiz.launcher/de.oxa.touchwiz.MainActivity | grep -E "Status|Error" || true
  sleep 10
  if [ -n "$SHOT" ]; then adb -s $SERIAL exec-out screencap -p > "/tmp/$SHOT.png"; echo "   Screenshot: /tmp/$SHOT.png"; fi
  echo "   Crash-Log:"; adb -s $SERIAL logcat -d -s AndroidRuntime:E | head -5
fi
echo "== fertig"
