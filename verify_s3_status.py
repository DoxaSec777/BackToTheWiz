#!/usr/bin/env python3
"""Emulator-only visual regression checks; never mocks the real Pixel battery."""
import json
import subprocess
import time
from pathlib import Path
from PIL import Image

SERIAL = 'emulator-5554'
PACKAGE = 'de.oxa.touchwiz.launcher'
ROOT = Path(__file__).resolve().parent
OUT = ROOT / 'backup/statusbar-checks'
OUT.mkdir(parents=True, exist_ok=True)
results = []


def adb(*args):
    return subprocess.check_output(['adb', '-s', SERIAL, *args], stderr=subprocess.STDOUT)


def shell(*args):
    return adb('shell', *args).decode().strip()


def shot(name):
    path = OUT / (name + '.png')
    path.write_bytes(adb('exec-out', 'screencap', '-p'))
    return Image.open(path).convert('RGB')


def check(name, value, **data):
    results.append(dict(name=name, passed=bool(value), **data))
    print(name, 'PASS' if value else 'FAIL', data, flush=True)
    assert value, name


def green_pixels(image):
    return sum(1 for r, g, b in image.crop((image.width//2, 0, image.width, 72)).getdata()
               if g > r*1.4 and g > b*1.4 and g > 70)


def tinted(pixel):
    r,g,b=pixel
    return 12<r<50 and r<g<b


try:
    # am instrument terminates the app process and Android marks its a11y binding crashed.
    # A deliberate emulator-only off/on transition restores the actual binding for UI tests.
    shell('settings', 'put', 'secure', 'enabled_accessibility_services', 'null')
    time.sleep(0.5)
    shell('settings', 'put', 'secure', 'enabled_accessibility_services',
          PACKAGE + '/de.oxa.touchwiz.status.S3StatusOverlayService')
    shell('settings', 'put', 'secure', 'accessibility_enabled', '1')
    shell('cmd', 'statusbar', 'collapse')
    shell('am', 'start', '-n', PACKAGE + '/de.oxa.touchwiz.MainActivity')
    shell('dumpsys', 'battery', 'set', 'level', '100')
    shell('dumpsys', 'battery', 'set', 'status', '3')
    shell('dumpsys', 'battery', 'unplug')
    time.sleep(2)
    full = shot('full_unplugged')
    check('green_touchwiz_battery_unplugged', green_pixels(full) > 300, green_pixels=green_pixels(full))

    shell('dumpsys', 'battery', 'set', 'ac', '1')
    shell('dumpsys', 'battery', 'set', 'level', '64')
    shell('dumpsys', 'battery', 'set', 'status', '2')
    time.sleep(2)
    charging = shot('charging_64')
    check('green_touchwiz_battery_charging', green_pixels(charging) > 100, green_pixels=green_pixels(charging))

    # Shell traffic otherwise uses the emulator's eth0, not the Android WLAN network.
    traffic = subprocess.Popen(['adb','-s',SERIAL,'shell','ping','-I','wlan0','-c','12','-i','0.25','-s','1200','8.8.8.8'],
                               stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(1.5)
    busy = shot('wifi_busy')
    yellow = sum(1 for r,g,b in busy.crop((900,0,975,72)).getdata() if r>80 and g>60 and b<50 and 0.85<r/max(g,1)<1.5)
    check('wifi_receive_arrow_reacts_to_real_wlan_traffic', yellow>5, yellow_pixels=yellow)
    traffic.wait(timeout=15)
    time.sleep(2)
    idle = shot('wifi_idle')
    yellow = sum(1 for r,g,b in idle.crop((900,0,975,72)).getdata() if r>80 and g>60 and b<50 and 0.85<r/max(g,1)<1.5)
    check('wifi_arrows_return_to_idle', yellow==0, yellow_pixels=yellow)

    shell('am', 'start', '-a', 'android.settings.SETTINGS')
    time.sleep(2)
    settings = shot('settings_overlay')
    center = settings.getpixel((settings.width//2, 30))
    check('overlay_covers_system_bar_in_settings', tinted(center), center_pixel=center)

    shell('cmd', 'statusbar', 'expand-notifications')
    time.sleep(2)
    shade = shot('shade')
    center = shade.getpixel((shade.width//2, 30))
    check('overlay_yields_to_shade', not tinted(center), center_pixel=center)

    shell('cmd', 'statusbar', 'collapse')
    time.sleep(2)
    restored = shot('settings_restored')
    center = restored.getpixel((restored.width//2, 30))
    check('overlay_returns_after_shade', tinted(center), center_pixel=center)
finally:
    shell('dumpsys', 'battery', 'reset')
    shell('cmd', 'statusbar', 'collapse')
    shell('input', 'keyevent', 'KEYCODE_HOME')
    (OUT / 'results.json').write_text(json.dumps(results, indent=2))
