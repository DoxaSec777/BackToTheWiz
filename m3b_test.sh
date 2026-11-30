#!/usr/bin/env bash
# Nachtest: Wetterstadt, Seitenübersicht, System-Widget (Analoguhr) aus dem Widgets-Reiter.
set -uo pipefail
source <(sed -n '/^drag()/,/^ws()/p' "$(dirname "$0")/m3_test.sh" | head -n -1)
source <(sed -n '/^ws()/,/^}/p' "$(dirname "$0")/m3_test.sh")
export PATH="$HOME/Android/Sdk/platform-tools:$PATH"
SERIAL="${SERIAL:-emulator-5554}"
A="adb -s $SERIAL"
PKG=de.oxa.touchwiz.launcher

echo "== Wetterstadt"
tap_text "Tippen, um Stadt hinzuzufügen" 1.5
$A shell input text "Berlin"; sleep 0.5
tap_text "SEARCH" 0.3 || tap_text "SUCHEN" 0.3
sleep 3
# Mehrere Treffer -> ersten wählen
tap_text "Berlin, Land Berlin, Deutschland" 1 || tap_text "Berlin, Land Berlin, Germany" 1 || true
sleep 5
shot m3b_weather 0.3
echo "== Seitenübersicht"
longpress 1176 1960
tap_text "Seiten bearbeiten" 1.5 && shot m3b_overview 0.5
$A shell input keyevent KEYCODE_BACK; sleep 1
echo "== Analoguhr aus dem Widgets-Reiter"
$A shell input tap 672 2650; sleep 1.5
tap_text "Widgets" 1.5
# Kachel „Analog clock“ (linke Spalte, zweite Reihe) lange drücken und auf die Startseite ziehen
drag 330 1000 700 1560 m3b_wdrag 0.8
sleep 1.5
shot m3b_bind 0.3
tap_text "CREATE" 2 || tap_text "ERSTELLEN" 2 || true
shot m3b_widget 1
ws
echo "== Crash: $($A logcat -d -s AndroidRuntime:E | head -8)"
