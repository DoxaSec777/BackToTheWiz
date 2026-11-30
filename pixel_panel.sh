#!/usr/bin/env bash
# Notification panel test on a real device: PIXEL_SERIAL=<adb-serial> bash pixel_panel.sh ...
# Usage: bash pixel_panel.sh state|save|restore|dump|tap TEXT|shot NAME [CROP_H]|panel|top
set -uo pipefail
S="${PIXEL_SERIAL:?set PIXEL_SERIAL=<adb-serial>}"
A="adb -s $S"
OUT=backup/pixel-panel-test
mkdir -p $OUT
g(){ $A shell settings get "$1" "$2" | tr -d '\r'; }
state(){ echo "wifi=$(g global wifi_on) bt=$(g global bluetooth_on) ring=$(g global mode_ringer) zen=$(g global zen_mode) rot=$(g system accelerometer_rotation) loc=$(g secure location_mode) bri=$(g system screen_brightness) brimode=$(g system screen_brightness_mode)"; }
case "${1:-}" in
state) state ;;
save) state | tee $OUT/state-before.txt ;;
restore)
  eval "$(sed 's/ /\n/g' $OUT/state-before.txt | sed 's/^/O_/')"
  [ "$(g global wifi_on)" != "$O_wifi" ] && { [ "$O_wifi" = 0 ] && $A shell svc wifi disable || $A shell svc wifi enable; }
  [ "$(g global bluetooth_on)" != "$O_bt" ] && { [ "$O_bt" = 0 ] && $A shell svc bluetooth disable || $A shell svc bluetooth enable; }
  $A shell settings put system accelerometer_rotation $O_rot
  $A shell settings put system screen_brightness_mode $O_brimode
  $A shell settings put system screen_brightness $O_bri
  [ "$(g global mode_ringer)" != "$O_ring" ] && $A shell cmd audio set-ringer-mode $( [ $O_ring = 0 ] && echo SILENT || { [ $O_ring = 1 ] && echo VIBRATE || echo NORMAL; } ) 2>/dev/null
  [ "$(g global zen_mode)" != "$O_zen" ] && [ "$O_zen" = 0 ] && $A shell cmd notification set_dnd off
  sleep 3; echo "vorher: $(cat $OUT/state-before.txt)"; echo "jetzt:  $(state)" ;;
dump)
  $A shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; $A exec-out cat /sdcard/ui.xml > $OUT/ui.xml; $A shell rm /sdcard/ui.xml
  python3 - $OUT/ui.xml <<'EOF'
import re,sys
x=open(sys.argv[1]).read()
for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="([^"]*)"',x):
    t,d,b=m.groups()
    if t or d: print(b,repr(t[:40]),repr(d[:40]))
EOF
  ;;
tap)
  $A shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; $A exec-out cat /sdcard/ui.xml > $OUT/ui.xml; $A shell rm /sdcard/ui.xml
  xy=$(python3 - "$OUT/ui.xml" "$2" <<'EOF'
import re,sys
x=open(sys.argv[1]).read(); want=sys.argv[2]
for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x):
    t,d,a,b,c,e=m.groups()
    if want in t or want in d:
        print((int(a)+int(c))//2,(int(b)+int(e))//2); break
EOF
)
  [ -n "$xy" ] && { $A shell input tap $xy; echo "tap $2 @ $xy"; } || echo "NICHT GEFUNDEN: $2" ;;
shot)
  $A exec-out screencap -p > $OUT/$2.png
  [ -n "${3:-}" ] && convert $OUT/$2.png -crop 1008x$3+0+0 +repage $OUT/$2.png
  echo $OUT/$2.png ;;
panel) $A shell dumpsys window windows | grep -c "Window{.*S3NotificationPanel" ;;
top) $A shell dumpsys activity activities | grep -m1 topResumedActivity | grep -o "u0 [^ ]*" ;;
*) echo "state|save|restore|dump|tap TEXT|shot NAME [CROP_H]|panel|top" ;;
esac
