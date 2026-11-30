#!/usr/bin/env python3
"""Real S3 Clock UI helpers; hard-bound to the disposable emulator."""
import json
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'backup/clock-ui'
OUT.mkdir(parents=True,exist_ok=True)
PKG='de.oxa.touchwiz.clock'
SERIAL='emulator-5554'

def adb(*args):
    return subprocess.check_output(['adb','-s',SERIAL,*args],stderr=subprocess.STDOUT,timeout=30)

def sh(*args):
    return adb('shell',*args).decode().strip()

def hierarchy():
    sh('rm','-f','/sdcard/s3-clock-ui.xml')
    output=sh('uiautomator','dump','--compressed','/sdcard/s3-clock-ui.xml')
    if 'ERROR:' in output:
        raise RuntimeError(output)
    raw=sh('cat','/sdcard/s3-clock-ui.xml')
    return ET.fromstring(raw),raw

def nodes(text=None,description=None,tree=None):
    if tree is None:tree,_=hierarchy()
    return [e for e in tree.iter('node') if (text is None or e.get('text')==text) and (description is None or e.get('content-desc')==description)]

def bounds(node):
    values=list(map(int,re.findall(r'-?\d+',node.get('bounds',''))))
    assert len(values)==4,node.attrib
    return values

def tap_xy(x,y):
    sh('input','tap',str(round(x)),str(round(y)))

def tap(text=None,description=None,last=False):
    found=nodes(text,description)
    assert found, f'UI node missing: text={text!r}, description={description!r}'
    node=found[-1] if last else found[0]
    left,top,right,bottom=bounds(node)
    assert right>left and bottom>top,'empty visible target'
    tap_xy((left+right)/2,(top+bottom)/2)
    time.sleep(.35)
    return [left,top,right,bottom]

def launch(action='android.intent.action.SHOW_ALARMS'):
    sh('am','start','-a',action,'-n',PKG+'/.ClockActivity')
    time.sleep(.7)

def snapshot(stage):
    tree,raw=hierarchy()
    (OUT/(stage+'.xml')).write_text(raw)
    (OUT/(stage+'.png')).write_bytes(adb('exec-out','screencap','-p'))
    texts=[e.get('text') for e in tree.iter('node') if e.get('text')]
    return dict(stage=stage,texts=texts)

def core():
    raw=sh('run-as',PKG,'cat','/data/user_de/0/'+PKG+'/shared_prefs/clock_core.xml')
    root=ET.fromstring(raw)
    return {e.get('name'):(e.text if e.tag=='string' else e.get('value')) for e in root}

def state(name):
    return json.loads(core().get(name,'[]' if name in ('alarms','rings','events') else '{}'))

def record(name,**details):
    path=OUT/'results.json'
    entries=json.loads(path.read_text()) if path.exists() else {}
    entries[name]=dict(passed=True,**details)
    path.write_text(json.dumps(entries,indent=2,ensure_ascii=False))
    print(name,entries[name],flush=True)

def wait_for(predicate,seconds=15):
    until=time.monotonic()+seconds
    while time.monotonic()<until:
        value=predicate()
        if value:return value
        time.sleep(.25)
    raise AssertionError('condition not reached within timeout')

def smoke():
    launch()
    captures=[]
    for key,label in [('alarm','Alarm'),('world','Weltuhr'),('stopwatch','Stoppuhr'),('timer','Timer'),('desk','Tischuhr')]:
        if key=='desk':
            sh('input','swipe','1200','160','200','160','450')
            time.sleep(.35)
        tap(description='Tab '+label)
        captures.append(snapshot(key))
        if key=='timer':
            first=bounds(nodes(text='1')[0])
            last=bounds(nodes(text='3')[0])
            width=1344
            left_gap,right_gap=first[0],width-last[2]
            assert abs(left_gap-right_gap)<=width*0.03 and last[2]<=width, f'timer keypad is not centered: first={first}, last={last}'
    (OUT/'tabs.json').write_text(json.dumps(captures,indent=2,ensure_ascii=False))
    assert len(captures)==5
    print(json.dumps(captures,indent=2,ensure_ascii=False))

if __name__=='__main__':
    smoke()
