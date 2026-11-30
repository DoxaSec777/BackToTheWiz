#!/usr/bin/env bash
# Nachtest 2: Seitenübersicht (erstes Öffnen) und System-Widget (Analoguhr) binden.
set -uo pipefail
source <(sed -n '/^drag()/,/^ws()/p' "$(dirname "$0")/m3_test.sh" | head -n -1)
source <(sed -n '/^ws()/,/^}/p' "$(dirname "$0")/m3_test.sh")
export PATH="$HOME/Android/Sdk/platform-tools:$PATH"
SERIAL="${SERIAL:-emulator-5554}"
A="adb -s $SERIAL"
PKG=de.oxa.touchwiz.launcher

echo "== Seitenübersicht (erstes Öffnen nach Start)"
longpress 1176 1960
tap_text "Seiten bearbeiten" 1.5 && shot m3c_overview 0.5
$A shell input keyevent KEYCODE_BACK; sleep 1
echo "== Analoguhr aus dem Widgets-Reiter auf freie Zellen (1..3, 3..4)"
$A shell input tap 672 2650; sleep 1.5
tap_text "Widgets" 1.5
drag 330 1380 1008 1755 m3c_wdrag 0.8
sleep 2
$A shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
echo "   Dialog-Texte: $($A shell cat /sdcard/ui.xml | grep -o 'text="[^"]*"' | sort -u | tr '\n' ' ' | cut -c1-300)"
shot m3c_bind 0.2
tap_text "CREATE" 2 || tap_text "Create" 2 || tap_text "ERSTELLEN" 2 || true
shot m3c_widget 1.5
ws
echo "== Crash: $($A logcat -d -s AndroidRuntime:E | head -8)"
