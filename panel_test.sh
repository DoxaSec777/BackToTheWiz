#!/usr/bin/env bash
# Emulator-Test des S3-Benachrichtigungsfelds (nur emulator-5554, nie das Pixel).
# Aufruf: bash panel_test.sh setup|open|shot NAME|dump|close|notif
set -uo pipefail
S=emulator-5554
A="adb -s $S"
P=de.oxa.touchwiz.launcher
OUT=backup/panel-test
mkdir -p $OUT

case "${1:-}" in
setup)
  $A wait-for-device
  until [ "$($A shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done
  $A install -r launcher/app/build/outputs/apk/debug/app-debug.apk | tail -1
  $A shell cmd role add-role-holder android.app.role.HOME $P 0
  $A shell am force-stop $P
  $A exec-out run-as $P cat shared_prefs/touchwiz.xml > $OUT/prefs.xml 2>/dev/null || true
  python3 - $OUT/prefs.xml <<'EOF'
import sys,re
f=sys.argv[1]
try: x=open(f).read()
except Exception: x=""
if "<map" not in x: x='<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map>\n</map>\n'
x=re.sub(r'\s*<boolean name="s3_panel"[^>]*/>','',x)
x=x.replace('</map>','    <boolean name="s3_panel" value="true" />\n</map>')
open(f,'w').write(x)
EOF
  $A shell run-as $P mkdir -p shared_prefs
  $A exec-in run-as $P sh -c 'cat > shared_prefs/touchwiz.xml' < $OUT/prefs.xml
  $A exec-out run-as $P cat shared_prefs/touchwiz.xml | grep s3_panel
  $A shell settings put secure enabled_accessibility_services $P/de.oxa.touchwiz.status.S3StatusOverlayService
  $A shell settings put secure accessibility_enabled 1
  $A shell cmd notification allow_listener $P/de.oxa.touchwiz.status.S3NotificationListener
  $A shell svc wifi disable
  $A shell input keyevent KEYCODE_HOME
  sleep 3
  $A shell dumpsys accessibility | grep -A2 "Bound services" | head -3
  ;;
notif)
  $A shell "cmd notification post -S bigtext -t 'Max Mustermann' m1 'Hallo, wie geht es dir? Das ist eine längere Nachricht zum Testen des Umbruchs.'" >/dev/null
  $A shell "cmd notification post -t 'Download' m2 'Datei.zip wird geladen'" >/dev/null
  $A shell "cmd notification post -t 'Kalender' m3 'Termin um 15:00'" >/dev/null
  ;;
open)
  $A shell input swipe 540 20 540 1600 300; sleep 1.2 ;;
close)
  $A shell input keyevent KEYCODE_BACK; sleep 0.8 ;;
shot)
  $A exec-out screencap -p > $OUT/${2:-shot}.png; echo $OUT/${2:-shot}.png ;;
dump)
  $A shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; $A exec-out cat /sdcard/ui.xml > $OUT/ui.xml
  python3 - "$OUT/ui.xml" <<'EOF'
import re,sys
x=open(sys.argv[1]).read()
for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="([^"]*)"',x):
    t,d,b=m.groups()
    if t or d: print(b,repr(t),repr(d))
EOF
  ;;
*) echo "setup|open|shot NAME|dump|close|notif" ;;
esac
