#!/usr/bin/env bash
# Drag-&-Drop-Test im Emulator (1344x2992 @ 480 dpi, Profil s=1.244).
# Erwartet frischen Zustand (build_all.sh --install --fresh).
set -uo pipefail
export PATH="$HOME/Android/Sdk/platform-tools:$PATH"
A="adb -s emulator-5554"
PKG=de.oxa.touchwiz.launcher

# drag X1 Y1 X2 Y2 [screenshot-name] [hold-seconds-at-end]
drag() {
  $A shell input motionevent DOWN "$1" "$2"
  sleep 1.0
  local steps=6
  for i in $(seq 1 $steps); do
    local x=$(( $1 + ($3 - $1) * i / steps ))
    local y=$(( $2 + ($4 - $2) * i / steps ))
    $A shell input motionevent MOVE "$x" "$y"
  done
  [ -n "${6:-}" ] && sleep "$6"
  [ -n "${5:-}" ] && $A exec-out screencap -p > "/tmp/$5.png"
  $A shell input motionevent UP "$3" "$4"
  sleep 1.2
}

ws() {
  $A shell run-as $PKG cat files/workspace.json | python3 -c '
import json,sys
d=json.load(sys.stdin)
print("  pages=%d home=%d" % (d["pages"], d["home_page"]))
for i in sorted(d["items"], key=lambda i:(i["container"],i["page"],i["y"],i["x"])):
    c=i["component"].split("/")[-1].split(".")[-1]
    print("  %-8s p%d (%d,%d) %dx%d %s" % (i["container"],i["page"],i["x"],i["y"],i["span_x"],i["span_y"],c))'
}

echo "== Ausgangslage"; ws
echo "== 1) Kamera (0,4) -> Zelle (1,2)  [Screenshot mitten im Ziehen]"
drag 168 1960 504 1147 dd1
echo "== 2) Einstellungen (2,4) -> Dock Platz 3 (ganz rechts)"
drag 840 1960 1210 2650
echo "== 3) Galerie (1,4) -> Entfernen (Bearbeitungsleiste)  [Screenshot über Entfernen]"
drag 504 1960 1120 270 dd3
echo "== 4) Uhr-Widget 4x2 eine Zeile tiefer"
drag 672 600 672 1007
echo "== 5) Kontakte (Dock 1) auf Telefon (Dock 0) -> Tausch"
drag 403 2600 134 2600
ws
echo "== 6) Menü: Kalender lange drücken -> Startseite Zelle (2,2)"
$A shell input tap 672 2600; sleep 2
drag 190 510 840 1147 dd6
echo "== 7) Kamera an rechten Rand halten -> nächste Seite"
drag 504 1270 1335 1270 dd7 1.4
ws
$A exec-out screencap -p > /tmp/dd_end.png
echo "== Fokus: $($A shell dumpsys activity activities | grep -m1 topResumedActivity | sed 's/^ *//' | cut -c1-110)"
echo "== Crash: $($A logcat -d -s AndroidRuntime:E | head -5)"
