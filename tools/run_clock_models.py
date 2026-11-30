#!/usr/bin/env python3
"""Offline model gates with explicit group selection and durable per-group logs."""
from pathlib import Path
import argparse
import json
import subprocess
import sys

root=Path(__file__).resolve().parents[1]
base='launcher/clock/src/main/java/de/oxa/touchwiz/clock/'
model='launcher/clock/src/modelTest/kotlin/de/oxa/touchwiz/clock/'
world='launcher/clock/src/test/java/de/oxa/touchwiz/clock/'
cases={
    'backend':('BackendModelTestKt',[base+'AlarmSpec.kt',base+'AlarmMath.kt',model+'BackendModelTest.kt']),
    'ring':('RingOutputModelTestKt',[base+'AlarmSpec.kt',base+'RingOutputModel.kt',model+'RingOutputModelTest.kt']),
    'world':('WorldModelTestKt',[base+'WorldModel.kt',world+'WorldModelTest.kt']),
    'world-review':('WorldReviewFixTestKt',[base+'WorldModel.kt',world+'WorldReviewFixTest.kt']),
    'world-sduos':('WorldSduosModelTestKt',[base+'WorldModel.kt',world+'WorldSduosModelTest.kt']),
    'world-style':('WorldStyleModelTestKt',[base+'WorldModel.kt',world+'WorldStyleModelTest.kt']),
    'desk':('DeskModelChecksKt',[base+'DeskModel.kt','launcher/clock/tests/desk/DeskModelChecks.kt']),
    'desk-reliability':('DeskReliabilityChecksKt',[base+'DeskModel.kt','launcher/clock/tests/desk/DeskReliabilityChecks.kt']),
    'ui':('ClockUiModelTestKt',[base+'ClockUiModel.kt',model+'ClockUiModelTest.kt']),
    'uri':('UriPermissionModelTestKt',[base+'UriPermissionModel.kt',model+'UriPermissionModelTest.kt']),
    'alert':('S3AlertModelTestKt',[base+'S3AlertModel.kt',model+'S3AlertModelTest.kt']),
}
parser=argparse.ArgumentParser()
parser.add_argument('--group',action='append',choices=cases,help='Repeat to run only named independent groups')
args=parser.parse_args()
selected=list(dict.fromkeys(args.group or cases))
out=root/'backup/clock-model-suite';out.mkdir(parents=True,exist_ok=True)
results={}
for group in selected:
    main,files=cases[group]
    completed=subprocess.run([sys.executable,str(root/'tools/check_clock_kotlin.py'),'--main','de.oxa.touchwiz.clock.'+main,*files],cwd=root,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True)
    (out/(group+'.log')).write_text(completed.stdout)
    print(completed.stdout,end='',flush=True)
    results[group]={'passed':completed.returncode==0,'exit_code':completed.returncode,'log':str(out/(group+'.log'))}
    (out/'last-run.json').write_text(json.dumps({'selected':selected,'results':results},indent=2))
    if completed.returncode:raise SystemExit(completed.returncode)
assert len(results)==len(selected) and all(x['passed'] for x in results.values())
print(f'All {len(selected)} selected Clock model groups passed')
