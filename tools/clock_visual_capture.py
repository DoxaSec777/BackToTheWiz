#!/usr/bin/env python3
"""Capture S3 Clock states on the disposable emulator for visual comparison with S Duos references."""
import sys, time, json, subprocess
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parent))
import clock_ui_checks as ui

OUT = ui.ROOT / 'backup/clock-visual'
OUT.mkdir(parents=True, exist_ok=True)

def shot(name):
    time.sleep(.6)
    (OUT / f'{name}.png').write_bytes(ui.adb('exec-out', 'screencap', '-p'))
    tree, raw = ui.hierarchy()
    (OUT / f'{name}.xml').write_text(raw)
    print('captured', name, flush=True)

def back():
    ui.sh('input', 'keyevent', 'BACK'); time.sleep(.5)

def main():
    assert ui.sh('getprop', 'ro.product.model') == 'Android SDK built for x86_64'
    ui.sh('pm', 'grant', ui.PKG, 'android.permission.POST_NOTIFICATIONS')
    ui.sh('am', 'force-stop', ui.PKG)
    ui.sh('pm', 'clear', ui.PKG)
    ui.sh('pm', 'grant', ui.PKG, 'android.permission.POST_NOTIFICATIONS')
    ui.sh('appops', 'set', ui.PKG, 'SCHEDULE_EXACT_ALARM', 'allow')
    ui.launch()
    shot('01-alarm-empty')
    ui.tap(description='Alarm erstellen'); shot('02-alarm-editor')
    found = ui.nodes(text='Speichern') or ui.nodes(text='SPEICHERN')
    if found:
        l, t, r, b = ui.bounds(found[0]); ui.tap_xy((l + r) / 2, (t + b) / 2); time.sleep(.8)
    else:
        back()
    shot('03-alarm-list')
    ui.tap(description='Tab Weltuhr'); shot('04-world')
    ui.tap(description='Tab Stoppuhr'); shot('05-stopwatch')
    start = ui.nodes(text='Start')
    if start:
        l, t, r, b = ui.bounds(start[0]); y = (t + b) / 2; cx = (l + r) / 2
        density = (r - l) / 260.0
        offset = (3.5 + 74.5) * density
        ui.tap_xy(cx, y); time.sleep(1.2)
        for _ in range(2):
            ui.tap_xy(cx + offset, y); time.sleep(.9)
        time.sleep(.5)
        (OUT / '06-stopwatch-running.png').write_bytes(ui.adb('exec-out', 'screencap', '-p'))
        print('captured 06-stopwatch-running', flush=True)
        ui.tap_xy(cx - offset, y)
        shot('07-stopwatch-stopped')
    ui.tap(description='Tab Timer'); shot('08-timer')
    for d in ['1', '0']:
        if ui.nodes(text=d): ui.tap(text=d)
    shot('09-timer-entered')
    ui.sh('input', 'swipe', '1200', '160', '200', '160', '450'); time.sleep(.4)
    ui.tap(description='Tab Tischuhr'); shot('10-desk')

if __name__ == '__main__':
    main()
