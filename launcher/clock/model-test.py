#!/usr/bin/env python3
"""Isolated cached-compiler tests; never invokes Gradle or a device."""
from pathlib import Path
import os, subprocess, sys
ROOT = Path(__file__).resolve().parents[2]
CACHE = Path.home()/'.gradle/caches/modules-2/files-2.1'
OUT = ROOT/'backup/clock-backend-model'
OUT.mkdir(parents=True, exist_ok=True)
def jar(group, artifact, version):
    return next((CACHE/group/artifact/version).glob('**/*.jar'))
stdlib = jar('org.jetbrains.kotlin','kotlin-stdlib','2.2.10')
compiler = [jar('org.jetbrains.kotlin', x, '2.2.10') for x in ['kotlin-compiler-embeddable','kotlin-stdlib','kotlin-script-runtime','kotlin-daemon-embeddable']]
compiler += [jar('org.jetbrains.kotlin','kotlin-reflect','1.6.10'),jar('org.jetbrains.kotlinx','kotlinx-coroutines-core-jvm','1.8.0'),jar('org.jetbrains','annotations','13.0')]
src=ROOT/'launcher/clock/src/main/java/de/oxa/touchwiz/clock'
tests=ROOT/'launcher/clock/src/modelTest/kotlin/de/oxa/touchwiz/clock/BackendModelTest.kt'
files=[p for p in [src/'AlarmSpec.kt',src/'AlarmMath.kt',tests] if p.exists()]
android = '--android' in sys.argv
classpath = str(stdlib)
if android:
    names=['AlarmSpec','AlarmMath','AlarmStore','AlarmScheduler','AlarmReceiver','RescheduleReceiver','ClockRingService','ClockRingActivity','AlarmSettings','TimerController','StopwatchController','ClockTheme','ClockBriefing','WeatherBridge']
    files=[src/(name+'.kt') for name in names]
    classpath += os.pathsep + str(Path.home()/'Android/Sdk/platforms/android-37.0/android.jar')
classpath += os.pathsep + str(jar('org.jetbrains','annotations','13.0'))
cp=os.pathsep.join(map(str,compiler))
cmd=['java','-cp',cp,'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect','-jvm-target','17','-classpath',classpath,'-d',str(OUT/('android-backend.jar' if android else 'models.jar'))]+list(map(str,files))
print('COMPILE: isolated Android backend adapters' if android else 'COMPILE: isolated AlarmSpec + AlarmMath + BackendModelTest',flush=True)
p=subprocess.run(cmd)
if p.returncode: sys.exit(p.returncode)
if android:
    print('ANDROID BACKEND ISOLATED COMPILE: PASS')
    sys.exit(0)
sys.exit(subprocess.run(['java','-cp',str(OUT/'models.jar')+os.pathsep+str(stdlib),'de.oxa.touchwiz.clock.BackendModelTestKt']).returncode)
