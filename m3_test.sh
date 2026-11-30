#!/usr/bin/env bash
# Meilenstein-3-Test im Emulator (1344x2992 @ 480 dpi): Ordner, Verdrängen, Widgets-Reiter,
# Seitenübersicht, Wetterstadt, Hintergrund. Erwartet frischen Zustand (build_all.sh --install --fresh).
set -uo pipefail
export PATH="$HOME/Android/Sdk/platform-tools:$PATH"
SERIAL="${SERIAL:-emulator-5554}"
A="adb -s $SERIAL"
PKG=de.oxa.touchwiz.launcher

drag() {   # drag X1 Y1 X2 Y2 [shot] [hold]
  $A shell input motionevent DOWN "$1" "$2"; sleep 1.0
  for i in 1 2 3 4 5 6; do
    $A shell input motionevent MOVE "$(( $1 + ($3 - $1) * i / 6 ))" "$(( $2 + ($4 - $2) * i / 6 ))"
  done
  sleep "${6:-0.6}"
  [ -n "${5:-}" ] && $A exec-out screencap -p > "/tmp/$5.png"
  $A shell input motionevent UP "$3" "$4"; sleep 1.2
}
shot() { sleep "${2:-1}"; $A exec-out screencap -p > "/tmp/$1.png"; }
longpress() { $A shell input swipe "$1" "$2" "$1" "$2" 1100; sleep 1.2; }
# Element mit sichtbarem Text antippen (uiautomator)
tap_text() {
  $A shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  local xy
  xy=$($A shell cat /sdcard/ui.xml | python3 -c '
import re,sys
t=sys.argv[1]; s=sys.stdin.read()
for m in re.finditer(r"<node [^>]*>", s):
    n=m.group(0)
    tx=re.search(r" text=\"([^\"]*)\"", n); cd=re.search(r"content-desc=\"([^\"]*)\"", n)
    if (tx and tx.group(1)==t) or (cd and cd.group(1)==t):
        b=re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", n)
        x1,y1,x2,y2=map(int,b.groups()); print((x1+x2)//2,(y1+y2)//2); break
' "$1")
  if [ -z "$xy" ]; then echo "   !! Text nicht gefunden: $1"; return 1; fi
  $A shell input tap $xy; sleep "${2:-1.2}"
}
ws() {
  $A shell run-as $PKG cat files/workspace.json | python3 -c '
import json,sys
d=json.load(sys.stdin)
print("  pages=%d home=%d" % (d["pages"], d["home_page"]))
for i in sorted(d["items"], key=lambda i:(i["container"],i.get("folder",0),i["page"],i["y"],i["x"])):
    c=i["component"].split("/")[-1].split(".")[-1] or i["kind"]
    extra=(" in %d" % i["folder"]) if i["container"]=="folder" else ""
    t=(" \"%s\"" % i["title"]) if i.get("title") else ""
    print("  #%-3d %-8s p%d (%d,%d) %dx%d %s%s%s" % (i["id"],i["container"],i["page"],i["x"],i["y"],i["span_x"],i["span_y"],c,t,extra))'
}

echo "== Ausgangslage"; ws
echo "== 1) Galerie mittig auf Kamera -> Ordner"
drag 504 1960 166 1960 m3_merge 0.8
echo "== 2) Einstellungen auf den Ordner-Rand -> Ordner wird verdrängt"
drag 838 1960 290 1960
ws
echo "== 3) Ordner öffnen"
$A shell input tap 504 1960; shot m3_folder 1.2
$A shell input keyevent KEYCODE_BACK; sleep 1
echo "== 4) Menü -> Widgets-Reiter"
$A shell input tap 672 2650; sleep 1.5
tap_text "Widgets" 1.5 && shot m3_widgets 1
$A shell input keyevent KEYCODE_BACK; sleep 1
echo "== 5) Langdruck leer -> Seiten bearbeiten"
longpress 1176 1960
shot m3_menu 0.3
tap_text "Seiten bearbeiten" 1.5 && shot m3_overview 0.5
$A shell input keyevent KEYCODE_BACK; sleep 1
echo "== 6) Wetterstadt Berlin"
tap_text "Tippen, um Stadt hinzuzufügen" 1.5
$A shell input text "Berlin"; sleep 0.5
$A shell input keyevent KEYCODE_ENTER; sleep 0.3
tap_text "Search" 0.2 || tap_text "SEARCH" 0.2 || tap_text "Suchen" 0.2 || tap_text "SUCHEN" 0.2
sleep 5
$A shell input keyevent KEYCODE_ESCAPE >/dev/null 2>&1
shot m3_weather 0.5
echo "== 7) Hintergrund: Startbildschirm -> Pusteblume"
longpress 1176 1960
tap_text "Hintergrund festlegen" 1.2 && tap_text "Startbildschirm" 1.5 && tap_text "Pusteblume" 2.5
shot m3_wallpaper 0.5
ws
echo "== Fokus: $($A shell dumpsys activity activities | grep -m1 topResumedActivity | sed 's/^ *//' | cut -c1-110)"
echo "== Crash: $($A logcat -d -s AndroidRuntime:E | head -8)"
