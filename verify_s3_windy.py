#!/usr/bin/env python3
"""Emulator-only UI acceptance test for the optional Windy Weather wallpaper."""
import json,re,subprocess,time,tomllib,xml.etree.ElementTree as ET
from pathlib import Path
from PIL import Image,ImageChops
ROOT = Path(__file__).resolve().parent
OUT=ROOT/'backup/windy-ui'
OUT.mkdir(parents=True,exist_ok=True)
PKG='de.oxa.touchwiz.launcher'

def adb(*a):return subprocess.check_output(['adb','-s','emulator-5554',*a],stderr=subprocess.STDOUT)
def sh(*a):return adb('shell',*a).decode().strip()
def prefs():
    root=ET.fromstring(adb('shell','run-as',PKG,'cat','shared_prefs/touchwiz.xml'))
    return {node.attrib.get('name'):node.text for node in root if node.tag=='string'}
def tap(label):
    sh('uiautomator','dump','/sdcard/tw-windy-ui.xml')
    root=ET.fromstring(adb('shell','cat','/sdcard/tw-windy-ui.xml'))
    for node in root.iter('node'):
        if node.attrib.get('text')==label:
            x1,y1,x2,y2=map(int,re.findall(r'\d+',node.attrib['bounds']))
            sh('input','tap',str((x1+x2)//2),str((y1+y2)//2));time.sleep(.7);return
    raise AssertionError('Missing UI text: '+label+'; found '+str([n.attrib.get('text') for n in root.iter('node') if n.attrib.get('text')]))
def picker(label):
    sh('input','keyevent','KEYCODE_HOME');time.sleep(1)
    sh('input','swipe','1100','400','1100','400','1100');time.sleep(.7)
    tap('Hintergrund festlegen');tap('Startbildschirm');tap(label);time.sleep(2)
def shot(name):
    path=OUT/(name+'.png');path.write_bytes(adb('exec-out','screencap','-p'))
    return Image.open(path).convert('RGB')

before=sh('run-as',PKG,'cat','files/workspace.json')
original=prefs().get('wallpaper','s3_default')
labels={p['key']:p['label'] for p in tomllib.loads((ROOT/'theme/assets.toml').read_text())['wallpaper']}
assert original in labels, 'This test only restores named static firmware wallpapers'
results={}
try:
    sh('settings','put','secure','enabled_accessibility_services','null');time.sleep(.5)
    sh('settings','put','secure','enabled_accessibility_services',PKG+'/de.oxa.touchwiz.status.S3StatusOverlayService')
    sh('cmd','role','add-role-holder','android.app.role.HOME',PKG,'0')
    sh('am','start','-n',PKG+'/de.oxa.touchwiz.MainActivity');time.sleep(2)
    picker('Windy Weather (animiert)')
    assert prefs().get('wallpaper')=='windy_weather'
    results['selected_via_ui']=True
    for _ in range(3):sh('input','swipe','200','1500','1100','1500','250');time.sleep(.3)
    time.sleep(1)
    a=shot('live_0');time.sleep(1);b=shot('live_1')
    box=(0,120,a.width,a.height-650)
    diff=ImageChops.difference(a.crop(box),b.crop(box))
    changed=sum(1 for pixel in diff.getdata() if max(pixel)>10)
    assert changed>2000, ('Live wallpaper did not animate',changed)
    results['animated_pixels']=changed
    sh('am','start','-a','android.settings.SETTINGS');time.sleep(1)
    sh('input','keyevent','KEYCODE_HOME');time.sleep(2)
    shot('resumed')
    results['returns_after_background']=prefs().get('wallpaper')=='windy_weather'
    assert results['returns_after_background']
finally:
    if prefs().get('wallpaper')=='windy_weather':picker(labels[original])
    results['original_wallpaper_restored']=prefs().get('wallpaper','s3_default')==original
    results['workspace_unchanged']=json.loads(before)==json.loads(sh('run-as',PKG,'cat','files/workspace.json'))
    (OUT/'results.json').write_text(json.dumps(results,indent=2))
    print(json.dumps(results,indent=2))
assert results.get('original_wallpaper_restored') and results.get('workspace_unchanged')
