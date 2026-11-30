#!/usr/bin/env python3
"""Emulator-only exact overlay geometry, including return from portrait-only HOME."""
import json
import re
import subprocess
import time
from pathlib import Path

OUT = Path(__file__).resolve().parent / 'backup' / 'statusbar-rotation'
OUT.mkdir(parents=True, exist_ok=True)
SVC = 'de.oxa.touchwiz.launcher/de.oxa.touchwiz.status.S3StatusOverlayService'
TALL = 'com.android.internal.display.cutout.emulation.tall'

def adb(*args):
    return subprocess.check_output(['adb', '-s', 'emulator-5554', *args], stderr=subprocess.STDOUT)

def sh(*args):
    return adb('shell', *args).decode().strip()

def window(dump, title):
    for block in re.split(r'(?=  Window #\d+ Window\{)', dump):
        if re.match(r'  Window #\d+ Window\{[^\n]* u0 ' + re.escape(title) + r'\}:', block):
            return block
    raise AssertionError('no window for ' + title)

def frame(dump, title):
    match = re.search(r'Frames:.*? frame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]', window(dump, title))
    assert match, 'no frame for ' + title
    return list(map(int, match.groups()))

def restore(namespace, key, value):
    if value == 'null':
        sh('settings', 'delete', namespace, key)
    else:
        sh('settings', 'put', namespace, key, value)

def snapshot(stage, expect_landscape=False):
    time.sleep(2)
    dump = sh('dumpsys', 'window', 'windows')
    display = sh('dumpsys', 'window', 'displays')
    (OUT / (stage + '.txt')).write_text(dump)
    (OUT / (stage + '.display.txt')).write_text(display)
    (OUT / (stage + '.png')).write_bytes(adb('exec-out', 'screencap', '-p'))
    native, overlay = frame(dump, 'StatusBar'), frame(dump, 'S3StatusBar')
    cutout = re.search(r'mDisplayCutout=DisplayCutout\{insets=Rect\(\d+,\s*(\d+)\s*-', display)
    safe_top = int(cutout.group(1)) if cutout else 0
    rotation_match = re.search(r'mCurrentRotation=ROTATION_(\d+)', display)
    assert rotation_match, 'display rotation missing'
    landscape = int(rotation_match.group(1)) in (90, 270)
    expected = native[:] if landscape else [native[0], native[1], native[2], max(native[3], safe_top)]
    visible = 'mViewVisibility=0x0' in window(dump, 'S3StatusBar')
    result = dict(stage=stage, landscape=landscape, system=native, cutout_top=safe_top,
                  expected=expected, overlay=overlay, visible=visible,
                  passed=(expected == overlay and visible and landscape == expect_landscape))
    print(result, flush=True)
    return result

accel = sh('settings', 'get', 'system', 'accelerometer_rotation')
rotation = sh('settings', 'get', 'system', 'user_rotation')
enabled = sh('settings', 'get', 'secure', 'enabled_accessibility_services')
master = sh('settings', 'get', 'secure', 'accessibility_enabled')
overlay_list = sh('cmd', 'overlay', 'list', '--user', '0')
tall_enabled = bool(re.search(r'\[x\]\s+' + re.escape(TALL) + r'\b', overlay_list))
density = sh('wm', 'density')
override_density = re.search(r'Override density: (\d+)', density)
services = [s for s in enabled.split(':') if s and s != 'null' and s != SVC]
results = []
try:
    sh('settings', 'put', 'system', 'accelerometer_rotation', '0')
    sh('settings', 'put', 'system', 'user_rotation', '0')
    sh('am', 'start', '-a', 'android.settings.SETTINGS')
    restore('secure', 'enabled_accessibility_services', ':'.join(services) or 'null')
    time.sleep(.5)
    sh('settings', 'put', 'secure', 'enabled_accessibility_services', ':'.join(services + [SVC]))
    sh('settings', 'put', 'secure', 'accessibility_enabled', '1')
    results.append(snapshot('normal'))
    sh('cmd', 'overlay', 'enable', TALL)
    results.append(snapshot('tall_portrait'))
    sh('wm', 'density', '420')
    results.append(snapshot('density_change'))
    sh('settings', 'put', 'system', 'user_rotation', '1')
    results.append(snapshot('tall_landscape', True))
    sh('settings', 'put', 'system', 'user_rotation', '3')
    results.append(snapshot('reverse_landscape', True))
    sh('input', 'keyevent', 'KEYCODE_HOME')
    time.sleep(1)
    sh('am', 'start', '-a', 'android.settings.SETTINGS')
    sh('settings', 'put', 'system', 'user_rotation', '3')
    results.append(snapshot('landscape_after_portrait_home', True))
    restore('secure', 'enabled_accessibility_services', ':'.join(services) or 'null')
    time.sleep(.5)
    sh('settings', 'put', 'secure', 'enabled_accessibility_services', ':'.join(services + [SVC]))
    results.append(snapshot('service_rebound_landscape', True))
    sh('settings', 'put', 'system', 'user_rotation', '0')
    results.append(snapshot('return_portrait'))
finally:
    sh('cmd', 'overlay', 'enable' if tall_enabled else 'disable', TALL)
    sh('wm', 'density', override_density.group(1) if override_density else 'reset')
    restore('system', 'user_rotation', rotation)
    restore('system', 'accelerometer_rotation', accel)
    restore('secure', 'enabled_accessibility_services', enabled)
    restore('secure', 'accessibility_enabled', master)
    time.sleep(1)
    sh('input', 'keyevent', 'KEYCODE_HOME')
    (OUT / 'results.json').write_text(json.dumps(results, indent=2))
assert results and all(r['passed'] for r in results), 'overlay must match native landscape bar and remain cutout-safe in portrait'
assert sh('settings', 'get', 'secure', 'enabled_accessibility_services') == enabled
assert sh('settings', 'get', 'secure', 'accessibility_enabled') == master
assert sh('settings', 'get', 'system', 'user_rotation') == rotation
assert sh('settings', 'get', 'system', 'accelerometer_rotation') == accel
