#!/usr/bin/env bash
# UI-Test im Emulator: Menü öffnen, Zurück, Seitenwischen, Zurück; prüft Fokus des Launchers.
set -uo pipefail
export PATH="$HOME/Android/Sdk/platform-tools:$PATH"
A="adb -s emulator-5554"
PKG=de.oxa.touchwiz.launcher

focus() { $A shell dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | sed 's/^ *//' | cut -c1-160; }

echo "[start] $(focus)"
$A shell input tap 672 2600; sleep 2
$A exec-out screencap -p > /tmp/t1_drawer.png; echo "[nach Menü-Tipp] $(focus)"
$A shell input keyevent KEYCODE_BACK; sleep 1
$A exec-out screencap -p > /tmp/t2_back.png; echo "[nach Zurück] $(focus)"
$A shell input swipe 1000 1500 200 1500 250; sleep 2
$A exec-out screencap -p > /tmp/t3_swipe.png; echo "[nach Wischen] $(focus)"
$A shell input keyevent KEYCODE_BACK; sleep 1
echo "[nach 2. Zurück] $(focus)"
echo "[Prozess] $($A shell pidof $PKG)"
echo "[Crash] $($A logcat -d -s AndroidRuntime:E | head -3)"
