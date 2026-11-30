#!/usr/bin/env python3
"""Emulator-only end-to-end test: silent channels and live ranking changes must not show icons."""
import json, subprocess, time
from pathlib import Path
from PIL import Image, ImageChops
ROOT = Path(__file__).resolve().parent
OUT=ROOT/'backup/status-notification-filter'
OUT.mkdir(parents=True,exist_ok=True)
PKG='de.oxa.touchwiz.launcher'
PROBE=PKG+'.test/de.oxa.touchwiz.NotificationProbeActivity'
RUN=str(time.time_ns())

def adb(*a):return subprocess.check_output(['adb','-s','emulator-5554',*a],stderr=subprocess.STDOUT)
def sh(*a):return adb('shell',*a).decode().strip()
def probe(mode):
    sh('am','start','-n',PROBE,'--es','mode',mode,'--es','run_id',RUN)
    time.sleep(2)
def shot(name):
    path=OUT/(name+'.png');path.write_bytes(adb('exec-out','screencap','-p'))
    image=Image.open(path).convert('RGB')
    return image.crop((0,0,image.width//2,72))
def same(a,b):
    # Recreated drawables can differ by one antialiasing quantization step; a visible icon cannot.
    return all(high<=2 for low,high in ImageChops.difference(a,b).getextrema())

results={}
try:
    sh('pm','grant',PKG+'.test','android.permission.POST_NOTIFICATIONS')
    sh('cmd','notification','allow_listener',PKG+'/de.oxa.touchwiz.status.S3NotificationListener')
    sh('settings','put','secure','enabled_accessibility_services','null');time.sleep(.5)
    sh('settings','put','secure','enabled_accessibility_services',PKG+'/de.oxa.touchwiz.status.S3StatusOverlayService')
    sh('am','start','-n',PKG+'/de.oxa.touchwiz.MainActivity');time.sleep(2)
    probe('clear');base=shot('baseline')
    probe('silent');silent=shot('silent')
    results['silent_and_minimized_icons_hidden']=same(base,silent)
    print('silent_and_minimized_icons_hidden',results['silent_and_minimized_icons_hidden'],flush=True)
    assert results['silent_and_minimized_icons_hidden']
    probe('alert');alert=shot('alert')
    results['normal_alert_icon_visible']=not same(base,alert)
    print('normal_alert_icon_visible',results['normal_alert_icon_visible'],flush=True)
    assert results['normal_alert_icon_visible']
    probe('lower');lower=shot('ranking_changed_to_silent')
    results['ranking_change_hides_existing_icon']=same(base,lower)
    print('ranking_change_hides_existing_icon',results['ranking_change_hides_existing_icon'],flush=True)
    assert results['ranking_change_hides_existing_icon']
finally:
    probe('clear')
    (OUT/'results.json').write_text(json.dumps(results,indent=2))
