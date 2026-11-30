#!/usr/bin/env python3
"""Compile real backend/Android dependency sources and adapter probes; no Gradle, stubs or devices."""
from pathlib import Path
import os
import subprocess

ROOT=Path(__file__).resolve().parents[4]
CACHE=Path.home()/'.gradle/caches/modules-2/files-2.1'
OUT=ROOT/'backup/backend-review'
OUT.mkdir(parents=True,exist_ok=True)
def jar(group,artifact,version):
    return next((CACHE/group/artifact/version).glob('**/*.jar'))
stdlib=jar('org.jetbrains.kotlin','kotlin-stdlib','2.2.10')
compiler=[jar('org.jetbrains.kotlin',a,'2.2.10') for a in ['kotlin-compiler-embeddable','kotlin-stdlib','kotlin-script-runtime','kotlin-daemon-embeddable']]
compiler += [jar('org.jetbrains.kotlin','kotlin-reflect','1.6.10'),jar('org.jetbrains.kotlinx','kotlinx-coroutines-core-jvm','1.8.0'),jar('org.jetbrains','annotations','13.0')]
src=ROOT/'launcher/clock/src/main/java/de/oxa/touchwiz/clock'
names=['AlarmSpec','AlarmMath','AlarmStore','AlarmScheduler','AlarmReceiver','RescheduleReceiver',
       'ClockRingService','ClockRingActivity','AlarmSettings','TimerController','StopwatchController',
       'ClockTheme','ClockUiModel','ClockBriefing','WeatherBridge','S3Widgets','S3AlertModel','S3AlertViews','RingOutputModel']
files=[src/(name+'.kt') for name in names if (src/(name+'.kt')).exists()]
files += [Path(__file__).with_name('BackendAdapterChecks.kt')]
classpath=os.pathsep.join(map(str,[stdlib,jar('org.jetbrains','annotations','13.0'),Path.home()/'Android/Sdk/platforms/android-37.0/android.jar']))
cmd=['java','-cp',os.pathsep.join(map(str,compiler)),'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
     '-no-stdlib','-no-reflect','-jvm-target','17','-classpath',classpath,'-d',str(OUT/'backend-adapters.jar')]+list(map(str,files))
print('COMPILE real Android backend source closure + BackendAdapterChecks against SDK android-37.0',flush=True)
subprocess.run(cmd,check=True)
print('ISOLATED ANDROID ADAPTER COMPILE: PASS (runtime probes NOT executed)',flush=True)
