#!/usr/bin/env bash
# Builds the separate S3 clock and its launcher integration. No data reset.
set -euo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_HOME="$HOME/Android/Sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
INSTALL=0
SERIAL=emulator-5554
while [ "$#" -gt 0 ]; do
    case "$1" in
        --install) INSTALL=1 ;;
        --serial) [ "$#" -ge 2 ] || { printf '%s\n' 'Missing serial' >&2; exit 2; }; SERIAL="$2"; shift ;;
        *) printf '%s\n' "Unsupported argument: $1" >&2; exit 2 ;;
    esac
    shift
done
cd "$ROOT"
python3 tools/clock_assets.py
mkdir -p backup
(cd launcher && ./gradlew --no-daemon :app:assembleDebug :clock:assembleDebug :clock:assembleDebugAndroidTest) > backup/clock-build.log 2>&1 || { printf '%s\n' "Build failed; inspect $ROOT/backup/clock-build.log" >&2; exit 1; }
python3 - <<'PY'
from pathlib import Path
import hashlib,json
for filename in ('launcher/app/build/outputs/apk/debug/app-debug.apk','launcher/clock/build/outputs/apk/debug/clock-debug.apk'):
    p=Path(filename)
    print(json.dumps(dict(path=str(p.resolve()),bytes=p.stat().st_size,sha256=hashlib.sha256(p.read_bytes()).hexdigest())))
PY
if [ "$INSTALL" = 1 ]; then
    [ "$(adb -s "$SERIAL" get-state)" = device ] || exit 1
    MODEL="$(adb -s "$SERIAL" shell getprop ro.product.model | tr -d '\r')"
    case "$SERIAL:$MODEL" in
        emulator-5554:'Android SDK built for x86_64'|*:'Pixel 9 Pro XL') ;;
        *) printf '%s\n' "Unrecognized device: $SERIAL $MODEL" >&2; exit 1 ;;
    esac
    adb -s "$SERIAL" install -r launcher/app/build/outputs/apk/debug/app-debug.apk
    adb -s "$SERIAL" install -r launcher/clock/build/outputs/apk/debug/clock-debug.apk
    adb -s "$SERIAL" shell pm path de.oxa.touchwiz.launcher
    adb -s "$SERIAL" shell pm path de.oxa.touchwiz.clock
fi
